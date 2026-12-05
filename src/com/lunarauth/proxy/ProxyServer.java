package com.lunarauth.proxy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class ProxyServer {
    private static final class Runtime {
        final Config.Listener listener;
        final ServerSocket socket;
        final Thread thread;

        Runtime(Config.Listener listener, ServerSocket socket, Thread thread) {
            this.listener = listener;
            this.socket = socket;
            this.thread = thread;
        }
    }

    private final Config config;
    private final LaunchArgs launch;
    private final Log log;
    private final Identity launcherIdentity;
    private final Map<Integer, Runtime> runtimes = new ConcurrentHashMap<>();

    private volatile Identity manualIdentity;
    private volatile boolean running;
    private volatile String authServer;
    private volatile Auth.Endpoint endpoint;

    public ProxyServer(Config config, LaunchArgs launch, Log log) {
        this.config = config;
        this.launch = launch;
        this.log = log;
        this.launcherIdentity = Identity.fromLaunch(launch);
        this.authServer = config.authServer;
    }

    public Identity identity() {
        Identity manual = manualIdentity;
        return manual != null ? manual : launcherIdentity;
    }

    public synchronized void setManualIdentity(Identity identity) {
        manualIdentity = identity;
        endpoint = null;
    }

    public synchronized void clearManualIdentity() {
        manualIdentity = null;
        endpoint = null;
    }

    public synchronized void start() throws IOException {
        running = true;
        applyListeners(config.listeners);
    }

    /**
     * GUI 保存时调用：只关闭被删除或目标被改掉的端口，已有端口保持不动。
     */
    public synchronized void applyListeners(List<Config.Listener> listeners) throws IOException {
        running = true;

        Map<Integer, Config.Listener> wanted = new LinkedHashMap<>();
        for (Config.Listener listener : listeners) {
            wanted.put(listener.port, listener);
        }

        for (Integer port : new ArrayList<>(runtimes.keySet())) {
            Runtime runtime = runtimes.get(port);
            Config.Listener want = wanted.get(port);
            if (want == null || !sameTarget(runtime.listener, want)) {
                closeRuntime(runtime);
                runtimes.remove(port);
            }
        }

        List<Runtime> added = new ArrayList<>();
        try {
            for (Config.Listener listener : listeners) {
                if (runtimes.containsKey(listener.port)) {
                    continue;
                }
                ServerSocket socket = new ServerSocket();
                socket.setReuseAddress(true);
                socket.bind(new InetSocketAddress("127.0.0.1", listener.port));

                Thread thread = new Thread(() -> acceptLoop(socket, listener),
                        "listen-" + listener.port);
                thread.setDaemon(true);

                Runtime runtime = new Runtime(listener, socket, thread);
                runtimes.put(listener.port, runtime);
                added.add(runtime);
                thread.start();
                log.info("监听 " + listener);
            }
        } catch (IOException e) {
            for (Runtime runtime : added) {
                closeRuntime(runtime);
                runtimes.remove(runtime.listener.port);
            }
            throw e;
        }
    }

    private static boolean sameTarget(Config.Listener a, Config.Listener b) {
        return a.port == b.port
                && a.targetPort == b.targetPort
                && a.targetHost.equals(b.targetHost);
    }

    private void acceptLoop(ServerSocket serverSocket, Config.Listener listener) {
        while (running && !serverSocket.isClosed()) {
            try {
                Socket client = serverSocket.accept();
                Thread thread = new Thread(new Session(client, listener, config, this, log),
                        "session-" + listener.port);
                thread.setDaemon(true);
                thread.start();
            } catch (IOException e) {
                if (running && !serverSocket.isClosed()) {
                    log.error("接受连接失败 (" + listener.port + "): " + e.getMessage());
                }
                return;
            }
        }
    }

    private void closeRuntime(Runtime runtime) {
        try {
            runtime.socket.close();
        } catch (IOException ignored) {
        }
        log.info("停止监听 127.0.0.1:" + runtime.listener.port);
    }

    public Auth.Endpoint authEndpoint() {
        Auth.Endpoint result = endpoint;
        if (result == null) {
            synchronized (this) {
                result = endpoint;
                if (result == null) {
                    result = Auth.resolve(identity(), authServer,
                            launch == null ? "" : launch.authlibValue);
                    endpoint = result;
                }
            }
        }
        return result;
    }

    /** 给已捕获身份的连接使用，避免会话中途切换 Token 导致 endpoint 不一致。 */
    public Auth.Endpoint authEndpoint(Identity identity) {
        return Auth.resolve(identity, authServer,
                launch == null ? "" : launch.authlibValue);
    }

    public synchronized void setAuthServer(String value) {
        authServer = value == null ? "" : value.trim();
        endpoint = null;
    }

    public synchronized void stop() {
        running = false;
        for (Runtime runtime : runtimes.values()) {
            try {
                runtime.socket.close();
            } catch (IOException ignored) {
            }
        }
        runtimes.clear();
    }

    public boolean isRunning() {
        return running;
    }
}
