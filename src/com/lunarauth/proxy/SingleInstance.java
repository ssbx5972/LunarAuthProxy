package com.lunarauth.proxy;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;

/**
 * 全局单实例锁：%APPDATA%\AccountBridge\instance.lock。
 * 进程退出（包括崩溃）时由操作系统释放，不需要手动清理。
 */
public final class SingleInstance {
    private static FileChannel channel;
    private static FileLock lock;

    private SingleInstance() {
    }

    /** 成功返回 null；失败返回给用户看的原因。 */
    public static String acquire() {
        try {
            String appData = System.getenv("APPDATA");
            Path dir = (appData == null || appData.isBlank())
                    ? Paths.get(System.getProperty("user.home"), ".accountbridge")
                    : Paths.get(appData, "AccountBridge");
            Files.createDirectories(dir);

            channel = FileChannel.open(dir.resolve("instance.lock"),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            try {
                lock = channel.tryLock();
            } catch (OverlappingFileLockException e) {
                lock = null;
            }

            if (lock == null) {
                close();
                return "AccountBridge 已经在运行，本次启动已取消。\n\n"
                        + "请先关闭正在运行的 AccountBridge 窗口，或直接使用它。";
            }
            return null;
        } catch (IOException e) {
            close();
            return "无法获取 AccountBridge 实例锁，本次启动已取消。\n\n"
                    + e.getMessage() + "\n\n（可能已经有实例在运行）";
        } catch (Exception e) {
            close();
            return "检查 AccountBridge 实例时出错，本次启动已取消。\n\n" + e.getMessage();
        }
    }

    private static void close() {
        try {
            if (lock != null) {
                lock.release();
            }
        } catch (Exception ignored) {
        }
        try {
            if (channel != null) {
                channel.close();
            }
        } catch (Exception ignored) {
        }
        lock = null;
        channel = null;
    }
}
