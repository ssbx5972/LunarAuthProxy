package com.lunarauth.proxy;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.nio.ByteBuffer;
import java.security.PublicKey;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * 一条客户端连接。
 *
 * 客户端侧永远是明文、无压缩协商；服务端侧由代理作为“外置登录客户端”
 * 完成 EncryptionRequest / join / EncryptionResponse，然后两边按帧透传。
 */
public final class Session implements Runnable {
    private final Socket client;
    private final Config.Listener listener;
    private final Config config;
    private final LaunchArgs launch;
    private final ProxyServer server;
    private final Log log;

    /** 服务端登录阶段启用压缩后的阈值；-1 表示未启用。客户端链路会转发同一个 Set Compression。 */
    private volatile int compressionThreshold = -1;

    public Session(Socket client, Config.Listener listener, Config config, LaunchArgs launch,
                   ProxyServer server, Log log) {
        this.client = client;
        this.listener = listener;
        this.config = config;
        this.launch = launch;
        this.server = server;
        this.log = log;
    }

    @Override
    public void run() {
        Socket target = null;
        try {
            client.setTcpNoDelay(true);
            client.setSoTimeout(60_000);

            InputStream clientIn = new BufferedInputStream(client.getInputStream());
            OutputStream clientOut = new BufferedOutputStream(client.getOutputStream());

            Handshake handshake = Handshake.parse(Proto.readFrame(clientIn));
            log.info("新连接 " + client.getRemoteSocketAddress() + "，协议 " + handshake.protocol
                    + "，nextState=" + handshake.nextState);

            if (handshake.nextState == 1) {
                relayStatus(handshake, clientIn, clientOut);
                return;
            }
            if (handshake.nextState != 2) {
                log.warn("不支持的 nextState: " + handshake.nextState);
                return;
            }

            LoginStart lunar = LoginStart.parse(Proto.readFrame(clientIn));
            log.info("客户端身份: " + lunar.name + " -> 进服身份: " + describeIdentity());

            String serverName = launch.username != null && !launch.username.isBlank()
                    ? launch.username : lunar.name;
            String serverUuid = launch.uuid != null && launch.uuid.length() == 32
                    ? launch.uuid
                    : (lunar.uuid == null ? "0".repeat(32) : Proto.uuidHex(lunar.uuid));

            target = new Socket();
            target.connect(new InetSocketAddress(listener.targetHost, listener.targetPort), 10_000);
            target.setTcpNoDelay(true);
            target.setSoTimeout(60_000);
            TargetLink link = new TargetLink(target);
            log.info("已连接目标服 " + listener.targetHost + ":" + listener.targetPort);

            link.write(buildHandshake(handshake.protocol, listener.targetHost, listener.targetPort, 2));
            link.write(buildLoginStart(handshake.protocol, serverName, serverUuid));
            link.flush();
            log.info("已向 " + listener.targetHost + ":" + listener.targetPort
                    + " 发起登录，等待服务器加密请求");

            AtomicBoolean closed = new AtomicBoolean(false);
            Socket targetSocket = target;

            Thread toServer = new Thread(() -> {
                try {
                    while (!closed.get()) {
                        byte[] frame = Proto.readFrame(clientIn);
                        link.write(frame);
                    }
                } catch (EOFException e) {
                    log.info("客户端断开连接");
                } catch (SocketException e) {
                    // 正常断开
                } catch (IOException e) {
                    if (!closed.get()) {
                        log.warn("客户端 -> 服务器方向结束: " + e.getMessage());
                    }
                } finally {
                    closed.set(true);
                    closeQuietly(targetSocket);
                    closeQuietly(client);
                }
            }, "c2s-" + listener.port);
            toServer.setDaemon(true);
            toServer.start();

            boolean loginSuccess = false;
            boolean firstLoginPacketLogged = false;
            while (!closed.get()) {
                byte[] frame;
                try {
                    frame = Proto.readFrame(link.in());
                } catch (EOFException e) {
                    log.warn(loginSuccess
                            ? "服务器关闭了连接"
                            : "服务器在登录阶段关闭了连接（没有返回登录包）");
                    break;
                }
                int packetId = -1;
                if (!loginSuccess) {
                    packetId = loginPacketId(frame);
                    if (!firstLoginPacketLogged) {
                        log.info("服务器登录包 id=0x" + Integer.toHexString(packetId));
                        firstLoginPacketLogged = true;
                    }
                    if (packetId == 0x03 && compressionThreshold < 0) {
                        compressionThreshold = parseSetCompression(frame);
                        log.info("服务器启用压缩，阈值 " + compressionThreshold);
                    }
                }

                if (!loginSuccess && packetId == 0x01) {
                    try {
                        handleEncryption(frame, link, clientOut);
                    } catch (LoginFailure failure) {
                        log.error("认证失败: " + failure.getMessage());
                        sendLoginDisconnect(clientOut, failure.getMessage());
                        throw failure;
                    } catch (Exception e) {
                        log.error("加密握手失败: " + e.getMessage(), e);
                        sendLoginDisconnect(clientOut, "代理加密握手失败: " + e.getMessage());
                        throw e;
                    }
                    continue;
                }

                boolean justLoggedIn = false;
                if (!loginSuccess && packetId == 0x00) {
                    log.warn("服务器在登录阶段断开: " + peekLoginDisconnect(frame));
                }
                if (!loginSuccess && packetId == 0x02) {
                    loginSuccess = true;
                    justLoggedIn = true;
                    client.setSoTimeout(0);
                    target.setSoTimeout(0);
                }

                Proto.writeFrame(clientOut, frame);

                if (justLoggedIn) {
                    log.info("登录完成，开始透传");
                }
            }
        } catch (EOFException | SocketException ignored) {
            // 正常断开
        } catch (Exception e) {
            if (!(e instanceof LoginFailure)) {
                log.error("会话结束: " + e.getMessage(), e);
            }
        } finally {
            closeQuietly(target);
            closeQuietly(client);
        }
    }

    private void handleEncryption(byte[] frame, TargetLink link, OutputStream clientOut)
            throws Exception {
        ByteBuffer buffer = ByteBuffer.wrap(frame);
        int packetId = Proto.readVarInt(buffer);
        if (packetId != 0x01) {
            throw new IOException("不是 Encryption Request: " + packetId);
        }

        String serverId = Proto.readString(buffer);
        byte[] publicKeyDer = Proto.readByteArray(buffer);
        byte[] verifyToken = Proto.readByteArray(buffer);
        boolean shouldAuthenticate = !buffer.hasRemaining() || buffer.get() != 0;

        log.info("服务端要求加密（shouldAuthenticate=" + shouldAuthenticate + "）");
        byte[] sharedSecret = Crypto.randomBytes(16);
        PublicKey publicKey = Crypto.parseRsaPublicKey(publicKeyDer);

        if (shouldAuthenticate) {
            if (!launch.hasIdentity()) {
                throw new LoginFailure("没有读到启动器的账号参数（--username/--uuid）。"
                        + "请确认是用外置登录或正版账号启动的。");
            }
            if (!launch.hasToken()) {
                throw new LoginFailure("没有读到 accessToken。"
                        + "请确认启动器账号是外置登录/正版，而不是离线账号。");
            }

            String serverHash = Crypto.serverHash(serverId, sharedSecret, publicKeyDer);
            Auth.Endpoint endpoint = server.authEndpoint();
            log.info("向 " + endpoint.label + " 发起 join，角色 " + launch.username
                    + " (" + launch.uuid + ")");
            try {
                Auth.join(endpoint, launch.accessToken, launch.uuid, serverHash);
            } catch (Exception e) {
                throw new LoginFailure(e.getMessage(), e);
            }
            log.info("会话认证成功");
        }

        byte[] encryptedSecret = Crypto.rsaEncrypt(publicKey, sharedSecret);
        byte[] encryptedToken = Crypto.rsaEncrypt(publicKey, verifyToken);

        ByteArrayOutputStream response = new ByteArrayOutputStream();
        Proto.writeVarInt(response, 0x01);
        Proto.writeByteArray(response, encryptedSecret);
        Proto.writeByteArray(response, encryptedToken);

        // 有些代理（Velocity 等）会在 EncryptionRequest 之前就开启压缩，
        // 这时我们的 EncryptionResponse 也必须按压缩格式发送。
        byte[] wirePacket = compressForServer(response.toByteArray(), compressionThreshold);
        link.write(wirePacket);
        link.flush();
        link.enableEncryption(sharedSecret);
        log.info("服务端链路已启用 AES/CFB8");
    }

    private void relayStatus(Handshake handshake, InputStream clientIn, OutputStream clientOut)
            throws IOException {
        Socket target = new Socket();
        try {
            target.connect(new InetSocketAddress(listener.targetHost, listener.targetPort), 10_000);
            target.setTcpNoDelay(true);
            target.setSoTimeout(30_000);

            InputStream targetIn = new BufferedInputStream(target.getInputStream());
            OutputStream targetOut = new BufferedOutputStream(target.getOutputStream());

            Proto.writeFrame(targetOut,
                    buildHandshake(handshake.protocol, listener.targetHost, listener.targetPort, 1));
            targetOut.flush();

            Thread upstream = new Thread(() -> copy(clientIn, targetOut), "status-up-" + listener.port);
            upstream.setDaemon(true);
            upstream.start();

            copy(targetIn, clientOut);
            upstream.interrupt();
        } finally {
            closeQuietly(target);
        }
    }

    private static void copy(InputStream in, OutputStream out) {
        byte[] buffer = new byte[8192];
        try {
            while (true) {
                int n = in.read(buffer);
                if (n < 0) {
                    return;
                }
                out.write(buffer, 0, n);
                out.flush();
            }
        } catch (IOException ignored) {
        }
    }

    private byte[] buildHandshake(int protocol, String host, int port, int nextState)
            throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Proto.writeVarInt(out, 0x00);
        Proto.writeVarInt(out, protocol);
        Proto.writeString(out, host);
        out.write((port >>> 8) & 0xFF);
        out.write(port & 0xFF);
        Proto.writeVarInt(out, nextState);
        return out.toByteArray();
    }

    /**
     * Login Start 的字段随协议版本变化：
     *   < 759        : Name
     *   759 - 760    : Name + Has Signature Data(false)      (1.19 / 1.19.2)
     *   761 - 763    : Name                                  (1.19.3 - 1.20.1)
     *   >= 764       : Name + UUID                           (1.20.2+)
     */
    private byte[] buildLoginStart(int protocol, String name, String uuidHex) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Proto.writeVarInt(out, 0x00);
        Proto.writeString(out, name);
        if (protocol >= 764) {
            out.write(Proto.uuidBytes(uuidHex));
        } else if (protocol >= 759 && protocol <= 760) {
            out.write(0x00);
        }
        return out.toByteArray();
    }

    private void sendLoginDisconnect(OutputStream out, String message) {
        String text = message == null || message.isBlank() ? "登录失败" : message;
        if (text.length() > 1000) {
            text = text.substring(0, 1000);
        }
        String json = "{\"text\":\"" + Proto.jsonEscape(text) + "\",\"color\":\"red\"}";
        try {
            ByteArrayOutputStream packet = new ByteArrayOutputStream();
            Proto.writeVarInt(packet, 0x00);
            Proto.writeString(packet, json);
            Proto.writeFrame(out, compressForServer(packet.toByteArray(), compressionThreshold));
        } catch (IOException ignored) {
        }
    }

    private String peekLoginDisconnect(byte[] frame) {
        try {
            byte[] payload = loginPacketPayload(frame);
            ByteBuffer buffer = ByteBuffer.wrap(payload);
            int packetId = Proto.readVarInt(buffer);
            if (packetId != 0x00) {
                return "(非 Disconnect 包 id=0x" + Integer.toHexString(packetId) + ")";
            }
            return Proto.readString(buffer);
        } catch (Exception e) {
            return "(无法解析)";
        }
    }

    private int loginPacketId(byte[] frame) {
        return Proto.readVarInt(ByteBuffer.wrap(loginPacketPayload(frame)));
    }

    /** 把登录阶段的帧还原成未压缩的“包 ID + 数据”。 */
    private byte[] loginPacketPayload(byte[] frame) {
        if (compressionThreshold < 0) {
            return frame;
        }
        try {
            ByteBuffer buffer = ByteBuffer.wrap(frame);
            int dataLength = Proto.readVarInt(buffer);
            byte[] rest = new byte[buffer.remaining()];
            buffer.get(rest);
            if (dataLength == 0) {
                return rest;
            }
            return inflate(rest);
        } catch (Exception e) {
            return frame;
        }
    }

    private static int parseSetCompression(byte[] frame) throws IOException {
        ByteBuffer buffer = ByteBuffer.wrap(frame);
        int packetId = Proto.readVarInt(buffer);
        if (packetId != 0x03) {
            throw new IOException("不是 Set Compression 包: " + packetId);
        }
        return Proto.readVarInt(buffer);
    }

    private static byte[] inflate(byte[] compressed) throws IOException {
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(compressed);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            while (!inflater.finished()) {
                int n = inflater.inflate(buffer);
                if (n == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) {
                        break;
                    }
                    continue;
                }
                out.write(buffer, 0, n);
            }
            return out.toByteArray();
        } catch (DataFormatException e) {
            throw new IOException("解压登录包失败: " + e.getMessage(), e);
        } finally {
            inflater.end();
        }
    }

    private static byte[] compressForServer(byte[] packet, int threshold) throws IOException {
        if (threshold < 0) {
            return packet;
        }
        if (packet.length < threshold) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(packet.length + 5);
            Proto.writeVarInt(out, 0);
            out.write(packet);
            return out.toByteArray();
        }

        Deflater deflater = new Deflater();
        try {
            deflater.setInput(packet);
            deflater.finish();
            ByteArrayOutputStream compressed = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            while (!deflater.finished()) {
                int n = deflater.deflate(buffer);
                compressed.write(buffer, 0, n);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream(compressed.size() + 5);
            Proto.writeVarInt(out, packet.length);
            compressed.writeTo(out);
            return out.toByteArray();
        } finally {
            deflater.end();
        }
    }

    private String describeIdentity() {
        if (launch.hasIdentity()) {
            return launch.username + " (" + launch.uuid + ")";
        }
        return "未读取到启动器身份（将使用客户端发来的名字）";
    }

    private static void closeQuietly(Socket socket) {
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static final class Handshake {
        final int protocol;
        final int nextState;

        Handshake(int protocol, int nextState) {
            this.protocol = protocol;
            this.nextState = nextState;
        }

        static Handshake parse(byte[] frame) {
            ByteBuffer buffer = ByteBuffer.wrap(frame);
            int packetId = Proto.readVarInt(buffer);
            if (packetId != 0x00) {
                throw new IllegalArgumentException("不是 Handshake 包: " + packetId);
            }
            int protocol = Proto.readVarInt(buffer);
            Proto.readString(buffer); // server address
            buffer.getShort();        // server port
            int nextState = Proto.readVarInt(buffer);
            return new Handshake(protocol, nextState);
        }
    }

    private static final class LoginStart {
        final String name;
        final byte[] uuid;

        LoginStart(String name, byte[] uuid) {
            this.name = name;
            this.uuid = uuid;
        }

        static LoginStart parse(byte[] frame) {
            ByteBuffer buffer = ByteBuffer.wrap(frame);
            int packetId = Proto.readVarInt(buffer);
            if (packetId != 0x00) {
                throw new IllegalArgumentException("不是 Login Start 包: " + packetId);
            }
            String name = Proto.readString(buffer);
            byte[] uuid = null;
            if (buffer.remaining() >= 16) {
                uuid = new byte[16];
                buffer.get(uuid);
            }
            return new LoginStart(name, uuid);
        }
    }

    private static final class LoginFailure extends Exception {
        LoginFailure(String message) {
            super(message);
        }

        LoginFailure(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
