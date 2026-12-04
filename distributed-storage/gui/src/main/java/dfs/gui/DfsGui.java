package dfs.gui;

import dfs.client.DfsClient;
import dfs.client.ProgressListener;
import dfs.common.ClusterStatus;
import dfs.common.Constants;
import dfs.common.FileInfo;
import dfs.common.NodeInfo;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableCellRenderer;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.RoundRectangle2D;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Interface graphique moderne et vivante du client DFS.
 * Réutilise DfsClient sans modifier le protocole RMI/TCP.
 */
public final class DfsGui {
    private DfsGui() {}

    public static void main(String[] args) {
        String user = System.getProperty("user.name", "anonymous");
        String host = "localhost";
        int port = Constants.DEFAULT_RMI_PORT;
        int threads = 4;

        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--user" -> { if (i + 1 < args.length) user = args[++i]; }
                case "--meta" -> {
                    if (i + 1 < args.length) {
                        String[] hp = args[++i].split(":", 2);
                        host = hp[0];
                        if (hp.length == 2) port = Integer.parseInt(hp[1]);
                    }
                }
                case "--threads" -> { if (i + 1 < args.length) threads = Integer.parseInt(args[++i]); }
                default -> { }
            }
        }

        final String finalUser = user;
        final String finalHost = host;
        final int finalPort = port;
        final int finalThreads = threads;

        // Look & feel unifié
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {}

        SwingUtilities.invokeLater(() -> {
            try {
                DfsClient client = new DfsClient(finalUser, finalHost, finalPort, finalThreads);
                UIManager.put("OptionPane.messageFont", new Font("Segoe UI", Font.PLAIN, 13));
                UIManager.put("OptionPane.buttonFont", new Font("Segoe UI", Font.PLAIN, 12));
                UIManager.put("ToolTip.background", new Color(30, 41, 59));
                UIManager.put("ToolTip.foreground", Color.WHITE);
                UIManager.put("ToolTip.font", new Font("Segoe UI", Font.PLAIN, 12));
                new MainFrame(client, finalHost + ":" + finalPort).setVisible(true);
            } catch (Exception ex) {
                JOptionPane.showMessageDialog(null,
                        "Impossible de se connecter au serveur de métadonnées.\n"
                                + "Vérifie que le serveur est démarré sur " + finalHost + ":" + finalPort
                                + "\n\nDétail : " + ex.getMessage(),
                        "Connexion impossible", JOptionPane.ERROR_MESSAGE);
            }
        });
    }

    // ──────────────────────────────────────────────────────────────
    // Palette & constantes visuelles
    // ──────────────────────────────────────────────────────────────
    private static final Color NAVY         = new Color(15, 23, 42);
    private static final Color NAVY_LIGHT   = new Color(30, 41, 59);
    private static final Color ACCENT       = new Color(59, 130, 246);   // blue-500
    private static final Color ACCENT_HOVER = new Color(37, 99, 235);
    private static final Color BG           = new Color(241, 245, 249);  // slate-100
    private static final Color CARD         = Color.WHITE;
    private static final Color TEXT         = new Color(15, 23, 42);
    private static final Color MUTED        = new Color(100, 116, 139);
    private static final Color GREEN        = new Color(16, 185, 129);
    private static final Color GREEN_SOFT   = new Color(209, 250, 229);
    private static final Color RED          = new Color(239, 68, 68);
    private static final Color RED_SOFT     = new Color(254, 226, 226);
    private static final Color AMBER        = new Color(245, 158, 11);
    private static final Color BORDER       = new Color(226, 232, 240);
    private static final Color TABLE_HOVER  = new Color(241, 245, 249);
    private static final Color TABLE_SEL    = new Color(219, 234, 254);

    private static final class MainFrame extends JFrame {
        private final DfsClient client;
        private final String endpoint;

        // Header / status
        private final JLabel pathLabel = new JLabel("/");
        private final JLabel connectionDot = new JLabel("●");
        private final JLabel connectionLabel = new JLabel("Connecté");
        private final JLabel statusMessage = new JLabel("Prêt");
        private final JProgressBar progress = new JProgressBar(0, 100);

        // Dashboard metrics
        private final JLabel filesValue  = new JLabel("—");
        private final JLabel blocksValue = new JLabel("—");
        private final JLabel sizeValue   = new JLabel("—");
        private final JLabel healthValue = new JLabel("—");
        private final JLabel nodeSummary = new JLabel("Chargement du cluster…");

        // Tables
        private final DefaultTableModel filesModel = new DefaultTableModel(
                new Object[]{"", "Nom", "Type", "Taille", "Propriétaire", "Répl.", "Créé le"}, 0) {
            @Override public boolean isCellEditable(int r, int c) { return false; }
            @Override public Class<?> getColumnClass(int c) { return c == 0 ? Icon.class : String.class; }
        };
        private final DefaultTableModel nodesModel = new DefaultTableModel(
                new Object[]{"Nœud", "État", "Adresse", "Blocs", "Utilisation", "Capacité"}, 0) {
            @Override public boolean isCellEditable(int r, int c) { return false; }
        };
        private final DefaultTableModel nodesPageModel = new DefaultTableModel(
                new Object[]{"Nœud", "État", "Adresse", "Blocs", "Utilisation", "Capacité"}, 0) {
            @Override public boolean isCellEditable(int r, int c) { return false; }
        };

        private final JTable filesTable      = new JTable(filesModel);
        private final JTable nodesTable      = new JTable(nodesModel);
        private final JTable nodesPageTable  = new JTable(nodesPageModel);

        private String currentPath = "/";
        private final CardLayout cards = new CardLayout();
        private final JPanel content = new JPanel(cards);
        private final Timer refreshTimer;
        private final Timer pulseTimer;
        private boolean pulseOn = true;
        private String activePage = "dashboard";

        // Boutons de navigation pour l'état actif
        private final java.util.Map<String, JButton> navButtons = new java.util.LinkedHashMap<>();

        MainFrame(DfsClient client, String endpoint) {
            super("DFS Storage · Console");
            this.client = client;
            this.endpoint = endpoint;

            setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
            setMinimumSize(new Dimension(1080, 700));
            setSize(1280, 820);
            setLocationRelativeTo(null);
            getContentPane().setBackground(BG);
            setLayout(new BorderLayout());

            add(buildSidebar(), BorderLayout.WEST);
            add(buildMainArea(), BorderLayout.CENTER);

            // Auto-refresh toutes les 5 s
            refreshTimer = new Timer(5000, e -> refreshDashboard(false));
            refreshTimer.start();

            // Pulse de l'indicateur de connexion
            pulseTimer = new Timer(900, e -> {
                pulseOn = !pulseOn;
                connectionDot.setForeground(pulseOn ? GREEN : new Color(GREEN.getRed(), GREEN.getGreen(), GREEN.getBlue(), 90));
            });
            pulseTimer.start();

            addWindowListener(new WindowAdapter() {
                @Override public void windowClosing(WindowEvent e) { shutdown(); }
            });

            setActiveNav("dashboard");
            refreshAll();
        }

        // ──────────────────────────────────────────────────────────
        // Sidebar
        // ──────────────────────────────────────────────────────────
        private JPanel buildSidebar() {
            JPanel side = new JPanel() {
                @Override protected void paintComponent(Graphics g) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    GradientPaint gp = new GradientPaint(0, 0, NAVY, 0, getHeight(), new Color(15, 23, 42, 255));
                    g2.setPaint(gp);
                    g2.fillRect(0, 0, getWidth(), getHeight());
                    g2.dispose();
                }
            };
            side.setPreferredSize(new Dimension(240, 0));
            side.setBorder(new EmptyBorder(28, 18, 22, 18));
            side.setLayout(new BoxLayout(side, BoxLayout.Y_AXIS));

            // Brand
            JLabel brand = new JLabel("◈  DFS STORAGE");
            brand.setForeground(Color.WHITE);
            brand.setFont(new Font("Segoe UI", Font.BOLD, 20));
            brand.setAlignmentX(Component.LEFT_ALIGNMENT);
            side.add(brand);

            JLabel sub = new JLabel("Distributed File System");
            sub.setForeground(new Color(148, 163, 184));
            sub.setFont(new Font("Segoe UI", Font.PLAIN, 11));
            sub.setBorder(new EmptyBorder(4, 2, 0, 0));
            sub.setAlignmentX(Component.LEFT_ALIGNMENT);
            side.add(sub);

            side.add(Box.createVerticalStrut(36));

            side.add(navButton("▦   Tableau de bord", "dashboard"));
            side.add(Box.createVerticalStrut(6));
            side.add(navButton("▤   Explorateur", "files"));
            side.add(Box.createVerticalStrut(6));
            side.add(navButton("◉   Nœuds de stockage", "nodes"));

            side.add(Box.createVerticalGlue());

            // Server info card
            JPanel serverCard = new RoundedPanel(12, NAVY_LIGHT);
            serverCard.setLayout(new BoxLayout(serverCard, BoxLayout.Y_AXIS));
            serverCard.setBorder(new EmptyBorder(12, 14, 12, 14));
            serverCard.setAlignmentX(Component.LEFT_ALIGNMENT);
            serverCard.setMaximumSize(new Dimension(Integer.MAX_VALUE, 78));

            JLabel srvTitle = new JLabel("SERVEUR MÉTADONNÉES");
            srvTitle.setForeground(new Color(148, 163, 184));
            srvTitle.setFont(new Font("Segoe UI", Font.BOLD, 9));
            JLabel srvValue = new JLabel(endpoint);
            srvValue.setForeground(Color.WHITE);
            srvValue.setFont(new Font("Segoe UI", Font.BOLD, 13));
            serverCard.add(srvTitle);
            serverCard.add(Box.createVerticalStrut(4));
            serverCard.add(srvValue);
            side.add(serverCard);

            JLabel version = new JLabel("DFS Client · Java  ·  v1.0");
            version.setForeground(new Color(100, 116, 139));
            version.setFont(new Font("Segoe UI", Font.PLAIN, 10));
            version.setBorder(new EmptyBorder(14, 4, 0, 0));
            version.setAlignmentX(Component.LEFT_ALIGNMENT);
            side.add(version);

            return side;
        }

        private JButton navButton(String label, String page) {
            JButton b = new JButton(label) {
                @Override protected void paintComponent(Graphics g) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    boolean active = page.equals(activePage);
                    boolean hover  = getModel().isRollover();
                    if (active) {
                        g2.setColor(new Color(59, 130, 246, 40));
                        g2.fillRoundRect(0, 0, getWidth(), getHeight(), 10, 10);
                        g2.setColor(new Color(59, 130, 246, 180));
                        g2.fillRoundRect(0, 0, 4, getHeight(), 4, 4);
                    } else if (hover) {
                        g2.setColor(new Color(255, 255, 255, 12));
                        g2.fillRoundRect(0, 0, getWidth(), getHeight(), 10, 10);
                    }
                    g2.dispose();
                    super.paintComponent(g);
                }
            };
            b.setAlignmentX(Component.LEFT_ALIGNMENT);
            b.setMaximumSize(new Dimension(Integer.MAX_VALUE, 44));
            b.setHorizontalAlignment(SwingConstants.LEFT);
            b.setForeground(Color.WHITE);
            b.setBackground(new Color(0, 0, 0, 0));
            b.setOpaque(false);
            b.setContentAreaFilled(false);
            b.setBorderPainted(false);
            b.setFocusPainted(false);
            b.setFont(new Font("Segoe UI", Font.PLAIN, 13));
            b.setBorder(new EmptyBorder(0, 14, 0, 8));
            b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            b.addActionListener(e -> {
                setActiveNav(page);
                cards.show(content, page);
                if (page.equals("files")) refreshFiles();
                if (page.equals("nodes")) refreshDashboard(true);
            });
            navButtons.put(page, b);
            return b;
        }

        private void setActiveNav(String page) {
            activePage = page;
            navButtons.values().forEach(Component::repaint);
        }

        // ──────────────────────────────────────────────────────────
        // Zone principale
        // ──────────────────────────────────────────────────────────
        private JPanel buildMainArea() {
            JPanel root = new JPanel(new BorderLayout(0, 0));
            root.setBackground(BG);
            root.add(buildHeader(), BorderLayout.NORTH);

            content.setBackground(BG);
            content.add(buildDashboard(), "dashboard");
            content.add(buildFilesPage(), "files");
            content.add(buildNodesPage(), "nodes");
            root.add(content, BorderLayout.CENTER);

            // Status bar
            JPanel bottom = new JPanel(new BorderLayout(14, 0));
            bottom.setBackground(CARD);
            bottom.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(1, 0, 0, 0, BORDER),
                    new EmptyBorder(10, 22, 10, 22)));
            statusMessage.setForeground(MUTED);
            statusMessage.setFont(new Font("Segoe UI", Font.PLAIN, 12));

            progress.setPreferredSize(new Dimension(180, 8));
            progress.setStringPainted(false);
            progress.setVisible(false);
            progress.setForeground(ACCENT);
            progress.setBackground(new Color(226, 232, 240));
            progress.setBorderPainted(false);

            bottom.add(statusMessage, BorderLayout.CENTER);
            bottom.add(progress, BorderLayout.EAST);
            root.add(bottom, BorderLayout.SOUTH);
            return root;
        }

        private JPanel buildHeader() {
            JPanel p = new JPanel(new BorderLayout());
            p.setBackground(CARD);
            p.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(0, 0, 1, 0, BORDER),
                    new EmptyBorder(16, 26, 16, 26)));

            JLabel title = new JLabel("Espace de stockage");
            title.setFont(new Font("Segoe UI", Font.BOLD, 20));
            title.setForeground(TEXT);
            p.add(title, BorderLayout.WEST);

            JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 14, 0));
            right.setOpaque(false);

            // Connection indicator with pulse
            JPanel conn = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            conn.setOpaque(false);
            connectionDot.setFont(new Font("Segoe UI", Font.PLAIN, 14));
            connectionDot.setForeground(GREEN);
            connectionLabel.setForeground(GREEN);
            connectionLabel.setFont(new Font("Segoe UI", Font.BOLD, 12));
            conn.add(connectionDot);
            conn.add(connectionLabel);

            JLabel user = new JLabel("  " + client.getUser());
            user.setForeground(MUTED);
            user.setFont(new Font("Segoe UI", Font.PLAIN, 12));
            user.setIcon(new CircleIcon(new Color(99, 102, 241), 8));

            JButton refresh = primaryButton("↻  Actualiser", false);
            refresh.addActionListener(e -> refreshAll());

            right.add(conn);
            right.add(user);
            right.add(refresh);
            p.add(right, BorderLayout.EAST);
            return p;
        }

        // ──────────────────────────────────────────────────────────
        // Dashboard
        // ──────────────────────────────────────────────────────────
        private JPanel buildDashboard() {
            JPanel page = pagePanel();
            page.add(sectionTitle("Vue d'ensemble", "État global du système de fichiers distribué"), BorderLayout.NORTH);

            JPanel body = new JPanel(new BorderLayout(0, 20));
            body.setOpaque(false);

            // Metric cards
            JPanel metrics = new JPanel(new GridLayout(1, 4, 16, 0));
            metrics.setOpaque(false);
            metrics.add(metricCard("Fichiers", filesValue, "Objets enregistrés", new Color(59, 130, 246), "📄"));
            metrics.add(metricCard("Blocs", blocksValue, "Blocs distribués", new Color(139, 92, 246), "▣"));
            metrics.add(metricCard("Volume logique", sizeValue, "Données stockées", new Color(16, 185, 129), "◉"));
            metrics.add(metricCard("Santé cluster", healthValue, "Blocs perdus / sous-répliqués", new Color(245, 158, 11), "♥"));
            body.add(metrics, BorderLayout.NORTH);

            // Cluster table card
            JPanel cluster = roundedCard();
            cluster.setLayout(new BorderLayout(0, 14));
            cluster.add(sectionTitle("Nœuds de stockage", "Disponibilité et capacité des serveurs"), BorderLayout.NORTH);
            styleTable(nodesTable);
            nodesTable.setDefaultRenderer(Object.class, new NodeCellRenderer());
            JScrollPane scroll = new JScrollPane(nodesTable);
            scroll.setBorder(BorderFactory.createEmptyBorder());
            scroll.getViewport().setBackground(CARD);
            cluster.add(scroll, BorderLayout.CENTER);

            JPanel footer = new JPanel(new BorderLayout());
            footer.setOpaque(false);
            nodeSummary.setForeground(MUTED);
            nodeSummary.setFont(new Font("Segoe UI", Font.PLAIN, 12));
            footer.add(nodeSummary, BorderLayout.WEST);
            JButton goNodes = primaryButton("Voir tous les nœuds →", true);
            goNodes.addActionListener(e -> {
                setActiveNav("nodes");
                cards.show(content, "nodes");
                refreshDashboard(true);
            });
            footer.add(goNodes, BorderLayout.EAST);
            cluster.add(footer, BorderLayout.SOUTH);

            body.add(cluster, BorderLayout.CENTER);
            page.add(body, BorderLayout.CENTER);
            return page;
        }

        // ──────────────────────────────────────────────────────────
        // Explorateur de fichiers
        // ──────────────────────────────────────────────────────────
        private JPanel buildFilesPage() {
            JPanel page = pagePanel();

            JPanel top = new JPanel(new BorderLayout());
            top.setOpaque(false);
            top.add(sectionTitle("Explorateur de fichiers", "Parcourez et gérez les fichiers distribués"), BorderLayout.NORTH);

            // Toolbar
            JPanel toolbar = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 12));
            toolbar.setOpaque(false);

            JButton up       = primaryButton("↑  Parent", false);
            JButton refresh  = primaryButton("↻  Actualiser", false);
            JButton upload   = primaryButton("＋  Envoyer", true);
            JButton mkdir    = primaryButton("＋  Dossier", false);
            JButton download = primaryButton("↓  Télécharger", false);
            JButton details  = primaryButton("ℹ  Détails", false);
            JButton share    = primaryButton("↗  Partager", false);
            JButton delete   = dangerButton("🗑  Supprimer");

            up.addActionListener(e -> navigateParent());
            refresh.addActionListener(e -> refreshFiles());
            upload.addActionListener(e -> uploadFile());
            mkdir.addActionListener(e -> createDirectory());
            download.addActionListener(e -> downloadSelected());
            details.addActionListener(e -> showDetails());
            share.addActionListener(e -> shareSelected());
            delete.addActionListener(e -> deleteSelected());

            toolbar.add(up);
            toolbar.add(refresh);
            toolbar.add(Box.createHorizontalStrut(6));
            toolbar.add(upload);
            toolbar.add(mkdir);
            toolbar.add(download);
            toolbar.add(details);
            toolbar.add(share);
            toolbar.add(delete);
            top.add(toolbar, BorderLayout.SOUTH);
            page.add(top, BorderLayout.NORTH);

            // Table card
            JPanel tableCard = roundedCard();
            tableCard.setLayout(new BorderLayout(0, 12));

            // Path bar (breadcrumb style)
            JPanel pathBar = new JPanel(new BorderLayout());
            pathBar.setOpaque(false);
            pathBar.setBorder(new EmptyBorder(0, 0, 4, 0));
            JLabel pathTitle = new JLabel("EMPLACEMENT");
            pathTitle.setForeground(MUTED);
            pathTitle.setFont(new Font("Segoe UI", Font.BOLD, 10));
            pathLabel.setForeground(ACCENT);
            pathLabel.setFont(new Font("Segoe UI", Font.BOLD, 14));
            pathBar.add(pathTitle, BorderLayout.WEST);
            pathBar.add(pathLabel, BorderLayout.EAST);
            tableCard.add(pathBar, BorderLayout.NORTH);

            styleTable(filesTable);
            filesTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            filesTable.getColumnModel().getColumn(0).setMaxWidth(40);
            filesTable.getColumnModel().getColumn(0).setMinWidth(40);
            filesTable.setDefaultRenderer(Object.class, new FileCellRenderer());
            filesTable.addMouseListener(new MouseAdapter() {
                @Override public void mouseClicked(MouseEvent e) {
                    if (e.getClickCount() == 2) openSelected();
                }
            });

            JScrollPane scroll = new JScrollPane(filesTable);
            scroll.setBorder(BorderFactory.createEmptyBorder());
            scroll.getViewport().setBackground(CARD);
            tableCard.add(scroll, BorderLayout.CENTER);

            JLabel hint = new JLabel("  Double-cliquez sur un dossier pour l'ouvrir  ·  Sélectionnez une ligne pour les actions");
            hint.setForeground(MUTED);
            hint.setFont(new Font("Segoe UI", Font.PLAIN, 11));
            tableCard.add(hint, BorderLayout.SOUTH);

            page.add(tableCard, BorderLayout.CENTER);
            return page;
        }

        // ──────────────────────────────────────────────────────────
        // Page nœuds
        // ──────────────────────────────────────────────────────────
        private JPanel buildNodesPage() {
            JPanel page = pagePanel();
            page.add(sectionTitle("Nœuds de stockage", "Surveillance en direct de la santé et de la capacité"), BorderLayout.NORTH);

            JPanel panel = roundedCard();
            panel.setLayout(new BorderLayout(0, 14));
            styleTable(nodesPageTable);
            nodesPageTable.setDefaultRenderer(Object.class, new NodeCellRenderer());
            JScrollPane scroll = new JScrollPane(nodesPageTable);
            scroll.setBorder(BorderFactory.createEmptyBorder());
            scroll.getViewport().setBackground(CARD);
            panel.add(scroll, BorderLayout.CENTER);

            JButton refresh = primaryButton("↻  Actualiser l'état", true);
            refresh.addActionListener(e -> refreshDashboard(true));
            JPanel south = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
            south.setOpaque(false);
            south.add(refresh);
            panel.add(south, BorderLayout.SOUTH);

            page.add(panel, BorderLayout.CENTER);
            return page;
        }

        // ──────────────────────────────────────────────────────────
        // Composants UI réutilisables
        // ──────────────────────────────────────────────────────────
        private JPanel pagePanel() {
            JPanel p = new JPanel(new BorderLayout(0, 18));
            p.setBackground(BG);
            p.setBorder(new EmptyBorder(22, 26, 20, 26));
            return p;
        }

        private JPanel sectionTitle(String title, String subtitle) {
            JPanel p = new JPanel();
            p.setOpaque(false);
            p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
            JLabel t = new JLabel(title);
            t.setFont(new Font("Segoe UI", Font.BOLD, 18));
            t.setForeground(TEXT);
            JLabel s = new JLabel(subtitle);
            s.setFont(new Font("Segoe UI", Font.PLAIN, 12));
            s.setForeground(MUTED);
            p.add(t);
            p.add(Box.createVerticalStrut(3));
            p.add(s);
            return p;
        }

        private JPanel metricCard(String title, JLabel value, String description, Color accent, String emoji) {
            JPanel card = new RoundedPanel(14, CARD);
            card.setLayout(new BorderLayout(12, 0));
            card.setBorder(new EmptyBorder(18, 18, 18, 18));

            // Left accent bar
            JPanel accentBar = new JPanel() {
                @Override protected void paintComponent(Graphics g) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g2.setColor(accent);
                    g2.fillRoundRect(0, 4, 4, getHeight() - 8, 4, 4);
                    g2.dispose();
                }
            };
            accentBar.setPreferredSize(new Dimension(8, 0));
            accentBar.setOpaque(false);
            card.add(accentBar, BorderLayout.WEST);

            JPanel body = new JPanel();
            body.setOpaque(false);
            body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));

            JLabel t = new JLabel(title.toUpperCase(Locale.ROOT));
            t.setForeground(MUTED);
            t.setFont(new Font("Segoe UI", Font.BOLD, 11));
            value.setForeground(TEXT);
            value.setFont(new Font("Segoe UI", Font.BOLD, 26));
            JLabel d = new JLabel(description);
            d.setForeground(MUTED);
            d.setFont(new Font("Segoe UI", Font.PLAIN, 11));

            body.add(t);
            body.add(Box.createVerticalStrut(10));
            body.add(value);
            body.add(Box.createVerticalStrut(4));
            body.add(d);
            card.add(body, BorderLayout.CENTER);

            // Soft hover
            card.addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) {
                    card.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                    ((RoundedPanel) card).setFill(new Color(248, 250, 252));
                    card.repaint();
                }
                @Override public void mouseExited(MouseEvent e) {
                    ((RoundedPanel) card).setFill(CARD);
                    card.repaint();
                }
            });
            return card;
        }

        private JPanel roundedCard() {
            JPanel p = new RoundedPanel(14, CARD);
            p.setBorder(new EmptyBorder(18, 18, 18, 18));
            return p;
        }

        private JButton primaryButton(String text, boolean primary) {
            JButton b = new JButton(text) {
                @Override protected void paintComponent(Graphics g) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    boolean hover = getModel().isRollover();
                    boolean press = getModel().isPressed();
                    Color bg;
                    if (primary) {
                        bg = press ? ACCENT_HOVER.darker() : (hover ? ACCENT_HOVER : ACCENT);
                    } else {
                        bg = press ? new Color(226, 232, 240) : (hover ? new Color(241, 245, 249) : new Color(248, 250, 252));
                    }
                    g2.setColor(bg);
                    g2.fillRoundRect(0, 0, getWidth(), getHeight(), 10, 10);
                    if (!primary) {
                        g2.setColor(BORDER);
                        g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 10, 10);
                    }
                    g2.dispose();
                    super.paintComponent(g);
                }
            };
            b.setFont(new Font("Segoe UI", Font.BOLD, 12));
            b.setFocusPainted(false);
            b.setContentAreaFilled(false);
            b.setBorderPainted(false);
            b.setOpaque(false);
            b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            b.setBorder(new EmptyBorder(9, 14, 9, 14));
            b.setForeground(primary ? Color.WHITE : TEXT);
            return b;
        }

        private JButton dangerButton(String text) {
            JButton b = primaryButton(text, false);
            b.setForeground(RED);
            return b;
        }

        private void styleTable(JTable table) {
            table.setFont(new Font("Segoe UI", Font.PLAIN, 13));
            table.setForeground(TEXT);
            table.setRowHeight(40);
            table.setShowVerticalLines(false);
            table.setShowHorizontalLines(true);
            table.setGridColor(new Color(241, 245, 249));
            table.setSelectionBackground(TABLE_SEL);
            table.setSelectionForeground(TEXT);
            table.setIntercellSpacing(new Dimension(0, 0));
            table.getTableHeader().setFont(new Font("Segoe UI", Font.BOLD, 11));
            table.getTableHeader().setForeground(MUTED);
            table.getTableHeader().setBackground(new Color(248, 250, 252));
            table.getTableHeader().setPreferredSize(new Dimension(0, 38));
            table.getTableHeader().setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, BORDER));
            table.setFillsViewportHeight(true);
        }

        // ──────────────────────────────────────────────────────────
        // Logique métier (inchangée)
        // ──────────────────────────────────────────────────────────
        private void refreshAll() {
            refreshDashboard(true);
            refreshFiles();
        }

        private void refreshDashboard(boolean force) {
            runTask("Actualisation du cluster…", () -> client.status(), status -> {
                filesValue.setText(String.valueOf(status.getFileCount()));
                blocksValue.setText(String.valueOf(status.getBlockCount()));
                sizeValue.setText(formatBytes(status.getLogicalBytes()));
                int bad = status.getLostBlocks() + status.getUnderReplicatedBlocks();
                healthValue.setText(bad == 0 ? "Sain" : bad + " alerte(s)");
                healthValue.setForeground(bad == 0 ? GREEN : AMBER);

                fillNodes(nodesModel, status.getNodes());
                fillNodes(nodesPageModel, status.getNodes());

                long alive = status.getNodes().stream().filter(NodeInfo::isAlive).count();
                long used = status.getNodes().stream().mapToLong(NodeInfo::getUsedBytes).sum();
                long capacity = status.getNodes().stream().mapToLong(NodeInfo::getCapacityBytes).sum();
                nodeSummary.setText(alive + " / " + status.getNodes().size() + " nœuds actifs  ·  "
                        + formatBytes(used) + " utilisés sur " + formatBytes(capacity)
                        + (status.getLostBlocks() > 0 ? "  ·  " + status.getLostBlocks() + " bloc(s) perdu(s)" : ""));
                connectionDot.setForeground(GREEN);
                connectionLabel.setText("Connecté");
                connectionLabel.setForeground(GREEN);
                statusMessage.setText("Dernière actualisation · " + new SimpleDateFormat("HH:mm:ss").format(new Date()));
            });
        }

        private void fillNodes(DefaultTableModel model, List<NodeInfo> nodes) {
            model.setRowCount(0);
            for (NodeInfo n : nodes) {
                double pct = n.getCapacityBytes() == 0 ? 0
                        : (100.0 * n.getUsedBytes() / n.getCapacityBytes());
                model.addRow(new Object[]{
                        n.getNodeId(),
                        n.isAlive() ? "EN LIGNE" : "HORS LIGNE",
                        n.address(),
                        n.getBlockCount(),
                        String.format(Locale.FRANCE, "%.1f %%", pct),
                        formatBytes(n.getCapacityBytes())
                });
            }
        }

        private void refreshFiles() {
            runTask("Chargement de " + currentPath + "…", () -> client.list(currentPath), list -> {
                filesModel.setRowCount(0);
                pathLabel.setText(currentPath);
                for (FileInfo f : list) {
                    String type = f.isDirectory() ? "Dossier" : "Fichier";
                    String size = f.isDirectory() ? "—" : formatBytes(f.getSize());
                    String created = new SimpleDateFormat("dd/MM/yyyy HH:mm").format(new Date(f.getCreatedAt()));
                    filesModel.addRow(new Object[]{
                            f.isDirectory() ? "📁" : "📄",
                            f.getName(),
                            type,
                            size,
                            f.getOwner(),
                            f.isDirectory() ? "—" : String.valueOf(f.getReplication()),
                            created
                    });
                }
                statusMessage.setText(list.size() + " élément(s) dans " + currentPath);
            });
        }

        private void navigateParent() {
            if ("/".equals(currentPath)) return;
            int i = currentPath.lastIndexOf('/');
            currentPath = (i <= 0) ? "/" : currentPath.substring(0, i);
            refreshFiles();
        }

        private void openSelected() {
            FileInfo f = selectedFile();
            if (f == null || !f.isDirectory()) return;
            currentPath = f.getPath();
            refreshFiles();
        }

        private FileInfo selectedFile() {
            int row = filesTable.getSelectedRow();
            if (row < 0) return null;
            String name = (String) filesModel.getValueAt(row, 1);
            String full = currentPath.equals("/") ? "/" + name : currentPath + "/" + name;
            try {
                return client.stat(full);
            } catch (Exception ex) {
                showError(ex);
                return null;
            }
        }

        private void uploadFile() {
            JFileChooser chooser = new JFileChooser();
            chooser.setDialogTitle("Choisir un fichier à envoyer");
            if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
            Path local = chooser.getSelectedFile().toPath();
            String remoteName = local.getFileName().toString();
            String remote = currentPath.equals("/") ? "/" + remoteName : currentPath + "/" + remoteName;

            String repStr = JOptionPane.showInputDialog(this, "Facteur de réplication (1-5) :", "3");
            if (repStr == null) return;
            int rep;
            try { rep = Integer.parseInt(repStr.trim()); }
            catch (NumberFormatException e) { showError(new Exception("Nombre invalide")); return; }

            progress.setVisible(true);
            progress.setValue(0);
            statusMessage.setText("Envoi de " + remoteName + "…");

            runTask("Envoi…", () -> {
                client.upload(local, remote, rep, new ProgressListener() {
                    @Override public void onProgress(long done, long total) {
                        int pct = total == 0 ? 0 : (int) (100 * done / total);
                        SwingUtilities.invokeLater(() -> {
                            progress.setValue(pct);
                            statusMessage.setText("Envoi · " + pct + " %");
                        });
                    }
                });
                return true;
            }, ok -> {
                progress.setVisible(false);
                statusMessage.setText("Fichier envoyé avec succès");
                refreshFiles();
                refreshDashboard(true);
            });
        }

        private void downloadSelected() {
            FileInfo f = selectedFile();
            if (f == null || f.isDirectory()) return;
            JFileChooser chooser = new JFileChooser();
            chooser.setDialogTitle("Enregistrer sous");
            chooser.setSelectedFile(new java.io.File(f.getName()));
            if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
            Path local = chooser.getSelectedFile().toPath();

            progress.setVisible(true);
            progress.setValue(0);
            statusMessage.setText("Téléchargement de " + f.getName() + "…");

            runTask("Téléchargement…", () -> {
                client.download(f.getPath(), local, new ProgressListener() {
                    @Override public void onProgress(long done, long total) {
                        int pct = total == 0 ? 0 : (int) (100 * done / total);
                        SwingUtilities.invokeLater(() -> {
                            progress.setValue(pct);
                            statusMessage.setText("Téléchargement · " + pct + " %");
                        });
                    }
                });
                return true;
            }, ok -> {
                progress.setVisible(false);
                statusMessage.setText("Téléchargement terminé");
            });
        }

        private void createDirectory() {
            String name = JOptionPane.showInputDialog(this, "Nom du nouveau dossier :");
            if (name == null || name.isBlank()) return;
            String full = currentPath.equals("/") ? "/" + name.trim() : currentPath + "/" + name.trim();
            runTask("Création…", () -> { client.mkdir(full); return true; },
                    ok -> { statusMessage.setText("Dossier créé"); refreshFiles(); });
        }

        private void deleteSelected() {
            FileInfo f = selectedFile();
            if (f == null) return;
            int conf = JOptionPane.showConfirmDialog(this,
                    "Supprimer définitivement « " + f.getName() + " » ?",
                    "Confirmation", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
            if (conf != JOptionPane.YES_OPTION) return;
            runTask("Suppression…", () -> { client.delete(f.getPath()); return true; },
                    ok -> { statusMessage.setText("Élément supprimé"); refreshFiles(); refreshDashboard(true); });
        }

        private void showDetails() {
            FileInfo f = selectedFile();
            if (f == null) return;
            StringBuilder text = new StringBuilder();
            text.append("Chemin       : ").append(f.getPath()).append('\n');
            text.append("Type         : ").append(f.isDirectory() ? "Dossier" : "Fichier").append('\n');
            text.append("Propriétaire : ").append(f.getOwner()).append('\n');
            text.append("Taille       : ").append(formatBytes(f.getSize())).append('\n');
            text.append("Réplication  : ").append(f.getReplication()).append('\n');
            text.append("Lecteurs     : ").append(f.getReaders().isEmpty() ? "Propriétaire seul" : f.getReaders()).append('\n');
            if (!f.isDirectory()) {
                text.append("\n── Blocs ──────────────────────────────\n");
                f.getBlocks().forEach(b -> text.append("• #").append(b.getIndex())
                        .append("  ").append(formatBytes(b.getSize()))
                        .append("  SHA-256 ").append(b.getChecksum() == null ? "?" : b.getChecksum())
                        .append("\n  Répliques : ").append(b.getLocations()).append('\n'));
            }
            JTextArea area = new JTextArea(text.toString(), 18, 62);
            area.setEditable(false);
            area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
            area.setBackground(new Color(248, 250, 252));
            area.setBorder(new EmptyBorder(10, 12, 10, 12));
            JOptionPane.showMessageDialog(this, new JScrollPane(area),
                    "Détails · " + f.getName(), JOptionPane.INFORMATION_MESSAGE);
        }

        private void shareSelected() {
            FileInfo f = selectedFile();
            if (f == null || f.isDirectory()) return;
            String target = JOptionPane.showInputDialog(this,
                    "Utilisateur à autoriser (utilise * pour tous) :");
            if (target == null || target.isBlank()) return;
            runTask("Mise à jour des droits…", () -> {
                client.share(f.getPath(), target.trim());
                return true;
            }, ok -> {
                statusMessage.setText("Accès accordé à « " + target.trim() + " »");
                refreshFiles();
            });
        }

        private void showError(Exception ex) {
            String message = ex.getMessage() == null ? ex.toString() : ex.getMessage();
            JOptionPane.showMessageDialog(this, message, "Erreur", JOptionPane.ERROR_MESSAGE);
            statusMessage.setText("Erreur · " + message);
        }

        private void shutdown() {
            refreshTimer.stop();
            pulseTimer.stop();
            client.close();
            dispose();
        }

        private <T> void runTask(String msg, Task<T> task, Consumer<T> onSuccess) {
            statusMessage.setText(msg);
            new SwingWorker<T, Void>() {
                @Override protected T doInBackground() throws Exception {
                    return task.run();
                }
                @Override protected void done() {
                    try {
                        onSuccess.accept(get());
                    } catch (Exception ex) {
                        Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                        connectionDot.setForeground(RED);
                        connectionLabel.setText("Déconnecté");
                        connectionLabel.setForeground(RED);
                        showError(cause instanceof Exception ? (Exception) cause : new Exception(cause));
                    }
                }
            }.execute();
        }
    }

    // ──────────────────────────────────────────────────────────────
    // Renderers personnalisés
    // ──────────────────────────────────────────────────────────────
    private static final class FileCellRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value,
                                                       boolean isSelected, boolean hasFocus, int row, int column) {
            super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
            setBorder(new EmptyBorder(0, 10, 0, 6));
            setFont(new Font("Segoe UI", Font.PLAIN, 13));

            if (!isSelected) {
                setBackground(row % 2 == 0 ? CARD : TABLE_HOVER);
            }

            // Colonne Type → badge
            if (column == 2 && value != null) {
                String v = value.toString();
                if ("Dossier".equals(v)) {
                    setForeground(new Color(37, 99, 235));
                    setFont(new Font("Segoe UI", Font.BOLD, 12));
                } else {
                    setForeground(MUTED);
                }
            } else if (column == 1) {
                setFont(new Font("Segoe UI", Font.BOLD, 13));
                setForeground(TEXT);
            } else {
                setForeground(TEXT);
            }
            return this;
        }
    }

    private static final class NodeCellRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value,
                                                       boolean isSelected, boolean hasFocus, int row, int column) {
            super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
            setBorder(new EmptyBorder(0, 10, 0, 6));
            setFont(new Font("Segoe UI", Font.PLAIN, 13));

            if (!isSelected) {
                setBackground(row % 2 == 0 ? CARD : TABLE_HOVER);
            }

            if (column == 1 && value != null) { // État
                String v = value.toString();
                if ("EN LIGNE".equals(v)) {
                    setForeground(GREEN);
                    setFont(new Font("Segoe UI", Font.BOLD, 12));
                    setText("●  EN LIGNE");
                } else {
                    setForeground(RED);
                    setFont(new Font("Segoe UI", Font.BOLD, 12));
                    setText("●  HORS LIGNE");
                }
            } else if (column == 4 && value != null) { // Utilisation %
                try {
                    double pct = Double.parseDouble(value.toString().replace(" %", "").replace(',', '.'));
                    if (pct > 85) setForeground(RED);
                    else if (pct > 65) setForeground(AMBER);
                    else setForeground(GREEN);
                    setFont(new Font("Segoe UI", Font.BOLD, 12));
                } catch (NumberFormatException ignored) {}
            } else {
                setForeground(TEXT);
            }
            return this;
        }
    }

    // ──────────────────────────────────────────────────────────────
    // Utilitaires graphiques
    // ──────────────────────────────────────────────────────────────
    private static final class RoundedPanel extends JPanel {
        private final int radius;
        private Color fill;

        RoundedPanel(int radius, Color fill) {
            this.radius = radius;
            this.fill = fill;
            setOpaque(false);
        }

        void setFill(Color c) { this.fill = c; }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            // Soft shadow
            g2.setColor(new Color(15, 23, 42, 18));
            g2.fill(new RoundRectangle2D.Float(2, 3, getWidth() - 4, getHeight() - 3, radius, radius));
            g2.setColor(fill);
            g2.fill(new RoundRectangle2D.Float(0, 0, getWidth() - 2, getHeight() - 3, radius, radius));
            g2.setColor(BORDER);
            g2.draw(new RoundRectangle2D.Float(0.5f, 0.5f, getWidth() - 3, getHeight() - 4, radius, radius));
            g2.dispose();
            super.paintComponent(g);
        }
    }

    private static final class CircleIcon implements Icon {
        private final Color color;
        private final int size;

        CircleIcon(Color color, int size) {
            this.color = color;
            this.size = size;
        }

        @Override public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(color);
            g2.fillOval(x, y + 2, size, size);
            g2.dispose();
        }

        @Override public int getIconWidth() { return size; }
        @Override public int getIconHeight() { return size; }
    }

    @FunctionalInterface
    private interface Task<T> { T run() throws Exception; }

    private static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " o";
        double value = bytes;
        String[] units = {"o", "Ko", "Mo", "Go", "To"};
        int unit = 0;
        while (value >= 1024 && unit < units.length - 1) {
            value /= 1024;
            unit++;
        }
        return String.format(Locale.FRANCE, "%.2f %s", value, units[unit]);
    }
}
