package com.lunarauth.proxy;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

/**
 * 代理配置写在版本目录的 options.txt 里，键统一加 lunarAuthProxy. 前缀。
 *
 * 示例：
 *   lunarAuthProxy.listen.25565:play.simpfun.cn:26909
 *   lunarAuthProxy.authServer:https://littleskin.cn/api/yggdrasil
 *   lunarAuthProxy.headless:false
 *
 * options.txt 本身是 key:value，第一个冒号后都属于值，所以地址里的冒号不会出问题。
 */
public final class Config {
    public static final class Listener {
        public final int port;
        public final String targetHost;
        public final int targetPort;

        Listener(int port, String targetHost, int targetPort) {
            if (port < 1 || port > 65535) {
                throw new IllegalArgumentException("本地端口不合法: " + port);
            }
            if (targetPort < 1 || targetPort > 65535) {
                throw new IllegalArgumentException("目标端口不合法: " + targetPort);
            }
            if (targetHost == null || targetHost.isBlank()) {
                throw new IllegalArgumentException("目标地址为空");
            }
            this.port = port;
            this.targetHost = targetHost;
            this.targetPort = targetPort;
        }

        @Override
        public String toString() {
            return "127.0.0.1:" + port + " -> " + targetHost + ":" + targetPort;
        }
    }

    public static final class TokenSettings {
        public final boolean enabled;
        public final String mode; // direct | mojang
        public final String name;
        public final String uuid;
        public final String accessToken;

        public TokenSettings(boolean enabled, String mode, String name, String uuid, String accessToken) {
            this.enabled = enabled;
            this.mode = mode == null || mode.isBlank()
                    ? "direct" : mode.trim().toLowerCase(Locale.ROOT);
            this.name = name == null ? "" : name.trim();
            this.uuid = uuid == null ? "" : uuid.trim();
            this.accessToken = accessToken == null ? "" : accessToken.trim();
        }

        public static TokenSettings none() {
            return new TokenSettings(false, "direct", "", "", "");
        }

        public static TokenSettings fromIdentity(Identity identity, boolean enabled) {
            if (identity == null) {
                return none();
            }
            return new TokenSettings(enabled, identity.mojang ? "mojang" : "direct",
                    identity.username, identity.uuid, identity.accessToken);
        }

        public Identity toIdentity() {
            if (!enabled || name.isBlank() || accessToken.isBlank()) {
                return null;
            }
            try {
                return Identity.manual(name, uuid, accessToken, "mojang".equalsIgnoreCase(mode));
            } catch (RuntimeException e) {
                return null;
            }
        }
    }

    private static final String PREFIX = "lunarAuthProxy.";
    // 首次启动不预置任何端口映射，只写入认证/模式键；映射由用户在窗口里添加。
    private static final String DEFAULT_OPTIONS = """
            lunarAuthProxy.authServer:
            lunarAuthProxy.headless:false
            lunarAuthProxy.token.enabled:false
            lunarAuthProxy.token.mode:direct
            lunarAuthProxy.token.name:
            lunarAuthProxy.token.uuid:
            lunarAuthProxy.token.accessToken:
            """;

    public final List<Listener> listeners;
    public final String authServer;
    public final boolean headless;
    public final TokenSettings tokenSettings;
    public final Path file;

    private Config(List<Listener> listeners, String authServer, boolean headless,
                   TokenSettings tokenSettings, Path file) {
        this.listeners = listeners;
        this.authServer = authServer;
        this.headless = headless;
        this.tokenSettings = tokenSettings;
        this.file = file;
    }

    public static Config loadOrCreate(Path optionsFile) throws IOException {
        if (!Files.exists(optionsFile)) {
            Files.createDirectories(optionsFile.toAbsolutePath().getParent());
            Files.writeString(optionsFile, DEFAULT_OPTIONS, StandardCharsets.UTF_8);
        }

        Map<String, String> proxy = readProxyOptions(optionsFile);
        if (proxy.isEmpty()) {
            appendLines(optionsFile, List.of(DEFAULT_OPTIONS.split("\\R")));
            proxy = readProxyOptions(optionsFile);
        }

        List<Listener> listeners = new ArrayList<>();
        for (Map.Entry<String, String> entry : proxy.entrySet()) {
            String key = entry.getKey();
            if (!key.startsWith("listen.")) {
                continue;
            }
            try {
                int port = Integer.parseInt(key.substring("listen.".length()).trim());
                String value = entry.getValue().trim();
                if (value.isEmpty()) {
                    throw new IllegalArgumentException("目标地址为空");
                }
                String host;
                int targetPort;
                int colon = value.lastIndexOf(':');
                if (colon < 0) {
                    host = value;
                    targetPort = 25565;
                } else {
                    host = value.substring(0, colon).trim();
                    targetPort = Integer.parseInt(value.substring(colon + 1).trim());
                }
                if (host.startsWith("[") && host.endsWith("]")) {
                    host = host.substring(1, host.length() - 1);
                }
                listeners.add(new Listener(port, host, targetPort));
            } catch (RuntimeException e) {
                throw new IOException("options.txt 里的 " + PREFIX + key + " 不对: " + e.getMessage(), e);
            }
        }
        listeners.sort(Comparator.comparingInt(l -> l.port));

        for (int i = 1; i < listeners.size(); i++) {
            if (listeners.get(i - 1).port == listeners.get(i).port) {
                throw new IOException("options.txt 里的本地端口重复: " + listeners.get(i).port);
            }
        }

        String authServer = firstNonBlank(proxy.get("authServer"), proxy.get("auth.server"));
        boolean headless = Boolean.parseBoolean(proxy.getOrDefault("headless", "false").trim())
                || Boolean.getBoolean("proxy.headless");

        return new Config(List.copyOf(listeners), authServer, headless,
                tokenSettingsFrom(proxy), optionsFile.toAbsolutePath());
    }

    public static boolean hasProxyKeys(Path optionsFile) throws IOException {
        return !readProxyOptions(optionsFile).isEmpty();
    }

    /**
     * 把旧版 config.properties 迁移进 options.txt，旧文件改名为 .bak。
     */
    public static boolean migrateLegacy(Path optionsFile, Path legacyFile) throws IOException {
        if (legacyFile == null || !Files.exists(legacyFile) || hasProxyKeys(optionsFile)) {
            return false;
        }

        Properties props = new Properties();
        try (Reader reader = Files.newBufferedReader(legacyFile, StandardCharsets.UTF_8)) {
            props.load(reader);
        }

        List<String> lines = new ArrayList<>();
        props.stringPropertyNames().stream()
                .filter(key -> key.startsWith("listen."))
                .sorted()
                .forEach(key -> lines.add(PREFIX + key + ":" + props.getProperty(key, "").trim()));
        lines.add(PREFIX + "authServer:" + props.getProperty("auth.server", "").trim());
        lines.add(PREFIX + "headless:" + props.getProperty("headless", "false").trim());

        appendLines(optionsFile, lines);
        Files.move(legacyFile, legacyFile.resolveSibling(legacyFile.getFileName() + ".bak"),
                StandardCopyOption.REPLACE_EXISTING);
        return true;
    }

    private static Map<String, String> readProxyOptions(Path optionsFile) throws IOException {
        Map<String, String> result = new LinkedHashMap<>();
        if (!Files.exists(optionsFile)) {
            return result;
        }
        for (String raw : Files.readAllLines(optionsFile, StandardCharsets.UTF_8)) {
            String line = raw;
            if (line.startsWith("﻿")) {
                line = line.substring(1);
            }
            line = line.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String key = line.substring(0, colon).trim();
            String value = line.substring(colon + 1).trim();
            if (key.startsWith(PREFIX)) {
                result.put(key.substring(PREFIX.length()), value);
            }
        }
        return result;
    }

    private static void appendLines(Path file, List<String> lines) throws IOException {
        if (lines.isEmpty()) {
            return;
        }
        if (file.getParent() != null) {
            Files.createDirectories(file.getParent());
        }

        StringBuilder out = new StringBuilder();
        if (Files.exists(file) && Files.size(file) > 0) {
            String existing = Files.readString(file, StandardCharsets.UTF_8);
            if (!existing.endsWith("\n") && !existing.endsWith("\r")) {
                out.append(System.lineSeparator());
            }
        }
        for (String line : lines) {
            if (line != null && !line.isBlank()) {
                out.append(line).append(System.lineSeparator());
            }
        }
        Files.writeString(file, out.toString(), StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    /**
     * GUI 只改端口映射时用这个重载：authServer / headless / token 保持文件里的原值。
     */
    public static void save(Path optionsFile, List<Listener> listeners) throws IOException {
        Map<String, String> existing = readProxyOptions(optionsFile);
        String authServer = firstNonBlank(existing.get("authServer"), existing.get("auth.server"));
        boolean headless = Boolean.parseBoolean(
                existing.getOrDefault("headless", "false").trim());
        save(optionsFile, listeners, authServer, headless, tokenSettingsFrom(existing));
    }

    public static void save(Path optionsFile, List<Listener> listeners, String authServer,
                            boolean headless) throws IOException {
        save(optionsFile, listeners, authServer, headless,
                tokenSettingsFrom(readProxyOptions(optionsFile)));
    }

    /**
     * 把 GUI 里的映射、认证服务器和 Token 设置写回 options.txt，保留 lang 等游戏选项。
     */
    public static void save(Path optionsFile, List<Listener> listeners, String authServer,
                            boolean headless, TokenSettings tokenSettings) throws IOException {
        List<String> kept = new ArrayList<>();
        if (Files.exists(optionsFile)) {
            for (String raw : Files.readAllLines(optionsFile, StandardCharsets.UTF_8)) {
                String line = raw.startsWith("﻿") ? raw.substring(1) : raw;
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                    kept.add(raw);
                    continue;
                }
                int colon = trimmed.indexOf(':');
                String key = colon > 0 ? trimmed.substring(0, colon).trim() : "";
                if (!key.startsWith(PREFIX)) {
                    kept.add(raw);
                }
            }
        }

        List<String> lines = new ArrayList<>(kept);
        listeners.stream()
                .sorted(Comparator.comparingInt(l -> l.port))
                .forEach(l -> lines.add(PREFIX + "listen." + l.port + ":"
                        + l.targetHost + ":" + l.targetPort));
        lines.add(PREFIX + "authServer:" + (authServer == null ? "" : authServer.trim()));
        lines.add(PREFIX + "headless:" + headless);
        appendTokenLines(lines, tokenSettings);
        writeAtomically(optionsFile, lines);
    }

    /**
     * Token 登录单独保存：不动当前映射/认证设置，只替换 token.* 键。
     */
    public static void saveTokenSettings(Path optionsFile, TokenSettings tokenSettings) throws IOException {
        List<String> kept = new ArrayList<>();
        if (Files.exists(optionsFile)) {
            for (String raw : Files.readAllLines(optionsFile, StandardCharsets.UTF_8)) {
                String line = raw.startsWith("﻿") ? raw.substring(1) : raw;
                String trimmed = line.trim();
                int colon = trimmed.indexOf(':');
                String key = colon > 0 ? trimmed.substring(0, colon).trim() : "";
                if (key.startsWith(PREFIX + "token.")) {
                    continue;
                }
                kept.add(raw);
            }
        }
        appendTokenLines(kept, tokenSettings);
        writeAtomically(optionsFile, kept);
    }

    private static void appendTokenLines(List<String> lines, TokenSettings tokenSettings) {
        TokenSettings token = tokenSettings == null ? TokenSettings.none() : tokenSettings;
        lines.add(PREFIX + "token.enabled:" + token.enabled);
        lines.add(PREFIX + "token.mode:" + token.mode);
        lines.add(PREFIX + "token.name:" + token.name);
        lines.add(PREFIX + "token.uuid:" + token.uuid);
        lines.add(PREFIX + "token.accessToken:" + token.accessToken);
    }

    private static TokenSettings tokenSettingsFrom(Map<String, String> proxy) {
        return new TokenSettings(
                Boolean.parseBoolean(proxy.getOrDefault("token.enabled", "false").trim()),
                proxy.getOrDefault("token.mode", "direct").trim(),
                proxy.getOrDefault("token.name", "").trim(),
                proxy.getOrDefault("token.uuid", "").trim(),
                proxy.getOrDefault("token.accessToken", "").trim());
    }

    private static void writeAtomically(Path optionsFile, List<String> lines) throws IOException {
        String content = String.join(System.lineSeparator(), lines) + System.lineSeparator();
        Path temp = optionsFile.resolveSibling(optionsFile.getFileName() + ".tmp");
        Files.writeString(temp, content, StandardCharsets.UTF_8);
        try {
            Files.move(temp, optionsFile, StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp, optionsFile, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return "";
    }
}
