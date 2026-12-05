package com.lunarauth.proxy;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

public final class BaseDir {
    private BaseDir() {
    }

    /** 当前 jar 所在目录；开发时（classes 目录）就退回工作目录。 */
    public static Path jarDir() {
        try {
            URI uri = BaseDir.class.getProtectionDomain().getCodeSource().getLocation().toURI();
            Path path = Paths.get(uri);
            if (Files.isRegularFile(path)) {
                return path.getParent();
            }
            return path;
        } catch (Exception e) {
            return Paths.get(System.getProperty("user.dir"));
        }
    }

    /**
     * 优先把配置和日志放到 PCL 的版本目录（versions/<id>/）。
     * PCL 会把版本隔离到 --gameDir 指向的目录，两种布局都兼容。
     */
    public static Path forLaunch(LaunchArgs launch) {
        if (launch != null && launch.gameDir != null && launch.version != null
                && !launch.gameDir.isBlank() && !launch.version.isBlank()) {
            try {
                Path gameDir = Paths.get(launch.gameDir);
                if (isVersionDir(gameDir, launch.version)) {
                    return gameDir;
                }
                Path nested = gameDir.resolve("versions").resolve(launch.version);
                if (isVersionDir(nested, launch.version)) {
                    return nested;
                }
            } catch (Exception ignored) {
            }
        }
        return jarDir();
    }

    private static boolean isVersionDir(Path dir, String version) {
        return Files.isDirectory(dir) && Files.isRegularFile(dir.resolve(version + ".json"));
    }
}
