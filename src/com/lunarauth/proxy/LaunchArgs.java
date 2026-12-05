package com.lunarauth.proxy;

import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 从 PCL 的启动参数里取出身份信息。
 *
 * PCL 用 LittleSkin 账号启动时，会按标准 Minecraft 启动参数传：
 *   --username <角色名> --uuid <角色 UUID> --accessToken <令牌>
 * 并且通常会给 JVM 加：
 *   -javaagent:...authlib-injector.jar=<API 地址>
 *
 * 我们只读取，不修改、不落盘令牌。
 */
public final class LaunchArgs {
    public final String username;
    public final String uuid;
    public final String accessToken;
    public final String userType;
    public final String version;
    public final String gameDir;
    public final String authlibValue;
    public final List<String> rawArgs;
    public final List<String> jvmArgs;

    private LaunchArgs(String username, String uuid, String accessToken, String userType,
                       String version, String gameDir, String authlibValue,
                       List<String> rawArgs, List<String> jvmArgs) {
        this.username = username;
        this.uuid = uuid;
        this.accessToken = accessToken;
        this.userType = userType;
        this.version = version;
        this.gameDir = gameDir;
        this.authlibValue = authlibValue;
        this.rawArgs = rawArgs;
        this.jvmArgs = jvmArgs;
    }

    public static LaunchArgs parse(String[] args) {
        Map<String, String> values = new LinkedHashMap<>();
        List<String> flags = new ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if (!arg.startsWith("--")) {
                continue;
            }
            String key = arg.substring(2);
            if (i + 1 < args.length && !args[i + 1].startsWith("--")) {
                values.put(key, args[++i]);
            } else {
                values.put(key, "");
                flags.add(key);
            }
        }

        List<String> jvmArgs = new ArrayList<>(ManagementFactory.getRuntimeMXBean().getInputArguments());
        String authlib = findAuthlib(jvmArgs);
        if (authlib == null) {
            authlib = findAuthlibInArgFiles(jvmArgs);
        }

        String uuid = values.get("uuid");
        if (uuid != null) {
            uuid = uuid.replace("-", "").trim().toLowerCase(Locale.ROOT);
        }

        return new LaunchArgs(
                values.get("username"),
                uuid,
                values.get("accessToken"),
                values.get("userType"),
                values.get("version"),
                values.get("gameDir"),
                authlib,
                List.of(args),
                List.copyOf(jvmArgs)
        );
    }

    private static String findAuthlib(List<String> jvmArgs) {
        for (String arg : jvmArgs) {
            String lower = arg.toLowerCase(Locale.ROOT);
            if (arg.startsWith("-javaagent:") && lower.contains("authlib")) {
                int eq = arg.indexOf('=');
                if (eq > 0) {
                    String value = arg.substring(eq + 1).trim();
                    return value.isEmpty() ? null : value;
                }
                return null;
            }
        }
        return null;
    }

    /**
     * 有些启动器会用一个 @args.txt 文件装载长 classpath / JVM 参数，
     * 这时 getInputArguments() 只能看到 @ 文件名。尽量把里面的 javaagent 找出来。
     */
    private static String findAuthlibInArgFiles(List<String> jvmArgs) {
        for (String arg : jvmArgs) {
            if (!arg.startsWith("@")) {
                continue;
            }
            Path path = Paths.get(arg.substring(1));
            try {
                if (!Files.isRegularFile(path)) {
                    continue;
                }
                for (String line : Files.readAllLines(path)) {
                    String trimmed = line.trim();
                    if (trimmed.startsWith("-javaagent:")
                            && trimmed.toLowerCase(Locale.ROOT).contains("authlib")) {
                        int eq = trimmed.indexOf('=');
                        if (eq > 0) {
                            String value = trimmed.substring(eq + 1).trim();
                            return value.isEmpty() ? null : value;
                        }
                    }
                }
            } catch (Exception ignored) {
                // 读不到就算了，后面还有 config.auth.server 兜底
            }
        }
        return null;
    }

    public boolean hasIdentity() {
        return username != null && !username.isBlank()
                && uuid != null && uuid.length() == 32;
    }

    public boolean hasToken() {
        return accessToken != null && !accessToken.isBlank() && !"0".equals(accessToken);
    }
}
