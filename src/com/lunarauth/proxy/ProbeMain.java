package com.lunarauth.proxy;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * PCL 启动参数探针。
 *
 * 目的：确认 PCL 用 LittleSkin 账号启动一个自定义版本时，到底传了哪些参数，
 * 以及 accessToken 是不是可以直接用于 Yggdrasil join。
 *
 * 结果写到 jar 旁边的 probe.log，同时弹窗显示。
 */
public final class ProbeMain {
    public static void main(String[] args) throws Exception {
        LaunchArgs launch = LaunchArgs.parse(args);
        Path base = BaseDir.forLaunch(launch);

        StringBuilder out = new StringBuilder();
        out.append("AccountBridge ").append(Main.VERSION)
                .append(" - 启动器参数探针").append(System.lineSeparator());
        out.append("time: ").append(Instant.now()).append(System.lineSeparator());
        out.append("jar dir: ").append(base).append(System.lineSeparator());
        out.append("user.dir: ").append(System.getProperty("user.dir")).append(System.lineSeparator());
        out.append(System.lineSeparator());

        out.append("args:").append(System.lineSeparator());
        for (int i = 0; i < args.length; i++) {
            String value = args[i];
            if (i > 0 && args[i - 1].equals("--accessToken")) {
                value = mask(value);
            }
            out.append("  [").append(i).append("] ").append(value).append(System.lineSeparator());
        }
        out.append(System.lineSeparator());

        out.append("jvm:").append(System.lineSeparator());
        for (String arg : launch.jvmArgs) {
            out.append("  ").append(arg).append(System.lineSeparator());
        }
        out.append(System.lineSeparator());

        out.append("identity:").append(System.lineSeparator());
        out.append("  username = ").append(launch.username).append(System.lineSeparator());
        out.append("  uuid     = ").append(launch.uuid).append(System.lineSeparator());
        out.append("  userType = ").append(launch.userType).append(System.lineSeparator());
        out.append("  version  = ").append(launch.version).append(System.lineSeparator());
        out.append("  gameDir  = ").append(launch.gameDir).append(System.lineSeparator());
        out.append("  token    = ").append(launch.hasToken()
                ? "len=" + launch.accessToken.length() + ", prefix=" + maskPrefix(launch.accessToken)
                : "null").append(System.lineSeparator());
        out.append("  authlib  = ").append(launch.authlibValue).append(System.lineSeparator());
        out.append(System.lineSeparator());

        out.append("properties:").append(System.lineSeparator());
        for (String key : new TreeSet<>(System.getProperties().stringPropertyNames())) {
            String lower = key.toLowerCase();
            if (key.startsWith("minecraft.") || lower.contains("authlib") || key.equals("user.dir")) {
                out.append("  ").append(key).append(" = ").append(System.getProperty(key))
                        .append(System.lineSeparator());
            }
        }
        out.append(System.lineSeparator());

        out.append("env:").append(System.lineSeparator());
        for (Map.Entry<String, String> entry : new TreeMap<>(System.getenv()).entrySet()) {
            String key = entry.getKey();
            String lower = key.toLowerCase();
            if (lower.contains("minecraft") || lower.contains("authlib") || lower.contains("pcl")
                    || key.equals("APPDATA")) {
                out.append("  ").append(key).append(" = ").append(entry.getValue())
                        .append(System.lineSeparator());
            }
        }
        out.append(System.lineSeparator());

        Config config = null;
        try {
            config = Config.loadOrCreate(base.resolve("options.txt"));
        } catch (Exception e) {
            out.append("options.txt load warning: ").append(e.getMessage()).append(System.lineSeparator());
        }
        Auth.Endpoint endpoint = Auth.resolve(launch, config);
        out.append("auth endpoint: ").append(endpoint.label)
                .append(" -> ").append(endpoint.joinUrl).append(System.lineSeparator());

        if (launch.hasIdentity() && launch.hasToken()) {
            String randomServerId = randomServerId();
            try {
                Auth.join(endpoint, launch.accessToken, launch.uuid, randomServerId);
                out.append("join test: OK（令牌有效，且已绑定这个角色）").append(System.lineSeparator());
            } catch (Exception e) {
                out.append("join test: FAIL: ").append(e.getMessage()).append(System.lineSeparator());
            }
        } else {
            out.append("join test: skipped（缺 username/uuid/accessToken）").append(System.lineSeparator());
        }

        String report = out.toString();
        Files.writeString(base.resolve("probe.log"), report, StandardCharsets.UTF_8);
        System.out.println(report);

        if (Boolean.getBoolean("probe.headless")) {
            return;
        }

        SwingUtilities.invokeLater(() -> showWindow(report, base.resolve("probe.log")));
    }

    private static void showWindow(String report, Path logFile) {
        JFrame frame = new JFrame("AccountBridge " + Main.VERSION + " - 启动器参数探针");
        frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);

        JTextArea area = new JTextArea(report, 24, 90);
        area.setEditable(false);
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        frame.add(new JScrollPane(area), BorderLayout.CENTER);

        JButton copy = new JButton("复制日志");
        copy.addActionListener(e -> Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new StringSelection(report), null));

        JButton close = new JButton("关闭");
        close.addActionListener(e -> System.exit(0));

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        buttons.add(copy);
        buttons.add(close);
        buttons.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        frame.add(buttons, BorderLayout.SOUTH);

        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                System.exit(0);
            }
        });

        frame.pack();
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
        area.setCaretPosition(0);
    }

    private static String mask(String token) {
        if (token == null) {
            return "null";
        }
        if (token.length() <= 8) {
            return "***";
        }
        return token.substring(0, 6) + "…(len=" + token.length() + ")";
    }

    private static String maskPrefix(String token) {
        return token.substring(0, Math.min(6, token.length())) + "…";
    }

    private static String randomServerId() {
        byte[] bytes = new byte[20];
        new SecureRandom().nextBytes(bytes);
        StringBuilder sb = new StringBuilder(40);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }
}
