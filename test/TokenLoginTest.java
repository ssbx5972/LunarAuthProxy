package com.lunarauth.proxy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class TokenLoginTest {
    public static void main(String[] args) throws Exception {
        TokenLogin.Input direct = TokenLogin.parse(
                "Steve:01234567-89ab-cdef-0123-456789abcdef:tok:with:colons");
        check(!direct.bare, "direct should not be bare");
        check("Steve".equals(direct.name), "name");
        check("0123456789abcdef0123456789abcdef".equals(direct.uuid), "uuid normalize");
        check("tok:with:colons".equals(direct.token), "token with colon");

        TokenLogin.Input bare = TokenLogin.parse("eyJhbGciOiJIUzI1NiJ9.abc.def");
        check(bare.bare, "bare token");
        check(bare.name == null && bare.uuid == null, "bare has no profile");

        expectError("", "Token 不能为空");
        expectError("a:b", "格式应为");
        expectError(":uuid:tok", "UUID");
        expectError("name::tok", "UUID");
        expectError("name:0123456789abcdef0123456789abcdef:", "Token 不能为空");
        expectError("name:zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz:tok", "UUID");

        Identity manual = Identity.manual("Steve",
                "01234567-89ab-cdef-0123-456789abcdef", "tok", false);
        check(manual.hasIdentity() && manual.hasToken(), "manual identity");
        check(manual.uuid.equals("0123456789abcdef0123456789abcdef"), "manual uuid");

        Auth.Endpoint directEndpoint = Auth.resolve(manual, "", "");
        check(directEndpoint.joinUrl.contains("littleskin.cn"), "direct defaults to LittleSkin");

        Identity mojang = Identity.manual("Steve",
                "0123456789abcdef0123456789abcdef", "eyJhbGciOiJIUzI1NiJ9.abc.def", true);
        Auth.Endpoint mojangEndpoint = Auth.resolve(mojang, "https://example.com", "");
        check(mojangEndpoint.joinUrl.contains("sessionserver.mojang.com"),
                "mojang token must force Mojang");

        Path dir = Files.createTempDirectory("accountbridge-token");
        Path file = dir.resolve("options.txt");
        Files.writeString(file, "lang:zh_cn\n");

        List<Config.Listener> listeners = new ArrayList<>();
        listeners.add(new Config.Listener(25565, "example.com", 25565));
        Config.TokenSettings token = new Config.TokenSettings(true, "direct", "Steve",
                "0123456789abcdef0123456789abcdef", "tok:with:colons");
        Config.save(file, listeners, "", false, token);

        Config loaded = Config.loadOrCreate(file);
        check(loaded.tokenSettings.enabled, "token enabled");
        check("Steve".equals(loaded.tokenSettings.name), "token name");
        check("tok:with:colons".equals(loaded.tokenSettings.accessToken), "token value");
        check(loaded.tokenSettings.toIdentity() != null, "loaded identity");

        // 2 参 save（GUI 保存映射）必须保留 token。
        Config.save(file, listeners);
        Config loadedAgain = Config.loadOrCreate(file);
        check(loadedAgain.tokenSettings.enabled, "token preserved by 2-arg save");
        check("tok:with:colons".equals(loadedAgain.tokenSettings.accessToken),
                "token value preserved by 2-arg save");
        check(Files.readString(file).contains("lang:zh_cn"), "lang preserved");

        // 只改 token 时不能动映射。
        Config.TokenSettings disabled = new Config.TokenSettings(false, "direct", "Steve",
                "0123456789abcdef0123456789abcdef", "tok");
        Config.saveTokenSettings(file, disabled);
        String text = Files.readString(file);
        check(text.contains("lunarAuthProxy.listen.25565:example.com:25565"), "listener preserved");
        check(text.contains("lunarAuthProxy.token.enabled:false"), "token disabled");
        check(text.contains("lunarAuthProxy.token.accessToken:tok"), "retained token value");
        check(text.contains("lang:zh_cn"), "lang preserved by saveTokenSettings");

        System.out.println("OK");
    }

    private static void expectError(String input, String contains) {
        try {
            TokenLogin.parse(input);
            throw new AssertionError("expected error for: " + input);
        } catch (IllegalArgumentException e) {
            if (e.getMessage() == null || !e.getMessage().contains(contains)) {
                throw new AssertionError("wrong error for [" + input + "]: " + e.getMessage());
            }
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
