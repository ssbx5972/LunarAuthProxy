package com.lunarauth.proxy;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.function.Consumer;

public final class Log {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final Path file;
    private final Object lock = new Object();
    private volatile Consumer<String> sink;

    public Log(Path file) {
        this.file = file;
    }

    public void setSink(Consumer<String> sink) {
        this.sink = sink;
    }

    public void info(String message) {
        write("INFO", message);
    }

    public void warn(String message) {
        write("WARN", message);
    }

    public void error(String message) {
        write("ERROR", message);
    }

    public void error(String message, Throwable t) {
        StringWriter sw = new StringWriter();
        t.printStackTrace(new PrintWriter(sw));
        write("ERROR", message + System.lineSeparator() + sw);
    }

    private void write(String level, String message) {
        String line = "[" + LocalTime.now().format(TIME) + "] [" + level + "] " + message;
        synchronized (lock) {
            System.out.println(line);
            if (file != null) {
                try {
                    if (file.getParent() != null) {
                        Files.createDirectories(file.getParent());
                    }
                    Files.writeString(file, line + System.lineSeparator(), StandardCharsets.UTF_8,
                            StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                } catch (IOException ignored) {
                    // 日志文件写不进去不影响代理运行
                }
            }
            Consumer<String> s = sink;
            if (s != null) {
                s.accept(line);
            }
        }
    }
}
