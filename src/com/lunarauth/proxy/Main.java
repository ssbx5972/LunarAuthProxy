package com.lunarauth.proxy;

import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import java.awt.GraphicsEnvironment;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

public final class Main {
    public static final String VERSION = "v2.0";

    public static void main(String[] args) {
        String instanceError = SingleInstance.acquire();
        if (instanceError != null) {
            System.err.println(instanceError);
            if (!GraphicsEnvironment.isHeadless()) {
                try {
                    SwingUtilities.invokeAndWait(() -> JOptionPane.showMessageDialog(
                            null, instanceError, "AccountBridge", JOptionPane.WARNING_MESSAGE));
                } catch (Exception ignored) {
                }
            }
            System.exit(0);
        }

        try {
            LaunchArgs launch = LaunchArgs.parse(args);
            Path base = BaseDir.forLaunch(launch);
            Path optionsFile = base.resolve("options.txt");
            Log log = new Log(base.resolve("proxy.log"));

            // 旧版 config.properties 一次性迁移到 options.txt，旧文件改名为 .bak。
            Path legacy = base.resolve("config.properties");
            if (!Files.exists(legacy)) {
                Path jarLegacy = BaseDir.jarDir().resolve("config.properties");
                if (Files.exists(jarLegacy)) {
                    legacy = jarLegacy;
                }
            }
            try {
                if (Config.migrateLegacy(optionsFile, legacy)) {
                    log.info("已把旧配置迁移到 options.txt（原文件改名为 .bak）");
                }
            } catch (Exception e) {
                log.warn("旧配置迁移失败: " + e.getMessage());
            }

            Config config = Config.loadOrCreate(optionsFile);
            ProxyServer server = new ProxyServer(config, launch, log);
            Identity savedToken = config.tokenSettings.toIdentity();
            if (savedToken != null) {
                server.setManualIdentity(savedToken);
            }

            if (config.headless) {
                log.info("AccountBridge " + VERSION + " 启动（无窗口）");
                logStartup(log, config, server);
                server.start();
                new CountDownLatch(1).await();
            } else {
                AtomicReference<ProxyWindow> windowRef = new AtomicReference<>();
                SwingUtilities.invokeAndWait(() -> windowRef.set(
                        new ProxyWindow(server, config, log, () -> {
                            server.stop();
                            System.exit(0);
                        })));
                ProxyWindow window = windowRef.get();
                log.setSink(window::append);

                log.info("AccountBridge " + VERSION + " 启动");
                logStartup(log, config, server);

                try {
                    if (!server.isRunning()) {
                        server.start();
                    }
                } catch (Exception e) {
                    log.error("启动失败: " + e.getMessage(), e);
                    window.showError("启动失败：\n" + e.getMessage());
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
            if (!GraphicsEnvironment.isHeadless()) {
                JOptionPane.showMessageDialog(null, "启动失败：\n" + e,
                        "AccountBridge", JOptionPane.ERROR_MESSAGE);
            }
            System.exit(1);
        }
    }

    private static void logStartup(Log log, Config config, ProxyServer server) {
        log.info("配置文件: " + config.file);
        Identity identity = server.identity();

        if (identity.manual) {
            if (identity.hasIdentity()) {
                log.info("Token 身份: " + identity.username + " (" + identity.uuid + ")");
            } else {
                log.warn("已保存 Token 登录设置，但角色名/UUID 不完整，请在窗口里重新输入");
            }
        } else if (identity.hasIdentity()) {
            log.info("启动器身份: " + identity.username + " (" + identity.uuid + ")");
        } else {
            log.warn("没有读到启动器的 --username/--uuid；可以在窗口里使用 Token 登录");
        }

        if (identity.hasToken()) {
            log.info("accessToken: 已提供（长度 " + identity.accessToken.length() + "）");
        } else {
            log.warn("没有 accessToken；只能连接离线模式服务器");
        }

        if (!identity.manual) {
            if (identity.authlibValue != null) {
                log.info("authlib-injector 参数: " + identity.authlibValue);
            } else if (config.authServer.isBlank()) {
                log.warn("没有检测到 authlib-injector 参数，使用默认认证地址");
            }
        }

        try {
            Auth.Endpoint endpoint = server.authEndpoint();
            log.info("认证服务器: " + endpoint.label + " (" + endpoint.joinUrl + ")");
        } catch (Exception e) {
            log.warn("认证服务器解析失败: " + e.getMessage());
        }

        StringBuilder listen = new StringBuilder();
        for (Config.Listener listener : config.listeners) {
            if (listen.length() > 0) {
                listen.append("；");
            }
            listen.append("127.0.0.1:").append(listener.port);
        }
        if (config.listeners.isEmpty()) {
            log.warn("当前没有端口映射，请在 AccountBridge 窗口里添加");
        } else {
            log.info("在客户端里连接: " + listen);
        }
    }
}
