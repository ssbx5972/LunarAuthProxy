package com.lunarauth.proxy;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableCellRenderer;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class ProxyWindow extends JFrame {
    private final ProxyServer server;
    private final Config config;
    private final Log log;
    private final Runnable onStop;

    private final JLabel headerLabel = new JLabel();
    private final DefaultTableModel model;
    private final JTable table;
    private final JTextArea logArea;
    private final JPasswordField tokenField = new JPasswordField(36);
    private final JCheckBox showToken = new JCheckBox("显示");
    private final JButton useTokenButton = new JButton("使用 Token");
    private final JButton restoreTokenButton = new JButton("恢复启动器身份");
    private final JButton clearTokenButton = new JButton("清除保存");
    private final JLabel tokenStatus = new JLabel();
    private final JLabel tokenWarning = new JLabel("警告：Token 会明文保存到 options.txt，请勿分享此文件");
    private volatile boolean tokenLookupRunning;
    private Config.TokenSettings currentToken;
    private boolean dirty;

    public ProxyWindow(ProxyServer server, Config config, Log log, Runnable onStop) {
        super("AccountBridge " + Main.VERSION);
        this.server = server;
        this.config = config;
        this.log = log;
        this.onStop = onStop;
        this.currentToken = config.tokenSettings;

        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);

        headerLabel.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
        add(headerLabel, BorderLayout.NORTH);

        model = new DefaultTableModel(new Object[]{"本地端口", "目标服务器", "复制"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        for (Config.Listener listener : config.listeners) {
            model.addRow(new Object[]{listener.port, formatTarget(listener), "复制"});
        }

        table = new JTable(model);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setFillsViewportHeight(true);
        table.getTableHeader().setReorderingAllowed(false);
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                int row = table.rowAtPoint(e.getPoint());
                int column = table.columnAtPoint(e.getPoint());
                if (row >= 0 && column == 2) {
                    copyIp(row);
                    return;
                }
                if (e.getClickCount() == 2) {
                    editSelected();
                }
            }
        });
        if (model.getRowCount() > 0) {
            table.setRowSelectionInterval(0, 0);
        }

        table.getColumnModel().getColumn(2).setCellRenderer(new CopyButtonRenderer());
        table.getColumnModel().getColumn(2).setPreferredWidth(64);
        table.getColumnModel().getColumn(2).setMaxWidth(80);
        table.getColumnModel().getColumn(2).setResizable(false);

        JScrollPane tableScroll = new JScrollPane(table);
        tableScroll.setPreferredSize(new Dimension(640, 150));

        JButton addButton = new JButton("添加映射");
        addButton.addActionListener(e -> showMappingDialog(-1));
        JButton editButton = new JButton("编辑");
        editButton.addActionListener(e -> editSelected());
        JButton deleteButton = new JButton("删除");
        deleteButton.addActionListener(e -> deleteSelected());

        JPanel mappingButtons = new JPanel(new FlowLayout(FlowLayout.LEFT));
        mappingButtons.add(addButton);
        mappingButtons.add(editButton);
        mappingButtons.add(deleteButton);

        JPanel tokenPanel = new JPanel();
        tokenPanel.setBorder(BorderFactory.createTitledBorder("Token 登录（可选，覆盖启动器身份）"));
        tokenPanel.setLayout(new BoxLayout(tokenPanel, BoxLayout.Y_AXIS));
        tokenPanel.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel tokenHint = new JLabel(
                "支持 name:uuid:token（LittleSkin/外置登录）或 Mojang accessToken（裸 Token）");
        tokenHint.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
        tokenHint.setAlignmentX(Component.LEFT_ALIGNMENT);
        tokenPanel.add(tokenHint);

        JPanel tokenRow = new JPanel(new BorderLayout(6, 4));
        tokenRow.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
        tokenRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        tokenRow.add(new JLabel("Token："), BorderLayout.WEST);
        tokenField.setEchoChar('●');
        tokenField.setToolTipText("name:uuid:token 或 Mojang accessToken");
        tokenRow.add(tokenField, BorderLayout.CENTER);
        tokenRow.add(showToken, BorderLayout.EAST);
        tokenPanel.add(tokenRow);

        JPanel tokenButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
        tokenButtons.setAlignmentX(Component.LEFT_ALIGNMENT);
        tokenButtons.add(useTokenButton);
        tokenButtons.add(restoreTokenButton);
        tokenButtons.add(clearTokenButton);
        tokenButtons.add(tokenStatus);
        tokenPanel.add(tokenButtons);

        tokenWarning.setForeground(new Color(0xB0, 0x00, 0x20));
        tokenWarning.setBorder(BorderFactory.createEmptyBorder(0, 6, 4, 6));
        tokenWarning.setAlignmentX(Component.LEFT_ALIGNMENT);
        tokenPanel.add(tokenWarning);

        showToken.addActionListener(e ->
                tokenField.setEchoChar(showToken.isSelected() ? (char) 0 : '●'));
        useTokenButton.addActionListener(e -> useToken());
        restoreTokenButton.addActionListener(e -> restoreLauncherIdentity());
        clearTokenButton.addActionListener(e -> clearSavedToken());
        if (currentToken != null && !currentToken.accessToken.isBlank()) {
            tokenField.setText(currentToken.accessToken);
        }

        JLabel mappingTitle = new JLabel("本地端口映射（127.0.0.1 → 目标服务器）");
        mappingTitle.setBorder(BorderFactory.createEmptyBorder(6, 10, 4, 10));

        JPanel top = new JPanel();
        top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
        top.add(mappingTitle);
        top.add(tableScroll);
        top.add(mappingButtons);
        top.add(tokenPanel);

        logArea = new JTextArea(12, 80);
        logArea.setEditable(false);
        logArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        logArea.setText("等待客户端连接…" + System.lineSeparator());

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, top, new JScrollPane(logArea));
        split.setResizeWeight(0.42);
        add(split, BorderLayout.CENTER);

        JButton openConfig = new JButton("打开配置文件夹");
        openConfig.addActionListener(e -> {
            try {
                Desktop.getDesktop().open(config.file.getParent().toFile());
            } catch (Exception ex) {
                showError("打不开文件夹: " + ex.getMessage());
            }
        });

        JButton saveButton = new JButton("保存并应用");
        saveButton.addActionListener(e -> saveAndApply());

        JButton stopButton = new JButton("停止代理");
        stopButton.addActionListener(e -> stopProxy());

        JPanel south = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        south.add(openConfig);
        south.add(saveButton);
        south.add(stopButton);
        add(south, BorderLayout.SOUTH);

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                stopProxy();
            }
        });

        updateHeader(config.listeners);
        refreshIdentityUi();

        pack();
        setMinimumSize(new Dimension(820, 700));
        split.setDividerLocation(380);
        setLocationRelativeTo(null);
        setVisible(true);
    }

    private static String formatTarget(Config.Listener listener) {
        return listener.targetHost + ":" + listener.targetPort;
    }

    private void copyIp(int row) {
        if (row < 0 || row >= model.getRowCount()) {
            return;
        }
        String address = "127.0.0.1:" + model.getValueAt(row, 0);
        try {
            Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new StringSelection(address), null);
            table.setRowSelectionInterval(row, row);
            log.info("已复制连接地址: " + address);
        } catch (Exception e) {
            showError("复制失败: " + e.getMessage());
        }
    }

    private static final class CopyButtonRenderer extends JButton implements TableCellRenderer {
        CopyButtonRenderer() {
            super("复制");
            setOpaque(true);
            setFocusable(false);
            setMargin(new Insets(0, 4, 0, 4));
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value,
                                                       boolean isSelected, boolean hasFocus,
                                                       int row, int column) {
            setText("复制");
            return this;
        }
    }

    private void updateHeader(List<Config.Listener> listeners) {
        StringBuilder html = new StringBuilder(
                "<html><b>AccountBridge " + Main.VERSION
                        + "</b>　客户端 → 本地代理 → 目标服务器<br>");
        if (listeners.isEmpty()) {
            html.append("• 还没有端口映射（点下面的「添加映射」）<br>");
        }
        for (Config.Listener listener : listeners) {
            html.append("• 127.0.0.1:").append(listener.port)
                    .append(" → ").append(listener.targetHost)
                    .append(":").append(listener.targetPort).append("<br>");
        }
        Identity identity = server.identity();
        if (identity.hasIdentity()) {
            html.append(identity.manual ? "Token 身份：" : "启动器身份：")
                    .append(escapeHtml(identity.username))
                    .append(" (").append(escapeHtml(identity.uuid)).append(")");
        } else {
            html.append("<span style='color:#b00020'>未读取到身份（可在下方使用 Token 登录）</span>");
        }
        html.append("<br>认证：");
        try {
            html.append(escapeHtml(server.authEndpoint().label));
        } catch (Exception e) {
            html.append("跟随启动器");
        }
        html.append("</html>");
        headerLabel.setText(html.toString());
    }

    private static String escapeHtml(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }

    private void useToken() {
        if (tokenLookupRunning) {
            return;
        }
        String raw = new String(tokenField.getPassword()).trim();
        if (raw.isEmpty()) {
            showError("Token 不能为空");
            return;
        }

        tokenLookupRunning = true;
        setTokenControlsEnabled(false);
        tokenStatus.setText("正在解析 Token…");

        Thread thread = new Thread(() -> {
            try {
                Identity identity = TokenLogin.login(raw);
                SwingUtilities.invokeLater(() -> {
                    if (!isDisplayable()) {
                        return;
                    }
                    tokenLookupRunning = false;
                    setTokenControlsEnabled(true);
                    applyManualIdentity(identity);
                });
            } catch (Exception e) {
                SwingUtilities.invokeLater(() -> {
                    if (!isDisplayable()) {
                        return;
                    }
                    tokenLookupRunning = false;
                    setTokenControlsEnabled(true);
                    refreshIdentityUi();
                    showError("Token 登录失败：\n" + e.getMessage());
                });
            }
        }, "token-login");
        thread.setDaemon(true);
        thread.start();
    }

    private void applyManualIdentity(Identity identity) {
        server.setManualIdentity(identity);
        currentToken = Config.TokenSettings.fromIdentity(identity, true);
        persistToken(currentToken);
        log.info("已切换到 Token 身份: " + identity.username + " (" + identity.uuid + ")");
        refreshHeaderFromModel();
        refreshIdentityUi();
    }

    private void restoreLauncherIdentity() {
        server.clearManualIdentity();
        Config.TokenSettings token = currentToken == null
                ? Config.TokenSettings.none() : currentToken;
        currentToken = new Config.TokenSettings(false, token.mode, token.name,
                token.uuid, token.accessToken);
        persistToken(currentToken);
        log.info("已恢复启动器身份（保存的 Token 仍保留）");
        refreshHeaderFromModel();
        refreshIdentityUi();
    }

    private void clearSavedToken() {
        int result = JOptionPane.showConfirmDialog(this,
                "清除后 options.txt 里的 Token 会被删除，确定吗？",
                "清除保存的 Token", JOptionPane.YES_NO_OPTION);
        if (result != JOptionPane.YES_OPTION) {
            return;
        }
        server.clearManualIdentity();
        currentToken = Config.TokenSettings.none();
        persistToken(currentToken);
        tokenField.setText("");
        log.info("已清除保存的 Token");
        refreshHeaderFromModel();
        refreshIdentityUi();
    }

    private void persistToken(Config.TokenSettings token) {
        try {
            Config.saveTokenSettings(config.file, token);
        } catch (Exception e) {
            showError("写入 options.txt 失败：\n" + e.getMessage());
        }
    }

    private void setTokenControlsEnabled(boolean enabled) {
        useTokenButton.setEnabled(enabled);
        clearTokenButton.setEnabled(enabled);
        tokenField.setEnabled(enabled);
        showToken.setEnabled(enabled);
        restoreTokenButton.setEnabled(enabled && server.identity().manual);
    }

    private void refreshIdentityUi() {
        if (tokenLookupRunning) {
            return;
        }
        Identity identity = server.identity();
        if (identity.manual && identity.hasIdentity()) {
            tokenStatus.setText("当前进服身份：Token " + identity.username + " ("
                    + identity.uuid + ") · " + (identity.mojang ? "Mojang" : "外置登录"));
        } else if (identity.hasIdentity()) {
            tokenStatus.setText("当前进服身份：启动器 " + identity.username
                    + " (" + identity.uuid + ")");
        } else {
            tokenStatus.setText("当前进服身份：未读取到（可在上方使用 Token 登录）");
        }
        restoreTokenButton.setEnabled(identity.manual);
    }

    private void refreshHeaderFromModel() {
        try {
            updateHeader(readListeners());
        } catch (Exception ignored) {
        }
    }

    private List<Config.Listener> readListeners() throws Exception {
        List<Config.Listener> listeners = new ArrayList<>();
        for (int row = 0; row < model.getRowCount(); row++) {
            int port = Integer.parseInt(String.valueOf(model.getValueAt(row, 0)).trim());
            String target = String.valueOf(model.getValueAt(row, 1)).trim();
            String[] parts = parseTarget(target);
            listeners.add(new Config.Listener(port, parts[0], Integer.parseInt(parts[1])));
        }
        return listeners;
    }

    private void showMappingDialog(int row) {
        String portText = row >= 0
                ? String.valueOf(model.getValueAt(row, 0))
                : String.valueOf(nextFreePort());
        String targetText = row >= 0
                ? String.valueOf(model.getValueAt(row, 1))
                : "";

        JTextField portField = new JTextField(portText, 8);
        JTextField targetField = new JTextField(targetText, 30);

        JPanel form = new JPanel(new GridLayout(0, 2, 8, 8));
        form.add(new JLabel("本地端口"));
        form.add(portField);
        form.add(new JLabel("目标服务器（host:port）"));
        form.add(targetField);

        int result = JOptionPane.showConfirmDialog(this, form,
                row >= 0 ? "编辑映射" : "添加映射",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (result != JOptionPane.OK_OPTION) {
            return;
        }

        try {
            int port = Integer.parseInt(portField.getText().trim());
            if (port < 1 || port > 65535) {
                throw new IllegalArgumentException("本地端口必须在 1-65535 之间");
            }
            for (int i = 0; i < model.getRowCount(); i++) {
                if (i != row && Integer.parseInt(String.valueOf(model.getValueAt(i, 0))) == port) {
                    throw new IllegalArgumentException("本地端口 " + port + " 已经在用了");
                }
            }

            String[] parts = parseTarget(targetField.getText());
            String normalized = parts[0] + ":" + parts[1];

            if (row >= 0) {
                model.setValueAt(port, row, 0);
                model.setValueAt(normalized, row, 1);
            } else {
                model.addRow(new Object[]{port, normalized, "复制"});
                int newRow = model.getRowCount() - 1;
                table.setRowSelectionInterval(newRow, newRow);
            }
            dirty = true;
            refreshHeaderFromModel();
        } catch (Exception e) {
            showError(e.getMessage());
        }
    }

    private void editSelected() {
        int row = table.getSelectedRow();
        if (row < 0) {
            showError("先选择一行映射");
            return;
        }
        showMappingDialog(row);
    }

    private void deleteSelected() {
        int row = table.getSelectedRow();
        if (row < 0) {
            showError("先选择一行映射");
            return;
        }
        model.removeRow(row);
        dirty = true;
        refreshHeaderFromModel();
    }

    private int nextFreePort() {
        Set<Integer> used = new HashSet<>();
        for (int row = 0; row < model.getRowCount(); row++) {
            try {
                used.add(Integer.parseInt(String.valueOf(model.getValueAt(row, 0)).trim()));
            } catch (NumberFormatException ignored) {
            }
        }
        for (int port = 25565; port <= 65535; port++) {
            if (!used.contains(port)) {
                return port;
            }
        }
        return 25565;
    }

    private static String[] parseTarget(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("目标服务器不能为空");
        }
        String text = value.trim();
        if (text.contains("://")) {
            throw new IllegalArgumentException("目标只填 host:port，不要带 http://");
        }

        int colon = text.lastIndexOf(':');
        String host;
        String portText;
        if (colon < 0) {
            host = text;
            portText = "25565";
        } else {
            host = text.substring(0, colon).trim();
            portText = text.substring(colon + 1).trim();
        }
        if (host.isEmpty()) {
            throw new IllegalArgumentException("目标主机为空");
        }
        int port;
        try {
            port = Integer.parseInt(portText);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("目标端口不是数字: " + portText);
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("目标端口必须在 1-65535 之间");
        }
        if (host.startsWith("[") && host.endsWith("]")) {
            host = host.substring(1, host.length() - 1);
        }
        return new String[]{host, String.valueOf(port)};
    }

    private void saveAndApply() {
        List<Config.Listener> listeners;
        try {
            listeners = readListeners();
        } catch (Exception e) {
            showError(e.getMessage());
            return;
        }
        try {
            server.applyListeners(listeners);
        } catch (Exception e) {
            showError("启动监听失败：\n" + e.getMessage());
            return;
        }

        try {
            Config.save(config.file, listeners);
        } catch (Exception e) {
            showError("写入 options.txt 失败：\n" + e.getMessage());
            return;
        }

        log.info("配置已保存并应用，共 " + listeners.size() + " 个端口映射");
        updateHeader(listeners);
        dirty = false;
    }

    private void stopProxy() {
        if (dirty) {
            int result = JOptionPane.showConfirmDialog(this,
                    "有未保存的映射，停止后不会保留。仍然停止？",
                    "AccountBridge", JOptionPane.YES_NO_OPTION);
            if (result != JOptionPane.YES_OPTION) {
                return;
            }
        }
        onStop.run();
    }

    public void append(String line) {
        SwingUtilities.invokeLater(() -> {
            logArea.append(line + System.lineSeparator());
            logArea.setCaretPosition(logArea.getDocument().getLength());
        });
    }

    public void showError(String message) {
        SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(this, message,
                "AccountBridge", JOptionPane.ERROR_MESSAGE));
    }
}
