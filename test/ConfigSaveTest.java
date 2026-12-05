package com.lunarauth.proxy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class ConfigSaveTest {
    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("accountbridge-test");
        Path file = dir.resolve("options.txt");

        Files.writeString(file, """
                lang:zh_cn
                lunarAuthProxy.listen.25565:old.example.com:1
                lunarAuthProxy.authServer:https://old.example.com/api/yggdrasil
                lunarAuthProxy.headless:true
                """);

        List<Config.Listener> listeners = new ArrayList<>();
        listeners.add(new Config.Listener(25565, "cloverpixel.com", 25565));
        listeners.add(new Config.Listener(25666, "play.simpfun.cn", 26909));

        Config.save(file, listeners, "https://littleskin.cn/api/yggdrasil", false);

        String text = Files.readString(file);
        System.out.println(text);

        Config loaded = Config.loadOrCreate(file);
        System.out.println(loaded.listeners);
        System.out.println("auth=" + loaded.authServer + " headless=" + loaded.headless);

        if (!text.contains("lang:zh_cn")) {
            throw new AssertionError("游戏选项 lang 被删掉了");
        }
        if (!text.contains("lunarAuthProxy.listen.25666:play.simpfun.cn:26909")) {
            throw new AssertionError("新映射没写进去");
        }
        if (loaded.listeners.size() != 2) {
            throw new AssertionError("监听数量不对");
        }
        if (!loaded.authServer.equals("https://littleskin.cn/api/yggdrasil")) {
            throw new AssertionError("认证地址不对");
        }
        if (loaded.headless) {
            throw new AssertionError("headless 没更新");
        }
        System.out.println("OK");
    }
}
