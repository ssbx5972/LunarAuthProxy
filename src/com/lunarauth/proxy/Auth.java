package com.lunarauth.proxy;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;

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

    private static final String LITTLESKIN_DEFAULT = "https://littleskin.cn/api/yggdrasil";
    private static final String MOJANG_JOIN = "https://sessionserver.mojang.com/session/minecraft/join";

    private Auth() {
    }

    /**
     * 优先级：config.properties 里的 auth.server > PCL 注入的 authlib-injector 参数 > LittleSkin 默认。
     */
    public static Endpoint resolve(LaunchArgs launch, Config config) {
        return resolve(launch, config == null ? "" : config.authServer);
    }

    public static Endpoint resolve(LaunchArgs launch, String authServer) {
        String value = authServer == null ? "" : authServer;
        if (value.isBlank()) {
            value = launch == null ? "" : launch.authlibValue;
        }
        if (value == null || value.isBlank()) {
            // PCL 没给 authlib-injector，也没有手写配置：
            // Microsoft 的 Minecraft 令牌是 JWT，自动走 Mojang；其余按 LittleSkin。
            if (launch != null && looksLikeMicrosoftToken(launch.accessToken)) {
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
            throw new IOException("没有 accessToken：请确认启动器用的是外置登录/正版账号，并传入了令牌");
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
            String message = response.body();
            if (message != null && message.length() > 800) {
                message = message.substring(0, 800);
            }
            throw new IOException("会话认证失败 HTTP " + code
                    + (message == null || message.isBlank() ? "" : "：" + message));
        }
    }
}
