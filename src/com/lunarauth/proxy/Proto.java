package com.lunarauth.proxy;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * Minecraft 的 VarInt 与“长度前缀帧”编解码。
 *
 * 注意：压缩开启后，外层的 VarInt 仍然表示“后面有多少字节”，
 * 只是后面多了一个 Data Length。所以我们完全不拆压缩体，
 * 只按外层长度搬运，Lunar 和服务器会各自用相同的阈值解释。
 */
public final class Proto {
    /** 单个包上限。状态响应带 favicon 也远小于这个值。 */
    public static final int MAX_FRAME = 16 * 1024 * 1024;

    private Proto() {
    }

    public static int readVarInt(InputStream in) throws IOException {
        int value = 0;
        int position = 0;
        while (true) {
            int b = in.read();
            if (b < 0) {
                throw new EOFException("连接在读取 VarInt 时结束");
            }
            value |= (b & 0x7F) << position;
            if ((b & 0x80) == 0) {
                return value;
            }
            position += 7;
            if (position >= 35) {
                throw new IOException("VarInt 太长");
            }
        }
    }

    public static void writeVarInt(OutputStream out, int value) throws IOException {
        while (true) {
            if ((value & ~0x7F) == 0) {
                out.write(value);
                return;
            }
            out.write((value & 0x7F) | 0x80);
            value >>>= 7;
        }
    }

    public static byte[] readFrame(InputStream in) throws IOException {
        int length = readVarInt(in);
        if (length < 0 || length > MAX_FRAME) {
            throw new IOException("非法帧长度: " + length);
        }
        byte[] data = new byte[length];
        int off = 0;
        while (off < length) {
            int n = in.read(data, off, length - off);
            if (n < 0) {
                throw new EOFException("连接在读取帧时结束");
            }
            off += n;
        }
        return data;
    }

    public static void writeFrame(OutputStream out, byte[] payload) throws IOException {
        writeVarInt(out, payload.length);
        out.write(payload);
        out.flush();
    }

    public static int packetId(byte[] payload) {
        return readVarInt(ByteBuffer.wrap(payload));
    }

    public static int readVarInt(ByteBuffer buffer) {
        int value = 0;
        int position = 0;
        while (true) {
            if (!buffer.hasRemaining()) {
                throw new IllegalArgumentException("VarInt 不完整");
            }
            int b = buffer.get() & 0xFF;
            value |= (b & 0x7F) << position;
            if ((b & 0x80) == 0) {
                return value;
            }
            position += 7;
            if (position >= 35) {
                throw new IllegalArgumentException("VarInt 太长");
            }
        }
    }

    public static String readString(ByteBuffer buffer) {
        int length = readVarInt(buffer);
        if (length < 0 || length > 32767 || length > buffer.remaining()) {
            throw new IllegalArgumentException("字符串长度非法: " + length);
        }
        byte[] data = new byte[length];
        buffer.get(data);
        return new String(data, StandardCharsets.UTF_8);
    }

    public static byte[] readByteArray(ByteBuffer buffer) {
        int length = readVarInt(buffer);
        if (length < 0 || length > MAX_FRAME || length > buffer.remaining()) {
            throw new IllegalArgumentException("字节数组长度非法: " + length);
        }
        byte[] data = new byte[length];
        buffer.get(data);
        return data;
    }

    public static void writeString(ByteArrayOutputStream out, String value) throws IOException {
        byte[] data = value.getBytes(StandardCharsets.UTF_8);
        writeVarInt(out, data.length);
        out.write(data);
    }

    public static void writeByteArray(ByteArrayOutputStream out, byte[] data) throws IOException {
        writeVarInt(out, data.length);
        out.write(data);
    }

    public static byte[] uuidBytes(String uuid) {
        String hex = uuid == null ? "" : uuid.replace("-", "").trim();
        if (hex.length() != 32) {
            throw new IllegalArgumentException("UUID 格式不对: " + uuid);
        }
        byte[] out = new byte[16];
        for (int i = 0; i < 16; i++) {
            int hi = Character.digit(hex.charAt(i * 2), 16);
            int lo = Character.digit(hex.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) {
                throw new IllegalArgumentException("UUID 含非十六进制字符: " + uuid);
            }
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    public static String uuidHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(32);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    public static String jsonEscape(String value) {
        StringBuilder sb = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }
}
