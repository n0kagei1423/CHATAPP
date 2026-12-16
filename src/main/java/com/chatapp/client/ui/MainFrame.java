package com.chatapp.client.ui;

import com.chatapp.client.net.E2EEManager;
import com.chatapp.client.net.FileTransferManager;
import com.chatapp.client.net.FileTransferManager.TransferState;
import com.chatapp.client.net.MediaCallManager;
import com.chatapp.client.net.NetworkClient;
import com.chatapp.common.crypto.CryptoUtils;
import com.chatapp.common.model.FileTransferMeta;
import com.chatapp.common.model.GroupInfo;
import com.chatapp.common.model.UserInfo;
import com.chatapp.common.protocol.Packet;
import com.chatapp.common.protocol.PacketCodec.PayloadReader;

import javax.crypto.SecretKey;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultListModel;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListCellRenderer;
import javax.swing.ListSelectionModel;
import javax.swing.Scrollable;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionAdapter;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.PublicKey;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * 3-Pane Telegram Desktop (Night Mode) Main Window:
 * 1. Far-left Folder Rail (Avatar, All / Direct / Groups pill folders, New Group)
 * 2. Middle Conversation List (Header, Search Pill, Rich Hoverable Chat Rows)
 * 3. Right Chat Workspace (Header, Wallpaper + Hairline Bubbles, Floating Composer, Collapsible Info Drawer)
 */
public class MainFrame extends JFrame implements NetworkClient.PacketListener, FileTransferManager.TransferListener {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm");

    private enum FilterTab { ALL, DIRECT, GROUPS }
    private enum EntryKind { OUTGOING, INCOMING, SYSTEM }

    private record ChatEntry(String timestamp, String sender, String text, EntryKind kind) {}

    private record ChatItem(
            String id,
            String displayName,
            boolean isGroup,
            boolean online,
            String subtitle,
            String lastTime,
            int unreadCount
    ) {}

    private final NetworkClient network;
    private final E2EEManager e2ee;
    private final FileTransferManager fileManager;
    private final FileTransferPanel filePanel;

    // Navigation Rail & Sidebar widgets
    private FilterTab activeFilter = FilterTab.ALL;
    private final RailButton railAllBtn = new RailButton("All", TelegramIcons.allChats(20, TelegramTheme.TEXT_SECONDARY), TelegramIcons.allChats(20, TelegramTheme.ACCENT_BLUE));
    private final RailButton railDirectBtn = new RailButton("Direct", TelegramIcons.user(20, TelegramTheme.TEXT_SECONDARY), TelegramIcons.user(20, TelegramTheme.ACCENT_BLUE));
    private final RailButton railGroupsBtn = new RailButton("Groups", TelegramIcons.users(20, TelegramTheme.TEXT_SECONDARY), TelegramIcons.users(20, TelegramTheme.ACCENT_BLUE));
    private final JLabel sidebarTitleLabel = new JLabel("Messages");
    private final JLabel onlineCountLabel = new JLabel("0 online");
    private final JTextField searchField = new JTextField();
    private final DefaultListModel<ChatItem> chatListModel = new DefaultListModel<>();
    private final JList<ChatItem> chatList = new JList<>(chatListModel);
    private int hoveredListIndex = -1;
    private boolean rebuildingList = false;

    // Right Chat Workspace widgets
    private final CardLayout rightCards = new CardLayout();
    private final JPanel rightCardPanel = new JPanel(rightCards);
    private final AvatarBadge headerAvatar = new AvatarBadge(40);
    private final JLabel chatTitleLabel = new JLabel("Select a chat");
    private final JLabel e2eeBadgeLabel = new JLabel("Zero-Knowledge E2EE",
            TelegramIcons.shieldCheck(13, TelegramTheme.ACCENT_E2EE), JLabel.LEFT);
    private final JButton keyInfoBtn = TelegramTheme.createCircleIconButton(
            TelegramIcons.key(18, TelegramTheme.TEXT_SECONDARY),
            null, TelegramTheme.BG_ITEM_HOVER, 36, "Verify E2EE Keys");
    private final JButton videoCallBtn = TelegramTheme.createCircleIconButton(
            TelegramIcons.videoCamera(19, TelegramTheme.TEXT_SECONDARY),
            null, TelegramTheme.BG_ITEM_HOVER, 36, "Start Encrypted Video Call");
    private final JButton infoToggleBtn = TelegramTheme.createCircleIconButton(
            TelegramIcons.infoPanel(18, TelegramTheme.TEXT_SECONDARY),
            null, TelegramTheme.BG_ITEM_HOVER, 36, "Toggle Chat Info Panel");
    private final JButton attachBtn = TelegramTheme.createCircleIconButton(
            TelegramIcons.paperclip(19, TelegramTheme.TEXT_SECONDARY),
            null, TelegramTheme.BG_ITEM_HOVER, 38, "Send Encrypted File");
    private final JButton sendBtn = TelegramTheme.createCircleIconButton(
            TelegramIcons.paperPlane(18, Color.WHITE),
            TelegramTheme.ACCENT_BLUE, TelegramTheme.ACCENT_BLUE_HOV, 38, "Send Message");

    private final ChatMessagesPanel messagesPanel = new ChatMessagesPanel();
    private JScrollPane chatScroll;
    private final JTextField inputField = new JTextField();

    // Collapsible Right Chat Info Drawer
    private final JPanel infoDrawer = new JPanel(new BorderLayout());
    private final AvatarBadge infoAvatar = new AvatarBadge(72);
    private final JLabel infoNameLabel = new JLabel("", SwingConstants.CENTER);
    private final JLabel infoStatusLabel = new JLabel("", SwingConstants.CENTER);
    private final JLabel infoKeyStateLabel = new JLabel("AES-256-GCM: Pending");
    private final JLabel infoFpLabel = new JLabel("N/A");
    private final JPanel infoMembersPanel = new JPanel();
    private final JButton infoCallBtn = TelegramTheme.createPillButton("Video Call", TelegramTheme.ACCENT_BLUE, Color.WHITE);
    private final JButton infoFileBtn = TelegramTheme.createPillButton("Send File", TelegramTheme.BG_INPUT_PILL, TelegramTheme.TEXT_PRIMARY);
    private boolean infoDrawerOpen = false;

    // State
    private volatile String activeTarget = null;
    private volatile boolean activeIsGroup = false;
    private final Map<String, List<ChatEntry>> conversations = new ConcurrentHashMap<>();
    private final Map<String, Integer> unreadCounts = new ConcurrentHashMap<>();
    private final Map<String, UserInfo> knownUsers = new ConcurrentHashMap<>();
    private final Map<String, GroupInfo> knownGroups = new ConcurrentHashMap<>();

    // Video Call state
    private volatile int activeCallId = -1;
    private volatile String activeCallPeer = null;
    private volatile SecretKey pendingOutgoingCallKey = null;
    private volatile VideoCallDialog activeCallDialog = null;
    private volatile VideoCallDialog.IncomingCallDialog activeIncomingDialog = null;
    private volatile int incomingRingingCallId = -1;

    public MainFrame(NetworkClient network, E2EEManager e2ee) {
        super("SecureChat: " + e2ee.getUsername());
        this.network = network;
        this.e2ee = e2ee;
        this.fileManager = new FileTransferManager(network, e2ee, this);
        this.filePanel = new FileTransferPanel(fileManager);

        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setSize(1240, 780);
        setMinimumSize(new Dimension(920, 580));
        setLocationRelativeTo(null);

        buildUI();
        network.setPacketListener(this);

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                endActiveCallIfAny();
                fileManager.shutdown();
                network.disconnect();
            }
        });
    }

    private void buildUI() {
        // ==================== 1. FAR-LEFT NAVIGATION RAIL ====================
        JPanel navRail = new JPanel(new BorderLayout());
        navRail.setBackground(TelegramTheme.BG_RAIL);
        navRail.setPreferredSize(new Dimension(80, 780));
        navRail.setBorder(BorderFactory.createMatteBorder(0, 0, 0, 1, TelegramTheme.BORDER_SUBTLE));

        // Top self avatar (clickable for own E2EE identity)
        JPanel selfWrap = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 14));
        selfWrap.setOpaque(false);
        AvatarBadge myAvatar = new AvatarBadge(40);
        myAvatar.setTarget(e2ee.getUsername(), false, true);
        myAvatar.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        myAvatar.setToolTipText(e2ee.getUsername() + " (RSA: " + e2ee.getOwnFingerprint() + ")");
        myAvatar.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                JOptionPane.showMessageDialog(MainFrame.this,
                        "Signed in as: " + e2ee.getUsername() + "\nRSA-2048 Fingerprint: " + e2ee.getOwnFingerprint(),
                        "Your E2EE Identity", JOptionPane.INFORMATION_MESSAGE);
            }
        });
        selfWrap.add(myAvatar);

        // Middle folder buttons
        JPanel folderCol = new JPanel();
        folderCol.setOpaque(false);
        folderCol.setLayout(new BoxLayout(folderCol, BoxLayout.Y_AXIS));
        folderCol.setBorder(BorderFactory.createEmptyBorder(8, 6, 8, 6));
        railAllBtn.addActionListener(e -> switchFilter(FilterTab.ALL));
        railDirectBtn.addActionListener(e -> switchFilter(FilterTab.DIRECT));
        railGroupsBtn.addActionListener(e -> switchFilter(FilterTab.GROUPS));
        folderCol.add(railAllBtn);
        folderCol.add(Box.createVerticalStrut(6));
        folderCol.add(railDirectBtn);
        folderCol.add(Box.createVerticalStrut(6));
        folderCol.add(railGroupsBtn);
        updateRailStates();

        // Bottom New Group button
        JPanel bottomRail = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 14));
        bottomRail.setOpaque(false);
        JButton newGroupBtn = TelegramTheme.createCircleIconButton(
                TelegramIcons.plus(18, Color.WHITE),
                TelegramTheme.ACCENT_BLUE, TelegramTheme.ACCENT_BLUE_HOV, 40, "Create Encrypted Group");
        newGroupBtn.addActionListener(e -> showCreateGroupDialog());
        bottomRail.add(newGroupBtn);

        navRail.add(selfWrap, BorderLayout.NORTH);
        navRail.add(folderCol, BorderLayout.CENTER);
        navRail.add(bottomRail, BorderLayout.SOUTH);

        // ==================== 2. MIDDLE CONVERSATION LIST ====================
        JPanel sidebar = new JPanel(new BorderLayout());
        sidebar.setBackground(TelegramTheme.BG_SIDEBAR);
        sidebar.setPreferredSize(new Dimension(310, 780));
        sidebar.setMinimumSize(new Dimension(260, 400));

        JPanel listHeader = new JPanel(new BorderLayout(0, 10));
        listHeader.setBackground(TelegramTheme.BG_SIDEBAR);
        listHeader.setBorder(BorderFactory.createEmptyBorder(14, 14, 10, 14));

        JPanel titleRow = new JPanel(new BorderLayout());
        titleRow.setOpaque(false);
        sidebarTitleLabel.setFont(TelegramTheme.font(Font.BOLD, 18));
        sidebarTitleLabel.setForeground(TelegramTheme.TEXT_PRIMARY);
        onlineCountLabel.setFont(TelegramTheme.font(Font.PLAIN, 11.5f));
        onlineCountLabel.setForeground(TelegramTheme.ACCENT_E2EE);
        titleRow.add(sidebarTitleLabel, BorderLayout.WEST);
        titleRow.add(onlineCountLabel, BorderLayout.EAST);

        TelegramTheme.RoundedPanel searchPill = new TelegramTheme.RoundedPanel(
                18, TelegramTheme.BG_INPUT_PILL, TelegramTheme.BORDER_HAIRLINE);
        searchPill.setLayout(new BorderLayout(8, 0));
        searchPill.setBorder(BorderFactory.createEmptyBorder(6, 12, 6, 12));
        JLabel searchIcon = new JLabel(TelegramIcons.search(14, TelegramTheme.TEXT_MUTED));
        searchField.setOpaque(false);
        searchField.setBackground(TelegramTheme.BG_INPUT_PILL);
        searchField.setForeground(TelegramTheme.TEXT_PRIMARY);
        searchField.setCaretColor(TelegramTheme.ACCENT_BLUE);
        searchField.setFont(TelegramTheme.font(Font.PLAIN, 13));
        searchField.setBorder(null);
        searchField.putClientProperty("JTextField.placeholderText", "Search chats");
        searchField.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { refreshChatList(); }
            @Override public void removeUpdate(DocumentEvent e) { refreshChatList(); }
            @Override public void changedUpdate(DocumentEvent e) { refreshChatList(); }
        });
        searchPill.add(searchIcon, BorderLayout.WEST);
        searchPill.add(searchField, BorderLayout.CENTER);

        listHeader.add(titleRow, BorderLayout.NORTH);
        listHeader.add(searchPill, BorderLayout.SOUTH);

        chatList.setBackground(TelegramTheme.BG_SIDEBAR);
        chatList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        chatList.setFixedCellHeight(70);
        chatList.setCellRenderer(new ChatListRenderer());
        chatList.addMouseMotionListener(new MouseMotionAdapter() {
            @Override
            public void mouseMoved(MouseEvent e) {
                int idx = chatList.locationToIndex(e.getPoint());
                if (idx != hoveredListIndex) {
                    hoveredListIndex = idx;
                    chatList.repaint();
                }
            }
        });
        chatList.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseExited(MouseEvent e) {
                if (hoveredListIndex != -1) {
                    hoveredListIndex = -1;
                    chatList.repaint();
                }
            }
        });
        chatList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting() && !rebuildingList) {
                ChatItem sel = chatList.getSelectedValue();
                if (sel != null) {
                    openConversation(sel.id(), sel.isGroup());
                }
            }
        });

        JScrollPane listScroll = new JScrollPane(chatList);
        listScroll.setBorder(null);
        listScroll.getViewport().setBackground(TelegramTheme.BG_SIDEBAR);

        sidebar.add(listHeader, BorderLayout.NORTH);
        sidebar.add(listScroll, BorderLayout.CENTER);

        // Combine Rail + Conversation List into left composite
        JPanel leftShell = new JPanel(new BorderLayout());
        leftShell.add(navRail, BorderLayout.WEST);
        leftShell.add(sidebar, BorderLayout.CENTER);

        // ==================== 3. RIGHT CHAT WORKSPACE ====================
        // Empty state card
        TelegramTheme.WallpaperPanel emptyPanel = new TelegramTheme.WallpaperPanel();
        emptyPanel.setLayout(new GridBagLayout());
        TelegramTheme.RoundedPanel emptyCard = new TelegramTheme.RoundedPanel(
                18, TelegramTheme.BG_SIDEBAR, TelegramTheme.BORDER_HAIRLINE);
        emptyCard.setLayout(new BoxLayout(emptyCard, BoxLayout.Y_AXIS));
        emptyCard.setBorder(BorderFactory.createEmptyBorder(26, 32, 26, 32));

        JLabel emptyIcon = new JLabel(TelegramIcons.shieldCheck(34, TelegramTheme.ACCENT_BLUE));
        emptyIcon.setAlignmentX(Component.CENTER_ALIGNMENT);
        JLabel emptyTitle = new JLabel("Select a conversation");
        emptyTitle.setFont(TelegramTheme.font(Font.BOLD, 18));
        emptyTitle.setForeground(TelegramTheme.TEXT_PRIMARY);
        emptyTitle.setAlignmentX(Component.CENTER_ALIGNMENT);
        JLabel emptySub = new JLabel("Messages, files, and calls are encrypted end to end (AES-256-GCM)");
        emptySub.setFont(TelegramTheme.font(Font.PLAIN, 12.5f));
        emptySub.setForeground(TelegramTheme.TEXT_SECONDARY);
        emptySub.setAlignmentX(Component.CENTER_ALIGNMENT);

        emptyCard.add(emptyIcon);
        emptyCard.add(Box.createVerticalStrut(10));
        emptyCard.add(emptyTitle);
        emptyCard.add(Box.createVerticalStrut(6));
        emptyCard.add(emptySub);
        emptyPanel.add(emptyCard);

        // Active chat workspace
        JPanel chatCard = new JPanel(new BorderLayout());
        chatCard.setBackground(TelegramTheme.BG_CHAT_CANVAS);

        // Top Chat Header
        JPanel chatHeader = new JPanel(new BorderLayout(12, 0));
        chatHeader.setBackground(TelegramTheme.BG_HEADER);
        chatHeader.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, TelegramTheme.BORDER_SUBTLE),
                BorderFactory.createEmptyBorder(10, 18, 10, 14)
        ));

        JPanel titleBox = new JPanel(new BorderLayout(0, 2));
        titleBox.setOpaque(false);
        chatTitleLabel.setFont(TelegramTheme.font(Font.BOLD, 15.5f));
        chatTitleLabel.setForeground(TelegramTheme.TEXT_PRIMARY);
        e2eeBadgeLabel.setIconTextGap(5);
        e2eeBadgeLabel.setFont(TelegramTheme.font(Font.PLAIN, 12));
        e2eeBadgeLabel.setForeground(TelegramTheme.ACCENT_E2EE);
        titleBox.add(chatTitleLabel, BorderLayout.NORTH);
        titleBox.add(e2eeBadgeLabel, BorderLayout.SOUTH);

        JPanel headerLeft = new JPanel(new BorderLayout(12, 0));
        headerLeft.setOpaque(false);
        headerLeft.add(headerAvatar, BorderLayout.WEST);
        headerLeft.add(titleBox, BorderLayout.CENTER);

        JPanel headerActions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        headerActions.setOpaque(false);
        headerActions.add(videoCallBtn);
        headerActions.add(keyInfoBtn);
        headerActions.add(infoToggleBtn);

        chatHeader.add(headerLeft, BorderLayout.WEST);
        chatHeader.add(headerActions, BorderLayout.EAST);

        // Scrollable message stream
        chatScroll = new JScrollPane(messagesPanel);
        chatScroll.setBorder(null);
        chatScroll.getViewport().setBackground(TelegramTheme.BG_CHAT_CANVAS);
        chatScroll.getVerticalScrollBar().setUnitIncrement(22);
        chatScroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);

        // Floating rounded composer dock
        JPanel composerOuter = new JPanel(new BorderLayout());
        composerOuter.setBackground(TelegramTheme.BG_CHAT_CANVAS);
        composerOuter.setBorder(BorderFactory.createEmptyBorder(8, 18, 12, 18));

        TelegramTheme.RoundedPanel composerDock = new TelegramTheme.RoundedPanel(
                22, TelegramTheme.BG_SIDEBAR, TelegramTheme.BORDER_HAIRLINE);
        composerDock.setLayout(new BorderLayout(8, 0));
        composerDock.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));

        inputField.setOpaque(false);
        inputField.setBackground(TelegramTheme.BG_SIDEBAR);
        inputField.setForeground(TelegramTheme.TEXT_PRIMARY);
        inputField.setCaretColor(TelegramTheme.ACCENT_BLUE);
        inputField.setFont(TelegramTheme.font(Font.PLAIN, 14));
        inputField.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        inputField.putClientProperty("JTextField.placeholderText", "Write a message...");

        composerDock.add(attachBtn, BorderLayout.WEST);
        composerDock.add(inputField, BorderLayout.CENTER);
        composerDock.add(sendBtn, BorderLayout.EAST);
        composerOuter.add(composerDock, BorderLayout.CENTER);

        JPanel southStack = new JPanel(new BorderLayout());
        southStack.setBackground(TelegramTheme.BG_CHAT_CANVAS);
        southStack.add(filePanel, BorderLayout.NORTH);
        southStack.add(composerOuter, BorderLayout.SOUTH);

        JPanel centerChatColumn = new JPanel(new BorderLayout());
        centerChatColumn.setBackground(TelegramTheme.BG_CHAT_CANVAS);
        centerChatColumn.add(chatHeader, BorderLayout.NORTH);
        centerChatColumn.add(chatScroll, BorderLayout.CENTER);
        centerChatColumn.add(southStack, BorderLayout.SOUTH);

        // Build Collapsible Right Chat Info Drawer
        buildInfoDrawer();

        chatCard.add(centerChatColumn, BorderLayout.CENTER);
        chatCard.add(infoDrawer, BorderLayout.EAST);

        rightCardPanel.add(emptyPanel, "EMPTY");
        rightCardPanel.add(chatCard, "CHAT");
        rightCards.show(rightCardPanel, "EMPTY");

        JSplitPane mainSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, leftShell, rightCardPanel);
        mainSplit.setDividerLocation(390);
        mainSplit.setDividerSize(1);
        mainSplit.setBorder(null);
        setContentPane(mainSplit);

        // Action Listeners
        sendBtn.addActionListener(e -> sendCurrentMessage());
        inputField.addActionListener(e -> sendCurrentMessage());
        attachBtn.addActionListener(e -> chooseAndSendFile());
        videoCallBtn.addActionListener(e -> initiateVideoCall());
        keyInfoBtn.addActionListener(e -> showKeyVerificationDialog());
        infoToggleBtn.addActionListener(e -> {
            infoDrawerOpen = !infoDrawerOpen;
            infoDrawer.setVisible(infoDrawerOpen);
            updateInfoDrawer();
        });
        infoCallBtn.addActionListener(e -> initiateVideoCall());
        infoFileBtn.addActionListener(e -> chooseAndSendFile());

        updateActionButtons();
    }

    private void buildInfoDrawer() {
        infoDrawer.setBackground(TelegramTheme.BG_SIDEBAR);
        infoDrawer.setPreferredSize(new Dimension(296, 780));
        infoDrawer.setBorder(BorderFactory.createMatteBorder(0, 1, 0, 0, TelegramTheme.BORDER_SUBTLE));
        infoDrawer.setVisible(false);

        JPanel top = new JPanel(new BorderLayout());
        top.setOpaque(false);
        top.setBorder(BorderFactory.createEmptyBorder(14, 16, 10, 10));
        JLabel hdr = new JLabel("Chat Info");
        hdr.setFont(TelegramTheme.font(Font.BOLD, 14.5f));
        hdr.setForeground(TelegramTheme.TEXT_PRIMARY);
        JButton closeInfo = TelegramTheme.createCircleIconButton(
                TelegramIcons.close(14, TelegramTheme.TEXT_SECONDARY),
                null, TelegramTheme.BG_ITEM_HOVER, 28, "Close Info Panel");
        closeInfo.addActionListener(e -> {
            infoDrawerOpen = false;
            infoDrawer.setVisible(false);
        });
        top.add(hdr, BorderLayout.WEST);
        top.add(closeInfo, BorderLayout.EAST);

        JPanel body = new JPanel();
        body.setOpaque(false);
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setBorder(BorderFactory.createEmptyBorder(8, 16, 16, 16));

        JPanel avWrap = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 4));
        avWrap.setOpaque(false);
        avWrap.setMaximumSize(new Dimension(Integer.MAX_VALUE, 84));
        avWrap.add(infoAvatar);

        infoNameLabel.setFont(TelegramTheme.font(Font.BOLD, 17));
        infoNameLabel.setForeground(TelegramTheme.TEXT_PRIMARY);
        infoNameLabel.setAlignmentX(Component.CENTER_ALIGNMENT);

        infoStatusLabel.setFont(TelegramTheme.font(Font.PLAIN, 12));
        infoStatusLabel.setForeground(TelegramTheme.ACCENT_BLUE);
        infoStatusLabel.setAlignmentX(Component.CENTER_ALIGNMENT);

        // Quick action row
        JPanel actionRow = new JPanel(new GridLayout(1, 2, 8, 0));
        actionRow.setOpaque(false);
        actionRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 38));
        infoCallBtn.setIcon(TelegramIcons.videoCamera(14, Color.WHITE));
        infoCallBtn.setIconTextGap(6);
        infoCallBtn.setFont(TelegramTheme.font(Font.BOLD, 12));
        infoCallBtn.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        infoFileBtn.setIcon(TelegramIcons.paperclip(14, TelegramTheme.TEXT_PRIMARY));
        infoFileBtn.setIconTextGap(6);
        infoFileBtn.setFont(TelegramTheme.font(Font.BOLD, 12));
        infoFileBtn.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        actionRow.add(infoCallBtn);
        actionRow.add(infoFileBtn);

        // Security Card
        TelegramTheme.RoundedPanel secCard = new TelegramTheme.RoundedPanel(
                12, TelegramTheme.BG_SURFACE_ALT, TelegramTheme.BORDER_HAIRLINE);
        secCard.setLayout(new BoxLayout(secCard, BoxLayout.Y_AXIS));
        secCard.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        secCard.setMaximumSize(new Dimension(Integer.MAX_VALUE, 150));

        JLabel secTitle = new JLabel("Encryption Status",
                TelegramIcons.shieldCheck(14, TelegramTheme.ACCENT_E2EE), JLabel.LEFT);
        secTitle.setIconTextGap(6);
        secTitle.setFont(TelegramTheme.font(Font.BOLD, 12));
        secTitle.setForeground(TelegramTheme.TEXT_PRIMARY);
        secTitle.setAlignmentX(Component.LEFT_ALIGNMENT);

        infoKeyStateLabel.setFont(TelegramTheme.font(Font.PLAIN, 11.5f));
        infoKeyStateLabel.setForeground(TelegramTheme.ACCENT_E2EE);
        infoKeyStateLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel fpTitle = new JLabel("RSA-2048 FINGERPRINT");
        fpTitle.setFont(TelegramTheme.font(Font.BOLD, 10));
        fpTitle.setForeground(TelegramTheme.TEXT_MUTED);
        fpTitle.setAlignmentX(Component.LEFT_ALIGNMENT);

        infoFpLabel.setFont(TelegramTheme.mono(11));
        infoFpLabel.setForeground(TelegramTheme.TEXT_SECONDARY);
        infoFpLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        secCard.add(secTitle);
        secCard.add(Box.createVerticalStrut(6));
        secCard.add(infoKeyStateLabel);
        secCard.add(Box.createVerticalStrut(10));
        secCard.add(fpTitle);
        secCard.add(Box.createVerticalStrut(2));
        secCard.add(infoFpLabel);

        infoMembersPanel.setOpaque(false);
        infoMembersPanel.setLayout(new BoxLayout(infoMembersPanel, BoxLayout.Y_AXIS));
        infoMembersPanel.setAlignmentX(Component.CENTER_ALIGNMENT);

        body.add(avWrap);
        body.add(Box.createVerticalStrut(6));
        body.add(infoNameLabel);
        body.add(Box.createVerticalStrut(3));
        body.add(infoStatusLabel);
        body.add(Box.createVerticalStrut(16));
        body.add(actionRow);
        body.add(Box.createVerticalStrut(16));
        body.add(secCard);
        body.add(Box.createVerticalStrut(14));
        body.add(infoMembersPanel);

        infoDrawer.add(top, BorderLayout.NORTH);
        infoDrawer.add(body, BorderLayout.CENTER);
    }

    private void updateInfoDrawer() {
        SwingUtilities.invokeLater(() -> {
            if (activeTarget == null) return;
            infoMembersPanel.removeAll();
            if (activeIsGroup) {
                GroupInfo g = knownGroups.get(activeTarget);
                String name = g != null ? g.groupName() : activeTarget;
                infoAvatar.setTarget(name, true, false);
                infoNameLabel.setText(name);
                int count = g != null ? g.members().size() : 0;
                infoStatusLabel.setText(count + " members");
                infoStatusLabel.setForeground(TelegramTheme.TEXT_SECONDARY);
                infoCallBtn.setEnabled(false);
                boolean ready = e2ee.getGroupRoomKey(activeTarget) != null;
                infoKeyStateLabel.setText(ready ? "Room AES-256-GCM: Active" : "Room AES-256-GCM: Pending");
                infoFpLabel.setText("Group ID: " + activeTarget);

                if (g != null) {
                    JLabel mHdr = new JLabel("MEMBERS");
                    mHdr.setFont(TelegramTheme.font(Font.BOLD, 10.5f));
                    mHdr.setForeground(TelegramTheme.TEXT_MUTED);
                    mHdr.setAlignmentX(Component.LEFT_ALIGNMENT);
                    infoMembersPanel.add(mHdr);
                    infoMembersPanel.add(Box.createVerticalStrut(6));
                    for (String m : g.members()) {
                        UserInfo mu = knownUsers.get(m);
                        boolean on = mu != null && mu.online();
                        JLabel ml = new JLabel(m + (on ? " (online)" : ""));
                        ml.setFont(TelegramTheme.font(Font.PLAIN, 12.5f));
                        ml.setForeground(on ? TelegramTheme.TEXT_PRIMARY : TelegramTheme.TEXT_SECONDARY);
                        ml.setAlignmentX(Component.LEFT_ALIGNMENT);
                        infoMembersPanel.add(ml);
                        infoMembersPanel.add(Box.createVerticalStrut(4));
                    }
                }
            } else {
                UserInfo u = knownUsers.get(activeTarget);
                boolean online = u != null && u.online();
                infoAvatar.setTarget(activeTarget, false, online);
                infoNameLabel.setText(activeTarget);
                infoStatusLabel.setText(online ? "Online" : "Offline");
                infoStatusLabel.setForeground(online ? TelegramTheme.ACCENT_GREEN : TelegramTheme.TEXT_SECONDARY);
                infoCallBtn.setEnabled(online);
                boolean ready = e2ee.hasPeerSessionKey(activeTarget);
                infoKeyStateLabel.setText(ready ? "Session AES-256-GCM: Active" : "Session AES-256-GCM: Pending");
                infoFpLabel.setText(u != null ? u.publicKeyFingerprint() : "N/A");
            }
            infoMembersPanel.revalidate();
            infoMembersPanel.repaint();
        });
    }

    private void switchFilter(FilterTab tab) {
        this.activeFilter = tab;
        sidebarTitleLabel.setText(switch (tab) {
            case ALL -> "Messages";
            case DIRECT -> "Direct Chats";
            case GROUPS -> "Groups";
        });
        updateRailStates();
        refreshChatList();
    }

    private void updateRailStates() {
        railAllBtn.setSelectedState(activeFilter == FilterTab.ALL);
        railDirectBtn.setSelectedState(activeFilter == FilterTab.DIRECT);
        railGroupsBtn.setSelectedState(activeFilter == FilterTab.GROUPS);
    }

    private void updateActionButtons() {
        boolean hasTarget = activeTarget != null;
        sendBtn.setEnabled(hasTarget);
        inputField.setEnabled(hasTarget);
        attachBtn.setEnabled(hasTarget);
        videoCallBtn.setEnabled(hasTarget && !activeIsGroup);
        keyInfoBtn.setEnabled(hasTarget);
        infoToggleBtn.setEnabled(hasTarget);
    }

    private String convKey(String target, boolean isGroup) {
        return (isGroup ? "g:" : "u:") + target;
    }

    private void refreshChatList() {
        SwingUtilities.invokeLater(() -> {
            String query = searchField.getText().trim().toLowerCase();
            List<ChatItem> items = new ArrayList<>();

            long onlinePeers = knownUsers.values().stream()
                    .filter(u -> !u.username().equals(e2ee.getUsername()) && u.online())
                    .count();
            onlineCountLabel.setText(onlinePeers + " online");

            if (activeFilter == FilterTab.ALL || activeFilter == FilterTab.DIRECT) {
                List<UserInfo> sortedUsers = new ArrayList<>(knownUsers.values());
                sortedUsers.sort((a, b) -> {
                    if (a.online() != b.online()) return a.online() ? -1 : 1;
                    return a.username().compareToIgnoreCase(b.username());
                });
                for (UserInfo u : sortedUsers) {
                    if (u.username().equals(e2ee.getUsername())) continue;
                    if (!query.isEmpty() && !u.username().toLowerCase().contains(query)) continue;
                    String ck = convKey(u.username(), false);
                    List<ChatEntry> hist = conversations.get(ck);
                    String sub = u.online() ? "online" : "offline";
                    String lastTime = "";
                    if (hist != null && !hist.isEmpty()) {
                        ChatEntry last = hist.get(hist.size() - 1);
                        sub = (last.kind() == EntryKind.OUTGOING ? "You: " : "") + last.text();
                        lastTime = last.timestamp();
                    }
                    int unread = unreadCounts.getOrDefault(ck, 0);
                    items.add(new ChatItem(u.username(), u.username(), false, u.online(), sub, lastTime, unread));
                }
            }

            if (activeFilter == FilterTab.ALL || activeFilter == FilterTab.GROUPS) {
                for (GroupInfo g : knownGroups.values()) {
                    if (!query.isEmpty() && !g.groupName().toLowerCase().contains(query)) continue;
                    String ck = convKey(g.groupId(), true);
                    List<ChatEntry> hist = conversations.get(ck);
                    String sub = g.members().size() + " members";
                    String lastTime = "";
                    if (hist != null && !hist.isEmpty()) {
                        ChatEntry last = hist.get(hist.size() - 1);
                        sub = (last.kind() == EntryKind.SYSTEM ? last.text() : last.sender() + ": " + last.text());
                        lastTime = last.timestamp();
                    }
                    int unread = unreadCounts.getOrDefault(ck, 0);
                    items.add(new ChatItem(g.groupId(), g.groupName(), true, false, sub, lastTime, unread));
                }
            }

            rebuildingList = true;
            try {
                chatListModel.clear();
                int selIdx = -1;
                for (int i = 0; i < items.size(); i++) {
                    ChatItem ci = items.get(i);
                    chatListModel.addElement(ci);
                    if (activeTarget != null && ci.isGroup() == activeIsGroup && ci.id().equals(activeTarget)) {
                        selIdx = i;
                    }
                }
                if (selIdx >= 0) {
                    chatList.setSelectedIndex(selIdx);
                }
            } finally {
                rebuildingList = false;
            }
        });
    }

    private void openConversation(String target, boolean isGroup) {
        this.activeTarget = target;
        this.activeIsGroup = isGroup;
        unreadCounts.remove(convKey(target, isGroup));
        rightCards.show(rightCardPanel, "CHAT");
        updateActionButtons();
        updateChatHeader();
        if (infoDrawerOpen) {
            updateInfoDrawer();
        }

        if (!isGroup && !e2ee.hasPeerSessionKey(target)) {
            UserInfo u = knownUsers.get(target);
            if (u != null && u.online()) {
                initiateSessionKeyHandshake(target);
            }
        }

        renderActiveConversation();
        refreshChatList();
        SwingUtilities.invokeLater(inputField::requestFocusInWindow);
    }

    private void updateChatHeader() {
        SwingUtilities.invokeLater(() -> {
            if (activeTarget == null) return;
            if (activeIsGroup) {
                GroupInfo g = knownGroups.get(activeTarget);
                String name = g != null ? g.groupName() : activeTarget;
                headerAvatar.setTarget(name, true, false);
                chatTitleLabel.setText(name);
                int count = g != null ? g.members().size() : 0;
                boolean ready = e2ee.getGroupRoomKey(activeTarget) != null;
                e2eeBadgeLabel.setText(count + " members, " + (ready ? "Group E2EE Active" : "Waiting for Room Key"));
                e2eeBadgeLabel.setForeground(ready ? TelegramTheme.ACCENT_E2EE : TelegramTheme.TEXT_SECONDARY);
            } else {
                UserInfo u = knownUsers.get(activeTarget);
                boolean online = u != null && u.online();
                headerAvatar.setTarget(activeTarget, false, online);
                chatTitleLabel.setText(activeTarget);
                boolean ready = e2ee.hasPeerSessionKey(activeTarget);
                String status = online ? "Online" : "Last seen recently";
                e2eeBadgeLabel.setText(status + " (" + (ready ? "E2EE Active" : "Ready for E2EE") + ")");
                e2eeBadgeLabel.setForeground(online ? TelegramTheme.ACCENT_BLUE : TelegramTheme.TEXT_SECONDARY);
            }
            if (infoDrawerOpen) {
                updateInfoDrawer();
            }
        });
    }

    private void initiateSessionKeyHandshake(String peer) {
        new Thread(() -> {
            try {
                PublicKey peerPub = network.fetchPublicKey(peer).get(8, TimeUnit.SECONDS);
                if (peerPub == null) {
                    appendSystemMessage(convKey(peer, false), "Peer '" + peer + "' has not registered a Public Key yet.");
                    return;
                }
                byte[] encryptedAes = e2ee.createAndEncryptSessionKey(peer, peerPub);
                network.sendSessionKeyExchange(peer, encryptedAes);
                appendSystemMessage(convKey(peer, false), "End-to-End Encrypted session established (RSA-2048, AES-256-GCM)");
                updateChatHeader();
            } catch (Exception ex) {
                appendSystemMessage(convKey(peer, false), "E2EE handshake failed: " + ex.getMessage());
            }
        }, "E2EE-Handshake-" + peer).start();
    }

    private void sendCurrentMessage() {
        String text = inputField.getText().trim();
        if (text.isEmpty() || activeTarget == null) return;
        inputField.setText("");

        String target = activeTarget;
        boolean isGroup = activeIsGroup;

        new Thread(() -> {
            try {
                SecretKey key = isGroup ? e2ee.getGroupRoomKey(target) : e2ee.getPeerSessionKey(target);
                if (key == null) {
                    if (isGroup) {
                        GroupInfo g = knownGroups.get(target);
                        if (g != null) {
                            distributeGroupRoomKey(g);
                            key = e2ee.getGroupRoomKey(target);
                        }
                    } else {
                        PublicKey peerPub = network.fetchPublicKey(target).get(6, TimeUnit.SECONDS);
                        if (peerPub != null) {
                            byte[] enc = e2ee.createAndEncryptSessionKey(target, peerPub);
                            network.sendSessionKeyExchange(target, enc);
                            key = e2ee.getPeerSessionKey(target);
                            updateChatHeader();
                        }
                    }
                }
                if (key == null) {
                    appendSystemMessage(convKey(target, isGroup), "Cannot send: E2EE key not established.");
                    return;
                }

                long now = System.currentTimeMillis();
                String msgId = UUID.randomUUID().toString().substring(0, 8);
                CryptoUtils.EncryptedData enc = CryptoUtils.aesGcmEncrypt(text.getBytes(StandardCharsets.UTF_8), key);
                if (isGroup) {
                    network.sendGroupMessage(target, msgId, now, enc.iv(), enc.ciphertext());
                } else {
                    network.sendChatMessage(target, msgId, now, enc.iv(), enc.ciphertext());
                }
                appendChatMessage(convKey(target, isGroup), formatTime(now), e2ee.getUsername(), text, EntryKind.OUTGOING);
            } catch (Exception ex) {
                appendSystemMessage(convKey(target, isGroup), "Send error: " + ex.getMessage());
            }
        }, "Send-Msg").start();
    }

    private void chooseAndSendFile() {
        if (activeTarget == null) return;
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Select File to Send (64KB Chunking, AES-256-GCM)");
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            File file = chooser.getSelectedFile();
            if (file != null && file.isFile()) {
                String target = activeTarget;
                boolean isGroup = activeIsGroup;
                fileManager.startSendFile(target, isGroup, file);
                appendSystemMessage(convKey(target, isGroup),
                        "Offering file: " + file.getName() + " (" + FileTransferPanel.formatSize(file.length()) + ")");
            }
        }
    }

    private void showCreateGroupDialog() {
        JTextField nameField = new JTextField(18);
        nameField.putClientProperty("JTextField.placeholderText", "Group name");
        JPanel memberPanel = new JPanel(new GridLayout(0, 1, 4, 4));
        memberPanel.setBackground(TelegramTheme.BG_SIDEBAR);
        List<JCheckBox> boxes = new ArrayList<>();
        for (UserInfo u : knownUsers.values()) {
            if (!u.username().equals(e2ee.getUsername())) {
                JCheckBox cb = new JCheckBox(u.username() + (u.online() ? " (online)" : " (offline)"));
                cb.setBackground(TelegramTheme.BG_SIDEBAR);
                cb.setForeground(TelegramTheme.TEXT_PRIMARY);
                cb.putClientProperty("username", u.username());
                boxes.add(cb);
                memberPanel.add(cb);
            }
        }

        JPanel panel = new JPanel(new BorderLayout(8, 10));
        panel.setBackground(TelegramTheme.BG_SIDEBAR);
        JPanel top = new JPanel(new BorderLayout(8, 0));
        top.setOpaque(false);
        JLabel lbl = new JLabel("Group Name:");
        lbl.setForeground(TelegramTheme.TEXT_PRIMARY);
        top.add(lbl, BorderLayout.WEST);
        top.add(nameField, BorderLayout.CENTER);
        panel.add(top, BorderLayout.NORTH);

        JScrollPane sp = new JScrollPane(memberPanel);
        sp.setPreferredSize(new Dimension(280, 170));
        sp.setBorder(BorderFactory.createTitledBorder("Select Members"));
        panel.add(sp, BorderLayout.CENTER);

        int res = JOptionPane.showConfirmDialog(this, panel, "Create Encrypted Group", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (res == JOptionPane.OK_OPTION) {
            String groupName = nameField.getText().trim();
            List<String> members = new ArrayList<>();
            for (JCheckBox cb : boxes) {
                if (cb.isSelected()) {
                    members.add((String) cb.getClientProperty("username"));
                }
            }
            if (groupName.isEmpty() || members.isEmpty()) {
                JOptionPane.showMessageDialog(this, "Enter a group name and select at least 1 member.");
                return;
            }
            new Thread(() -> {
                try {
                    network.sendGroupCreate(groupName, members);
                } catch (Exception ex) {
                    SwingUtilities.invokeLater(() ->
                            JOptionPane.showMessageDialog(this, "Failed to create group: " + ex.getMessage()));
                }
            }).start();
        }
    }

    private void distributeGroupRoomKey(GroupInfo g) {
        new Thread(() -> {
            try {
                e2ee.getOrCreateGroupRoomKey(g.groupId());
                for (String m : g.members()) {
                    if (m.equals(e2ee.getUsername())) continue;
                    PublicKey pub = network.fetchPublicKey(m).get(6, TimeUnit.SECONDS);
                    if (pub != null) {
                        byte[] encRoomKey = e2ee.encryptGroupRoomKeyForMember(g.groupId(), pub);
                        network.sendGroupKeyDist(g.groupId(), m, encRoomKey);
                    }
                }
                appendSystemMessage(convKey(g.groupId(), true),
                        "Distributed AES-256 Room Key to " + (g.members().size() - 1) + " member(s).");
                updateChatHeader();
            } catch (Exception ex) {
                appendSystemMessage(convKey(g.groupId(), true), "Room key distribution note: " + ex.getMessage());
            }
        }, "Group-KeyDist-" + g.groupId()).start();
    }

    // ==================== VIDEO CALL LIFECYCLE ====================

    private void initiateVideoCall() {
        if (activeTarget == null || activeIsGroup) return;
        if (activeCallId != -1) {
            JOptionPane.showMessageDialog(this, "You are already in an active call.");
            return;
        }
        String peer = activeTarget;
        UserInfo u = knownUsers.get(peer);
        if (u != null && !u.online()) {
            appendSystemMessage(convKey(peer, false), "Cannot start call: " + peer + " is offline.");
            return;
        }

        int callId = CryptoUtils.randomCallId();
        activeCallId = callId;
        activeCallPeer = peer;

        VideoCallDialog ringingDialog = new VideoCallDialog(this, peer, callId, "Calling " + peer + "...", this::endActiveCallIfAny);
        activeCallDialog = ringingDialog;
        ringingDialog.setVisible(true);

        new Thread(() -> {
            try {
                PublicKey peerPub = network.fetchPublicKey(peer).get(6, TimeUnit.SECONDS);
                if (peerPub == null) {
                    throw new IllegalStateException("Peer public key unavailable.");
                }
                SecretKey callKey = CryptoUtils.generateAesKey();
                byte[] encCallKey = e2ee.encryptKeyWithPeerPublicKey(callKey, peerPub);

                if (activeCallId != callId) return;
                pendingOutgoingCallKey = callKey;
                network.sendCallInvite(peer, callId, encCallKey);
                appendSystemMessage(convKey(peer, false), "Calling " + peer + " (Call #" + callId + ")...");
            } catch (Exception ex) {
                if (activeCallId == callId) {
                    activeCallId = -1;
                    activeCallPeer = null;
                    pendingOutgoingCallKey = null;
                }
                ringingDialog.closeFromRemote();
                if (activeCallDialog == ringingDialog) {
                    activeCallDialog = null;
                }
                appendSystemMessage(convKey(peer, false), "Call invite failed: " + ex.getMessage());
            }
        }, "Call-Invite-" + callId).start();
    }

    private void startMediaCallUI(String peer, int callId, SecretKey callKey) {
        SwingUtilities.invokeLater(() -> {
            VideoCallDialog dialog = activeCallDialog;
            if (dialog == null || !dialog.isDisplayable()) {
                dialog = new VideoCallDialog(this, peer, callId, "Connecting encrypted UDP media...", this::endActiveCallIfAny);
                activeCallDialog = dialog;
                dialog.setVisible(true);
            }
            VideoCallDialog targetDialog = dialog;
            new Thread(() -> {
                try {
                    MediaCallManager mgr = new MediaCallManager(
                            e2ee.getUsername(), network.getHost(), network.getServerUdpPort(),
                            callId, callKey, targetDialog);
                    targetDialog.attachMediaManager(mgr);
                    mgr.start();
                } catch (Exception ex) {
                    targetDialog.onStatusChanged("Media error: " + ex.getMessage());
                }
            }, "Start-Media-" + callId).start();
        });
    }

    private void endActiveCallIfAny() {
        int cid = activeCallId;
        String peer = activeCallPeer;
        activeCallId = -1;
        activeCallPeer = null;
        pendingOutgoingCallKey = null;

        VideoCallDialog dlg = activeCallDialog;
        activeCallDialog = null;
        if (dlg != null) {
            dlg.closeFromRemote();
        }

        if (cid != -1 && peer != null) {
            new Thread(() -> {
                try {
                    network.sendCallEnd(peer, cid);
                } catch (Exception ignored) {}
            }, "Send-CallEnd").start();
        }
    }

    private void showKeyVerificationDialog() {
        if (activeTarget == null) return;
        StringBuilder sb = new StringBuilder();
        sb.append("Your Username: ").append(e2ee.getUsername()).append("\n");
        sb.append("Your RSA-2048 Fingerprint: ").append(e2ee.getOwnFingerprint()).append("\n\n");
        if (activeIsGroup) {
            GroupInfo g = knownGroups.get(activeTarget);
            sb.append("Group: ").append(g != null ? g.groupName() : activeTarget).append("\n");
            sb.append("Room AES-256 Key: ").append(e2ee.getGroupRoomKey(activeTarget) != null ? "ESTABLISHED" : "PENDING");
        } else {
            UserInfo u = knownUsers.get(activeTarget);
            sb.append("Peer Username: ").append(activeTarget).append("\n");
            sb.append("Peer RSA-2048 Fingerprint: ").append(u != null ? u.publicKeyFingerprint() : "N/A").append("\n");
            sb.append("1-1 AES-256-GCM Session Key: ").append(e2ee.hasPeerSessionKey(activeTarget) ? "ESTABLISHED" : "PENDING");
        }
        JOptionPane.showMessageDialog(this, sb.toString(), "E2EE Security Verification", JOptionPane.INFORMATION_MESSAGE);
    }

    // ==================== INCOMING PACKET HANDLING ====================

    @Override
    public void onPacket(Packet packet) {
        try {
            PayloadReader r = new PayloadReader(packet.getPayload());
            switch (packet.getType()) {
                case USER_LIST -> handleUserList(r);
                case GROUP_LIST -> handleGroupList(r);
                case SESSION_KEY_EXCHANGE -> handleIncomingSessionKey(r);
                case SESSION_KEY_ACK -> {
                    String from = r.readString();
                    appendSystemMessage(convKey(from, false), from + " confirmed AES-256-GCM Session Key.");
                }
                case CHAT_MSG -> handleIncomingChatMsg(r);
                case GROUP_KEY_DIST -> handleIncomingGroupKey(r);
                case GROUP_MSG -> handleIncomingGroupMsg(r);
                case FILE_OFFER -> {
                    String sender = r.readString();
                    String target = r.readString();
                    boolean isGroup = r.readBoolean();
                    String transferId = r.readString();
                    String fileName = r.readString();
                    long fileSize = r.readLong();
                    int totalChunks = r.readInt();
                    String sha256 = r.readString();
                    fileManager.handleIncomingOffer(new FileTransferMeta(
                            transferId, sender, target, isGroup, fileName, fileSize, totalChunks, sha256));
                }
                case FILE_ACCEPT -> {
                    r.readString();
                    fileManager.handleFileAccept(r.readString());
                }
                case FILE_REJECT -> {
                    r.readString();
                    String tid = r.readString();
                    String reason = r.readString();
                    fileManager.handleFileReject(tid, reason);
                }
                case FILE_CHUNK -> {
                    String sender = r.readString();
                    r.readString();
                    r.readBoolean();
                    String tid = r.readString();
                    int idx = r.readInt();
                    byte[] iv = r.readBytes();
                    byte[] enc = r.readBytes();
                    fileManager.handleIncomingChunk(sender, tid, idx, iv, enc);
                }
                case FILE_CHUNK_ACK -> {
                    r.readString();
                    String tid = r.readString();
                    int idx = r.readInt();
                    fileManager.handleFileChunkAck(tid, idx);
                }
                case FILE_PAUSE -> {
                    r.readString();
                    fileManager.handleFilePause(r.readString());
                }
                case FILE_RESUME -> {
                    r.readString();
                    String tid = r.readString();
                    int fromChunk = r.readInt();
                    fileManager.handleFileResume(tid, fromChunk);
                }
                case FILE_CANCEL -> {
                    r.readString();
                    fileManager.handleFileCancel(r.readString());
                }
                case FILE_COMPLETE -> {
                    r.readString();
                    fileManager.handleFileComplete(r.readString());
                }
                case CALL_INVITE -> handleIncomingCallInvite(r);
                case CALL_ACCEPT -> handleIncomingCallAccept(r);
                case CALL_REJECT -> handleIncomingCallReject(r);
                case CALL_END -> handleIncomingCallEnd(r);
                default -> {}
            }
        } catch (Exception e) {
            System.err.println("[Client] Error handling packet " + packet.getType() + ": " + e.getMessage());
        }
    }

    private void handleUserList(PayloadReader r) throws Exception {
        int count = r.readInt();
        for (int i = 0; i < count; i++) {
            String u = r.readString();
            boolean online = r.readBoolean();
            String fp = r.readString();
            UserInfo prev = knownUsers.put(u, new UserInfo(u, online, fp));

            if (prev != null && prev.online() != online && !u.equals(e2ee.getUsername())) {
                e2ee.removePeerSessionKey(u);
                if (online && !activeIsGroup && u.equals(activeTarget)) {
                    initiateSessionKeyHandshake(u);
                }
            }
        }
        refreshChatList();
        updateChatHeader();
    }

    private void handleGroupList(PayloadReader r) throws Exception {
        int count = r.readInt();
        for (int i = 0; i < count; i++) {
            String gid = r.readString();
            String gname = r.readString();
            String creator = r.readString();
            int mCount = r.readInt();
            List<String> members = new ArrayList<>();
            for (int j = 0; j < mCount; j++) {
                members.add(r.readString());
            }
            GroupInfo g = new GroupInfo(gid, gname, creator, members);
            boolean isNew = !knownGroups.containsKey(gid);
            knownGroups.put(gid, g);

            if (isNew && creator.equals(e2ee.getUsername()) && e2ee.getGroupRoomKey(gid) == null) {
                distributeGroupRoomKey(g);
            }
        }
        refreshChatList();
        updateChatHeader();
    }

    private void handleIncomingSessionKey(PayloadReader r) throws Exception {
        String from = r.readString();
        byte[] encKey = r.readBytes();
        e2ee.acceptEncryptedSessionKey(from, encKey);
        network.sendSessionKeyAck(from);
        appendSystemMessage(convKey(from, false), "End-to-End Encrypted session established with " + from);
        updateChatHeader();
    }

    private void handleIncomingChatMsg(PayloadReader r) throws Exception {
        String sender = r.readString();
        r.readString();
        long ts = r.readLong();
        byte[] iv = r.readBytes();
        byte[] cipher = r.readBytes();

        SecretKey key = e2ee.getPeerSessionKey(sender);
        if (key == null) {
            appendSystemMessage(convKey(sender, false), "Syncing E2EE session key with " + sender + "...");
            initiateSessionKeyHandshake(sender);
            return;
        }
        try {
            String plain = new String(CryptoUtils.aesGcmDecrypt(iv, cipher, key), StandardCharsets.UTF_8);
            appendChatMessage(convKey(sender, false), formatTime(ts), sender, plain, EntryKind.INCOMING);
        } catch (Exception decEx) {
            e2ee.removePeerSessionKey(sender);
            appendSystemMessage(convKey(sender, false), "Re-syncing E2EE session key with " + sender + "...");
            initiateSessionKeyHandshake(sender);
        }
    }

    private void handleIncomingGroupKey(PayloadReader r) throws Exception {
        String groupId = r.readString();
        String sender = r.readString();
        byte[] encRoomKey = r.readBytes();
        e2ee.acceptEncryptedGroupRoomKey(groupId, encRoomKey);
        appendSystemMessage(convKey(groupId, true), "Received AES-256 Group Room Key from " + sender);
        updateChatHeader();
    }

    private void handleIncomingGroupMsg(PayloadReader r) throws Exception {
        String groupId = r.readString();
        String sender = r.readString();
        r.readString();
        long ts = r.readLong();
        byte[] iv = r.readBytes();
        byte[] cipher = r.readBytes();

        SecretKey roomKey = e2ee.getGroupRoomKey(groupId);
        if (roomKey == null) {
            appendSystemMessage(convKey(groupId, true), "Received encrypted group message without Room Key.");
            return;
        }
        String plain = new String(CryptoUtils.aesGcmDecrypt(iv, cipher, roomKey), StandardCharsets.UTF_8);
        appendChatMessage(convKey(groupId, true), formatTime(ts), sender, plain, EntryKind.INCOMING);
    }

    private void handleIncomingCallInvite(PayloadReader r) throws Exception {
        String caller = r.readString();
        int callId = r.readInt();
        byte[] encCallKey = r.readBytes();

        if (activeCallId != -1 || incomingRingingCallId != -1) {
            network.sendCallReject(caller, callId, "User is busy in another call.");
            return;
        }

        SecretKey callKey = e2ee.decryptKeyWithOwnPrivateKey(encCallKey);
        incomingRingingCallId = callId;

        SwingUtilities.invokeLater(() -> {
            VideoCallDialog.IncomingCallDialog popup = new VideoCallDialog.IncomingCallDialog(
                    this,
                    caller,
                    callId,
                    () -> {
                        incomingRingingCallId = -1;
                        activeIncomingDialog = null;
                        activeCallId = callId;
                        activeCallPeer = caller;
                        new Thread(() -> {
                            try {
                                network.sendCallAccept(caller, callId);
                                startMediaCallUI(caller, callId, callKey);
                            } catch (Exception ex) {
                                activeCallId = -1;
                                activeCallPeer = null;
                                appendSystemMessage(convKey(caller, false), "Failed to accept call: " + ex.getMessage());
                            }
                        }, "Call-Accept-" + callId).start();
                    },
                    () -> {
                        incomingRingingCallId = -1;
                        activeIncomingDialog = null;
                        new Thread(() -> {
                            try {
                                network.sendCallReject(caller, callId, "Declined.");
                            } catch (Exception ignored) {}
                        }, "Call-Reject-" + callId).start();
                    }
            );
            activeIncomingDialog = popup;
            popup.setVisible(true);
        });
    }

    private void handleIncomingCallAccept(PayloadReader r) throws Exception {
        String peer = r.readString();
        int callId = r.readInt();
        if (callId == activeCallId && pendingOutgoingCallKey != null) {
            SecretKey key = pendingOutgoingCallKey;
            pendingOutgoingCallKey = null;
            appendSystemMessage(convKey(peer, false), peer + " accepted Video Call #" + callId);
            startMediaCallUI(peer, callId, key);
        }
    }

    private void handleIncomingCallReject(PayloadReader r) throws Exception {
        String peer = r.readString();
        int callId = r.readInt();
        String reason = r.readString();
        if (callId == activeCallId) {
            activeCallId = -1;
            activeCallPeer = null;
            pendingOutgoingCallKey = null;
            VideoCallDialog dlg = activeCallDialog;
            activeCallDialog = null;
            if (dlg != null) {
                dlg.closeFromRemote();
            }
        }
        appendSystemMessage(convKey(peer, false), "Video Call declined by " + peer + ": " + reason);
    }

    private void handleIncomingCallEnd(PayloadReader r) throws Exception {
        String peer = r.readString();
        int callId = r.readInt();
        if (callId == incomingRingingCallId) {
            incomingRingingCallId = -1;
            VideoCallDialog.IncomingCallDialog inc = activeIncomingDialog;
            activeIncomingDialog = null;
            if (inc != null) {
                inc.dismissFromRemote();
            }
        }
        if (callId == activeCallId) {
            activeCallId = -1;
            activeCallPeer = null;
            pendingOutgoingCallKey = null;
            VideoCallDialog dlg = activeCallDialog;
            activeCallDialog = null;
            if (dlg != null) {
                dlg.closeFromRemote();
            }
        }
        appendSystemMessage(convKey(peer, false), "Video Call ended by " + peer + ".");
    }

    @Override
    public void onDisconnected(String reason) {
        endActiveCallIfAny();
        SwingUtilities.invokeLater(() -> {
            JOptionPane.showMessageDialog(this, "Disconnected from server: " + reason, "Connection Lost", JOptionPane.WARNING_MESSAGE);
            dispose();
            System.exit(0);
        });
    }

    // ==================== FILE TRANSFER LISTENER ====================

    @Override
    public void onIncomingOffer(FileTransferMeta meta) {
        SwingUtilities.invokeLater(() -> {
            String msg = String.format("Incoming encrypted file from %s:\n%s (%s)\nSHA-256: %s...\n\nAccept download?",
                    meta.sender(), meta.fileName(), FileTransferPanel.formatSize(meta.fileSize()),
                    meta.sha256().substring(0, Math.min(16, meta.sha256().length())));
            int ans = JOptionPane.showConfirmDialog(this, msg, "Incoming File Offer", JOptionPane.YES_NO_OPTION);
            try {
                if (ans == JOptionPane.YES_OPTION) {
                    File downloadDir = new File("downloads", e2ee.getUsername());
                    fileManager.acceptIncomingOffer(meta.transferId(), downloadDir);
                    String ck = meta.isGroup() ? convKey(meta.target(), true) : convKey(meta.sender(), false);
                    appendSystemMessage(ck, "Accepted file: " + meta.fileName() + " (saved to " + downloadDir.getPath() + ")");
                } else {
                    fileManager.rejectIncomingOffer(meta.transferId(), "Declined by user");
                }
            } catch (Exception ex) {
                JOptionPane.showMessageDialog(this, "File transfer error: " + ex.getMessage());
            }
        });
    }

    @Override
    public void onTransferStarted(String transferId, FileTransferMeta meta, boolean outgoing) {
        filePanel.addTransfer(transferId, meta, outgoing);
    }

    @Override
    public void onTransferProgress(String transferId, long bytesTransferred, long totalBytes, double speedMBps, TransferState state) {
        filePanel.updateProgress(transferId, bytesTransferred, totalBytes, speedMBps, state);
    }

    @Override
    public void onTransferFinished(String transferId, File savedFile, boolean verifiedSha256, String message) {
        filePanel.markFinished(transferId, savedFile, verifiedSha256, message);
        if (activeTarget != null) {
            appendSystemMessage(convKey(activeTarget, activeIsGroup), message);
        }
    }

    // ==================== TELEGRAM BUBBLE RENDERING ====================

    private void appendChatMessage(String cKey, String time, String sender, String text, EntryKind kind) {
        List<ChatEntry> list = conversations.computeIfAbsent(cKey, k -> Collections.synchronizedList(new ArrayList<>()));
        ChatEntry prev = null;
        synchronized (list) {
            if (!list.isEmpty()) prev = list.get(list.size() - 1);
            list.add(new ChatEntry(time, sender, text, kind));
        }
        ChatEntry entry = new ChatEntry(time, sender, text, kind);
        boolean sameSender = prev != null && prev.kind() == kind && prev.sender().equals(sender);

        boolean isActive = activeTarget != null && cKey.equals(convKey(activeTarget, activeIsGroup));
        if (isActive) {
            SwingUtilities.invokeLater(() -> {
                messagesPanel.addBubble(buildBubbleRow(entry, activeIsGroup, !sameSender), sameSender ? 3 : 9);
                scrollToBottom();
            });
        } else if (kind == EntryKind.INCOMING) {
            unreadCounts.merge(cKey, 1, Integer::sum);
        }
        refreshChatList();
    }

    private void appendSystemMessage(String cKey, String text) {
        appendChatMessage(cKey, formatTime(System.currentTimeMillis()), "SYSTEM", text, EntryKind.SYSTEM);
    }

    private void renderActiveConversation() {
        SwingUtilities.invokeLater(() -> {
            messagesPanel.clearBubbles();
            if (activeTarget == null) return;
            List<ChatEntry> entries = conversations.get(convKey(activeTarget, activeIsGroup));
            if (entries != null) {
                synchronized (entries) {
                    ChatEntry prev = null;
                    for (ChatEntry e : entries) {
                        boolean sameSender = prev != null && prev.kind() == e.kind() && prev.sender().equals(e.sender());
                        messagesPanel.addBubble(buildBubbleRow(e, activeIsGroup, !sameSender), sameSender ? 3 : 9);
                        prev = e;
                    }
                }
            }
            messagesPanel.revalidate();
            messagesPanel.repaint();
            scrollToBottom();
        });
    }

    private void scrollToBottom() {
        SwingUtilities.invokeLater(() -> {
            messagesPanel.revalidate();
            JScrollBar bar = chatScroll.getVerticalScrollBar();
            bar.setValue(bar.getMaximum());
        });
    }

    private JPanel buildBubbleRow(ChatEntry entry, boolean isGroupChat, boolean showSenderName) {
        if (entry.kind() == EntryKind.SYSTEM) {
            JPanel row = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 2));
            row.setOpaque(false);
            row.setAlignmentX(Component.LEFT_ALIGNMENT);
            TelegramTheme.RoundedPanel pill = new TelegramTheme.RoundedPanel(
                    16, TelegramTheme.BUBBLE_SYSTEM, TelegramTheme.BORDER_HAIRLINE);
            pill.setBorder(BorderFactory.createEmptyBorder(4, 13, 4, 13));
            JLabel lbl = new JLabel(entry.text(), TelegramIcons.lock(11, TelegramTheme.ACCENT_E2EE), JLabel.LEFT);
            lbl.setIconTextGap(6);
            lbl.setFont(TelegramTheme.font(Font.PLAIN, 11.5f));
            lbl.setForeground(TelegramTheme.TEXT_SECONDARY);
            pill.add(lbl);
            row.add(pill);
            row.setMaximumSize(new Dimension(Integer.MAX_VALUE, row.getPreferredSize().height + 4));
            return row;
        }

        boolean outgoing = entry.kind() == EntryKind.OUTGOING;
        JPanel row = new JPanel(new FlowLayout(outgoing ? FlowLayout.RIGHT : FlowLayout.LEFT, 0, 0));
        row.setOpaque(false);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);

        TelegramTheme.RoundedPanel bubble = new TelegramTheme.RoundedPanel(
                16,
                outgoing ? TelegramTheme.BUBBLE_OUTGOING : TelegramTheme.BUBBLE_INCOMING,
                outgoing ? TelegramTheme.BUBBLE_OUT_EDGE : TelegramTheme.BUBBLE_IN_EDGE);
        bubble.setLayout(new BorderLayout(0, 3));
        bubble.setBorder(BorderFactory.createEmptyBorder(8, 13, 6, 12));

        if (!outgoing && isGroupChat && showSenderName) {
            JLabel senderLbl = new JLabel(entry.sender());
            senderLbl.setFont(TelegramTheme.font(Font.BOLD, 12));
            senderLbl.setForeground(TelegramTheme.avatarColor(entry.sender()));
            bubble.add(senderLbl, BorderLayout.NORTH);
        }

        JTextArea body = new JTextArea(entry.text());
        body.setEditable(false);
        body.setOpaque(false);
        body.setLineWrap(true);
        body.setWrapStyleWord(true);
        body.setFont(TelegramTheme.font(Font.PLAIN, 13.5f));
        body.setForeground(TelegramTheme.TEXT_PRIMARY);
        body.setBorder(null);

        int maxW = 440;
        java.awt.FontMetrics fm = body.getFontMetrics(body.getFont());
        int longestLineW = 0;
        for (String line : entry.text().split("\n", -1)) {
            longestLineW = Math.max(longestLineW, fm.stringWidth(line));
        }
        int targetW = Math.min(maxW, Math.max(84, longestLineW + 18));
        body.setSize(new Dimension(targetW, Short.MAX_VALUE));
        Dimension measured = body.getPreferredSize();
        body.setPreferredSize(new Dimension(targetW, Math.max(fm.getHeight(), measured.height) + 4));

        JPanel footer = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        footer.setOpaque(false);
        JLabel timeLbl = new JLabel(entry.timestamp());
        timeLbl.setFont(TelegramTheme.font(Font.PLAIN, 10.5f));
        timeLbl.setForeground(outgoing ? TelegramTheme.TEXT_TIME_OUT : TelegramTheme.TEXT_MUTED);
        footer.add(timeLbl);
        if (outgoing) {
            footer.add(new JLabel(TelegramIcons.doubleCheck(13, TelegramTheme.ACCENT_BLUE)));
        }

        bubble.add(body, BorderLayout.CENTER);
        bubble.add(footer, BorderLayout.SOUTH);
        row.add(bubble);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, bubble.getPreferredSize().height + 8));
        return row;
    }

    private String formatTime(long epochMs) {
        return LocalTime.ofInstant(Instant.ofEpochMilli(epochMs), ZoneId.systemDefault()).format(TIME_FMT);
    }

    // ==================== CUSTOM RAIL, CANVAS & LIST COMPONENTS ====================

    private static final class RailButton extends JButton {
        private final Icon idleIcon;
        private final Icon activeIcon;
        private boolean selectedState = false;
        private boolean hovered = false;

        RailButton(String label, Icon idleIcon, Icon activeIcon) {
            super(label, idleIcon);
            this.idleIcon = idleIcon;
            this.activeIcon = activeIcon;
            setVerticalTextPosition(SwingConstants.BOTTOM);
            setHorizontalTextPosition(SwingConstants.CENTER);
            setIconTextGap(4);
            setFont(TelegramTheme.font(Font.BOLD, 10.5f));
            setForeground(TelegramTheme.TEXT_SECONDARY);
            setBorderPainted(false);
            setContentAreaFilled(false);
            setFocusPainted(false);
            setOpaque(false);
            setMargin(new java.awt.Insets(4, 2, 4, 2));
            setBorder(BorderFactory.createEmptyBorder(6, 2, 6, 2));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setAlignmentX(Component.CENTER_ALIGNMENT);
            setPreferredSize(new Dimension(66, 58));
            setMaximumSize(new Dimension(66, 58));
            addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { hovered = true; repaint(); }
                @Override public void mouseExited(MouseEvent e) { hovered = false; repaint(); }
            });
        }

        void setSelectedState(boolean selected) {
            this.selectedState = selected;
            setIcon(selected ? activeIcon : idleIcon);
            setForeground(selected ? TelegramTheme.ACCENT_BLUE : TelegramTheme.TEXT_SECONDARY);
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            if (selectedState) {
                g2.setColor(TelegramTheme.BG_SIDEBAR);
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 12, 12);
                g2.setColor(TelegramTheme.BORDER_HAIRLINE);
                g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 12, 12);
            } else if (hovered) {
                g2.setColor(TelegramTheme.BG_ITEM_HOVER);
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 12, 12);
            }
            g2.dispose();
            super.paintComponent(g);
        }
    }

    private static final class ChatMessagesPanel extends TelegramTheme.WallpaperPanel implements Scrollable {
        ChatMessagesPanel() {
            setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
            setBorder(BorderFactory.createEmptyBorder(16, 22, 16, 22));
        }

        void clearBubbles() {
            removeAll();
        }

        void addBubble(JPanel bubbleRow, int topGap) {
            if (getComponentCount() > 0) {
                add(Box.createVerticalStrut(topGap));
            }
            add(bubbleRow);
            revalidate();
            repaint();
        }

        @Override public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        @Override public int getScrollableUnitIncrement(Rectangle r, int o, int d) { return 24; }
        @Override public int getScrollableBlockIncrement(Rectangle r, int o, int d) { return 120; }
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
        @Override public boolean getScrollableTracksViewportHeight() { return false; }
    }

    private static final class AvatarBadge extends JPanel {
        private final int size;
        private String name = "?";
        private boolean isGroup = false;
        private boolean online = false;

        AvatarBadge(int size) {
            this.size = size;
            setOpaque(false);
            setPreferredSize(new Dimension(size + 4, size + 4));
        }

        void setTarget(String name, boolean isGroup, boolean online) {
            this.name = name;
            this.isGroup = isGroup;
            this.online = online;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            TelegramTheme.paintAvatar((Graphics2D) g, 2, (getHeight() - size) / 2, size, name, isGroup, online);
        }
    }

    private final class ChatListRenderer extends JPanel implements ListCellRenderer<ChatItem> {
        private final AvatarBadge avatar = new AvatarBadge(44);
        private final JLabel nameLbl = new JLabel();
        private final JLabel timeLbl = new JLabel();
        private final JLabel subLbl = new JLabel();
        private final JLabel unreadLbl = new JLabel("", SwingConstants.CENTER) {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(TelegramTheme.ACCENT_BLUE);
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), getHeight(), getHeight());
                g2.dispose();
                super.paintComponent(g);
            }
        };

        ChatListRenderer() {
            setLayout(new BorderLayout(10, 0));
            setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
            setOpaque(true);

            nameLbl.setFont(TelegramTheme.font(Font.BOLD, 13.5f));
            timeLbl.setFont(TelegramTheme.font(Font.PLAIN, 11));
            subLbl.setFont(TelegramTheme.font(Font.PLAIN, 12));

            unreadLbl.setFont(TelegramTheme.font(Font.BOLD, 11));
            unreadLbl.setForeground(Color.WHITE);
            unreadLbl.setOpaque(false);
            unreadLbl.setBorder(BorderFactory.createEmptyBorder(1, 7, 1, 7));

            JPanel topRow = new JPanel(new BorderLayout(6, 0));
            topRow.setOpaque(false);
            topRow.add(nameLbl, BorderLayout.CENTER);
            topRow.add(timeLbl, BorderLayout.EAST);

            JPanel botRow = new JPanel(new BorderLayout(6, 0));
            botRow.setOpaque(false);
            botRow.add(subLbl, BorderLayout.CENTER);
            botRow.add(unreadLbl, BorderLayout.EAST);

            JPanel textCol = new JPanel(new GridLayout(2, 1, 0, 2));
            textCol.setOpaque(false);
            textCol.add(topRow);
            textCol.add(botRow);

            add(avatar, BorderLayout.WEST);
            add(textCol, BorderLayout.CENTER);
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends ChatItem> list, ChatItem item,
                                                      int index, boolean isSelected, boolean cellHasFocus) {
            if (isSelected) {
                setBackground(TelegramTheme.BG_ITEM_SELECTED);
            } else if (index == hoveredListIndex) {
                setBackground(TelegramTheme.BG_ITEM_HOVER);
            } else {
                setBackground(TelegramTheme.BG_SIDEBAR);
            }

            avatar.setTarget(item.displayName(), item.isGroup(), item.online());
            nameLbl.setText(item.displayName());
            nameLbl.setForeground(TelegramTheme.TEXT_PRIMARY);

            timeLbl.setText(item.lastTime());
            timeLbl.setForeground(isSelected ? TelegramTheme.TEXT_TIME_OUT : TelegramTheme.TEXT_MUTED);

            subLbl.setText(item.subtitle());
            if (isSelected) {
                subLbl.setForeground(TelegramTheme.TEXT_PRIMARY);
            } else if ("online".equals(item.subtitle())) {
                subLbl.setForeground(TelegramTheme.ACCENT_BLUE);
            } else {
                subLbl.setForeground(TelegramTheme.TEXT_SECONDARY);
            }

            if (item.unreadCount() > 0) {
                unreadLbl.setText(String.valueOf(item.unreadCount()));
                unreadLbl.setVisible(true);
            } else {
                unreadLbl.setVisible(false);
            }
            return this;
        }
    }
}
