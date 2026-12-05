package com.lunarauth.proxy;

import java.io.IOException;

/**
 * 解析窗口里输入的 Token：
 * - name:uuid:token：直接使用，不联网；
 * - 裸 accessToken：只支持 Mojang，调用官方 profile 接口解析 name/id。
 */
public final class TokenLogin {
    public static final class Input {
        public final String name;
        public final String uuid;
        public final String token;
        public final boolean bare;

        Input(String name, String uuid, String token, boolean bare) {
            this.name = name;
            this.uuid = uuid;
            this.token = token;
            this.bare = bare;
        }
    }

    private TokenLogin() {
    }

    public static Input parse(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) {
            throw new IllegalArgumentException("Token 不能为空");
        }
        if (value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0) {
            throw new IllegalArgumentException("Token 不能包含换行");
        }

        if (value.contains(":")) {
            // 用 limit=3，保留 token 里可能出现的冒号。
            String[] parts = value.split(":", 3);
            if (parts.length != 3) {
                throw new IllegalArgumentException("格式应为 name:uuid:token");
            }
            String name = parts[0].trim();
            String uuid = Identity.normalizeUuid(parts[1].trim());
            String token = parts[2].trim();
            if (name.isEmpty()) {
                throw new IllegalArgumentException("角色名不能为空");
            }
            if (token.isEmpty()) {
                throw new IllegalArgumentException("Token 不能为空");
            }
            return new Input(name, uuid, token, false);
        }

        return new Input(null, null, value, true);
    }

    public static Identity resolve(Input input) throws IOException, InterruptedException {
        if (input == null) {
            throw new IllegalArgumentException("Token 输入为空");
        }
        if (!input.bare) {
            return Identity.manual(input.name, input.uuid, input.token, false);
        }
        Auth.Profile profile = Auth.resolveMojangProfile(input.token);
        return Identity.manual(profile.name, profile.uuid, input.token, true);
    }

    public static Identity login(String raw) throws IOException, InterruptedException {
        return resolve(parse(raw));
    }
}
