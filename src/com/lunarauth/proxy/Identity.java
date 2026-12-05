package com.lunarauth.proxy;

import java.util.Locale;

/**
 * 一次进服使用的身份：启动器参数或窗口里的 Token 登录。
 * 不可变；新的连接会读取 ProxyServer 当前身份。
 */
public final class Identity {
    public final String username;
    public final String uuid;        // 32 位小写 hex
    public final String accessToken;
    public final String authlibValue; // 启动器注入的 API；手动身份为空
    public final boolean manual;
    public final boolean mojang;     // 裸 Mojang Token，认证必须走 Mojang

    private Identity(String username, String uuid, String accessToken,
                     String authlibValue, boolean manual, boolean mojang) {
        this.username = username;
        this.uuid = uuid;
        this.accessToken = accessToken;
        this.authlibValue = authlibValue;
        this.manual = manual;
        this.mojang = mojang;
    }

    public static Identity fromLaunch(LaunchArgs launch) {
        if (launch == null) {
            return new Identity(null, null, null, null, false, false);
        }
        return new Identity(launch.username, launch.uuid, launch.accessToken,
                launch.authlibValue, false, false);
    }

    public static Identity manual(String username, String uuid, String accessToken, boolean mojang) {
        return new Identity(username == null ? "" : username.trim(),
                normalizeUuid(uuid),
                accessToken == null ? "" : accessToken.trim(),
                "", true, mojang);
    }

    public boolean hasIdentity() {
        return username != null && !username.isBlank()
                && uuid != null && uuid.length() == 32;
    }

    public boolean hasToken() {
        return accessToken != null && !accessToken.isBlank() && !"0".equals(accessToken);
    }

    /** 只用于日志/界面，绝不包含 token。 */
    public String describe() {
        if (hasIdentity()) {
            return (manual ? "Token 身份 " : "启动器身份 ") + username + " (" + uuid + ")";
        }
        return manual ? "Token 登录身份不完整" : "未读取到启动器身份";
    }

    /** 接受带/不带连字符的 UUID，统一成 32 位小写 hex。 */
    public static String normalizeUuid(String value) {
        if (value == null) {
            throw new IllegalArgumentException("UUID 为空");
        }
        String hex = value.trim().replace("-", "").toLowerCase(Locale.ROOT);
        if (hex.length() != 32) {
            throw new IllegalArgumentException("UUID 必须是 32 位十六进制");
        }
        for (int i = 0; i < hex.length(); i++) {
            char c = hex.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) {
                throw new IllegalArgumentException("UUID 只能包含 0-9 / a-f");
            }
        }
        return hex;
    }
}
