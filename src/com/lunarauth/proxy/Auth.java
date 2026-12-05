package com.lunarauth.proxy;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Yggdrasil 会话认证：LittleSkin / 其他外置登录 / Mojang。 */
public final class Auth {
    public static final class Endpoint {
        public final String joinUrl;
        public final String label;

        Endpoint(String joinUrl, String label) {
            this.joinUrl = joinUrl;
            this.label = label;
        }
    }

    public static final class Profile {
        public final String name;
        public final String uuid;

        Profile(String name, String uuid) {
            this.name = name;
            this.uuid = uuid;
        }
    }

    private static final String LITTLESKIN_DEFAULT = "https://littleskin.cn/api/yggdrasil";
    private static final String MOJANG_JOIN = "https://sessionserver.mojang.com/session/minecraft/join";
    private static final String MOJANG_PROFILE = "https://api.minecraftservices.com/minecraft/profile";

    private Auth() {
    }

    /**
     * 优先级：config.properties 里的 auth.server > PCL 注入的 authlib-injector 参数 > LittleSkin 默认。
     */
    public static Endpoint resolve(LaunchArgs launch, Config config) {
        return resolve(launch, config == null ? "" : config.authServer);
    }

    public static Endpoint resolve(LaunchArgs launch, String authServer) {
        return resolve(Identity.fromLaunch(launch), authServer,
                launch == null ? "" : launch.authlibValue);
    }

    public static Endpoint resolve(Identity identity, String authServer, String launcherAuthlib) {
        Identity id = identity == null ? Identity.fromLaunch(null) : identity;
        if (id.mojang) {
            return new Endpoint(MOJANG_JOIN, "Mojang 会话服（Token）");
        }

        String value = authServer == null ? "" : authServer;
        if (value.isBlank()) {
            value = id.authlibValue == null ? "" : id.authlibValue;
        }
        if (value.isBlank()) {
            value = launcherAuthlib == null ? "" : launcherAuthlib;
        }
        if (value.isBlank()) {
            // PCL 没给 authlib-injector，也没有手写配置：
            // Microsoft 的 Minecraft 令牌是 JWT，自动走 Mojang；其余按 LittleSkin。
            if (looksLikeMicrosoftToken(id.accessToken)) {
                return new Endpoint(MOJANG_JOIN, "Mojang 会话服（自动识别 Microsoft 令牌）");
            }
            value = LITTLESKIN_DEFAULT;
        }

        value = value.trim();
        if (value.equalsIgnoreCase("mojang") || value.equalsIgnoreCase("official")) {
            return new Endpoint(MOJANG_JOIN, "Mojang 会话服");
        }

        String base = normalizeApiBase(value);
        String join;
        if (base.endsWith("/sessionserver/session/minecraft/join")) {
            join = base;
            base = base.substring(0, base.length() - "/sessionserver/session/minecraft/join".length());
        } else {
            join = base + "/sessionserver/session/minecraft/join";
        }
        return new Endpoint(join, base);
    }

    private static boolean looksLikeMicrosoftToken(String token) {
        if (token == null) {
            return false;
        }
        int first = token.indexOf('.');
        return token.startsWith("eyJ") && first > 0 && token.lastIndexOf('.') > first;
    }

    /**
     * 裸 accessToken 只查 Mojang 官方 profile 接口，返回角色名和 UUID。
     * LittleSkin/其他 Yggdrasil 的裸 Token 不支持，请用 name:uuid:token。
     */
    public static Profile resolveMojangProfile(String token) throws IOException, InterruptedException {
        if (token == null || token.isBlank()) {
            throw new IOException("Token 不能为空");
        }

        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
        HttpRequest request = HttpRequest.newBuilder(URI.create(MOJANG_PROFILE))
                .timeout(Duration.ofSeconds(15))
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/json")
                .GET()
                .build();

        HttpResponse<String> response = client.send(request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        int code = response.statusCode();
        String body = response.body() == null ? "" : response.body();

        if (code == 401 || code == 403) {
            throw new IOException("Mojang 令牌无效或已过期（HTTP " + code + "）。"
                    + "裸 Token 只支持 Mojang；LittleSkin 请用 name:uuid:token");
        }
        if (code < 200 || code >= 300) {
            throw new IOException("Mojang 角色查询失败 HTTP " + code + "：" + redact(body, token));
        }

        String name = jsonString(body, "name");
        String id = jsonString(body, "id");
        if (name == null || name.isBlank() || id == null) {
            throw new IOException("Mojang 返回里没有 name/id：" + redact(body, token));
        }
        return new Profile(name, Identity.normalizeUuid(id));
    }

    private static String redact(String value, String token) {
        if (value == null) {
            return "";
        }
        if (token != null && !token.isEmpty()) {
            value = value.replace(token, "***");
        }
        return truncate(value);
    }

    private static String truncate(String value) {
        if (value == null) {
            return "";
        }
        return value.length() <= 500 ? value : value.substring(0, 500) + "...";
    }

    private static String jsonString(String json, String key) {
        if (json == null) {
            return null;
        }
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(key)
                        + "\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"").matcher(json);
        return matcher.find() ? jsonUnescape(matcher.group(1)) : null;
    }

    private static String jsonUnescape(String value) {
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c != '\\' || i + 1 >= value.length()) {
                out.append(c);
                continue;
            }
            char next = value.charAt(++i);
            switch (next) {
                case '"' -> out.append('"');
                case '\\' -> out.append('\\');
                case '/' -> out.append('/');
                case 'b' -> out.append('\b');
                case 'f' -> out.append('\f');
                case 'n' -> out.append('\n');
                case 'r' -> out.append('\r');
                case 't' -> out.append('\t');
                case 'u' -> {
                    if (i + 4 < value.length()) {
                        try {
                            out.append((char) Integer.parseInt(value.substring(i + 1, i + 5), 16));
                            i += 4;
                        } catch (NumberFormatException e) {
                            out.append('u');
                        }
                    } else {
                        out.append('u');
                    }
                }
                default -> out.append(next);
            }
        }
        return out.toString();
    }

    private static String normalizeApiBase(String value) {
        String result = value.trim();
        if (!result.startsWith("http://") && !result.startsWith("https://")) {
            result = "https://" + result;
        }
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }

        URI uri = URI.create(result);
        String path = uri.getPath() == null ? "" : uri.getPath();
        if (path.isEmpty() || path.equals("/")) {
            return result + "/api/yggdrasil";
        }
        return result;
    }

    /**
     * 调用 Yggdrasil 的 join。成功通常是 204 No Content。
     * 失败会把 LittleSkin 返回的 JSON 原文带出来，方便在代理窗口里定位。
     */
    public static void join(Endpoint endpoint, String accessToken, String profileUuid, String serverHash)
            throws IOException, InterruptedException {
        if (accessToken == null || accessToken.isBlank() || "0".equals(accessToken)) {
            throw new IOException("没有 accessToken：请在 AccountBridge 窗口使用 Token 登录，"
                    + "或确认启动器账号是外置登录/正版");
        }
        if (profileUuid == null || profileUuid.length() != 32) {
            throw new IOException("没有读到角色 UUID：启动器的账号可能没有选角色");
        }

        String body = "{\"accessToken\":\"" + Proto.jsonEscape(accessToken)
                + "\",\"selectedProfile\":\"" + Proto.jsonEscape(profileUuid.toLowerCase(Locale.ROOT))
                + "\",\"serverId\":\"" + Proto.jsonEscape(serverHash) + "\"}";

        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
        HttpRequest request = HttpRequest.newBuilder(URI.create(endpoint.joinUrl))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> response = client.send(request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        int code = response.statusCode();
        if (code < 200 || code >= 300) {
            String message = redact(response.body(), accessToken);
            throw new IOException("会话认证失败 HTTP " + code
                    + (message.isBlank() ? "" : "：" + message));
        }
    }
}
