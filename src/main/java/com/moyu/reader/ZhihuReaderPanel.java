package com.moyu.reader;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.wm.ToolWindow;

import javax.imageio.ImageIO;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.ScrollPaneConstants;
import javax.swing.JSplitPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.JViewport;
import javax.swing.ListCellRenderer;
import javax.swing.SwingUtilities;
import javax.swing.ImageIcon;
import javax.swing.event.ListSelectionEvent;
import javax.swing.text.BadLocationException;
import javax.swing.JPopupMenu;
import javax.swing.JMenuItem;
import javax.swing.JProgressBar;
import javax.swing.Timer;
import java.awt.BorderLayout;
import java.awt.Toolkit;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.StringSelection;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Insets;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 原生 Swing 阅读界面：左侧内容列表，右侧按段落渲染的文档视图。
 *
 * <p>没有 JCEF、没有 WebView、没有 HTML 页面容器——正文被拆成文字块和图片块，
 * 用 JLabel / JLabel(ImageIcon) 逐块拼出来，所以看起来像 IDE 里的文档或日志，
 * 而不是一个塞进侧边栏的网页。</p>
 */
public final class ZhihuReaderPanel extends JPanel implements Disposable {

    private final Project project;
    private final ToolWindow toolWindow;
    private final ZhihuSettings settings = ZhihuSettings.getInstance();

    private final DefaultListModel<ZhihuItem> listModel = new DefaultListModel<ZhihuItem>();
    private final JList<ZhihuItem> list = new JList<ZhihuItem>(listModel);
    private final JPanel doc = new JPanel();
    private final JScrollPane docScroll;
    /** 正文标题：用原生 JTextArea 折行，长标题在窄面板里也能完整显示（JLabel 单行会撑大最小宽度）。 */
    private final JTextArea titleLabel = new JTextArea();
    private JPanel titleHead;
    private final JLabel statusLabel = new JLabel(" ");
    private final JLabel countLabel = new JLabel(" ");

    private final JButton hotButton = small("热榜");
    private final JButton recommendButton = small("推荐");
    private final JButton refreshButton = small("刷新");
    private final JButton modeButton = small("");
    private final JButton cookieButton = small("Cookie");
    private final JButton bossKeyButton = small("快捷键");
    private final JButton helpButton = small("说明");
    private final JButton historyButton = small("最近浏览");
    /** 只折叠上方按钮行 + 搜索栏，不隐藏整个窗口（那由快捷键 / 老板键负责） */
    private final JButton collapseButton = small("收起工具栏");
    private final JButton expandButton = small("展开工具栏 ▾");
    /** 窗口太小、按钮行被裁掉时自动出现的溢出按钮：点开菜单可用全部功能 */
    private final JButton moreButton = small("更多 ▾");
    private final JButton moreFeedButton = small("加载更多");
    private final JButton prevAnswerButton = small("上一页");
    private final JButton moreAnswerButton = small("加载更多回答");
    private final JButton sortButton = small("");
    private final JButton openBrowserButton = small("用浏览器打开");
    /** 在当前打开的问题里写回答：点一下跳到知乎网页的回答编辑框（插件内写不了，只能跳网页） */
    private final JButton writeAnswerButton = small("写回答");
    private final JTextField searchField = new JTextField(12);
    private final JComboBox<String> scopeCombo = new JComboBox<String>(new String[]{"全部", "用户"});
    private final JButton searchButton = small("搜索");
    private final JLabel collapsedTitleLabel = new JLabel("工具栏已折叠");

    /** 工具栏容器：在「完整按钮区」和「折叠后的一行」之间切换 */
    private JPanel toolbarHost;
    private JPanel expandedBar;
    private JPanel collapsedBar;

    private final List<ZhihuItem> feedItems = new ArrayList<ZhihuItem>();
    private final List<ZhihuItem> answers = new ArrayList<ZhihuItem>();
    /** 窗口宽度变化会重排正文，缓存已下载图片避免重复请求；LRU 上限防止长期挂机内存膨胀 */
    private final Map<String, ImageIcon> imageCache = Collections.synchronizedMap(
            new LinkedHashMap<String, ImageIcon>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, ImageIcon> eldest) {
                    return size() > ZhihuConst.MAX_CACHED_IMAGES;
                }
            });
    /** 静态图 / 头像 / 表情共用的有上限并发池；动图单独一条，不阻塞小图 */
    private final ExecutorService imagePool = Executors.newFixedThreadPool(
            ZhihuConst.IMAGE_CONCURRENCY, daemonFactory("zhihu-reader-image"));
    private final ExecutorService gifPool = Executors.newSingleThreadExecutor(
            daemonFactory("zhihu-reader-gif"));

    private static ThreadFactory daemonFactory(final String name) {
        return new ThreadFactory() {
            private final AtomicInteger n = new AtomicInteger();
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, name + "-" + n.incrementAndGet());
                t.setDaemon(true);
                return t;
            }
        };
    }
    private String feedNext = "";
    private String answerNext = "";
    /** 已通过接口成功展示的回答条数（不含置顶），用作「加载更多回答」的翻页 offset */
    private int answerLoaded = 0;
    /** 是否已经拉过当前问题的首屏回答，防止重复请求 */
    private boolean answerFirstLoaded;
    /** 后台分页线程与 EDT 都会读写，必须可见 */
    private volatile boolean answerLoading;
    /** 只在「换了内容」时把正文滚回顶部；加载更多 / 切图片模式 / 展开评论保持阅读位置 */
    private boolean scrollToTopOnRender;
    /** renderDoc() 拆掉旧组件前记下的滚动比例，finishDoc() 布局完成后按比例恢复 */
    private double pendingScrollFrac = -1;
    /** 点「展开全文 / 收起该回答」时按按钮自身位置锚定，避免内容变长后视觉跳动 */
    private String pendingAnchorName = "";
    private int pendingAnchorY;
    private int pendingAnchorScroll;
    private String currentQuestionId = "";
    private String currentTitle = "";
    private boolean viewingQuestion;
    /** 左侧列表（热榜 / 推荐 / 搜索 / 最近浏览）的请求代次 */
    private volatile int requestSeq;
    /**
     * 右侧正文（回答 / 文章 / 用户主页回答）的请求代次。
     *
     * <p>以前两类请求共用一个序号：启动时先 loadFeed() 再续读 openQuestion()，
     * 后者拉回答时 ++requestSeq，把还在飞的列表回调判成过期直接丢掉——
     * 表现就是首次进入右侧有内容、左侧列表一直空白，点一下栏目才出来。</p>
     */
    private volatile int docSeq;
    /** 文章全文最近一次加载失败：在正文里显示一个就地「重新加载全文」入口 */
    private volatile boolean articleLoadFailed;
    volatile boolean disposed;
    private int lastWidth = -1;
    /** 进程内当前激活的面板实例：老板键式的快捷键 action 通过它来执行切换图片。 */
    private static volatile ZhihuReaderPanel activePanel;

    /** 供老板键式 action 取当前面板实例；没有则返回 null。 */
    static ZhihuReaderPanel currentPanel() {
        return activePanel;
    }

    /** 设置页「应用」后即时让正在显示的面板重渲染，反映新的字号 / 折叠 / 上限 / 档位。 */
    static void rerenderActive() {
        ZhihuReaderPanel p = activePanel;
        if (p != null && !p.disposed) {
            p.renderedAnswerCount = 0;
            p.renderKeepingScroll();
        }
    }

    /** 搜索态：true 时左侧列表是搜索结果，「加载更多」追搜索分页 */
    private boolean searching;
    private String searchNext = "";
    private String searchQuery = "";
    private String searchScope = "general";

    /** 用户主页态：true 时右侧展示某用户的回答列表 */
    private boolean viewingUser;
    private String currentUserToken = "";
    private String userIntro = "";
    /** 用户主页分页：当前页起始 offset（0/20/40…）、是否还有下一页、账号回答总数 */
    private int userAnswerOffset;
    private boolean userAnswerHasMore;
    private long userAnswerTotal;

    /** 历史视图：true 时左侧列表显示「当前知乎账号」的浏览记录（来自 /recent-viewed 接口） */
    private boolean historyMode;
    /** 账号浏览记录的下一页地址（我们自己按 offset 构造的同源 URL） */
    private String historyNext = "";
    private volatile boolean historyLoading;
    /** 最近一次历史请求的序号：只有它自己的回调有权重置 historyLoading */
    private int historySeq;
    /** 已手动展开全文的回答 key（answerId，无 id 时用序号） */
    private final Set<String> expandedAnswers = new HashSet<String>();

    /** 评论区：answerId -> 评论列表 / 是否展开 / 下一页 token */
    private final Map<String, List<ZhihuComment>> commentCache = new ConcurrentHashMap<String, List<ZhihuComment>>();
    /** 本次重渲染还剩几张评论附图可以下载（每次 renderDoc 重置） */
    private int commentImageBudget = ZhihuConst.MAX_COMMENT_IMAGES;
    private final Set<String> commentOpen = new HashSet<String>();
    private final Map<String, String> commentNext = new HashMap<String, String>();
    /** 正在加载评论的 answerId。按 id 独立记录，且不与正文加载共用 requestSeq——
     *  否则用户中途切栏目/排序会让评论回调被判过期、loading 标记永远没人清，之后再也展开不了评论。 */
    private final Set<String> commentLoadingIds = new HashSet<String>();

    // ---------------- 体验增强字段 ----------------
    /** 会话内「已读」标记：列表里读过的条目置灰打勾（只影响本机显示，不写任何账号数据） */
    private final Set<String> readKeys = Collections.synchronizedSet(new HashSet<String>());
    /** 列表 hover 高亮的当前行索引 */
    private int hoveredIndex = -1;
    /** 当前正文区已经渲染到第几条回答（增量追加用，避免「加载更多」全量重建） */
    private int renderedAnswerCount = 0;
    /** 增量追加时延续的「回答 N」编号计数（全量重渲染时归零） */
    private int answerNumberCounter = 0;
    /** 整篇文档剩余图片预算（每次全量/增量渲染前重置为上限，逐条回答扣减） */
    private int docImageBudget = ZhihuConst.MAX_TOTAL_IMAGES;
    /** 正文区右键菜单：复制选中 / 复制全部正文 / 全选正文 */
    private final JPopupMenu docPopup = new JPopupMenu();
    /** 加载进度（不确定模式）与取消按钮，长请求期间显示 */
    private final JProgressBar progress = new JProgressBar();
    private final JButton cancelButton = small("取消");
    /** 回到顶部：把正文区滚回最上 */
    private final JButton topButton = small("回到顶部");
    /** 列表选中防抖：连按/长按方向键只在稳定后发一次请求 */
    private final Timer selectDebounce = new Timer(ZhihuConst.SELECT_DEBOUNCE_MS, e -> commitSelect());
    private ZhihuItem pendingSelectItem;
    /** 列表短时效缓存：key -> {时间戳, 条目}，切回 Tab 秒开，过期或手动刷新则重请求 */
    private static final class CachedList {
        long time;
        List<ZhihuItem> items;
        String next;
    }
    private final Map<String, CachedList> listCache = new HashMap<String, CachedList>();
    /** 最近一次列表加载失败对应的重试动作，错误态面板上的「重试」按钮会调用它 */
    private Runnable lastListRetry;

    /**
     * 文字块仍然是 JTextArea 原生折行，只是在折好行的文字上叠加画表情小图。
     * 不回到 JLabel + HTML（Swing 老引擎会在中文折行处吞字），也不用 JTextPane
     * 换掉整条渲染链。表情图没下载好 / 下载失败，或当前是「纯文字」档时都不画，
     * [捂脸] 原文照常显示——纯文字档要的是彻底纯文本，既不发请求也不叠加小图。
     */
    private static final class EmojiTextArea extends JTextArea {
        private final List<ZhihuEmoji.Mark> marks;
        /** 由 finishDoc() 按图片档位设置：纯文字档为 false，连已缓存的表情也不画 */
        private boolean emojiEnabled = true;

        EmojiTextArea(String text) {
            super(text);
            marks = ZhihuEmoji.marks(text);
        }

        List<ZhihuEmoji.Mark> emojiMarks() {
            return marks;
        }

        void setEmojiEnabled(boolean enabled) {
            if (emojiEnabled != enabled) {
                emojiEnabled = enabled;
                repaint();
            }
        }

        void emojiLoaded(String url, ImageIcon icon) {
            if (!emojiEnabled) {
                return;
            }
            for (ZhihuEmoji.Mark m : marks) {
                if (m.url.equals(url)) {
                    m.icon = icon;
                }
            }
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (!emojiEnabled || marks.isEmpty()) {
                return;
            }
            Color cover = coverColor();
            for (ZhihuEmoji.Mark m : marks) {
                ImageIcon icon = m.icon;
                if (icon == null) {
                    continue;
                }
                try {
                    Rectangle a = modelToView(m.start);
                    Rectangle b = modelToView(m.end - 1);
                    Rectangle c = modelToView(m.end);
                    // 占位符被折到两行时不覆盖，保留文字，免得把半个表情画到行尾
                    if (a == null || b == null || a.y != b.y) {
                        continue;
                    }
                    int x = a.x;
                    int h = a.height;
                    // modelToView(pos) 给的是该字符「起始」的窄矩形，只算到 end-1 会漏掉
                    // 右方括号（实测每个表情后残留一个 ]）。用 end 位置收尾才盖得干净；
                    // 区间正好落在行尾时 end 会跳到下一行，退回按 ] 的宽度估一下。
                    int w = c != null && c.y == a.y
                            ? Math.max(6, c.x - a.x)
                            : Math.max(6, b.x + b.width - a.x + Math.max(4, h / 2));
                    Color old = g.getColor();
                    g.setColor(cover);
                    g.fillRect(x, a.y, w, h);
                    g.setColor(old);
                    int iw = icon.getIconWidth();
                    int ih = icon.getIconHeight();
                    if (iw <= 0 || ih <= 0) {
                        continue;
                    }
                    int box = Math.max(8, Math.min(h - 2, 20));
                    int dw = iw >= ih ? box : Math.max(1, box * iw / ih);
                    int dh = iw >= ih ? Math.max(1, box * ih / iw) : box;
                    g.drawImage(icon.getImage(), x + (w - dw) / 2,
                            a.y + (h - dh) / 2, dw, dh, this);
                } catch (BadLocationException ignored) {
                    // 视图还没布局好，下一帧会重画
                }
            }
        }

        /** 文本区是透明的，盖住原文字要用真正画在它下面的那层背景色。 */
        private Color coverColor() {
            Container p = getParent();
            while (p != null && !p.isOpaque()) {
                p = p.getParent();
            }
            return p != null ? p.getBackground() : getBackground();
        }
    }

    private final class ImageSlot {
        final String url;
        final JLabel label;
        /** 降档地址取不到时的原始地址（视频封面用，空串表示不需要回退） */
        final String fallback;
        /** 视频封面所在卡片：图片异步到达后要按真实高度重算，否则竖版封面被裁成横条 */
        JPanel cardHost;

        ImageSlot(String url, JLabel label) {
            this(url, label, "");
        }

        ImageSlot(String url, JLabel label, String fallback) {
            this.url = url;
            this.label = label;
            this.fallback = fallback == null ? "" : fallback;
        }
    }

    /** 答主头像：先用首字占位圆渲染，下载完成后换成圆形真头像。 */
    private final class AvatarSlot {
        final String url;
        final JLabel label;

        AvatarSlot(String url, JLabel label) {
            this.url = url;
            this.label = label;
        }
    }

    public ZhihuReaderPanel(Project project, ToolWindow toolWindow) {
        super(new BorderLayout(0, 0));
        this.project = project;
        this.toolWindow = toolWindow;
        activePanel = this;

        doc.setLayout(new BoxLayout(doc, BoxLayout.Y_AXIS));
        doc.setBackground(UIManagerColor("List.background",
                isDarkTheme() ? new Color(0x1e, 0x1e, 0x1e) : Color.WHITE));
        docScroll = new JScrollPane(doc);
        docScroll.getVerticalScrollBar().setUnitIncrement(18);
        // 正文宽度跟着窗口走，不允许出现横向滚动条
        docScroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        docScroll.setBorder(BorderFactory.createEmptyBorder());
        docScroll.getViewport().addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                int w = docScroll.getViewport().getWidth();
                if (!disposed && Math.abs(w - lastWidth) > 24 && !answers.isEmpty()) {
                    lastWidth = w;
                    renderDoc();
                }
            }
        });

        JPanel leftPane = buildLeft();
        JPanel rightPane = buildRight();
        final JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, leftPane, rightPane);
        split.setResizeWeight(0.34);
        split.setBorder(BorderFactory.createEmptyBorder());
        // JSplitPane 拖动范围受两侧 minimumSize 限制。右侧标题/按钮行原来报出的最小宽度
        // 接近 900px（比整个面板还宽），divider 被顶在约 1/4 处再也拖不动。
        // 这里显式给两侧一个很小的下限，让分隔条能真正从最左拖到最右。
        leftPane.setMinimumSize(new Dimension(80, 0));
        rightPane.setMinimumSize(new Dimension(120, 0));
        // 旧版写死 290px：窗口一宽，列表就成了窄条，正文区剩一大片空白。
        // 改成按比例分配，并在窗口真正可见后再设一次（未布局时比例设置不生效）。
        SwingUtilities.invokeLater(() -> split.setDividerLocation(0.34));

        add(buildToolbar(), BorderLayout.NORTH);
        add(split, BorderLayout.CENTER);
        JPanel south = new JPanel(new BorderLayout());
        south.setBorder(BorderFactory.createEmptyBorder(3, 8, 3, 8));
        south.add(statusLabel, BorderLayout.CENTER);
        JPanel southEast = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        southEast.setOpaque(false);
        progress.setIndeterminate(true);
        progress.setPreferredSize(new Dimension(90, 12));
        progress.setVisible(false);
        cancelButton.setVisible(false);
        southEast.add(progress);
        southEast.add(cancelButton);
        south.add(southEast, BorderLayout.EAST);
        add(south, BorderLayout.SOUTH);

        wire();
        setupEnhancements();
        syncButtons();
        showWelcome();
        // 按用户设置的老板键动态注册全局快捷键（再点「老板键」按钮也能改）
        BossKeyUtil.apply(settings.getBossKey());
        // 同时注册「一键切换显示/隐藏图片」快捷键
        BossKeyUtil.applyTo(ZhihuConst.IMAGE_TOGGLE_ACTION_ID, settings.getImageToggleKey());
        if (api().hasCookie()) {
            loadFeed(true);
            // 重启续读：若上次关掉时在看某个普通问题，自动恢复（文章/视频不自动恢复，避免误触）
            if (settings.getResumeQuestionId().length() > 0) {
                final String rid = settings.getResumeQuestionId();
                final String rtitle = settings.getResumeQuestionTitle();
                edt(() -> {
                    if (!disposed) {
                        openQuestion(rid, rtitle);
                    }
                });
            }
        }
    }

    // ---------------- 界面构建 ----------------

    private JPanel buildToolbar() {
        // 第一行：栏目 + 最近浏览 + 刷新 + 收起工具栏；第二行：Cookie / 快捷键 / 当前档位 / 说明。
        // 每行都用 FlowLayout，窗口变窄时自动换行，不会被裁掉。
        expandedBar = new JPanel();
        expandedBar.setLayout(new BoxLayout(expandedBar, BoxLayout.Y_AXIS));
        expandedBar.setBorder(BorderFactory.createEmptyBorder(4, 4, 2, 4));
        expandedBar.add(row(hotButton, recommendButton, historyButton, refreshButton, collapseButton, moreButton));
        expandedBar.add(row(cookieButton, bossKeyButton, modeButton, helpButton));

        // 搜索行：范围 + 输入框 + 搜索按钮，同样用 FlowLayout 自动换行，避免窄窗口下按钮被裁切
        JPanel searchRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 3, 1));
        searchRow.setBorder(BorderFactory.createEmptyBorder(2, 2, 2, 2));
        searchRow.add(scopeCombo);
        searchRow.add(searchField);
        searchRow.add(searchButton);
        // 搜索框给定合理首选宽度；窗口不够宽时整行自动换行，不会把右侧按钮挤出可视区
        searchField.setColumns(20);
        expandedBar.add(searchRow);

        collapseButton.setToolTipText("只隐藏上方按钮行和搜索栏，正文照常可读；隐藏整个窗口请用快捷键（老板键）");
        expandButton.setToolTipText("重新显示按钮行和搜索栏");
        bossKeyButton.setToolTipText("自定义快捷键：隐藏/呼出窗口（老板键）、一键切换图片档位");
        refreshButton.setToolTipText("刷新当前列表：最近浏览页刷新最近浏览、搜索页重新搜索、否则刷新热榜/推荐");
        historyButton.setToolTipText("查看当前知乎账号的最近浏览记录（与网页「最近浏览」一致），每次点击都重新拉取最新；返回热榜 / 推荐请点对应栏目按钮");
        // 溢出提示：窗口太矮/太窄时按钮行会被裁掉。监听工具栏尺寸变化，
        // 一旦「需要的首选高度」超过「实际高度」（说明有整行按钮被挡住），
        // 第一行末尾的「更多 ▾」按钮自动出现，点开菜单可用全部功能。
        moreButton.setVisible(false);
        moreButton.setToolTipText("窗口太小，部分按钮被挡住了：点这里打开全部功能菜单");
        ComponentAdapter clipWatcher = new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent e) { scheduleClipCheck(); }
            @Override public void componentShown(ComponentEvent e) { scheduleClipCheck(); }
        };
        expandedBar.addComponentListener(clipWatcher);

        collapsedTitleLabel.setFont(collapsedTitleLabel.getFont().deriveFont(Font.PLAIN, 11f));
        collapsedTitleLabel.setForeground(UIManagerColor("Label.disabledForeground", Color.GRAY));
        collapsedBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 3));
        collapsedBar.setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 4));
        collapsedBar.add(collapsedTitleLabel);
        collapsedBar.add(expandButton);

        toolbarHost = new JPanel(new BorderLayout());
        applyToolbarCollapsed(settings.isToolbarCollapsed());
        return toolbarHost;
    }

    /** 折叠 / 展开顶部区域：只换掉 NORTH 里的组件，正文和列表完全不动。状态会记住。 */
    private void applyToolbarCollapsed(boolean collapsed) {
        settings.setToolbarCollapsed(collapsed);
        if (toolbarHost == null) {
            return;
        }
        toolbarHost.removeAll();
        toolbarHost.add(collapsed ? collapsedBar : expandedBar, BorderLayout.CENTER);
        toolbarHost.revalidate();
        toolbarHost.repaint();
        scheduleClipCheck();
    }

    /** 布局稳定后再检查一次是否有按钮行被裁掉（避免拿到过渡态的尺寸） */
    private void scheduleClipCheck() {
        javax.swing.SwingUtilities.invokeLater(new Runnable() {
            @Override public void run() {
                updateClipHint();
            }
        });
    }

    /**
     * 判断工具栏是否被窗口裁切：FlowLayout 会把放不下的按钮换行，
     * 但窗口高度不够时后面整行会被挡住（看不到也想不到）。此时亮出「更多 ▾」。
     */
    private void updateClipHint() {
        if (expandedBar == null || !expandedBar.isShowing()) {
            return;
        }
        int needed = expandedBar.getPreferredSize().height;
        int actual = expandedBar.getHeight();
        boolean clipped = actual > 0 && needed > actual + 2;
        moreButton.setVisible(clipped);
    }

    /** 「更多 ▾」弹出菜单：收拢全部工具栏入口，窗口再小也能用完整功能 */
    private void showOverflowMenu() {
        javax.swing.JPopupMenu menu = new javax.swing.JPopupMenu();
        menu.add(itemOf("热榜", hotButton));
        menu.add(itemOf("推荐", recommendButton));
        menu.add(itemOf("最近浏览", historyButton));
        menu.add(itemOf("刷新", refreshButton));
        menu.add(itemOf("收起工具栏", collapseButton));
        menu.addSeparator();
        menu.add(itemOf("Cookie 设置", cookieButton));
        menu.add(itemOf("快捷键设置", bossKeyButton));
        menu.add(itemOf("图片档位（" + modeButton.getText() + "）", modeButton));
        menu.add(itemOf("说明", helpButton));
        menu.addSeparator();
        menu.add("搜索…").addActionListener(e -> searchFromDialog());
        javax.swing.SwingUtilities.invokeLater(() -> updateClipHint());
        menu.show(moreButton, 0, moreButton.getHeight());
    }

    /** 把「点菜单项 = 点对应按钮」包装成一个 JMenuItem（复用现有监听，逻辑不分叉） */
    private javax.swing.JMenuItem itemOf(String label, JButton target) {
        javax.swing.JMenuItem it = new javax.swing.JMenuItem(label);
        it.addActionListener(e -> target.doClick());
        return it;
    }

    /** 溢出菜单里的「搜索…」：弹输入框拿关键词，走与搜索框完全相同的链路 */
    private void searchFromDialog() {
        String q = (String) JOptionPane.showInputDialog(this,
                "搜索关键词（范围：" + scopeCombo.getSelectedItem() + "）",
                "搜索", JOptionPane.PLAIN_MESSAGE, null, null, searchField.getText().trim());
        if (q == null) {
            return;
        }
        q = q.trim();
        if (q.length() == 0) {
            return;
        }
        searchField.setText(q);
        runSearch();
    }

    private JPanel buildLeft() {
        list.setCellRenderer(new ItemRenderer());
        list.setSelectionMode(javax.swing.ListSelectionModel.SINGLE_SELECTION);
        list.setBackground(UIManagerColor("List.background",
                isDarkTheme() ? new Color(0x1e, 0x1e, 0x1e) : Color.WHITE));
        JScrollPane scroll = new JScrollPane(list);
        scroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        // 列表宽度变化（拖分隔条 / 改窗口大小）后，renderer 要按新宽度重新折行。
        // JList 会缓存 cellHeight，仅 revalidate+repaint 不会重算，行高会停在旧宽度的值
        // （缩窄后标题仍按宽时的行数占位，末尾被裁掉）。先设 0 再设回 -1，
        // 触发 BasicListUI.updateLayoutState() 用新宽度重新量第一行。
        scroll.getViewport().addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                list.setFixedCellHeight(0);
                list.setFixedCellHeight(-1);
                list.revalidate();
                list.repaint();
            }
        });

        JPanel bottom = new JPanel(new BorderLayout());
        bottom.setBorder(BorderFactory.createEmptyBorder(3, 4, 3, 4));
        bottom.add(moreFeedButton, BorderLayout.CENTER);
        bottom.add(topButton, BorderLayout.EAST);

        JPanel left = new JPanel(new BorderLayout());
        left.add(scroll, BorderLayout.CENTER);
        left.add(bottom, BorderLayout.SOUTH);
        return left;
    }

    private JPanel buildRight() {
        JPanel head = new JPanel(new BorderLayout(4, 0));
        titleHead = head;
        head.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
        // 这里是标题唯一出现的位置；正文区不再重复渲染同一行标题。
        // 用原生 JTextArea 折行：JLabel 单行既有 60 字截断，又把最小宽度撑到近 900px，
        // 连带 JSplitPane 的分隔条一起被卡住。
        titleLabel.setEditable(false);
        titleLabel.setFocusable(false);
        titleLabel.setOpaque(false);
        titleLabel.setLineWrap(true);
        titleLabel.setWrapStyleWord(false);
        titleLabel.setBorder(null);
        titleLabel.setMargin(new Insets(0, 0, 0, 0));
        titleLabel.setRows(1);
        titleLabel.setFont(titleLabel.getFont().deriveFont(Font.BOLD, 14f));
        head.add(titleLabel, BorderLayout.CENTER);
        head.add(sortButton, BorderLayout.EAST);
        // 面板被拖动 / 窗口缩放后，按新的可用宽度重新折行
        head.addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                updateTitleWrap();
            }
        });
        // 不把标题的自然尺寸传给父布局（否则 JSplitPane 会因此限制 divider）。
        // 高度也置 0：标题尚未 setText 时，JTextArea 在零宽下会算出很高的最小值，不能固化下来。
        head.setMinimumSize(new Dimension(0, 0));

        JPanel bottom = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 3));
        bottom.add(prevAnswerButton);
        bottom.add(moreAnswerButton);
        bottom.add(writeAnswerButton);
        bottom.add(openBrowserButton);
        bottom.add(countLabel);

        JPanel right = new JPanel(new BorderLayout());
        right.add(head, BorderLayout.NORTH);
        right.add(docScroll, BorderLayout.CENTER);
        right.add(bottom, BorderLayout.SOUTH);
        right.setMinimumSize(new Dimension(120, 0));
        return right;
    }

    /** 标题按可用宽度原生折行；窄面板里也能看全，不靠 60 字硬截断。 */
    private void updateTitleWrap() {
        if (titleHead == null) {
            return;
        }
        Insets ins = titleHead.getInsets();
        int w = titleHead.getWidth() - ins.left - ins.right;
        if (w <= 0) {
            w = titleHead.getPreferredSize().width - ins.left - ins.right;
        }
        w -= sortButton.getPreferredSize().width + 4;
        w = Math.max(80, w);
        titleLabel.setSize(w, 4000);
        int h = titleLabel.getPreferredSize().height;
        titleLabel.setSize(w, h);
        titleLabel.setMinimumSize(new Dimension(0, h));
        titleLabel.setMaximumSize(new Dimension(Integer.MAX_VALUE, h));
        if (Math.abs(titleHead.getHeight() - (h + ins.top + ins.bottom)) > 1) {
            titleHead.revalidate();
        }
    }

    private void setTitleText(String text) {
        String safe = text == null ? "" : text;
        titleLabel.setText(safe);
        titleLabel.setToolTipText(safe);
        updateTitleWrap();
    }

    private static JPanel row(JButton... buttons) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 3, 1));
        for (JButton b : buttons) {
            p.add(b);
        }
        p.setAlignmentX(Component.LEFT_ALIGNMENT);
        return p;
    }

    private static JButton small(String text) {
        JButton b = new JButton(text);
        b.setFont(b.getFont().deriveFont(11f));
        // 键盘可达：按钮可 Tab 聚焦并用空格/回车触发（之前 setFocusable(false) 导致纯键盘无法操作）
        b.setFocusable(true);
        return b;
    }

    private void wire() {
        hotButton.addActionListener(e -> switchFeed("hot"));
        recommendButton.addActionListener(e -> switchFeed("recommend"));
        refreshButton.addActionListener(e -> {
            // 刷新「当前正在看什么」：历史页刷新历史、搜索页重搜，而不是一律跳回热榜/推荐
            if (historyMode) {
                showHistory();
            } else if (searching) {
                runSearch();
            } else {
                loadFeed(true, false);   // 显式刷新：绕过 90s 列表缓存，强制拉最新
            }
        });
        historyButton.addActionListener(e -> {
            // 点「历史」永远重新拉取最新浏览记录：已在历史页时再点一次等于刷新，
            // 刚在插件里读过的新内容会立刻排到最前面，不用再手动点「刷新」。
            // 返回热榜 / 推荐请点对应栏目按钮，语义清晰，不做「再点一下返回」的暗门
            showHistory();
        });
        collapseButton.addActionListener(e -> applyToolbarCollapsed(true));
        expandButton.addActionListener(e -> applyToolbarCollapsed(false));
        moreButton.addActionListener(e -> showOverflowMenu());
        moreFeedButton.addActionListener(e -> {
            if (historyMode) {
                loadAccountHistory(historyNext);
            } else if (searching) {
                searchMore();
            } else {
                loadFeed(false);
            }
        });
        // 图文切换：只重渲染正文，按视口顶部回答锚定保持阅读位置（修复切图后跳走）
        modeButton.addActionListener(e -> toggleImages());
        prevAnswerButton.addActionListener(e -> {
            if (viewingUser && userAnswerOffset >= ZhihuConst.MEMBER_PAGE_SIZE && !answerLoading) {
                userAnswerOffset -= ZhihuConst.MEMBER_PAGE_SIZE;
                loadUserAnswerPage(userAnswerOffset);
            }
        });
        cookieButton.addActionListener(e -> showCookieDialog());
        bossKeyButton.addActionListener(e -> showBossKeyDialog());
        helpButton.addActionListener(e -> showHelp());
        sortButton.addActionListener(e -> {
            settings.setSortBy("default".equals(settings.getSortBy()) ? "created_time" : "default");
            syncButtons();
            if (viewingQuestion) {
                openQuestion(currentQuestionId, currentTitle);
            } else if (viewingUser) {
                openUser(currentUserToken, "", "");
            }
        });
        moreAnswerButton.addActionListener(e -> {
            if (viewingUser) {
                // 用户主页分页：翻到下一页（上一页由 prevAnswerButton 负责）
                if (userAnswerHasMore && !answerLoading) {
                    userAnswerOffset += ZhihuConst.MEMBER_PAGE_SIZE;
                    loadUserAnswerPage(userAnswerOffset);
                }
            } else if (viewingQuestion) {
                loadAnswers(false);
            } else if (currentQuestionId.length() > 0) {
                openQuestion(currentQuestionId, currentTitle);
            }
        });
        openBrowserButton.addActionListener(e -> openInBrowser());
        writeAnswerButton.addActionListener(e -> writeAnswer());
        searchButton.addActionListener(e -> runSearch());
        searchField.addActionListener(e -> runSearch());
        list.addListSelectionListener(this::onSelect);

        topButton.addActionListener(e -> docScroll.getVerticalScrollBar().setValue(0));
        cancelButton.addActionListener(e -> cancelActiveLoad());
        // 列表 hover 高亮当前行
        list.addMouseMotionListener(new java.awt.event.MouseMotionAdapter() {
            @Override
            public void mouseMoved(java.awt.event.MouseEvent e) {
                int idx = list.locationToIndex(e.getPoint());
                if (idx != hoveredIndex) {
                    hoveredIndex = idx;
                    list.repaint();
                }
            }
        });
        list.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseExited(java.awt.event.MouseEvent e) {
                if (hoveredIndex != -1) {
                    hoveredIndex = -1;
                    list.repaint();
                }
            }
        });
        // 正文区 ESC 取消当前加载（面板不一定有焦点，故挂在面积最大的 doc 上）
        doc.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.VK_ESCAPE) {
                    cancelActiveLoad();
                }
            }
        });
    }

    // ---------------- 体验增强方法 ----------------

    /** 初始化右键菜单、防抖定时器、正文区复制交互等。 */
    private void setupEnhancements() {
        JMenuItem copySel = new JMenuItem("复制选中内容");
        copySel.addActionListener(e -> copyDocSelection());
        JMenuItem copyAll = new JMenuItem("复制全部正文");
        copyAll.addActionListener(e -> copyDocAll());
        JMenuItem selAll = new JMenuItem("全选正文");
        selAll.addActionListener(e -> selectDocAll());
        docPopup.add(copySel);
        docPopup.add(copyAll);
        docPopup.add(selAll);
        doc.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mousePressed(java.awt.event.MouseEvent e) {
                maybeShowDocPopup(e);
            }

            @Override
            public void mouseReleased(java.awt.event.MouseEvent e) {
                maybeShowDocPopup(e);
            }
        });
        selectDebounce.setRepeats(false);
    }

    private void maybeShowDocPopup(java.awt.event.MouseEvent e) {
        if (e.isPopupTrigger()) {
            docPopup.show((Component) e.getSource(), e.getX(), e.getY());
        }
    }

    private void copyDocSelection() {
        EmojiTextArea t = focusedTextArea();
        if (t != null && t.getSelectedText() != null && t.getSelectedText().length() > 0) {
            setClipboard(t.getSelectedText());
            setStatus("已复制选中内容");
        } else {
            setStatus("当前没有选中任何文字（先拖选一段，或点「复制全部正文」）");
        }
    }

    private void copyDocAll() {
        StringBuilder sb = new StringBuilder();
        for (EmojiTextArea t : allTextAreas()) {
            String s = t.getText();
            if (s != null && s.length() > 0) {
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append(s);
            }
        }
        if (sb.length() == 0) {
            setStatus("正文区暂无文字可复制");
            return;
        }
        setClipboard(sb.toString());
        setStatus("已复制全部正文（" + sb.length() + " 字）");
    }

    private void selectDocAll() {
        for (EmojiTextArea t : allTextAreas()) {
            t.setSelectionStart(0);
            t.setSelectionEnd(t.getDocument().getLength());
        }
        setStatus("已全选正文");
    }

    /** 当前有焦点、或持有选区的正文文本块（优先焦点，其次选区）。 */
    private EmojiTextArea focusedTextArea() {
        EmojiTextArea withSel = null;
        for (EmojiTextArea t : allTextAreas()) {
            if (t.isFocusOwner()) {
                return t;
            }
            if (withSel == null && t.getSelectedText() != null && t.getSelectedText().length() > 0) {
                withSel = t;
            }
        }
        return withSel;
    }

    private List<EmojiTextArea> allTextAreas() {
        List<EmojiTextArea> out = new ArrayList<EmojiTextArea>();
        collectTextAreas(doc, out);
        return out;
    }

    private static void collectTextAreas(Container c, List<EmojiTextArea> out) {
        for (Component comp : c.getComponents()) {
            if (comp instanceof EmojiTextArea) {
                out.add((EmojiTextArea) comp);
            } else if (comp instanceof Container) {
                collectTextAreas((Container) comp, out);
            }
        }
    }

    private static void setClipboard(String text) {
        if (text == null || text.length() == 0) {
            return;
        }
        try {
            Clipboard cb = Toolkit.getDefaultToolkit().getSystemClipboard();
            cb.setContents(new StringSelection(text), null);
        } catch (RuntimeException ignored) {
            // 某些无剪贴板环境（如无头测试）忽略
        }
    }

    /** 中断当前在飞的请求（断开底层连接 + 作废后续回调）并隐藏进度。 */
    private void cancelActiveLoad() {
        api().cancel();
        requestSeq++;
        docSeq++;
        setLoading(false);
        setStatus("已取消当前加载");
    }

    private void setLoading(boolean on) {
        progress.setVisible(on);
        cancelButton.setVisible(on);
    }

    private void syncButtons() {
        String imageMode = settings.getImageMode();
        modeButton.setText(ZhihuSettings.IMAGE_TEXT.equals(imageMode) ? ZhihuConst.MODE_TEXT
                : ZhihuSettings.IMAGE_THUMB.equals(imageMode) ? ZhihuConst.MODE_THUMB
                : ZhihuConst.MODE_FULL);
        modeButton.setToolTipText(ZhihuSettings.IMAGE_TEXT.equals(imageMode)
                ? "不下载任何图片，只留 [配图]；点一下切到缩略图"
                : ZhihuSettings.IMAGE_THUMB.equals(imageMode)
                ? "静态图取小图、动图先秒开首帧再补动图；点一下切到原图"
                : "静态图取原图，加载更慢；点一下切回纯文字");
        sortButton.setText("default".equals(settings.getSortBy()) ? "排序：默认" : "排序：最新");
        // 历史模式下当前展示的不是热榜/推荐，两个栏目按钮都要可点（点了即离开历史）；
        // 历史按钮保持可点：在历史页里再点一次 = 重新拉取最新浏览记录（等于刷新）
        hotButton.setEnabled(historyMode || !"hot".equals(settings.getFeed()));
        recommendButton.setEnabled(historyMode || !"recommend".equals(settings.getFeed()));
        historyButton.setEnabled(true);
        moreFeedButton.setText(historyMode ? "加载更多最近浏览" : "加载更多");
        moreFeedButton.setEnabled(historyMode
                ? !historyLoading && historyNext.length() > 0
                : (searching ? searchNext.length() > 0 : feedNext.length() > 0));
        searchButton.setEnabled(api().hasCookie());
    }

    // ---------------- 数据加载 ----------------

    /**
     * 按 Cookie 代际复用同一个 ZhihuApi 实例。
     * ZhihuApi 里的 260ms 取号错峰闸（jsonGate / nextJsonAt）和 32 条文章正文 LRU
     * 都是实例状态：每次 new 会让它们各自从零开始，多个请求仍会同时发出，
     * 等于 4.5.6 的 403 治理与正文缓存在真实点击链路里完全失效。
     * 换 Cookie 时重建实例，旧账号的正文缓存不会串到新账号。
     */
    private volatile ZhihuApi apiInstance;
    private volatile String apiCookie = "";

    private ZhihuApi api() {
        String cookie = settings.getCookie();
        if (cookie == null) cookie = "";
        ZhihuApi local = apiInstance;
        if (local != null && apiCookie.equals(cookie)) {
            return local;
        }
        synchronized (this) {
            if (apiInstance == null || !apiCookie.equals(cookie)) {
                apiCookie = cookie;
                apiInstance = new ZhihuApi(cookie);
            }
            return apiInstance;
        }
    }

    /** 换 / 清 Cookie：作废在飞请求，清掉带账号态的缓存，避免 A 账号内容串到 B 账号。 */
    private void resetForCookieChange() {
        requestSeq++;
        docSeq++;
        apiInstance = null;
        apiCookie = "";
        imageCache.clear();
        clearCommentState();
        answers.clear();
        feedItems.clear();
        listModel.clear();
        feedNext = "";
        answerNext = "";
        listCache.clear();   // 列表缓存是按账号内容来的，换 Cookie 必须作废，避免 A 账号内容串到 B 账号
        answerFirstLoaded = false;
        answerLoading = false;
        searching = false;
        searchNext = "";
        historyNext = "";
    }

    private void switchFeed(String feed) {
        // 历史视图下即使栏目没变，也要能点回列表
        if (feed.equals(settings.getFeed()) && !historyMode) {
            return;
        }
        cancelPendingSelect();
        settings.setFeed(feed);
        syncButtons();
        loadFeed(true);
    }

    /** 列表短时效缓存的 key：热榜 / 推荐 各一份，互不影响。 */
    private static String feedCacheKey(String feed) {
        if ("hot".equals(feed)) {
            return "hot";
        }
        return "recommend";
    }

    /** 列表状态文案里用的栏目名。 */
    private static String feedLabel(String feed) {
        if ("hot".equals(feed)) {
            return "热榜";
        }
        return "推荐";
    }

    /** 列表短时效缓存：返回仍新鲜（未过期）的缓存条目，否则 null。 */
    private CachedList freshListCache(String key) {
        CachedList c = listCache.get(key);
        if (c != null && c.items != null
                && System.currentTimeMillis() - c.time < ZhihuConst.LIST_CACHE_TTL_MS) {
            return c;
        }
        return null;
    }

    /** 写入列表缓存（深拷贝 items，避免外部修改串进缓存）；整份列表 + 下一页指针一起存。 */
    private void putListCache(String key, List<ZhihuItem> items, String next) {
        CachedList c = new CachedList();
        c.time = System.currentTimeMillis();
        c.items = new ArrayList<ZhihuItem>(items);
        c.next = next == null ? "" : next;
        listCache.put(key, c);
    }

    /**
     * 加载热榜 / 推荐列表。默认的 loadFeed(reset) 允许用缓存；useCache=false 由「刷新」按钮
     * 调用，强制重新拉取并清掉旧缓存，避免刷新后仍看到 90s 内的旧数据。
     */
    private void loadFeed(boolean reset) {
        loadFeed(reset, true);
    }

    private void loadFeed(boolean reset, boolean useCache) {
        ZhihuApi api = api();
        if (!api.hasCookie()) {
            showWelcome();
            setStatus("还没设置 Cookie，点顶部「Cookie」粘贴一次即可");
            return;
        }
        final String feed = settings.getFeed();
        final boolean hot = "hot".equals(feed);
        if (reset) {
            feedItems.clear();
            feedNext = "";
            searching = false;
            historyMode = false;
            historyNext = "";
            historyLoading = false;
            searchNext = "";
            listModel.clear();
            clearCommentState();
            if (!useCache) {
                // 强制刷新：清掉旧缓存，确保这次拿到最新数据
                listCache.remove(feedCacheKey(feed));
            } else {
                // 切 Tab / 启动：命中新鲜缓存则直接复用内存里的列表秒开，跳过网络
                final CachedList cached = freshListCache(feedCacheKey(feed));
                if (cached != null) {
                    final int seq = ++requestSeq;
                    edt(() -> {
                        if (disposed || outdated(seq)) return;
                        for (ZhihuItem it : cached.items) {
                            feedItems.add(it);
                            listModel.addElement(it);
                        }
                        feedNext = cached.next;
                        syncButtons();
                        setStatus(feedLabel(feed) + " · 已加载 " + listModel.size()
                                + " 条（缓存）" + (feedNext.length() == 0 ? "（到底了）" : ""));
                    });
                    return;
                }
            }
        }
        final int seq = ++requestSeq;
        final boolean firstScreen = reset && "recommend".equals(feed);
        final String next = feedNext;
        setStatus(firstScreen
                ? "正在加载推荐…"
                : "正在加载" + feedLabel(feed) + "…");
        // 失败重试入口：错误态面板的「重试」按钮会重新发起这次列表加载（首屏或更多都覆盖）
        final boolean retryReset = reset;
        final boolean retryCache = useCache;
        lastListRetry = () -> loadFeed(retryReset, retryCache);
        async(() -> {
            if (firstScreen) {
                // 推荐首屏单独走渐进式：第一页到了就上屏，剩余页在后台补齐
                loadRecommendFill(seq, api);
                return;
            }
            try {
                ZhihuApi.Page page = hot ? api.hot() : api.recommend(next);
                edt(() -> {
                    if (outdated(seq)) return;
                    for (ZhihuItem item : page.items) {
                        feedItems.add(item);
                        listModel.addElement(item);
                    }
                    feedNext = page.next;
                    syncButtons();
                    setStatus(feedLabel(feed) + " · 已加载 " + listModel.size()
                            + " 条" + (feedNext.length() == 0 ? "（到底了）" : ""));
                    // 整份列表 + 下一页指针一起缓存：切回 Tab / 重启都能秒回（90s 内）
                    putListCache(feedCacheKey(feed), feedItems, feedNext);
                });
            } catch (ZhihuApi.Failure f) {
                failList(seq, f);
            } catch (RuntimeException ex) {
                failList(seq, new ZhihuApi.Failure(-1, ex.toString()));
            }
        });
    }

    /**
     * 推荐首屏渐进加载：服务端一页只给 6~7 条，凑到 12 条要跟 2~3 页。
     * 以前是「全部凑齐才上屏」，用户得干等两三轮网络往返；现在第一页一到就显示，
     * 后续页在后台串行补齐并追加。
     *
     * <p>补齐期间故意不更新 {@code feedNext}，这样「加载更多」不会和补齐线程抢同一页；
     * 补完才把最终 next 交给按钮。</p>
     */
    private void loadRecommendFill(final int seq, ZhihuApi api) {
        // 用设置页可调的「推荐首屏条数」，而不是固定常量（默认 12，范围 6~60）
        final int want = settings.getRecommendItems();
        try {
            ZhihuApi.Page first = api.recommend("");
            final List<ZhihuItem> shown = new ArrayList<ZhihuItem>(first.items);
            String nx = first.next;
            edt(() -> {
                if (outdated(seq)) return;
                for (ZhihuItem item : first.items) {
                    feedItems.add(item);
                    listModel.addElement(item);
                }
                syncButtons();
                setStatus(listModel.size() >= want
                        ? "推荐 · 已加载 " + listModel.size() + " 条"
                        : "推荐 · 已加载 " + listModel.size() + " 条，正在补齐…");
            });

            int guard = 0;
            while (shown.size() < want && nx.length() > 0 && guard++ < ZhihuConst.MAX_FILL_PAGES) {
                if (seq != requestSeq) {
                    return;   // 用户已切走，别再白跑请求
                }
                ZhihuApi.Page more = api.recommend(nx);
                String following = more.next;
                final List<ZhihuItem> fresh = new ArrayList<ZhihuItem>();
                for (ZhihuItem it : more.items) {
                    if (!feedContains(shown, it)) {
                        shown.add(it);
                        fresh.add(it);
                    }
                }
                nx = following;
                final String nextAfter = nx;
                if (fresh.isEmpty()) {
                    break;
                }
                edt(() -> {
                    if (outdated(seq)) return;
                    for (ZhihuItem item : fresh) {
                        feedItems.add(item);
                        listModel.addElement(item);
                    }
                    syncButtons();
                    setStatus("推荐 · 已加载 " + listModel.size() + " 条…");
                });
            }

            final String finalNext = nx;
            edt(() -> {
                if (outdated(seq)) return;
                feedNext = finalNext;
                syncButtons();
                setStatus("推荐 · 已加载 " + listModel.size() + " 条"
                        + (feedNext.length() == 0 ? "（到底了）" : ""));
                // 推荐首屏补齐完成后把整份列表 + 下一页指针缓存，切回 Tab / 重启可秒开
                putListCache("recommend", feedItems, feedNext);
            });
        } catch (ZhihuApi.Failure f) {
            failList(seq, f);
        } catch (RuntimeException ex) {
            failList(seq, new ZhihuApi.Failure(-1, ex.toString()));
        }
    }

    private static boolean feedContains(List<ZhihuItem> all, ZhihuItem c) {
        for (ZhihuItem it : all) {
            if (it.id.length() > 0 && it.id.equals(c.id) && it.type.equals(c.type)) {
                return true;
            }
            if (it.id.length() == 0 && c.id.length() == 0
                    && it.title.length() > 0 && it.title.equals(c.title)) {
                return true;
            }
        }
        return false;
    }

    private void onSelect(ListSelectionEvent e) {
        if (e.getValueIsAdjusting()) {
            return;
        }
        ZhihuItem item = list.getSelectedValue();
        if (item == null) {
            return;
        }
        // 防抖：连按 / 长按方向键只认最后一次选中，避免一秒发一堆请求（也省 Cookie 配额）
        pendingSelectItem = item;
        selectDebounce.restart();
    }

    /**
     * 取消还在防抖窗口里的那次「选中」。换列表（热榜 / 推荐 / 最近浏览 / 搜索）时必须调用：
     * 否则旧列表里点的那一条会在几百毫秒后突然打开，抢走 requestSeq、把新列表的请求判成过期，
     * 界面看起来就是「点了没反应 / 列表空着」。
     */
    private void cancelPendingSelect() {
        selectDebounce.stop();
        pendingSelectItem = null;
    }

    /** 防抖到点后真正打开条目（由 selectDebounce 定时器在 EDT 上触发）。 */
    private void commitSelect() {        ZhihuItem item = pendingSelectItem;
        pendingSelectItem = null;
        if (item == null || disposed) {
            return;
        }
        if (item.historyTime != null && item.historyTime.length() > 0) {
            openHistoryEntry(item);
            return;
        }
        // 实验功能：把这次点开的内容异步回写知乎账号「最近浏览」（默认关，且不与阅读链路耦合）
        markAccountRead(item);
        // 本机会话内「已读」标记：列表里读过的条目置灰打勾（只影响显示，不写任何账号数据）
        readKeys.add(readKey(item));
        list.repaint();   // 标记后立刻重绘可见项，否则要等下次滚动/刷新才出现 ✓
        if ("people".equals(item.type)) {
            // 搜索结果里的用户：进入 TA 的主页回答列表
            openUser(item.id, item.author, item.headline);
            return;
        }
        if (item.hasQuestion()) {
            // 一次点击就进问题页：把当前这条回答置顶，同时拉该问题的回答列表。
            ZhihuItem pinned = "answer".equals(item.type) && item.content.length() > 0 ? item : null;
            String title = item.questionTitle.length() > 0 ? item.questionTitle : item.displayTitle();
            openQuestion(item.questionId, title, pinned);
        } else if ("article".equals(item.type)) {
            // 文章就地读全文：列表里往往只有摘要，统一按 id 重拉专栏正文
            openArticle(item);
        } else {
            // 视频没有所属问题，就地显示卡片
            showStandaloneItem(item);
        }
    }

    /** 已读标记的唯一键：优先用 id，列表里没有 id 的（如热榜问题）退化为「类型 + 标题」。 */
    private static String readKey(ZhihuItem it) {
        if (it.id != null && it.id.length() > 0) {
            return it.type + ":" + it.id;
        }
        return it.type + ":" + (it.title == null ? "" : it.title);
    }

    /**
     * 实验功能：把当前点开的内容异步回写知乎账号「最近浏览」。
     * 仅当开启「回写账号浏览记录」开关且有 Cookie 时才执行；与阅读链路完全隔离、失败静默。
     * 映射到 read_history/add 约定的 content_type：answer / article / video / question。
     */
    private void markAccountRead(ZhihuItem item) {
        if (item == null || !settings.isWriteAccountHistory() || !api().hasCookie()) {
            return;
        }
        String token;
        String type;
        if ("article".equals(item.type)) {
            token = item.id; type = "article";
        } else if ("video".equals(item.type)) {
            token = item.id; type = "video";
        } else if (item.hasQuestion()) {
            if ("answer".equals(item.type)) {
                token = item.id; type = "answer";
            } else {
                token = item.questionId; type = "question";
            }
        } else if ("people".equals(item.type)) {
            return; // 用户主页不在「最近浏览」语义内，跳过
        } else {
            return;
        }
        if (token == null || token.length() == 0) {
            return;
        }
        api().markRead(token, type);
    }

    /** 文章就地读正文，视频就地显示卡片；两者都不该触发「拉问题回答列表」。 */
    private void showStandaloneItem(ZhihuItem item) {
        viewingQuestion = false;
        viewingUser = false;
        currentQuestionId = "";
        currentTitle = item.displayTitle();
        answers.clear();
        answers.add(item);
        answerNext = "";
        answerFirstLoaded = true;
        answerLoading = false;
        scrollToTopOnRender = true;
        renderDoc();
        setStatus("video".equals(item.type) ? "视频 · 已展开卡片" : "文章 · 已展开正文");
    }

    /**
     * 文章：先用列表里已有的标题 / 摘要就地展开，再异步拉专栏全文补上。
     * 以前历史里的文章被直接 openUrl() 丢给浏览器（注释写的是「没有可按 id 重拉正文的接口」，
     * 实际专栏域 /api/articles/{id} 带 Cookie 就能拿到全文），列表里只给摘要的文章也读不全。
     * 现在任何入口点文章都留在插件内；加载失败只给提示，绝不自动跳浏览器。
     */
    private void openArticle(final ZhihuItem item) {
        articleLoadFailed = false;
        showStandaloneItem(item);
        final String articleId = item.id;
        if (articleId.length() == 0) {
            setStatus("文章 · 这条记录缺少文章 id，可用「在浏览器打开」看原文");
            return;
        }
        final ZhihuApi api = api();
        if (!api.hasCookie()) {
            setStatus("文章 · 还没设置 Cookie，无法加载全文；设置好 Cookie 后重新点一次即可");
            return;
        }
        final int seq = ++docSeq;
        final String historyTime = item.historyTime;
        final String fallbackTitle = item.title;
        final String fallbackUrl = item.webUrl;
        setStatus("文章 · 正在加载全文…");
        async(() -> {
            // 连点多条时，已经被新点击作废的请求直接不发，从源头减少瞬时突发
            if (outdatedDoc(seq)) return;
            try {
                final ZhihuItem full = api.article(articleId);
                edt(() -> {
                    if (outdatedDoc(seq)) return;
                    full.historyTime = historyTime;
                    if (full.title.length() == 0) full.title = fallbackTitle;
                    if (full.webUrl.length() == 0) full.webUrl = fallbackUrl;
                    answers.clear();
                    answers.add(full);
                    currentTitle = full.displayTitle();
                    scrollToTopOnRender = true;
                    renderDoc();
                    setStatus("文章 · 已在插件内打开全文：" + full.title);
                });
            } catch (final ZhihuApi.Failure f) {
                edt(() -> {
                    if (outdatedDoc(seq)) return;
                    articleLoadFailed = true;
                    renderDoc();
                    String why = (f.code == 401 || f.code == 403)
                            ? "知乎临时拒绝访问（已自动错峰重试 3 次）；稍等片刻点「重新加载全文」，"
                              + "若一直失败请在浏览器重新登录并复制新 Cookie"
                            : firstLine(f.getMessage());
                    setStatus("文章 · 全文加载失败（" + why
                            + "）；也可以点「在浏览器打开」看原文");
                });
            } catch (RuntimeException ex) {
                edt(() -> {
                    if (outdatedDoc(seq)) return;
                    setStatus("文章 · 全文加载异常（" + firstLine(ex.toString()) + "）");
                });
            }
        });
    }

    // ---------------- 账号浏览历史 ----------------

    /**
     * 把左侧列表切成「当前知乎账号」的浏览记录。
     * 数据来自 www.zhihu.com/api/v4/unify-consumption/read_history（网页「最近浏览」用的同源接口），
     * 不是插件本机记下的点击历史；需要有效 Cookie，只按 offset 顺序翻页。
     */
    private void showHistory() {
        requestSeq++;   // 让还在飞的列表请求作废
        docSeq++;       // 正文请求一并作废（这里两类都要清）
        // 关键：把「选中防抖」也停掉。否则刚才在热榜/推荐里点的那一条会在 200~300ms 后
        // 触发 commitSelect → openQuestion，再 ++docSeq，把这次历史请求判成过期，
        // 表现就是「点了历史，正文一直空着、状态停在正在读取」。
        cancelPendingSelect();
        historyMode = true;
        searching = false;
        historyNext = "";
        historyLoading = false;
        list.clearSelection();
        listModel.clear();
        feedItems.clear();
        syncButtons();
        loadAccountHistory("");
    }

    /** 拉一页账号浏览记录，追加到左侧列表。 */
    private void loadAccountHistory(String nextUrl) {
        if (historyLoading) {
            return;
        }
        ZhihuApi api = api();
        if (!api.hasCookie()) {
            setStatus("查看账号浏览记录需要先设置 Cookie（点顶部「Cookie」）");
            return;
        }
        final int seq = ++requestSeq;
        historySeq = seq;
        final String next = nextUrl == null ? "" : nextUrl;
        historyLoading = true;
        syncButtons();
        setStatus("正在读取当前账号的浏览记录…");
        // 失败重试入口：重新拉取当前这一页账号浏览记录
        final String retryNext = next;
        lastListRetry = () -> loadAccountHistory(retryNext);
        async(() -> {
            try {
                final ZhihuApi.Page page = api.readHistory(next);
                edt(() -> {
                    // 只有最新那次请求能改 loading 标记：早退时忘了清会永久卡在「正在读取…」，
                    // 之后点「加载更多最近浏览」全都没反应，也就是「历史记录失效」。
                    if (seq != historySeq) return;
                    historyLoading = false;
                    syncButtons();
                    if (outdated(seq) || !historyMode) return;
                    for (ZhihuItem item : page.items) {
                        if (item.historyTime.length() == 0) {
                            item.historyTime = "时间未知";
                        }
                        feedItems.add(item);
                        listModel.addElement(item);
                    }
                    historyNext = page.next;
                    syncButtons();
                    setStatus(page.items.isEmpty()
                            ? "账号浏览记录 · 这一页没有内容（可先在浏览器里看几条，或检查 Cookie）"
                            : "账号浏览记录 · 已显示 " + listModel.size() + " 条"
                                    + (page.totals > 0 ? " / 共约 " + page.totals + " 条" : "")
                                    + (historyNext.length() == 0 ? "（到底了）" : ""));
                });
            } catch (final ZhihuApi.Failure f) {
                edt(() -> {
                    if (seq != historySeq) return;
                    historyLoading = false;
                    syncButtons();
                    if (outdated(seq) || !historyMode) return;
                    setStatus("账号浏览记录加载失败：" + firstLine(f.getMessage())
                            + "（该接口需要登录态；也可在浏览器打开 https://www.zhihu.com/recent-viewed 确认）");
                });
            } catch (RuntimeException ex) {
                edt(() -> {
                    if (seq != historySeq) return;
                    historyLoading = false;
                    syncButtons();
                    if (outdated(seq)) return;
                    setStatus("账号浏览记录加载失败：" + ex);
                });
            }
        });
    }

    /** 从账号浏览记录打开一条：问题 / 回答进问题页，用户进主页，文章 / 视频在插件内展开。 */
    private void openHistoryEntry(ZhihuItem item) {
        if ("video".equals(item.type)) {
            // 历史里的视频以前因为没有 /zvideo/ 正则而被判成「缺少可识别的链接」
            showStandaloneItem(item);
            return;
        }
        if ("people".equals(item.type)) {
            if (item.id.length() > 0) {
                openUser(item.id, item.title, item.headline);
            } else {
                setStatus("历史 · 这条用户记录缺少主页标识，暂时无法打开");
            }
            return;
        }
        if (item.hasQuestion()) {
            openQuestion(item.questionId, item.title);
            return;
        }
        if ("article".equals(item.type)) {
            // 历史里的文章以前会被直接丢给浏览器；现在按 /p/{id} 里的 id 拉全文，留在插件内读
            openArticle(item);
        } else {
            setStatus("历史 · 这条记录暂无法在插件内打开，可用「在浏览器打开」看原文");
        }
    }

    private void openQuestion(String questionId, String title) {
        openQuestion(questionId, title, null);
    }

    private void openQuestion(String questionId, String title, ZhihuItem pinned) {
        if (questionId == null || questionId.length() == 0) {
            return;
        }
        viewingQuestion = true;
        viewingUser = false;
        currentQuestionId = questionId;
        currentTitle = title == null || title.length() == 0 ? questionId : title;
        answers.clear();
        answerNext = "";
        answerFirstLoaded = false;
        answerLoading = true;
        clearCommentState();
        if (pinned != null) {
            pinned.isPinned = true;
            answers.add(pinned);
        }
        scrollToTopOnRender = true;
        renderDoc();
        loadAnswers(true);
        // 记住当前正在看的问题，供下次启动续读（文章/视频/用户主页走各自的入口，不会写这里）
        settings.setResumeQuestionId(questionId);
        settings.setResumeQuestionTitle(currentTitle);
    }

    private void loadAnswers(boolean firstPage) {
        if (firstPage && answerFirstLoaded) {
            return;
        }
        ZhihuApi api = api();
        if (!api.hasCookie()) {
            setStatus("还没设置 Cookie");
            return;
        }
        if (firstPage) {
            answerLoaded = 0;
        }
        final int seq = ++docSeq;
        final String qid = currentQuestionId;
        final String sort = settings.getSortBy();
        // 首屏拉 ANSWER_STEP 条；加载更多时多取 1 条当重叠缓冲（知乎 answers 的 offset 翻页在
        // created_time 排序下不稳定，下一页首条常重复上一页末条，需丢弃前导重复才能严格五条五条加）。
        final int offset = answerLoaded;
        final int limit = firstPage ? ZhihuConst.ANSWER_STEP : ZhihuConst.ANSWER_STEP + 1;
        moreAnswerButton.setEnabled(false);
        setStatus("正在加载回答…");
        setLoading(true);
        async(() -> {
            try {
                ZhihuApi.Page page = api.answers(qid, sort, offset, limit);
                edt(() -> {
                    if (outdatedDoc(seq)) return;
                    answerLoading = false;
                    if (firstPage) {
                        answerFirstLoaded = true;
                    }
                    if (page.title.length() > 0) {
                        currentTitle = page.title;
                    }
                    // 合并：全局去重（含置顶），并只保留前 ANSWER_STEP 条新回答。
                    // 多取的那 1 条（无重叠时）留作下一页前导，下一页会原样取回并展示，不会丢。
                    int added = 0;
                    for (ZhihuItem a : page.items) {
                        if (containsAnswer(a)) {
                            continue;
                        }
                        answers.add(a);
                        added++;
                        if (added >= ZhihuConst.ANSWER_STEP) {
                            break;
                        }
                    }
                    answerLoaded += added;
                    // 用服务端 is_end 标记是否有下一页；不直接用它的 paging.next（offset 不可靠）。
                    answerNext = page.isEnd ? "" : "1";
                    if (firstPage) {
                        scrollToTopOnRender = true;
                        renderedAnswerCount = 0;
                        renderDoc();
                    } else {
                        // 「加载更多回答」增量追加：不 removeAll 全量重建，保留当前阅读位置，
                        // 也避免把全部回答 HTML 重新解析一遍（超长回答串卡顿的根因）。
                        List<ImageSlot> slots = new ArrayList<ImageSlot>();
                        List<AvatarSlot> avatarSlots = new ArrayList<AvatarSlot>();
                        appendAnswers(renderedAnswerCount, slots, avatarSlots);
                    }
                    setLoading(false);
                    setStatus("已加载 " + answers.size() + " 条回答"
                            + (page.totals > 0 ? " / 共约 " + page.totals + " 条" : "")
                            + (answerNext.length() == 0 ? "（到底了）" : ""));
                });
            } catch (ZhihuApi.Failure f) {
                setLoading(false);
                fail(seq, f);
            } catch (RuntimeException ex) {
                setLoading(false);
                fail(seq, new ZhihuApi.Failure(-1, ex.toString()));
            }
        });
    }

    /** 搜索。scopeCombo 选中项映射到知乎搜索接口的 t 参数。 */
    private void runSearch() {
        String q = searchField.getText().trim();
        if (q.length() == 0) {
            setStatus("请输入要搜索的关键词");
            return;
        }
        ZhihuApi api = api();
        if (!api.hasCookie()) {
            showWelcome();
            setStatus("还没设置 Cookie，先点顶部「Cookie」粘贴一次");
            return;
        }
        searching = true;
        historyMode = false;
        cancelPendingSelect();
        searchQuery = q;
        // scopeCombo 现在是 [全部, 用户]：index 0 = 全部(general)，index 1 = 用户(people)。
        // 之前的问题 / 视频 两个范围已按需求移除。
        searchScope = scopeCombo.getSelectedIndex() == 1 ? "people" : "general";
        searchNext = "";
        feedItems.clear();
        listModel.clear();
        clearCommentState();
        final int seq = ++requestSeq;
        final String qq = q;
        final String sc = searchScope;
        setStatus("正在搜索：" + q + "…");
        // 失败重试入口：重新发起这次搜索（重新读搜索框与范围）
        lastListRetry = () -> runSearch();
        async(() -> {
            try {
                ZhihuApi.Page page = api.search(qq, sc, "");
                edt(() -> {
                    if (outdated(seq)) return;
                    for (ZhihuItem item : page.items) {
                        feedItems.add(item);
                        listModel.addElement(item);
                    }
                    searchNext = page.next;
                    syncButtons();
                    // 记录最近搜索词（保留本机，便于排查；当前无下拉入口）
                    settings.pushSearchHistory(qq);
                    setStatus("搜索「" + qq + "」· 命中 " + listModel.size()
                            + (searchNext.length() == 0 ? "（到底了）" : ""));
                });
            } catch (ZhihuApi.Failure f) {
                failList(seq, f);
            } catch (RuntimeException ex) {
                failList(seq, new ZhihuApi.Failure(-1, ex.toString()));
            }
        });
    }

    private void searchMore() {
        if (searchNext.length() == 0) {
            return;
        }
        final int seq = ++requestSeq;
        final String nx = searchNext;
        final String qq = searchQuery;
        final String sc = searchScope;
        setStatus("正在加载更多搜索结果…");
        // 失败重试入口：重新加载这一页搜索结果
        lastListRetry = () -> searchMore();
        async(() -> {
            try {
                ZhihuApi.Page page = api().search(qq, sc, nx);
                edt(() -> {
                    if (outdated(seq)) return;
                    for (ZhihuItem item : page.items) {
                        feedItems.add(item);
                        listModel.addElement(item);
                    }
                    searchNext = page.next;
                    syncButtons();
                    setStatus("搜索「" + qq + "」· 命中 " + listModel.size()
                            + (searchNext.length() == 0 ? "（到底了）" : ""));
                });
            } catch (ZhihuApi.Failure f) {
                failList(seq, f);
            } catch (RuntimeException ex) {
                failList(seq, new ZhihuApi.Failure(-1, ex.toString()));
            }
        });
    }

    /** 进入某用户的主页，一次性把 TA 主页的回答全部显示出来。 */
    private void openUser(String urlToken, String name, String intro) {
        if (urlToken == null || urlToken.length() == 0) {
            return;
        }
        viewingUser = true;
        viewingQuestion = false;
        currentQuestionId = "";
        currentUserToken = urlToken;
        // title 只在从搜索结果进入时带名字；排序刷新时传空，沿用已有标题，不要变成「用户：」
        if (name != null && name.length() > 0) {
            currentTitle = "用户：" + name;
        }
        userIntro = intro == null ? "" : intro;
        answers.clear();
        answerNext = "";
        answerFirstLoaded = false;
        answerLoading = true;
        userAnswerOffset = 0;
        userAnswerHasMore = false;
        userAnswerTotal = 0;
        clearCommentState();
        scrollToTopOnRender = true;
        renderDoc();
        loadUserAnswerPage(0);
    }

    /**
     * 用户主页分页：每页 {@link ZhihuConst#MEMBER_PAGE_SIZE}（20）条，只靠递增 offset
     * 自己构造同源 URL（不跟随会偶发 302 的 paging.next）。维护当前页 offset 与是否还有下一页，
     * 底部「上一页 / 下一页」据此跳转，单页加载完即渲染，不必等全部翻完。
     */
    private void loadUserAnswerPage(int offset) {
        final ZhihuApi api = api();
        if (!api.hasCookie()) {
            answerLoading = false;
            setStatus("还没设置 Cookie");
            renderDoc();
            return;
        }
        final int seq = ++docSeq;
        final String tk = currentUserToken;
        final String sort = settings.getSortBy();
        final int pageNo = offset / ZhihuConst.MEMBER_PAGE_SIZE + 1;
        answerLoading = true;
        setStatus("正在加载该用户第 " + pageNo + " 页回答…");
        async(() -> {
            final ZhihuApi.Page page;
            try {
                page = api.memberAnswers(tk, sort, offset);
            } catch (final ZhihuApi.Failure f) {
                edt(() -> {
                    if (outdatedDoc(seq)) return;
                    answerLoading = false;
                    fail(seq, f);
                    syncDocChrome();
                });
                return;
            } catch (final RuntimeException ex) {
                edt(() -> {
                    if (outdatedDoc(seq)) return;
                    answerLoading = false;
                    fail(seq, new ZhihuApi.Failure(-1, ex.toString()));
                    syncDocChrome();
                });
                return;
            }
            final boolean more = page.next.length() > 0 && !page.items.isEmpty();
            final long total = page.totals;
            edt(() -> {
                if (outdatedDoc(seq) || !viewingUser || !tk.equals(currentUserToken)) {
                    return;
                }
                answers.clear();
                answers.addAll(page.items);
                userAnswerOffset = offset;
                userAnswerHasMore = more;
                userAnswerTotal = total;
                answerFirstLoaded = true;
                answerLoading = false;
                answerNext = "";
                scrollToTopOnRender = true;
                renderDoc();
                StringBuilder sb = new StringBuilder();
                sb.append("已显示第 ").append(pageNo).append(" 页（").append(answers.size()).append(" 条）");
                if (total > 0) {
                    sb.append(" · 共约 ").append(total).append(" 条");
                }
                if (!more) {
                    sb.append("（到底了）");
                }
                setStatus(sb.toString());
            });
        });
    }

    /** 三档循环：纯文字 → 缩略图 → 原图；保持当前阅读位置（按视口顶部回答锚定）。 */
    void toggleImages() {
        settings.cycleImageMode();
        syncButtons();
        String mode = ZhihuSettings.IMAGE_TEXT.equals(settings.getImageMode()) ? "纯文字"
                : ZhihuSettings.IMAGE_THUMB.equals(settings.getImageMode()) ? "缩略图" : "原图";
        setStatus("图片显示：当前：" + mode + "（已保持阅读位置）");
        captureViewportAnchor();
        renderKeepingScroll();
    }

    /** 置顶的那条回答可能也在接口首屏里，按 id / 正文去重，避免读两遍。 */
    private boolean containsAnswer(ZhihuItem candidate) {
        for (ZhihuItem a : answers) {
            if (a.id.length() > 0 && a.id.equals(candidate.id) && a.type.equals(candidate.type)) {
                return true;
            }
            if (a.id.length() == 0 && candidate.id.length() == 0
                    && a.content.length() > 0 && a.content.equals(candidate.content)) {
                return true;
            }
        }
        return false;
    }

    // ---------------- 评论区 ----------------

    private void clearCommentState() {
        commentCache.clear();
        commentOpen.clear();
        commentNext.clear();
        commentLoadingIds.clear();
        expandedAnswers.clear();   // 换了内容，长回答的展开状态也重置
    }

    /** 点「查看评论」展开 / 收起某条回答的评论，已展开过的不重复请求。 */
    private void toggleComments(String answerId) {
        if (answerId == null || answerId.length() == 0) {
            return;
        }
        if (commentOpen.contains(answerId)) {
            commentOpen.remove(answerId);
            renderKeepingScroll();
            return;
        }
        commentOpen.add(answerId);
        if (!commentCache.containsKey(answerId)) {
            loadComments(answerId, "");
        } else {
            renderKeepingScroll();
        }
    }

    private void loadComments(String answerId, String nextUrl) {
        if (commentLoadingIds.contains(answerId)) {
            return;
        }
        ZhihuApi api = api();
        if (!api.hasCookie()) {
            setStatus("还没设置 Cookie");
            return;
        }
        final String aid = answerId;
        final String next = nextUrl;
        commentLoadingIds.add(aid);
        setStatus("正在加载评论…");
        async(() -> {
            try {
                final ZhihuApi.CommentPage page = api.comments(aid, next);
                edt(() -> {
                    commentLoadingIds.remove(aid);   // 无论是否还展开，先解除 loading，避免卡死
                    if (disposed) return;
                    List<ZhihuComment> list = commentCache.get(aid);
                    if (list == null) {
                        list = new ArrayList<ZhihuComment>();
                        commentCache.put(aid, list);
                    }
                    if (next.length() == 0) {
                        list.clear();
                    }
                    list.addAll(page.items);
                    commentNext.put(aid, page.next);
                    if (commentOpen.contains(aid)) {
                        // 评论也是往下追加：同样按视口顶部回答锚定，避免比例还原导致的下跳
                        captureViewportAnchor();
                        renderKeepingScroll();
                    }
                    setStatus("已加载评论 " + list.size() + " 条"
                            + (page.next.length() == 0 ? "（到底了）" : ""));
                });
            } catch (final ZhihuApi.Failure f) {
                edt(() -> {
                    commentLoadingIds.remove(aid);
                    if (disposed) return;
                    setStatus("评论加载失败：" + firstLine(f.getMessage()));
                    if (commentOpen.contains(aid)) {
                        captureViewportAnchor();
                        renderKeepingScroll();
                    }
                });
            } catch (RuntimeException ex) {
                edt(() -> commentLoadingIds.remove(aid));
            }
        });
    }

    // ---------------- 正文渲染 ----------------

    private void renderDoc() {
        if (disposed) return;
        syncDocChrome();
        // removeAll() 会让滚动条最大值瞬间归零、value 被钳到 0 —— 这就是重渲染后
        // 「跳到奇怪地方」的根因。先记下比例，finishDoc() 布局完成后再按比例恢复。
        JScrollBar before = docScroll.getVerticalScrollBar();
        if (scrollToTopOnRender) {
            // 换了内容要回顶：就地先把滚动条归零。否则 removeAll() 后旧 value 会被
            // 钳到中间某个位置先画一帧、invokeLater 里再跳回 0，视觉上像滚轮「刷」地滚上去。
            before.setValue(0);
            pendingScrollFrac = -1;
        } else {
            int extBefore = before.getMaximum() - before.getVisibleAmount();
            pendingScrollFrac = extBefore > 0 ? (double) before.getValue() / extBefore : -1;
        }

        doc.removeAll();
        List<ImageSlot> slots = new ArrayList<ImageSlot>();
        List<AvatarSlot> avatarSlots = new ArrayList<AvatarSlot>();
        // 评论附图的整篇预算：和正文大图一起串行下载，防止一次发太多请求
        commentImageBudget = ZhihuConst.MAX_COMMENT_IMAGES;

        if (answers.isEmpty()) {
            addTitle(currentTitle.length() > 0 ? currentTitle : "知乎阅读");
            addText(answerLoading
                    ? (viewingUser ? "正在加载该用户主页的全部回答…" : "正在加载回答…")
                    : "点击左侧列表里的条目，正文会显示在这里。");
            doc.add(Box.createVerticalGlue());
            finishDoc();
            return;
        }

        if (viewingUser && userIntro.length() > 0) {
            addTextBlock("简介：" + userIntro, UIManagerFont().deriveFont(Font.PLAIN, 11f),
                    UIManagerColor("Label.disabledForeground", Color.GRAY), 4, 8);
        }

        // 「回答 N」这类小标题不再是分隔条上的标签，而是每一条回答的头部第一行：
        // 细线只负责和上一条划清边界，标题紧贴下面的作者行与正文，一眼看出属于哪条。
        answerNumberCounter = 0;
        renderedAnswerCount = 0;
        docImageBudget = ZhihuConst.MAX_TOTAL_IMAGES;
        int cap = settings.getMaxRenderedAnswers();
        for (int i = 0; i < answers.size(); i++) {
            if (i >= cap) {
                addText("— 已显示前 " + cap + " 条回答；更多请在知乎原网页查看 —");
                break;
            }
            renderOneAnswer(answers.get(i), i, slots, avatarSlots);
            renderedAnswerCount = i + 1;
        }
        doc.add(Box.createVerticalGlue());
        finishDoc();

        if (!slots.isEmpty()) {
            loadImages(slots);
        }
        if (!avatarSlots.isEmpty()) {
            loadAvatars(avatarSlots);
        }
    }

    /** 渲染单条回答（文章 / 视频 / 普通回答）到正文区；全量重建与增量追加共用。 */
    private void renderOneAnswer(ZhihuItem a, int i, List<ImageSlot> slots, List<AvatarSlot> avatarSlots) {
        if (renderedAnswerCount > 0) {
            addAnswerDivider();
        } else {
            doc.add(Box.createVerticalStrut(6));
        }
        final String answerKey = a.id.length() > 0 ? "id:" + a.id : "idx:" + i;
        JLabel headerLbl;
        if ("article".equals(a.type)) {
            headerLbl = addAnswerHeader("文章");
        } else if ("video".equals(a.type)) {
            headerLbl = addAnswerHeader("视频");
        } else if (a.isPinned) {
            headerLbl = addAnswerHeader("你点击的回答");
        } else {
            answerNumberCounter++;
            headerLbl = addAnswerHeader("回答 " + answerNumberCounter);
        }
        // 给回答头部打锚点名，图文切换时按它保持阅读位置（而不是按比例还原）
        headerLbl.setName("ans:" + answerKey);

        // 用户主页里，每条回答先点明它属于哪个问题；答主头像跟随「纯文字 / 图文」开关
        String questionHint = viewingUser && a.questionTitle.length() > 0
                ? "问题：" + a.questionTitle : "";
        addAuthorRow(a, questionHint, avatarSlots);

        // 单篇上限 + 整篇文档总预算双限制：回答一多，不能让图片请求数跟着线性膨胀。
        // 但用户手动「展开全文」的那条必须优先给足图：原先统一按 8 张/条 + 整篇 12 张记账，
        // 长图文回答一展开，第 9 张往后全被替换成 [配图]，看起来就是「展开后图片不显示」。
        final boolean manuallyExpanded = expandedAnswers.contains(answerKey);
        final int perAnswerCap = manuallyExpanded
                ? ZhihuConst.MAX_IMAGES : ZhihuConst.MAX_IMAGES_FOLDED;
        int perAnswer = Math.max(0, Math.min(perAnswerCap, docImageBudget));
        if (manuallyExpanded) {
            // 展开态的图片不受整篇剩余预算压制，保证「点了展开就一定能看到图」
            perAnswer = ZhihuConst.MAX_IMAGES;
        }
        List<ZhihuText.Block> blocks = "video".equals(a.type)
                ? new ArrayList<ZhihuText.Block>()
                : ZhihuText.blocks(a.content, settings.showImages(), perAnswer);
        int totalChars = measureBlocks(blocks);
        boolean longAnswer = settings.getCollapseChars() > 0 && totalChars > settings.getCollapseChars();
        boolean collapsed = longAnswer && !expandedAnswers.contains(answerKey);
        final int budget = collapsed ? settings.getCollapseChars() : Integer.MAX_VALUE;
        int used = 0;

        if (blocks.isEmpty()) {
            if ("video".equals(a.type)) {
                addVideoCard(a.title, ZhihuText.canonicalVideoUrl(a.webUrl), a.coverUrl,
                        videoMeta(a), slots, docImageBudget > 0);
                docImageBudget--;
            } else {
                String fallback = ZhihuText.clean(a.excerpt);
                addText(fallback.length() > 0 ? fallback : "（这条内容没有可显示的正文）");
            }
        } else {
            for (ZhihuText.Block b : blocks) {
                if (used >= budget) {
                    break;
                }
                if (b.kind == ZhihuText.TEXT) {
                    if (ZhihuText.IMG_PLACEHOLDER.equals(b.value)) {
                        addPlaceholder();
                        used += b.value.length();
                    } else {
                        String text = b.value;
                        if (collapsed && used + text.length() > budget) {
                            text = text.substring(0, Math.max(0, budget - used)) + "…";
                        }
                        used += text.length();
                        addText(text);
                    }
                } else if (b.kind == ZhihuText.VIDEO) {
                    if (collapsed && used + ZhihuConst.IMAGE_COST > budget) {
                        break;
                    }
                    String meta = "视频 · 点击播放（浏览器）";
                    addVideoCard(b.label.length() > 0 ? b.label : "视频",
                            b.value, b.extra, meta, slots, docImageBudget > 0);
                    docImageBudget--;
                    used += ZhihuConst.IMAGE_COST;
                } else if (b.kind == ZhihuText.CODE) {
                    // 代码块：等宽字体 + 浅灰底，关闭表情叠加避免污染代码
                    addCodeBlock(b.value);
                    used += b.value.length();
                } else {
                    if (collapsed && used + ZhihuConst.IMAGE_COST > budget) {
                        break;
                    }
                    slots.add(addImage(b.value));
                    docImageBudget--;
                    used += ZhihuConst.IMAGE_COST;
                }
            }
        }

        // 长回答：网页同款「展开全文 / 收起该回答」，放在正文末尾
        if (longAnswer) {
            doc.add(answerToggle(answerKey, collapsed, totalChars));
        }

        // 文章全文没拉到时给一个就地重试入口：不自动跳浏览器、不无限自动重试
        if ("article".equals(a.type) && articleLoadFailed) {
            doc.add(Box.createVerticalStrut(4));
            doc.add(actionLink("⟳ 重新加载全文", () -> {
                if (!answers.isEmpty()) {
                    openArticle(answers.get(0));
                }
            }));
        }

        // 评论区开关（有 id 才挂得上评论接口）。文章 / 视频的评论不在 answers 接口下，
        // 拿它们的 id 去请求只会 404，所以不显示这个按钮。
        if (a.id.length() > 0 && !"article".equals(a.type) && !"video".equals(a.type)) {
            doc.add(commentToggle(a));
            if (commentOpen.contains(a.id)) {
                List<ZhihuComment> cs = commentCache.get(a.id);
                if (cs != null) {
                    for (ZhihuComment c : cs) {
                        addComment(c, 0, slots);
                    }
                    String nx = commentNext.get(a.id);
                    if (nx != null && nx.length() > 0) {
                        doc.add(moreCommentsLabel(a.id, nx));
                    }
                }
            }
        }
    }

    /**
     * 增量追加：把第 fromIndex 条及之后的回答直接挂到现有正文区末尾（不 removeAll），
     * 既保留当前阅读位置，又避免「加载更多回答」时把全部回答的 HTML 重新解析一遍。
     * 仅用于「加载更多回答」这类往下追加的场景；换内容 / 排序 / 图文切换仍走全量 renderDoc。
     */
    private void appendAnswers(int fromIndex, List<ImageSlot> slots, List<AvatarSlot> avatarSlots) {
        docImageBudget = ZhihuConst.MAX_TOTAL_IMAGES;
        // 追加前先记住滚动位置。新内容全在当前位置下面，上方高度一点没变，
        // 所以按像素回填就是精确复原；不做这一步的话，布局重算后滚动条常被甩到最底部
        // （「点了加载更多，直接跳到最底」就是这个）。
        final JScrollBar vsb = docScroll.getVerticalScrollBar();
        final int keepScroll = vsb.getValue();
        // 尾部 glue 必须始终留在最后一个：BoxLayout 靠它吃掉多余空间，
        // 追加的组件若排在它后面，新回答会被摆到 glue 之下，位置关系就乱了。
        Component tail = doc.getComponentCount() > 0
                ? doc.getComponent(doc.getComponentCount() - 1) : null;
        if (isGlue(tail)) {
            doc.remove(tail);
        } else {
            tail = null;
        }
        int cap = settings.getMaxRenderedAnswers();
        for (int i = fromIndex; i < answers.size(); i++) {
            if (i >= cap) {
                addText("— 已显示前 " + cap + " 条回答；更多请在知乎原网页查看 —");
                break;
            }
            renderOneAnswer(answers.get(i), i, slots, avatarSlots);
            renderedAnswerCount = i + 1;
        }
        if (tail != null) {
            doc.add(tail);
        }
        doc.revalidate();
        doc.repaint();
        // 新文字块的表情 + 图片按档位加载（与全量渲染保持一致）
        List<EmojiTextArea> emojiAreas = new ArrayList<EmojiTextArea>();
        collectEmojiAreas(doc, emojiAreas);
        final boolean emojiOn = settings.showImages();
        for (EmojiTextArea a : emojiAreas) {
            a.setEmojiEnabled(emojiOn);
        }
        if (emojiOn && !emojiAreas.isEmpty()) {
            loadEmojis(emojiAreas);
        }
        if (!slots.isEmpty()) {
            loadImages(slots);
        }
        if (!avatarSlots.isEmpty()) {
            loadAvatars(avatarSlots);
        }
        // 增量追加后必须刷新底部按钮与计数：否则「加载更多回答」会一直停在加载时
        // 的 disabled 状态（syncDocChrome 按 answerNext / answerLoading 重新判定启用）。
        // 打开评论之类会触发整页渲染、间接把它救活，这正是之前「点评论又能按」的原因。
        syncDocChrome();
        // 两段 invokeLater：第一段等 BoxLayout 把新的 maximum 算出来，第二段再兜一次，
        // 保证「重算布局 → 滚动条被改动」这条链路上最后落地的一定是原位。
        SwingUtilities.invokeLater(() -> {
            if (disposed) return;
            restoreScroll(vsb, keepScroll);
            SwingUtilities.invokeLater(() -> {
                if (!disposed) {
                    restoreScroll(vsb, keepScroll);
                }
            });
        });
    }

    /** 滚回指定像素位置（按当前最大值钳一下，内容变短时不会越界）。 */
    private static void restoreScroll(JScrollBar sb, int value) {
        int max = Math.max(0, sb.getMaximum() - sb.getVisibleAmount());
        sb.setValue(Math.max(0, Math.min(value, max)));
    }

    /**
     * 是否是尾部「吃掉多余空间」的 glue（Box.createVerticalGlue）。
     * 注意它的 maximumSize 是 {@code Short.MAX_VALUE}（32767），不是 Integer.MAX_VALUE，
     * 所以阈值只能按「很大」判断。
     */
    private static boolean isGlue(Component c) {
        return c instanceof Box.Filler
                && c.getPreferredSize() != null && c.getPreferredSize().height == 0
                && c.getMaximumSize() != null && c.getMaximumSize().height >= 10000;
    }

    /**
     * 正文区标题 / 计数 / 底部按钮状态。放在 renderDoc() 开头统一刷新，
     * 这样「正在加载中」的空文档也不会残留上一页可点的「加载更多回答」按钮。
     */
    private void syncDocChrome() {
        final boolean user = viewingUser;
        // 「写回答」只在打开真正的问题页面时出现（文章 / 视频 / 用户主页 / 欢迎页都不适用）
        writeAnswerButton.setVisible(viewingQuestion);
        writeAnswerButton.setEnabled(viewingQuestion && currentQuestionId.length() > 0);
        // 用户主页分页：上一页 / 下一页 只在用户主页出现
        prevAnswerButton.setVisible(user);
        moreAnswerButton.setVisible(true);
        if (user) {
            int pageNo = userAnswerOffset / ZhihuConst.MEMBER_PAGE_SIZE + 1;
            countLabel.setText("第 " + pageNo + " 页 · " + answers.size() + " 条该用户回答"
                    + (userAnswerTotal > 0 ? " · 共约 " + userAnswerTotal + " 条" : ""));
            prevAnswerButton.setEnabled(userAnswerOffset >= ZhihuConst.MEMBER_PAGE_SIZE && !answerLoading);
            prevAnswerButton.setText("上一页");
            moreAnswerButton.setText(answerLoading
                    ? "正在加载…" : (userAnswerHasMore ? "下一页" : "已是最后一页"));
            moreAnswerButton.setEnabled(userAnswerHasMore && !answerLoading);
            setTitleText(currentTitle);
            String shortTitle = currentTitle.length() > 34 ? currentTitle.substring(0, 34) + "…" : currentTitle;
            collapsedTitleLabel.setText("已折叠 · " + (shortTitle.length() > 0 ? shortTitle : "知乎阅读"));
            return;
        }
        // 非用户主页（问题 / 文章 / 欢迎）：沿用原有逻辑
        countLabel.setText(viewingQuestion
                ? answers.size() + " 条 · " + (answerNext.length() > 0 ? "可继续加载" : "已到底")
                : answers.isEmpty() ? " "
                : (answers.size() == 1 && "video".equals(answers.get(0).type))
                        ? "1 个视频" : "1 篇正文");
        String answerBtn;
        if (!viewingQuestion) {
            answerBtn = answers.size() == 1 && "video".equals(answers.get(0).type)
                    ? "视频 · 无回答列表" : "查看该问题全部回答";
        } else if (answerLoading) {
            answerBtn = "正在加载…";
        } else if (!answerFirstLoaded) {
            answerBtn = "重试加载回答";
        } else {
            answerBtn = "加载更多回答";
        }
        moreAnswerButton.setText(answerBtn);
        moreAnswerButton.setEnabled(viewingQuestion
                && !answerLoading
                && api().hasCookie()
                && (answerNext.length() > 0 || !answerFirstLoaded));
        setTitleText(currentTitle);
        // 工具栏折叠后右上角仍能看到正在读什么
        String shortTitle = currentTitle.length() > 34 ? currentTitle.substring(0, 34) + "…" : currentTitle;
        collapsedTitleLabel.setText("已折叠 · " + (shortTitle.length() > 0 ? shortTitle : "知乎阅读"));
    }

    private void finishDoc() {
        doc.revalidate();
        doc.repaint();
        // 表情小图跟着图片档位走：纯文字档既不发请求，也不把已缓存的小图叠到文字上，
        // 只保留 [捂脸] 这类原文标记。切档会重新 renderDoc，这里的开关会即时生效。
        List<EmojiTextArea> emojiAreas = new ArrayList<EmojiTextArea>();
        collectEmojiAreas(doc, emojiAreas);
        final boolean emojiOn = settings.showImages();
        for (EmojiTextArea a : emojiAreas) {
            a.setEmojiEnabled(emojiOn);
        }
        if (emojiOn && !emojiAreas.isEmpty()) {
            loadEmojis(emojiAreas);
        }
        final boolean toTop = scrollToTopOnRender;
        final double frac = pendingScrollFrac;
        final String anchorName = pendingAnchorName;
        final int anchorY = pendingAnchorY;
        final int anchorScroll = pendingAnchorScroll;
        scrollToTopOnRender = false;
        pendingScrollFrac = -1;
        pendingAnchorName = "";
        // 必须等布局算完新的 maximum 再设值，否则滚动条还是旧的/空的范围
        SwingUtilities.invokeLater(() -> {
            if (disposed) return;
            JScrollBar sb = docScroll.getVerticalScrollBar();
            if (toTop) {
                sb.setValue(0);
                return;
            }
            // 展开/收起长回答时，让被点的那个按钮在屏幕上保持不动，比按比例还原更贴合直觉
            if (anchorName.length() > 0) {
                Component c = findNamed(doc.getComponents(), anchorName);
                if (c != null) {
                    int target = anchorScroll + (c.getY() - anchorY);
                    int max = Math.max(0, sb.getMaximum() - sb.getVisibleAmount());
                    sb.setValue(Math.max(0, Math.min(target, max)));
                    return;
                }
            }
            if (frac >= 0) {
                int ext = sb.getMaximum() - sb.getVisibleAmount();
                if (ext > 0) {
                    sb.setValue(Math.min((int) (frac * ext), sb.getMaximum()));
                }
            }
        });
    }

    private static Component findNamed(Component[] components, String name) {
        for (Component c : components) {
            if (name.equals(c.getName())) {
                return c;
            }
        }
        return null;
    }

    /** 记下被点击组件的位置，紧接着的那次 renderDoc() 会按它锚定滚动位置。 */
    private void renderWithAnchor(Component anchor) {
        pendingAnchorName = anchor.getName() == null ? "" : anchor.getName();
        pendingAnchorY = anchor.getY();
        pendingAnchorScroll = docScroll.getVerticalScrollBar().getValue();
        renderDoc();
    }

    /** 长回答折叠预算：文字按字符数，配图折算成固定开销。 */
    private static int measureBlocks(List<ZhihuText.Block> blocks) {
        int n = 0;
        for (ZhihuText.Block b : blocks) {
            n += b.kind == ZhihuText.TEXT ? b.value.length() : ZhihuConst.IMAGE_COST;
        }
        return n;
    }

    /**
     * 语义化入口：保持阅读位置地重渲染。实际的位置保持已在 renderDoc()/finishDoc() 里
     * 统一完成（图文切换、加载更多、展开评论、窗口宽度重排都会走这里），这里只需保证
     * 不触发 scrollToTopOnRender。
     */
    private void renderKeepingScroll() {
        renderDoc();
    }

    /**
     * 图文切换前调用：记下当前视口顶部最靠近的那个「回答 N」头部组件，
     * 紧接着的 renderDoc()/finishDoc() 会按它锚定，让切换图片后画面仍停在同一个回答上，
     * 而不是按比例还原（上方回答变高后，比例还原会跳到别处）。必须在 removeAll() 之前调用。
     */
    private void captureViewportAnchor() {
        if (answers.isEmpty()) {
            return;
        }
        JScrollBar sb = docScroll.getVerticalScrollBar();
        int val = sb.getValue();
        int bestY = Integer.MIN_VALUE;
        String bestName = "";
        for (Component c : doc.getComponents()) {
            String nm = c.getName();
            if (nm != null && nm.startsWith("ans:")) {
                int y = c.getY();
                if (y <= val && y > bestY) {
                    bestY = y;
                    bestName = nm;
                }
            }
        }
        if (bestName.length() > 0) {
            pendingAnchorName = bestName;
            pendingAnchorY = bestY;
            pendingAnchorScroll = val;
        }
    }

    /**
     * 正文区的文本块：用 JTextArea 原生折行。
     * 之前用 JLabel + HTML（div width + escape）折行，实测 Swing 那套 1996 年的 HTML 引擎
     * 会在中文折行边界吞字——真实案例：「终身被人唾弃」丢「身」、「…平安顺」前整段 25 字消失，
     * 数据管线验证过一字不少，丢字全部发生在 JLabel 的 HTML 折行处。
     */
    private void addTextBlock(String text, Font font, Color color, int topPad, int bottomPad) {
        addTextBlock(text, font, color, topPad, bottomPad, 12);
    }

    /** leftPad 可加大左缩进（楼中楼评论），宽度计算里一并扣掉，保证折行不溢出。 */
    private void addTextBlock(String text, Font font, Color color,
                              int topPad, int bottomPad, int leftPad) {
        doc.add(makeTextArea(text, font, color, topPad, bottomPad, leftPad, 12, contentWidth()));
    }

    /** 代码块：等宽字体、浅灰底、整块缩进，独立成段，最高 300px 内部滚动；关闭表情叠加。 */
    private void addCodeBlock(String code) {
        if (code == null || code.length() == 0) {
            return;
        }
        EmojiTextArea ta = new EmojiTextArea(code);
        ta.setLineWrap(true);
        ta.setWrapStyleWord(false); // 按字符折行，保留代码缩进
        ta.setEditable(false);
        ta.setFocusable(true);
        ta.setOpaque(true);
        ta.setEmojiEnabled(false); // 代码里可能有 [xxx] 字样，绝不能当表情替换
        int size = Math.max(11, (int) bodyFont().getSize2D());
        ta.setFont(new Font(Font.MONOSPACED, Font.PLAIN, size));
        boolean dark = isDarkTheme();
        Color codeBg = dark ? UIManagerColor("Editor.background", new Color(0x2b, 0x2b, 0x2b))
                : new Color(0xf4, 0xf5, 0xf7);
        Color codeFg = dark ? UIManagerColor("Editor.foreground", new Color(0xd4, 0xd4, 0xd4))
                : new Color(0x1a, 0x1a, 0x1a);
        ta.setForeground(codeFg);
        ta.setBackground(codeBg);
        ta.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
        ta.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mousePressed(java.awt.event.MouseEvent e) {
                maybeShowDocPopup(e);
            }

            @Override
            public void mouseReleased(java.awt.event.MouseEvent e) {
                maybeShowDocPopup(e);
            }
        });
        int w = contentWidth() - 24; // 减去左右内边距，避免横向溢出
        ta.setSize(w, Integer.MAX_VALUE);
        int naturalH = ta.getPreferredSize().height;
        ta.setPreferredSize(new Dimension(w, naturalH));
        JScrollPane sp = new JScrollPane(ta);
        sp.setVerticalScrollBarPolicy(ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED);
        sp.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        sp.setBorder(BorderFactory.createLineBorder(
                dark ? UIManagerColor("Separator.foreground", new Color(0x50, 0x50, 0x50))
                        : new Color(0xd8, 0xda, 0xde), 1));
        sp.setOpaque(true);
        sp.setBackground(codeBg);
        int viewH = Math.min(naturalH, 300);
        sp.setPreferredSize(new Dimension(contentWidth(), viewH + 2));
        doc.add(Box.createVerticalStrut(4));
        doc.add(sp);
        doc.add(Box.createVerticalStrut(6));
    }

    /** 造一个原生折行的文本块；宽度由调用方给出，便于嵌进头像行的横向布局里。 */
    private JTextArea makeTextArea(String text, Font font, Color color,
                                   int topPad, int bottomPad, int leftPad,
                                   int rightPad, int width) {
        // 用子类而不是 JTextArea：图片档位下把 [捂脸] 等方括号表情叠加成小图；
        // 纯文字档由 finishDoc() 关掉叠加，只留原文字
        JTextArea ta = new EmojiTextArea(text);
        ta.setLineWrap(true);
        ta.setWrapStyleWord(true);
        ta.setEditable(false);
        // 可聚焦：正文里拖选一段后 Ctrl+C 才能复制（之前 setFocusable(false) 导致复制落到搜索框）
        ta.setFocusable(true);
        ta.setOpaque(false);
        ta.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mousePressed(java.awt.event.MouseEvent e) {
                maybeShowDocPopup(e);
            }

            @Override
            public void mouseReleased(java.awt.event.MouseEvent e) {
                maybeShowDocPopup(e);
            }
        });
        ta.setFont(font);
        ta.setForeground(color);
        ta.setBorder(BorderFactory.createEmptyBorder(topPad, leftPad, bottomPad, rightPad));
        ta.setSize(width, Integer.MAX_VALUE);
        int h = ta.getPreferredSize().height;
        ta.setPreferredSize(new Dimension(width, h));
        ta.setMaximumSize(new Dimension(width, h));
        ta.setAlignmentX(Component.LEFT_ALIGNMENT);
        return ta;
    }

    private void addTitle(String text) {
        addTextBlock(text, UIManagerFont().deriveFont(Font.BOLD, 14f),
                UIManagerColor("Label.foreground", Color.DARK_GRAY), 10, 6);
    }

    /**
     * 上一条与这一条之间的边界：留白 + 贯穿的彩色细线。
     * 标题不再夹在分隔结构里（那样看着像上一条的尾巴），改由 addAnswerHeader 放到
     * 这一条的最上面。
     */
    private void addAnswerDivider() {
        doc.add(Box.createVerticalStrut(16));
        JPanel bar = new JPanel();
        bar.setOpaque(true);
        bar.setBackground(accent());
        bar.setAlignmentX(Component.LEFT_ALIGNMENT);
        bar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 2));
        bar.setPreferredSize(new Dimension(0, 2));
        bar.setBorder(BorderFactory.createEmptyBorder(0, 12, 0, 12));
        doc.add(bar);
        doc.add(Box.createVerticalStrut(8));
    }

    /** 「回答 N / 你点击的回答」作为该回答的头部第一行，紧贴下面的作者行与正文。 */
    private JLabel addAnswerHeader(String label) {
        JLabel l = new JLabel(label);
        l.setForeground(accent());
        l.setFont(l.getFont().deriveFont(Font.BOLD, 13f));
        l.setOpaque(false);
        l.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 3, 0, 0, accent()),
                BorderFactory.createEmptyBorder(2, 9, 5, 12)));
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        doc.add(l);
        return l;
    }

    /** 长回答底部的「展开全文 / 收起该回答」，网页同款。 */
    private JLabel answerToggle(String answerKey, boolean collapsed, int totalChars) {
        String text = collapsed
                ? "展开全文（约 " + compact(totalChars) + " 字，当前只显示前 "
                        + compact(settings.getCollapseChars()) + " 字）"
                : "收起该回答 ∧";
        JLabel l = new JLabel(text);
        l.setForeground(accent());
        l.setFont(l.getFont().deriveFont(Font.BOLD, 11f));
        l.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        l.setBorder(BorderFactory.createEmptyBorder(4, 12, 8, 12));
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        l.setName("answer-toggle:" + answerKey);
        final String key = answerKey;
        l.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (expandedAnswers.contains(key)) {
                    expandedAnswers.remove(key);
                } else {
                    expandedAnswers.add(key);
                }
                renderWithAnchor((Component) e.getSource());
            }
        });
        return l;
    }

    /**
     * 答主信息行：图文模式显示圆形头像，纯文字模式完全不显示（也不发图片请求）——
     * 和正文配图一样跟随「当前：纯文字 / 当前：图文」开关。
     * 头像和作者名都可点，进入该用户的主页回答列表。
     */
    private void addAuthorRow(ZhihuItem a, String questionHint, List<AvatarSlot> avatarSlots) {
        final boolean showAvatar = settings.showImages();
        final int size = ZhihuConst.AVATAR_SIZE;
        final String name = a.author.length() > 0 ? a.author : "匿名用户";
        final boolean canOpen = a.authorToken.length() > 0;

        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.setOpaque(false);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.setBorder(BorderFactory.createEmptyBorder(0, 12, 6, 12));
        // 高度交给内容（用户主页态的「问题：…」会多一行），只把宽度撑满，避免被裁
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));

        if (showAvatar) {
            JLabel avatar = new JLabel(initialAvatar(name));
            avatar.setPreferredSize(new Dimension(size, size));
            avatar.setMinimumSize(new Dimension(size, size));
            avatar.setMaximumSize(new Dimension(size, size));
            avatar.setHorizontalAlignment(JLabel.CENTER);
            avatar.setVerticalAlignment(JLabel.CENTER);
            avatar.setToolTipText(canOpen ? "查看 " + name + " 的主页" : name);
            if (canOpen) {
                avatar.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                avatar.addMouseListener(authorClickListener(a));
            }
            row.add(avatar, BorderLayout.WEST);
            // 整个文档设头像下载上限，超出的保留首字占位圆，不再发请求
            if (a.authorAvatar.length() > 0 && avatarSlots.size() < ZhihuConst.MAX_AVATARS) {
                avatarSlots.add(new AvatarSlot(a.authorAvatar, avatar));
            }
        }

        JPanel right = new JPanel();
        right.setLayout(new BoxLayout(right, BoxLayout.Y_AXIS));
        right.setOpaque(false);
        right.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel nameLabel = new JLabel(canOpen ? name + "  › 主页" : name);
        nameLabel.setFont(UIManagerFont().deriveFont(Font.BOLD, 12f));
        nameLabel.setForeground(canOpen ? accent()
                : UIManagerColor("Label.foreground", Color.DARK_GRAY));
        nameLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        if (canOpen) {
            nameLabel.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            nameLabel.setToolTipText("查看 " + name + " 的主页回答");
            nameLabel.addMouseListener(authorClickListener(a));
        }
        right.add(nameLabel);

        StringBuilder meta = new StringBuilder();
        if (questionHint.length() > 0) {
            meta.append(questionHint).append("\n");
        }
        if (a.headline.length() > 0) {
            meta.append(a.headline.length() > 48 ? a.headline.substring(0, 48) + "…" : a.headline)
                    .append("    ");
        }
        meta.append("赞同 ").append(compact(a.voteupCount));
        if (a.commentCount > 0) {
            meta.append("    评论 ").append(compact(a.commentCount));
        }
        if (a.createdTime > 0) {
            meta.append("    ").append(ZhihuItem.formatDate(a.createdTime));
        }
        int metaWidth = Math.max(120, contentWidth() - (showAvatar ? size + 20 : 12));
        right.add(makeTextArea(meta.toString(), UIManagerFont().deriveFont(Font.PLAIN, 11f),
                UIManagerColor("Label.disabledForeground", Color.GRAY),
                0, 0, 0, 0, metaWidth));
        row.add(right, BorderLayout.CENTER);
        doc.add(row);
    }

    private java.awt.event.MouseAdapter authorClickListener(final ZhihuItem a) {
        return new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                openUserFromAuthor(a);
            }
        };
    }

    /** 点头像 / 作者名进入答主主页，一次性显示 TA 的全部回答。 */
    private void openUserFromAuthor(ZhihuItem a) {
        if (a.authorToken.length() == 0) {
            setStatus("这位答主没有可用的主页标识（匿名用户或接口未返回）");
            return;
        }
        openUser(a.authorToken, a.author, a.headline);
    }

    private void addText(String text) {
        addTextBlock(text, bodyFont(),
                UIManagerColor("Label.foreground", Color.DARK_GRAY), 2, 5);
    }

    /**
     * 图片占位标注：纯文字模式下正文里的图片被隐藏时显示，图文模式下则是超出图片预算 /
     * 链接无效被跳过的图。两种模式统一只显示 [配图] 本身，不附加任何提示文案。
     */
    private void addPlaceholder() {
        addTextBlock(ZhihuText.IMG_PLACEHOLDER,
                UIManagerFont().deriveFont(11f),
                UIManagerColor("Label.disabledForeground", Color.GRAY), 2, 5);
    }

    /** 「查看评论 / 收起评论」可点击小标签。 */
    private JLabel commentToggle(ZhihuItem a) {
        String base = a.commentCount > 0 ? "查看评论 (" + a.commentCount + ")" : "查看评论";
        JLabel l = new JLabel(commentOpen.contains(a.id) ? "收起评论" : base);
        l.setForeground(accent());
        l.setFont(l.getFont().deriveFont(Font.PLAIN, 11f));
        l.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        l.setBorder(BorderFactory.createEmptyBorder(2, 12, 6, 12));
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        final String aid = a.id;
        l.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                toggleComments(aid);
            }
        });
        return l;
    }

    private JLabel moreCommentsLabel(String answerId, String next) {
        JLabel l = new JLabel("加载更多评论");
        l.setForeground(accent());
        l.setFont(l.getFont().deriveFont(Font.PLAIN, 11f));
        l.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        l.setBorder(BorderFactory.createEmptyBorder(2, 16, 6, 12));
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        final String aid = answerId;
        final String nx = next;
        l.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                loadComments(aid, nx);
            }
        });
        return l;
    }

    /** 评论头行里某个字符偏移是否落在「可点进主页」的名字区间内。 */
    private static boolean commentLinkAt(int off, boolean canOpenAuthor, int authorEnd,
                                         boolean canOpenReply, int replyStart, int replyEnd) {
        return (canOpenAuthor && off >= 0 && off <= authorEnd)
                || (canOpenReply && replyStart >= 0 && off >= replyStart && off <= replyEnd);
    }

    /** 渲染一条评论（含一层楼中楼），按层级缩进。评论者与被回复者的名字可点进 TA 的主页。 */
    private void addComment(ZhihuComment c, int depth, List<ImageSlot> slots) {
        int pad = 12 + depth * 16;
        final String author = c.authorName.length() > 0 ? c.authorName : "匿名用户";
        final boolean canOpenAuthor = c.authorToken.length() > 0;
        final boolean canOpenReply = c.replyToToken.length() > 0 && c.replyToName.length() > 0;
        StringBuilder head = new StringBuilder(author);
        if (canOpenAuthor) {
            head.append(" ›");   // 和答主行一样给出「可点」的视觉提示
        }
        final int authorEnd = head.length();
        int replyStart = -1;
        int replyEnd = -1;
        if (c.replyToName.length() > 0) {
            head.append(" ▶ 回复 ");
            replyStart = head.length();
            head.append(c.replyToName);
            if (canOpenReply) {
                head.append(" ›");
            }
            replyEnd = head.length();
        }
        head.append("    赞 ").append(compact(c.voteCount));
        if (c.createdTime > 0) {
            head.append("    ").append(ZhihuItem.formatDate(c.createdTime));
        }
        final int rs = replyStart;
        final int re = replyEnd;
        final JTextArea headArea = makeTextArea(head.toString(),
                UIManagerFont().deriveFont(Font.BOLD, 11f), accent(), 3, 1, pad, 12, contentWidth());
        if (canOpenAuthor || canOpenReply) {
            headArea.setToolTipText("点名字查看 TA 的主页回答");
            // 头行整块仍是一个原生折行文本区，用点击位置换算字符偏移来判断点的是哪个名字，
            // 不引入 HTML 折行（ Swing 老引擎会在中文折行处吞字）
            headArea.addMouseMotionListener(new java.awt.event.MouseMotionAdapter() {
                @Override
                public void mouseMoved(java.awt.event.MouseEvent e) {
                    int off = headArea.viewToModel(e.getPoint());
                    headArea.setCursor(Cursor.getPredefinedCursor(
                            commentLinkAt(off, canOpenAuthor, authorEnd, canOpenReply, rs, re)
                                    ? Cursor.HAND_CURSOR : Cursor.DEFAULT_CURSOR));
                }
            });
            headArea.addMouseListener(new java.awt.event.MouseAdapter() {
                @Override
                public void mouseExited(java.awt.event.MouseEvent e) {
                    headArea.setCursor(Cursor.getDefaultCursor());
                }

                @Override
                public void mouseClicked(java.awt.event.MouseEvent e) {
                    int off = headArea.viewToModel(e.getPoint());
                    if (canOpenAuthor && off >= 0 && off <= authorEnd) {
                        // 名字里可能带「（答主）」徽标，进主页时不要把它写进标题
                        openUser(c.authorToken, author.replace("（答主）", ""), c.authorHeadline);
                    } else if (canOpenReply && off >= rs && off <= re) {
                        openUser(c.replyToToken, c.replyToName, "");
                    }
                }
            });
        }
        doc.add(headArea);
        // 评论正文：先按「文字 / 图片」拆块。知乎评论的附图是 <a class="comment_img"> 链接，
        // commentBlocks() 会把它还原成图片块；图文模式交给 loadImages 下载显示，
        // 纯文字模式 / 超出预算时只留 [配图] 占位，不再出现「图片静默消失」。
        int cap = Math.min(4, Math.max(0, commentImageBudget));
        List<ZhihuText.Block> cblocks = ZhihuText.commentBlocks(
                c.contentHtml, settings.showImages() && cap > 0, cap);
        if (cblocks.isEmpty()) {
            String text = c.text.length() > 0 ? c.text : ZhihuText.plain(c.contentHtml);
            if (text.length() > 0) {
                addTextBlock(text, bodyFont().deriveFont(11f),
                        UIManagerColor("Label.foreground", Color.DARK_GRAY), 0, 4, pad);
            }
        } else {
            for (ZhihuText.Block b : cblocks) {
                if (b.kind == ZhihuText.IMAGE && commentImageBudget > 0) {
                    slots.add(addCommentImage(b.value, pad));
                    commentImageBudget--;
                } else if (b.kind == ZhihuText.IMAGE
                        || ZhihuText.IMG_PLACEHOLDER.equals(b.value)) {
                    // 预算用完 / 纯文字模式：只显示占位标注
                    addTextBlock(ZhihuText.IMG_PLACEHOLDER, UIManagerFont().deriveFont(11f),
                            UIManagerColor("Label.disabledForeground", Color.GRAY), 0, 4, pad);
                } else {
                    addTextBlock(b.value, bodyFont().deriveFont(11f),
                            UIManagerColor("Label.foreground", Color.DARK_GRAY), 0, 4, pad);
                }
            }
        }
        if (depth < 2) {
            for (ZhihuComment r : c.replies) {
                addComment(r, depth + 1, slots);
            }
        }
    }

    /** 评论附图的占位标签，下载完成后由 applyImage() 换成真实图片。 */
    private ImageSlot addCommentImage(String url, int pad) {
        url = ZhihuText.displayUrl(url, settings.isThumbnailMode());
        JLabel l = new JLabel("[图片] 加载中…");
        l.setFont(l.getFont().deriveFont(10f));
        l.setForeground(UIManagerColor("Label.disabledForeground", Color.GRAY));
        l.setBorder(BorderFactory.createEmptyBorder(2, pad, 4, 12));
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        doc.add(l);
        return new ImageSlot(url, l);
    }

    private ImageSlot addImage(String url) {
        url = ZhihuText.displayUrl(url, settings.isThumbnailMode());
        String shown = url.length() > 48 ? url.substring(0, 48) + "…" : url;
        JLabel l = new JLabel("<html><div style='width:" + contentWidth() + "px'>[图片] "
                + escape(shown) + "</div></html>");
        l.setFont(l.getFont().deriveFont(10f));
        l.setForeground(UIManagerColor("Label.disabledForeground", Color.GRAY));
        l.setBorder(BorderFactory.createEmptyBorder(3, 12, 8, 12));
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        doc.add(l);
        return new ImageSlot(url, l);
    }



    /**
     * 视频卡片：封面 + 标题 + 时长/播放数 + 两个可点动作。
     * 仍然是原生 Swing 组件逐块拼出来的，不引入 WebView / JCEF。
     * 封面跟随图片三档（纯文字档不下载封面），卡片本身在三档下都显示。
     */
    private void addVideoCard(String title, String pageUrl, String coverUrl,
                              String meta, List<ImageSlot> slots, boolean allowCover) {
        JPanel card = new JPanel();
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.setOpaque(true);
        card.setBackground(doc.getBackground());
        card.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(UIManagerColor("Separator.foreground", Color.GRAY)),
                BorderFactory.createEmptyBorder(8, 10, 8, 10)));
        final int innerW = Math.max(140, contentWidth() - 24);

        if (allowCover && coverUrl.length() > 0 && settings.showImages()) {
            JLabel cover = new JLabel("[视频封面] 加载中…");
            cover.setFont(UIManagerFont().deriveFont(10f));
            cover.setForeground(UIManagerColor("Label.disabledForeground", Color.GRAY));
            cover.setAlignmentX(Component.LEFT_ALIGNMENT);
            cover.setBorder(BorderFactory.createEmptyBorder(0, 0, 6, 0));
            cover.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            cover.setToolTipText("点封面播放");
            cover.addMouseListener(new java.awt.event.MouseAdapter() {
                @Override
                public void mouseClicked(java.awt.event.MouseEvent e) {
                    playVideo(pageUrl);
                }
            });
            card.add(cover);
            // 搜索 / 详情给的是不带尺寸后缀的原图封面（实测 800KB+），缩略图档换成
            // _720w（30~55KB）；CDN 万一不给这个变体，submitStill 会用原地址再下一次。
            final String coverDownload = ZhihuText.videoCoverUrl(coverUrl, settings.isThumbnailMode());
            ImageSlot coverSlot = new ImageSlot(coverDownload, cover,
                    coverDownload.equals(coverUrl) ? "" : coverUrl);
            coverSlot.cardHost = card;
            slots.add(coverSlot);
        }

        String heading = cleanVideoHeading(title);
        if (heading.length() == 0) {
            heading = "视频";
        }
        JTextArea head = makeTextArea("[视频] " + heading,
                UIManagerFont().deriveFont(Font.BOLD, 13f),
                UIManagerColor("Label.foreground", Color.DARK_GRAY),
                0, 4, 0, 0, innerW);
        head.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.add(head);

        if (meta.length() > 0) {
            JTextArea info = makeTextArea(meta, UIManagerFont().deriveFont(11f),
                    UIManagerColor("Label.disabledForeground", Color.GRAY),
                    0, 6, 0, 0, innerW);
            info.setAlignmentX(Component.LEFT_ALIGNMENT);
            card.add(info);
        }

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        actions.setOpaque(false);
        actions.setAlignmentX(Component.LEFT_ALIGNMENT);
        // FlowLayout 默认还有 5px 上下 vgap，只给 16~24px 会把按钮文字裁掉
        actions.setPreferredSize(new Dimension(0, 26));
        actions.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
        actions.add(actionLink("▶ 播放（浏览器）", () -> playVideo(pageUrl)));
        actions.add(Box.createHorizontalStrut(14));
        actions.add(actionLink("复制直链", () -> copyVideoPlayUrl(pageUrl)));
        // 「在知乎打开」已移除：卡片里给的页面地址不是可播放的视频文件，打开只会看到网页或空白页。
        card.add(actions);
        // BoxLayout 下「最大高度」必须是算出来的真实高度。设成 Integer.MAX_VALUE 会让
        // 父容器误判卡片尺寸、把子组件挤没（离屏渲染实测过）；这里沿用分隔条的写法：
        // 宽度交给父容器拉伸，高度固定。
        int cardH = card.getPreferredSize().height;
        card.setPreferredSize(new Dimension(0, cardH));
        card.setMaximumSize(new Dimension(Integer.MAX_VALUE, cardH));

        doc.add(Box.createVerticalStrut(4));
        doc.add(card);
        doc.add(Box.createVerticalStrut(8));
    }

    /** 通用可点链接标签（视频卡片操作行、文章重试入口共用）。 */
    private JLabel actionLink(String text, Runnable action) {
        JLabel l = new JLabel(text);
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        l.setForeground(accent());
        l.setFont(l.getFont().deriveFont(Font.PLAIN, 11f));
        l.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        l.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                action.run();
            }
        });
        return l;
    }

    /**
     * 视频卡片的锚文本经常把页面 URL 一起带出来：有时独占一行，有时紧跟在标题后面
     * （网页里是 <br> 分隔，clean() 去标签后两段文字就黏在一行）。页面地址不是可播放的
     * mp4 直链，留在标题里只会误导（拿它去打开 / 下载都放不出来），这里不管 URL 出现在
     * 哪一行、行首还是行中，一律连字符整段抹掉，只保留人写的标题；真正的直链由
     * 「复制直链」现取现用。
     */
    private static String cleanVideoHeading(String raw) {
        if (raw == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (String line : raw.split("\\n")) {
            // 去掉行内任意位置的 http(s) 链接（含 ? & = 等查询字符），不是只判断行首
            String t = line.replaceAll("https?://[^\\s<>\"]+", "").trim();
            if (t.length() == 0) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(t);
        }
        // URL 被抹掉后可能留下两个空格（行内前后各一个），合并成单个
        return sb.toString().replaceAll("\\s{2,}", " ").trim();
    }

    private String videoMeta(ZhihuItem item) {
        StringBuilder sb = new StringBuilder("视频");
        if (item.duration > 0) sb.append(" · ").append(ZhihuItem.durationText(item.duration));
        if (item.playCount > 0) sb.append(" · ").append(compact(item.playCount)).append(" 播放");
        if (item.voteupCount > 0) sb.append(" · 赞 ").append(compact(item.voteupCount));
        if (item.author.length() > 0) sb.append(" · ").append(item.author);
        return sb.toString();
    }

    /**
     * 按页面地址现取真正能播的 mp4 直链。
     *
     * <p>新版 {@code /video/{id}} 属于 lens 视频体系，{@code /zvideo/{id}} 属于老的
     * zvideos 体系，两套接口互不通用。先试 lens（网页播放器就是这么取的），
     * 只有老式 zvideo 链接取不到时才退回 zvideos 接口。</p>
     */
    private String resolveVideoPlayUrl(String page, ZhihuApi api) throws ZhihuApi.Failure {
        String id = ZhihuText.videoId(page);
        if (id.length() == 0) {
            throw new ZhihuApi.Failure(-2, "无法从链接里识别视频 id");
        }
        try {
            return api.videoPlayUrlV2(id);
        } catch (ZhihuApi.Failure lensFailure) {
            String zid = ZhihuText.zvideoId(page);
            if (zid.length() == 0) {
                throw lensFailure;
            }
            return api.videoPlayUrl(zid);
        }
    }

    /**
     * 点播放时现取 mp4 直链（auth_key 约 1 小时过期，绝不缓存），交给系统默认浏览器，
     * 由浏览器原生播放器起播，可拖进度 / 全屏，页面不带知乎界面。
     * 取不到直链（付费 / 下架 / 风控）时降级打开规范化后的知乎视频页。
     */
    private void playVideo(final String pageUrl) {
        // 页面地址先规范化：正文里的 href 可能是没渲染完的模板（…?$args），浏览器打开放不出来
        final String page = ZhihuText.canonicalVideoUrl(pageUrl);
        if (page.length() == 0) {
            setStatus("这个视频没有可打开的链接");
            return;
        }
        setStatus("正在获取播放地址…");
        final ZhihuApi api = api();
        async(() -> {
            try {
                final String mp4 = resolveVideoPlayUrl(page, api);
                edt(() -> {
                    if (disposed) return;
                    setStatus("视频 · 已在浏览器打开 mp4 直链（约 1 小时有效）");
                    openUrl(mp4);
                });
            } catch (final ZhihuApi.Failure f) {
                edt(() -> {
                    if (disposed) return;
                    setStatus("拿不到播放地址（" + firstLine(f.getMessage()) + "），已改开知乎视频页");
                    openUrl(page);
                });
            } catch (RuntimeException ex) {
                edt(() -> {
                    if (!disposed) {
                        openUrl(page);
                    }
                });
            }
        });
    }

    /** 复制当前视频的 mp4 直链：和播放一样现取现用，auth_key 过期后需重新点一次。 */
    private void copyVideoPlayUrl(final String pageUrl) {
        final String page = ZhihuText.canonicalVideoUrl(pageUrl);
        if (page.length() == 0) {
            setStatus("这个视频没有可打开的链接");
            return;
        }
        setStatus("正在获取 mp4 直链…");
        final ZhihuApi api = api();
        async(() -> {
            try {
                final String mp4 = resolveVideoPlayUrl(page, api);
                edt(() -> {
                    if (disposed) return;
                    setClipboard(mp4);
                    setStatus("已复制 mp4 直链（约 1 小时有效，过期后重新点一次即可）");
                });
            } catch (final ZhihuApi.Failure f) {
                edt(() -> {
                    if (!disposed) setStatus("复制直链失败：" + firstLine(f.getMessage()));
                });
            } catch (RuntimeException ex) {
                edt(() -> {
                    if (!disposed) setStatus("复制直链失败：" + firstLine(ex.toString()));
                });
            }
        });
    }

    private void loadImages(final List<ImageSlot> slots) {
        final ZhihuApi api = api();
        for (final ImageSlot slot : slots) {
            final boolean gif = ZhihuText.isGif(slot.url);
            // 动图先用 20~30KB 的 .jpg 静态首帧秒开，真动图交给独立队列后台补
            final String stillUrl = gif ? ZhihuText.stillFrameUrl(slot.url) : slot.url;
            submitStill(slot, stillUrl, api);
            if (gif) {
                submitGif(slot, api);
            }
        }
    }

    /** 静态图 / 评论附图：命中缓存立刻上屏，否则丢进并发池下载并按正文宽度缩放。 */
    private void submitStill(final ImageSlot slot, final String url, final ZhihuApi api) {
        submitStill(slot, url, api, true);
    }

    private void submitStill(final ImageSlot slot, final String url, final ZhihuApi api,
                             final boolean allowFallback) {
        if (disposed || url.length() == 0) {
            return;
        }
        final ImageIcon cached = imageCache.get(url);
        if (cached != null) {
            SwingUtilities.invokeLater(() -> applyImage(slot, cached));
            return;
        }
        imagePool.execute(() -> {
            if (disposed) {
                return;
            }
            try {
                byte[] data = api.bytesNoCookie(url);
                BufferedImage src = ImageIO.read(new ByteArrayInputStream(data));
                if (src == null) {
                    throw new IllegalArgumentException("不是可识别的图片");
                }
                final ImageIcon icon = scaleForDoc(src);
                imageCache.put(url, icon);
                SwingUtilities.invokeLater(() -> applyImage(slot, icon));
            } catch (Exception ex) {
                // 视频封面的 _720w 变体不一定存在，退回原始 cover_url 再试一次
                if (allowFallback && slot.fallback.length() > 0 && !slot.fallback.equals(url)) {
                    submitStill(slot, slot.fallback, api, false);
                    return;
                }
                // 动图首帧取不到就留着占位，等 submitGif() 把真动图补上
                if (!ZhihuText.isGif(slot.url)) {
                    failImage(slot);
                }
            }
        });
    }

    private ImageIcon scaleForDoc(BufferedImage src) {
        final int maxW = Math.max(200, contentWidth() - 20);
        int w = Math.min(maxW, src.getWidth());
        int h = Math.max(1, (int) (src.getHeight() * (double) w / src.getWidth()));
        if (h > 900) {
            h = 900;
            w = Math.max(1, (int) (src.getWidth() * (double) h / src.getHeight()));
        }
        BufferedImage dst = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = dst.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(src, 0, 0, w, h, null);
        g.dispose();
        return new ImageIcon(dst);
    }

    /**
     * 真动图：单独一条线程慢慢下 10MB 的 gif，不占用静态图的并发池。
     * 成功用 ImageIcon(byte[]) 上屏（Swing 逐帧重绘），失败就保留已秒开的首帧静态图。
     */
    private void submitGif(final ImageSlot slot, final ZhihuApi api) {
        final String key = "gif:" + slot.url;
        final ImageIcon cached = imageCache.get(key);
        if (cached != null) {
            SwingUtilities.invokeLater(() -> applyImage(slot, cached));
            return;
        }
        gifPool.execute(() -> {
            if (disposed) {
                return;
            }
            try {
                byte[] data = api.bytesNoCookie(slot.url);
                if (data.length < 6 || !"GIF".equals(new String(data, 0, 3, "US-ASCII"))) {
                    return;
                }
                final ImageIcon icon = new ImageIcon(data);
                if (icon.getIconWidth() <= 0) {
                    return;
                }
                // 动图解码后比静态图占内存得多，单独限制只留最近 6 张，避免缓存被大图撑爆
                synchronized (imageCache) {
                    String oldest = null;
                    int count = 0;
                    for (Map.Entry<String, ImageIcon> en : imageCache.entrySet()) {
                        if (en.getKey().startsWith("gif:")) {
                            count++;
                            if (oldest == null) {
                                oldest = en.getKey(); // access-order 下第一个即最旧
                            }
                        }
                    }
                    if (count >= 6 && oldest != null) {
                        imageCache.remove(oldest);
                    }
                    imageCache.put(key, icon);
                }
                SwingUtilities.invokeLater(() -> applyImage(slot, icon));
            } catch (Exception ignored) {
                // 动图太大 / 超时 / CDN 拒绝：静态首帧已经显示，不影响阅读
            }
        });
    }

    private void failImage(final ImageSlot slot) {
        String shortUrl = slot.url.length() > 48 ? slot.url.substring(0, 48) + "…" : slot.url;
        final String msg = "<html><div style='width:" + contentWidth()
                + "px'>[图片加载失败] " + escape(shortUrl) + "</div></html>";
        SwingUtilities.invokeLater(() -> {
            if (!disposed) {
                slot.label.setText(msg);
                reflowCard(slot);
            }
        });
    }

    private void applyImage(ImageSlot slot, ImageIcon icon) {
        // 下载完成前用户可能已切到别的问题，旧文档的标签已被 removeAll 摘掉；
        // 此时再 setIcon/revalidate 会扰动新文档的布局（加重滚动闪烁）
        if (disposed || slot.label.getParent() == null) {
            return;
        }
        slot.label.setText("");
        slot.label.setIcon(icon);
        reflowCard(slot);
        slot.label.revalidate();
    }

    /**
     * 视频封面异步到达后重算卡片高度。建卡时封面还是「加载中…」占位（约 20px 高），
     * 卡片高度被固化成那个小值；真实封面多为竖图（实测 720×1108），若沿用一个冻结值，
     * BoxLayout 会把 900px 高的图片裁成顶部一条横带。这里清掉 BoxLayout 的缓存要求，
     * 按新内容重算高度并同步 preferred / maximum，卡片即可随图片长高。
     */
    private void reflowCard(ImageSlot slot) {
        JPanel card = slot.cardHost;
        if (card == null || card.getParent() == null) {
            return;
        }
        java.awt.LayoutManager lm = card.getLayout();
        if (lm instanceof BoxLayout) {
            ((BoxLayout) lm).invalidateLayout(card);
        }
        int natural = lm.preferredLayoutSize(card).height;
        card.setPreferredSize(new Dimension(0, natural));
        card.setMaximumSize(new Dimension(Integer.MAX_VALUE, natural));
        card.revalidate();
    }

    /** doc 里有嵌套的头像行 JPanel，递归把本次渲染出的表情文字块全收上来。 */
    private static void collectEmojiAreas(Container c, List<EmojiTextArea> out) {
        for (Component comp : c.getComponents()) {
            if (comp instanceof EmojiTextArea) {
                EmojiTextArea ta = (EmojiTextArea) comp;
                if (!ta.emojiMarks().isEmpty()) {
                    out.add(ta);
                }
            } else if (comp instanceof Container) {
                collectEmojiAreas((Container) comp, out);
            }
        }
    }

    /**
     * 表情小图：按 URL 去重后并发下载，成功后让所有引用它的文字块重绘。
     * 只在「缩略图 / 原图」档由 finishDoc() 调用；纯文字档连这个方法都不进，
     * 不产生任何表情图片请求，[捂脸] 原文原样保留。下载失败同样保留原文。
     */
    private void loadEmojis(final List<EmojiTextArea> areas) {
        final Map<String, List<EmojiTextArea>> byUrl = new HashMap<String, List<EmojiTextArea>>();
        for (EmojiTextArea a : areas) {
            for (ZhihuEmoji.Mark m : a.emojiMarks()) {
                List<EmojiTextArea> l = byUrl.get(m.url);
                if (l == null) {
                    l = new ArrayList<EmojiTextArea>();
                    byUrl.put(m.url, l);
                }
                l.add(a);
            }
        }
        if (byUrl.isEmpty()) {
            return;
        }
        final ZhihuApi api = api();
        for (final Map.Entry<String, List<EmojiTextArea>> e : byUrl.entrySet()) {
            final String url = e.getKey();
            // 和正文大图的缩放结果分开缓存，表情存原始 66×66 小图，绘制时按行高缩
            final String key = "emoji:" + url;
            final ImageIcon cached = imageCache.get(key);
            if (cached != null) {
                final ImageIcon ic = cached;
                SwingUtilities.invokeLater(() -> applyEmojiToAreas(e.getValue(), url, ic));
                continue;
            }
            imagePool.execute(() -> {
                if (disposed) {
                    return;
                }
                try {
                    byte[] data = api.bytesNoCookie(url);
                    BufferedImage src = ImageIO.read(new ByteArrayInputStream(data));
                    if (src == null) {
                        return;
                    }
                    final ImageIcon icon = new ImageIcon(src);
                    imageCache.put(key, icon);
                    SwingUtilities.invokeLater(() -> applyEmojiToAreas(e.getValue(), url, icon));
                } catch (Exception ignored) {
                    // 单个表情取不到不影响别的：文字标记原样保留
                }
            });
        }
    }

    private void applyEmojiToAreas(List<EmojiTextArea> areas, String url, ImageIcon icon) {
        if (disposed) {
            return;
        }
        for (EmojiTextArea a : areas) {
            // 用户可能已切到别的问题，旧文字块已被 removeAll 摘掉
            if (a.getParent() != null) {
                a.emojiLoaded(url, icon);
            }
        }
    }

    /** 头像并发下载 + LRU 缓存（key 带前缀，和正文大图的缩放结果区分开）。失败保留首字占位圆。 */
    private void loadAvatars(final List<AvatarSlot> slots) {
        final ZhihuApi api = api();
        for (final AvatarSlot slot : slots) {
            final String key = "avatar:" + slot.url;
            final ImageIcon cached = imageCache.get(key);
            if (cached != null) {
                final ImageIcon ic = cached;
                SwingUtilities.invokeLater(() -> applyAvatar(slot, ic));
                continue;
            }
            imagePool.execute(() -> {
                if (disposed) {
                    return;
                }
                try {
                    byte[] data = api.bytesNoCookie(slot.url);
                    BufferedImage src = ImageIO.read(new ByteArrayInputStream(data));
                    if (src == null || src.getWidth() <= 0 || src.getHeight() <= 0) {
                        return;
                    }
                    final ImageIcon icon = roundAvatar(src, ZhihuConst.AVATAR_SIZE);
                    imageCache.put(key, icon);
                    SwingUtilities.invokeLater(() -> applyAvatar(slot, icon));
                } catch (Exception ignored) {
                    // 头像加载失败不打断阅读，保留首字占位圆
                }
            });
        }
    }

    private void applyAvatar(AvatarSlot slot, ImageIcon icon) {
        // 下载期间用户可能切了栏目 / 纯文字模式，旧标签已被 removeAll 摘掉
        if (disposed || slot.label.getParent() == null) {
            return;
        }
        slot.label.setText("");
        slot.label.setIcon(icon);
        slot.label.revalidate();
        slot.label.repaint();
    }

    /** 没有头像 / 还没下载完时的首字占位圆，保证行高稳定、不塌陷。 */
    private static ImageIcon initialAvatar(String name) {
        int size = ZhihuConst.AVATAR_SIZE;
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        Color base = accent();
        g.setColor(new Color(Math.max(0, base.getRed() - 25),
                Math.max(0, base.getGreen() - 20),
                Math.min(255, base.getBlue() + 15)));
        g.fillOval(0, 0, size, size);
        String ch = name.length() > 0 ? name.substring(0, 1) : "知";
        Font f = UIManagerFont().deriveFont(Font.BOLD, 14f);
        g.setFont(f);
        g.setColor(Color.WHITE);
        java.awt.FontMetrics fm = g.getFontMetrics();
        g.drawString(ch, (size - fm.stringWidth(ch)) / 2,
                (size - fm.getHeight()) / 2 + fm.getAscent());
        g.dispose();
        return new ImageIcon(img);
    }

    /** 居中裁成正方形再做圆形裁剪，避免头像被拉伸变形；圆形外保持透明。 */
    private static ImageIcon roundAvatar(BufferedImage src, int size) {
        BufferedImage dst = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = dst.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setClip(new java.awt.geom.Ellipse2D.Float(0, 0, size, size));
        int side = Math.min(src.getWidth(), src.getHeight());
        int sx = (src.getWidth() - side) / 2;
        int sy = (src.getHeight() - side) / 2;
        g.drawImage(src, 0, 0, size, size, sx, sy, sx + side, sy + side, null);
        g.dispose();
        return new ImageIcon(dst);
    }

    // ---------------- 杂项 ----------------

    /**
     * 通用文档区消息面板：用于空态 / 错误态。
     * 右侧文档区被清空后显示标题 + 说明文字；retry 非空时额外显示一个醒目的「⟳ 重试」按钮，
     * 点击即重新执行上次失败的动作（通常是 lastListRetry 或重新打开当前问题）。
     * 之后任意一次成功的加载都会自然覆盖这个面板。
     */
    private void showDocMessage(String title, String msg, Runnable retry) {
        doc.removeAll();
        addTitle(title);
        if (msg != null && msg.trim().length() > 0) {
            addText(msg);
        }
        if (retry != null) {
            JButton retryBtn = new JButton("⟳ 重试");
            retryBtn.setAlignmentX(Component.LEFT_ALIGNMENT);
            retryBtn.setBorder(BorderFactory.createEmptyBorder(6, 16, 6, 16));
            retryBtn.setFocusable(true);
            retryBtn.addActionListener(e -> {
                if (disposed) {
                    return;
                }
                doc.removeAll();
                retry.run();
            });
            doc.add(Box.createVerticalStrut(8));
            doc.add(retryBtn);
        }
        doc.add(Box.createVerticalGlue());
        scrollToTopOnRender = true;
        finishDoc();
        syncDocChrome();
    }

    private void showWelcome() {
        viewingQuestion = false;
        viewingUser = false;
        historyMode = false;   // 回到欢迎页时左侧不再是历史视图
        historyNext = "";
        historyLoading = false;
        answerFirstLoaded = false;
        answerLoading = false;
        userAnswerOffset = 0;
        userAnswerHasMore = false;
        userAnswerTotal = 0;
        currentTitle = "知乎阅读";
        currentQuestionId = "";
        clearCommentState();
        doc.removeAll();
        addTitle("知乎阅读 · 原生文档视图");
        addText("这不是内嵌浏览器：内容来自知乎 Web 接口，正文由 IDE 原生控件逐段渲染。");
        addText("第一步：点顶部「Cookie」，把浏览器里 www.zhihu.com 的整串 Cookie 粘进来（只存在本机）。");
        addText("第二步：点「热榜」或「推荐」，再点左侧任意条目，右侧直接展开回答列表；文章会在插件内读全文，视频显示封面卡片（点「播放」在浏览器打开）。");
        addText("第三步：顶部搜索框可选「全部 / 问题 / 用户 / 视频」后回车；点用户进入 TA 的主页，按 20 条/页翻页看回答。");
        addText("问题页可切「排序：默认 / 最新」、点「加载更多回答」继续翻；长回答底部可「展开全文 / 收起该回答」，回答下方可看评论与评论附图。");
        addText("「历史」读取当前知乎账号的浏览记录（和网页「最近浏览」一致，不是插件本机记录），左下角可翻页。");
        addText("图片三档循环：「当前：纯文字」不发任何图片请求（表情也只留 [名称] 文字）→「缩略图」下小图、动图先秒开首帧 →「原图」下原尺寸；头像随档位开关，切档保持阅读位置。");
        addText("「收起工具栏」只隐藏按钮和搜索栏（可再展开），自定义快捷键（老板键）才是隐藏整个窗口；切档时底部状态栏会显示当前档位。");
        addText("窗口缩得太小时，后面的按钮行会被挡住：这时第一行末尾会自动出现「更多 ▾」，点开就是全部功能的菜单（含搜索入口），把窗口拉大后它会自动消失。");
        addText("快捷键（默认 Ctrl+Alt+Z 隐藏/呼出窗口）可自定义，另一个快捷键用于一键切换图片档位；点「快捷键」按钮即可设置。");
        addText("连续点开多条时请求会自动错峰、遇到临时 403 自动重试；文章若仍加载失败，正文里会有「重新加载全文」入口，不会自动跳浏览器。");
        doc.add(Box.createVerticalGlue());
        scrollToTopOnRender = true;
        finishDoc();
        prevAnswerButton.setVisible(false);
        moreAnswerButton.setVisible(true);
        moreAnswerButton.setEnabled(false);
        countLabel.setText(" ");
        setTitleText("知乎阅读");
        collapsedTitleLabel.setText("已折叠 · 知乎阅读");
        syncButtons();
    }

    private void showCookieDialog() {
        JTextArea area = new JTextArea(settings.getCookie(), 8, 58);
        area.setLineWrap(true);
        area.setWrapStyleWord(false);
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
        JCheckBox markBox = new JCheckBox(
                "把插件里读过的文章/回答/视频同步到知乎账号「最近浏览」（实验，默认关）",
                settings.isWriteAccountHistory());
        markBox.setToolTipText("实验功能：开启后在插件内每次点开内容会异步回写账号浏览记录（POST /api/v4/read_history/add）。"
                + "与阅读链路完全隔离、失败静默，不会拖慢刷知乎；关闭则完全不写账号。");
        JCheckBox clearBox = new JCheckBox("清空 Cookie（退出登录，确定后生效）", false);
        clearBox.setToolTipText("勾选并确定后，会清掉当前 Cookie 并退出登录；不勾选则按上方文本框更新/保留 Cookie。");
        JPanel p = new JPanel(new BorderLayout(0, 5));
        p.add(new JLabel("粘贴浏览器里 www.zhihu.com 的整串 Cookie（仅保存在本机 IDE 配置）："),
                BorderLayout.NORTH);
        p.add(new JScrollPane(area), BorderLayout.CENTER);
        JPanel south = new JPanel(new BorderLayout(0, 4));
        south.add(new JLabel("F12 → Network → 任选 zhihu.com 请求 → Request Headers → Cookie，整串复制。"),
                BorderLayout.NORTH);
        south.add(markBox, BorderLayout.CENTER);
        south.add(clearBox, BorderLayout.SOUTH);
        p.add(south, BorderLayout.SOUTH);
        int r = JOptionPane.showConfirmDialog(this, p, "设置知乎 Cookie",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (r != JOptionPane.OK_OPTION) {
            return;
        }
        settings.setWriteAccountHistory(markBox.isSelected());
        if (clearBox.isSelected()) {
            settings.setCookie("");
            resetForCookieChange();
            showWelcome();
            syncButtons();
            setStatus("已清空 Cookie（退出登录）");
            return;
        }
        settings.setCookie(ZhihuApi.normalizeCookie(area.getText()));
        resetForCookieChange();
        if (!api().hasCookie()) {
            setStatus("已清除 Cookie");
            showWelcome();
            syncButtons();
            return;
        }
        setStatus("Cookie 已更新，正在加载…");
        loadFeed(true);
    }

    private void showBossKeyDialog() {
        JLabel bossHint = new JLabel("快捷键（隐藏/呼出窗口）：点击下方输入框后按下组合键（如 Ctrl+Alt+Z）");
        JTextField bossField = new JTextField(BossKeyUtil.display(settings.getBossKey()), 22);
        bossField.setEditable(false);
        bossField.setFocusable(true);
        JLabel imgHint = new JLabel("切换图片显示（纯文字/图文）：点击下方输入框后按下组合键（如 Ctrl+Alt+M）");
        JTextField imgField = new JTextField(BossKeyUtil.display(settings.getImageToggleKey()), 22);
        imgField.setEditable(false);
        imgField.setFocusable(true);

        final String[] bossSpec = {null};
        final String[] imgSpec = {null};
        bossField.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                captureKey(e, bossSpec, bossField);
            }
        });
        imgField.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                captureKey(e, imgSpec, imgField);
            }
        });

        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.add(bossHint);
        p.add(bossField);
        p.add(Box.createVerticalStrut(10));
        p.add(imgHint);
        p.add(imgField);

        int r = JOptionPane.showConfirmDialog(this, p, "自定义快捷键",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (r != JOptionPane.OK_OPTION) {
            return;
        }
        if (bossSpec[0] != null) {
            settings.setBossKey(bossSpec[0]);
            BossKeyUtil.applyTo(ZhihuConst.BOSS_ACTION_ID, bossSpec[0]);
        }
        if (imgSpec[0] != null) {
            settings.setImageToggleKey(imgSpec[0]);
            BossKeyUtil.applyTo(ZhihuConst.IMAGE_TOGGLE_ACTION_ID, imgSpec[0]);
        }
        StringBuilder sb = new StringBuilder("快捷键已更新：隐藏/呼出窗口 ")
                .append(BossKeyUtil.display(settings.getBossKey()))
                .append("，切换图片 ").append(BossKeyUtil.display(settings.getImageToggleKey()));
        setStatus(sb.toString());
    }

    /** 在输入框里捕获一次组合键，写入 spec 数组并回显。 */
    private void captureKey(KeyEvent e, String[] spec, JTextField field) {
        int code = e.getKeyCode();
        // 只按修饰键不算，等一个真正的按键
        if (code == KeyEvent.VK_CONTROL || code == KeyEvent.VK_ALT
                || code == KeyEvent.VK_SHIFT || code == KeyEvent.VK_META
                || code == KeyEvent.VK_ALT_GRAPH) {
            return;
        }
        int mods = e.getModifiersEx() & BossKeyUtil.MODIFIER_MASK;
        // 至少带一个修饰键，避免把普通打字键设成快捷键
        if (mods == 0) {
            field.setText("请带一个修饰键（Ctrl / Alt / Shift / Command）再按一次");
            return;
        }
        String s = BossKeyUtil.encode(e.getModifiersEx(), code);
        spec[0] = s;
        field.setText(BossKeyUtil.display(s));
    }

    /**
     * 读取插件版本号：直接从本插件 jar 内的 META-INF/plugin.xml 解析 <version>，
     * 不依赖随 IDE 版本漂移的 PluginManager API。读取失败（如非 jar 运行）回退到内置常量。
     */
    private static String pluginVersion() {
        try {
            java.security.CodeSource cs = ZhihuReaderPanel.class.getProtectionDomain().getCodeSource();
            if (cs != null) {
                java.net.URL loc = cs.getLocation();
                if (loc != null) {
                    java.io.File f = new java.io.File(loc.toURI());
                    if (f.isFile() && f.getName().endsWith(".jar")) {
                        try (java.util.jar.JarFile jf = new java.util.jar.JarFile(f)) {
                            java.util.jar.JarEntry e = jf.getJarEntry("META-INF/plugin.xml");
                            if (e != null) {
                                try (java.io.InputStream in = jf.getInputStream(e)) {
                                    java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                                    byte[] buf = new byte[4096];
                                    int n;
                                    while ((n = in.read(buf)) > 0) {
                                        bos.write(buf, 0, n);
                                    }
                                    String s = new String(bos.toByteArray(),
                                            java.nio.charset.StandardCharsets.UTF_8);
                                    java.util.regex.Matcher m =
                                            java.util.regex.Pattern.compile("<version>([^<]+)</version>")
                                                    .matcher(s);
                                    if (m.find()) {
                                        return m.group(1).trim();
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
            // 读取失败（如非 jar 运行、IDE 沙箱限制）用内置常量兜底
        }
        return "1.0.2"; // 与 plugin.xml 的 version 同步；仅作读取失败时的兜底
    }

    private void showHelp() {
        JTextArea area = new JTextArea(
                "【怎么用】\n"
                        + "1. 浏览器登录知乎 → F12 → Network → 选一个 zhihu.com 请求\n"
                        + "   → Request Headers → Cookie，把整串复制进「Cookie」。\n"
                        + "2. 「热榜」列问题（带热度与回答数）；「推荐」列回答和文章。\n"
                        + "3. 点任意条目会直接展开该问题的回答列表，当前这条回答置顶；\n"
                        + "   可切「排序：默认/最新」、点「加载更多回答」一直往下翻。\n"
                        + "4. 顶部搜索框选「全部/问题/用户/视频」后回车或点「搜索」；点用户进入 TA 的主页，\n"
                        + "   回答按 20 条/页分页显示，底部「上一页 / 下一页」翻页，点回答下方看评论。\n"
                        + "5. 文章会在插件内读全文，视频显示封面/时长/播放数卡片，点「播放」在浏览器打开 mp4；\n"
                        + "   长回答默认只显示前 1000 字，底部点「展开全文」看完整，再点「收起该回答」折回去。\n"
                        + "6. 点「最近浏览」读取当前知乎账号的最近浏览记录（与网页「最近浏览」相同，需要登录态）；\n"
                        + "   左下角「加载更多最近浏览」翻页；返回热榜/推荐点对应栏目按钮即可。插件不往本机写阅读记录。\n"
                        + "7. 「收起工具栏」只隐藏上方按钮和搜索栏（折叠条上点「展开工具栏」恢复）；\n"
                        + "   窗口太小挡住按钮时，第一行末尾会出现「更多 ▾」，点开可用全部功能。\n"
                        + "   要隐藏整个窗口请用自定义快捷键（老板键）。\n"
                        + "8. 图片三档循环：纯文字（不发任何图片请求，表情只留 [名称] 文字）\n"
                        + "   → 缩略图（小图、动图先秒开首帧再补真动图）→ 原图；头像随档位开关，\n"
                        + "   切档保持当前阅读位置，底部状态栏会显示当前档位。\n"
                        + "   点头像或作者名可进入该答主的主页，分页看完 TA 的全部回答。\n"
                        + "9. 点「Cookie」在弹窗里勾选「清空 Cookie」退出登录；点「快捷键」可自定义两个快捷键：\n"
                        + "   一键隐藏/呼出窗口，以及一键循环切换图片三档。\n\n"
                        + "【关于风控】\n"
                        + "插件只请求知乎自有域（www.zhihu.com 与专栏文章正文接口）下、\n"
                        + "浏览器页面自己会用的 Web 接口，只携带你本人的 Cookie、固定 UA，\n"
                        + "不伪造指纹、不复算签名、不自动轮询。请求全部由你的点击触发。\n"
                        + "带 Cookie 的 JSON 请求统一取号错峰（相邻 ≥260ms），临时 403/429/5xx\n"
                        + "自动退避重试最多 3 次；图片 CDN 才用 4 线程并发。\n"
                        + "若持续返回 401/403，请在浏览器里完成登录或验证后重新复制 Cookie；\n"
                        + "插件不会尝试绕过验证码或任何平台安全机制。\n\n"
                        + "【隐私】\n"
                        + "Cookie 只存在本机 IDE 配置文件 zhihu-reader.xml，不会上传，\n"
                        + "也不会写进插件包；点「清空Cookie」即可删除。\n\n"
                        + "【版本】\n"
                        + "当前版本：v" + pluginVersion() + "（插件 id：com.moyu.zhihu.native.reader）。",
                20, 62);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setFont(new Font(Font.DIALOG, Font.PLAIN, 12));
        JOptionPane.showMessageDialog(this, new JScrollPane(area), "使用说明 · v" + pluginVersion(),
                JOptionPane.INFORMATION_MESSAGE);
    }

    private void openInBrowser() {
        String url = null;
        ZhihuItem selected = list.getSelectedValue();
        if (selected != null && "video".equals(selected.type) && selected.webUrl.length() > 0) {
            openUrl(selected.webUrl);
            return;
        }
        if (viewingUser && currentUserToken.length() > 0) {
            url = "https://www.zhihu.com/people/" + currentUserToken;
        } else if (currentQuestionId.length() > 0) {
            url = "https://www.zhihu.com/question/" + currentQuestionId;
        } else if (selected != null && selected.webUrl.length() > 0) {
            url = selected.webUrl;
        }
        if (url == null) {
            setStatus("当前没有可打开的页面");
            return;
        }
        openUrl(url);
    }

    /**
     * 写回答：在插件内弹出编辑器（纯文本 / 基础 Markdown），写完可直接「存草稿」或「发布」到知乎，
     * 不再依赖浏览器。content 以 HTML 形式提交，发布前会二次确认（公开发布）。
     */
    private void writeAnswer() {
        if (currentQuestionId.length() == 0) {
            setStatus("当前不是问题页面，无法写回答");
            return;
        }
        if (!api().hasCookie()) {
            setStatus("还没设置 Cookie，无法写回答（设置里粘贴知乎登录 Cookie）");
            return;
        }
        final String qid = currentQuestionId;
        final String qtitle = currentTitle;

        final javax.swing.JDialog dlg = new javax.swing.JDialog(
                (java.awt.Frame) null,
                "写回答" + (qtitle.length() > 0 ? " · " + qtitle : ""), false);
        dlg.setLayout(new BorderLayout(8, 8));
        dlg.setPreferredSize(new Dimension(680, 520));

        final JTextArea area = new JTextArea();
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 14));
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setMargin(new java.awt.Insets(8, 8, 8, 8));
        JScrollPane sp = new JScrollPane(area);
        dlg.add(sp, BorderLayout.CENTER);

        JLabel hint = new JLabel("<html>支持基础 Markdown：<b># 标题</b>、<b>**加粗**</b>、<b>*斜体*</b>、"
                + "<code>`代码`</code>、<b>- 列表</b>、<b>&gt; 引用</b>。内容以 HTML 提交到知乎。</html>");
        hint.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
        final JLabel status = new JLabel(" ");
        final JButton loadBtn = new JButton("载入草稿");
        final JButton draftBtn = new JButton("存草稿");
        final JButton publishBtn = new JButton("发布");
        final JButton cancelBtn = new JButton("取消");

        loadBtn.addActionListener(e -> {
            status.setText("读取草稿中…");
            async(() -> {
                try {
                    String html = api().getDraft(qid);
                    edt(() -> {
                        if (html == null || html.length() == 0) {
                            status.setText("没有已存草稿，直接写吧");
                        } else {
                            area.setText(htmlToText(html));
                            status.setText("已载入上次草稿");
                        }
                    });
                } catch (Throwable t) {
                    edt(() -> status.setText("读取草稿失败：" + firstLine(t.getMessage())));
                }
            });
        });

        draftBtn.addActionListener(e -> {
            final String text = area.getText();
            if (text.trim().length() == 0) {
                status.setText("内容为空，写点东西再存");
                return;
            }
            status.setText("保存中…");
            draftBtn.setEnabled(false);
            publishBtn.setEnabled(false);
            loadBtn.setEnabled(false);
            async(() -> {
                try {
                    api().saveDraft(qid, ZhihuApi.toHtml(text));
                    edt(() -> { status.setText("草稿已保存 ✓"); draftBtn.setEnabled(true); publishBtn.setEnabled(true); loadBtn.setEnabled(true); });
                } catch (Throwable t) {
                    edt(() -> { status.setText("保存失败：" + firstLine(t.getMessage())); draftBtn.setEnabled(true); publishBtn.setEnabled(true); loadBtn.setEnabled(true); });
                }
            });
        });

        publishBtn.addActionListener(e -> {
            final String text = area.getText();
            if (text.trim().length() == 0) {
                status.setText("内容为空，写点东西再发布");
                return;
            }
            int ok = JOptionPane.showConfirmDialog(dlg,
                    "回答将公开发布到知乎，确认发布？\n（发布后所有人都能看到，且需遵守知乎社区规范）",
                    "确认发布", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
            if (ok != JOptionPane.YES_OPTION) {
                return;
            }
            status.setText("发布中…");
            draftBtn.setEnabled(false);
            publishBtn.setEnabled(false);
            loadBtn.setEnabled(false);
            async(() -> {
                try {
                    api().publishAnswer(qid, ZhihuApi.toHtml(text));
                    edt(() -> { status.setText("已发布 ✓"); dlg.dispose(); });
                } catch (Throwable t) {
                    edt(() -> { status.setText("发布失败：" + firstLine(t.getMessage())); draftBtn.setEnabled(true); publishBtn.setEnabled(true); loadBtn.setEnabled(true); });
                }
            });
        });

        cancelBtn.addActionListener(e -> dlg.dispose());

        JPanel bar = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        bar.add(loadBtn);
        bar.add(draftBtn);
        bar.add(publishBtn);
        bar.add(cancelBtn);

        JPanel south = new JPanel(new BorderLayout(4, 4));
        south.add(hint, BorderLayout.NORTH);
        south.add(status, BorderLayout.CENTER);
        south.add(bar, BorderLayout.SOUTH);
        dlg.add(south, BorderLayout.SOUTH);

        dlg.pack();
        dlg.setLocationRelativeTo(null);
        dlg.setVisible(true);

        // 打开后自动拉一次草稿，方便续写
        loadBtn.doClick();
    }

    /** 把知乎草稿 content（HTML）还原成可继续编辑的纯文本。 */
    private static String htmlToText(String html) {
        if (html == null) return "";
        String s = html
                .replaceAll("(?i)<br\\s*/?>", "\n")
                .replaceAll("(?i)</p>", "\n")
                .replaceAll("(?i)<p[^>]*>", "")
                .replaceAll("(?i)</li>", "\n")
                .replaceAll("(?i)<li[^>]*>", "- ")
                .replaceAll("(?i)<h[1-6][^>]*>", "# ")
                .replaceAll("(?i)</h[1-6]>", "\n")
                .replaceAll("(?i)<blockquote[^>]*>", "> ")
                .replaceAll("(?i)</blockquote>", "\n")
                .replaceAll("(?i)<[^>]+>", "")
                .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ");
        return s.replaceAll("\\n{3,}", "\n\n").trim();
    }

    private void openUrl(String url) {
        try {
            java.awt.Desktop.getDesktop().browse(new URI(url));
        } catch (Exception ex) {
            setStatus("无法打开浏览器：" + ex.getMessage());
        }
    }

    private void hideWindow() {
        try {
            toolWindow.hide(null);
        } catch (Throwable ignored) {
            // 老版本可能只有无参 default 方法
        }
    }

    private void setStatus(String text) {
        statusLabel.setText(text.length() > 160 ? text.substring(0, 160) + "…" : text);
    }

    /** 列表类加载（热榜 / 推荐 / 搜索）失败：只更新状态栏，不动右侧正在读的正文。 */
    private void failList(int seq, ZhihuApi.Failure f) {
        final Runnable retry = lastListRetry;
        edt(() -> {
            if (outdated(seq)) return;
            syncButtons();
            setStatus("加载失败：" + firstLine(f.getMessage()));
            // 清空右侧文档，给一个带「重试」按钮的错误面板，避免只静默写状态栏
            showDocMessage("列表加载失败",
                    f.getMessage() + "\n\n排查：① 浏览器里能否正常打开知乎；"
                            + "② Cookie 是否过期，重新复制一次；"
                            + "③ 若浏览器里出现验证码 / 滑块，请先在浏览器手动通过。插件不会尝试绕过验证。",
                    retry);
        });
    }

    private void fail(int seq, ZhihuApi.Failure f) {
        edt(() -> {
            if (outdatedDoc(seq)) return;
            // 首屏失败后允许再次触发，否则按钮会一直认为「已经加载过」
            answerFirstLoaded = false;
            answerLoading = false;
            setStatus("加载失败：" + firstLine(f.getMessage()));
            // 重试 = 重新拉取当前问题的回答（首屏从空开始）
            final String qid = currentQuestionId;
            final String qtitle = currentTitle;
            showDocMessage("加载失败",
                    f.getMessage() + "\n\n排查：① 浏览器里能否正常打开知乎；"
                            + "② Cookie 是否过期，重新复制一次；"
                            + "③ 若浏览器里出现验证码 / 滑块，请先在浏览器手动通过。插件不会尝试绕过验证。",
                    qid.length() > 0 ? () -> openQuestion(qid, qtitle) : null);
        });
    }

    private boolean outdated(int seq) {
        return disposed || seq != requestSeq;
    }

    /** 右侧正文请求是否已被 newer 的正文请求 / 全局取消作废。与左侧列表互不影响。 */
    private boolean outdatedDoc(int seq) {
        return disposed || seq != docSeq;
    }

    private void async(final Runnable task) {
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            try {
                task.run();
            } catch (Throwable t) {
                edt(() -> setStatus("请求异常：" + t));
            }
        });
    }

    private void edt(Runnable task) {
        ApplicationManager.getApplication().invokeLater(task);
    }

    private int contentWidth() {
        int w = docScroll.getViewport().getWidth();
        // 减 40：左右各 12px 内边距 + 竖直滚动条，留够余量就不会横向溢出
        return Math.max(180, (w > 0 ? w : 460) - 40);
    }

    private Font bodyFont() {
        Font base = UIManagerFont();
        float size = (base.getSize2D() + 1f) * settings.getFontScale();
        return base.deriveFont(Font.PLAIN, Math.max(11f, size));
    }

    private static Color accent() {
        Color c = UIManagerColor("Link.foreground", null);
        return c == null ? new Color(70, 120, 190) : c;
    }

    private static String compact(long n) {
        return n >= 10000 ? String.format(Locale.CHINA, "%.1f 万", n / 10000.0) : String.valueOf(n);
    }

    @Override
    public void dispose() {
        disposed = true;
        requestSeq++;
        docSeq++;
        if (activePanel == this) activePanel = null;
        imageCache.clear();
        clearCommentState();
        answers.clear();
        feedItems.clear();
        imagePool.shutdownNow();
        gifPool.shutdownNow();
    }

    // ---------------- 小工具 ----------------

    private static String firstLine(String s) {
        if (s == null) return "";
        int i = s.indexOf('\n');
        return i < 0 ? s : s.substring(0, i);
    }

    private static String escape(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("\n", "<br>");
    }

    private static Color UIManagerColor(String key, Color fallback) {
        Color c = javax.swing.UIManager.getColor(key);
        return c == null ? fallback : c;
    }

    /** 由 IDE 背景亮度判断是否深色主题；取不到时按浅色处理。 */
    private static boolean isDarkTheme() {
        Color bg = javax.swing.UIManager.getColor("List.background");
        if (bg == null) bg = javax.swing.UIManager.getColor("Panel.background");
        if (bg == null) return false;
        return (0.299 * bg.getRed() + 0.587 * bg.getGreen() + 0.114 * bg.getBlue()) / 255.0 < 0.5;
    }

    /** 列表项悬停底色：深色主题下跟随主题，避免浅色主题硬编码的浅蓝块。 */
    private static Color hoverBackground(Color normalBg, Color selBg) {
        double lum = (0.299 * normalBg.getRed()
                + 0.587 * normalBg.getGreen()
                + 0.114 * normalBg.getBlue()) / 255.0;
        if (lum < 0.5) {
            return blend(normalBg, selBg, 0.28f);
        }
        return new Color(236, 242, 248);
    }

    private static Color blend(Color a, Color b, float ratio) {
        return new Color(
                Math.round(a.getRed() + (b.getRed() - a.getRed()) * ratio),
                Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * ratio),
                Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * ratio));
    }

    private static Font UIManagerFont() {
        Font f = javax.swing.UIManager.getFont("Label.font");
        return f == null ? new Font(Font.DIALOG, Font.PLAIN, 12) : f;
    }

    /**
     * 列表单元：两行原生折行文字，跟随 IDE 主题色。
     *
     * <p>这里不再用 JLabel + HTML：Swing 的老 HTML 引擎在中文折行边界会吞字，
     * 标题显示不全（正文区 4.1.3 已因此改用 JTextArea，列表此前漏改）。
     * JTextArea 按单元实际可用宽度折行，行数由 preferredHeight 决定，文字一字不丢。</p>
     */
    private final class ItemRenderer extends JPanel implements ListCellRenderer<ZhihuItem> {
        private final JTextArea title = new JTextArea();
        private final JTextArea meta = new JTextArea();

        ItemRenderer() {
            setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
            setBorder(BorderFactory.createEmptyBorder(5, 8, 5, 8));
            configure(title, 12f);
            configure(meta, 10f);
            add(title);
            add(Box.createVerticalStrut(2));
            add(meta);
            setOpaque(true);
        }

        private void configure(JTextArea ta, float size) {
            ta.setEditable(false);
            ta.setFocusable(false);
            ta.setOpaque(false);
            ta.setLineWrap(true);
            ta.setWrapStyleWord(false);
            ta.setBorder(null);
            ta.setMargin(new Insets(0, 0, 0, 0));
            ta.setRows(1);
            ta.setFont(ta.getFont().deriveFont(Font.PLAIN, size));
            ta.setAlignmentX(Component.LEFT_ALIGNMENT);
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends ZhihuItem> jList,
                                                      ZhihuItem item, int index,
                                                      boolean selected, boolean hasFocus) {
            // 本机会话内「已读」标记：读过的条目置灰 + 打勾（不写任何账号数据）
            boolean read = readKeys.contains(readKey(item));
            Color normalBg = UIManagerColor("List.background",
                    isDarkTheme() ? new Color(0x1e, 0x1e, 0x1e) : Color.WHITE);
            Color selBg = UIManagerColor("List.selectionBackground",
                    isDarkTheme() ? new Color(48, 63, 89) : new Color(210, 225, 245));
            Color selFg = UIManagerColor("List.selectionForeground",
                    isDarkTheme() ? new Color(232, 236, 242) : Color.BLACK);
            Color bg = selected ? selBg
                    : (index == hoveredIndex ? hoverBackground(normalBg, selBg) : normalBg);
            Color fg = selected
                    ? selFg
                    : UIManagerColor("List.foreground", Color.DARK_GRAY);
            setBackground(bg);
            title.setForeground(read && !selected
                    ? UIManagerColor("Label.disabledForeground", Color.GRAY) : fg);
            meta.setForeground(selected ? fg : UIManagerColor("Label.disabledForeground", Color.GRAY));
            // 跟随 JList 实际宽度；首次布局前 getWidth() 可能为 0，退而取视口宽度，避免列表偏窄。
            // 减去左右各 8px 边框后才是文字可用宽度；先用这个宽度让 JTextArea 算出真实折行高度。
            int w = jList.getWidth();
            if (w <= 0 && jList.getParent() instanceof JViewport) {
                w = ((JViewport) jList.getParent()).getWidth();
            }
            final int textWidth = Math.max(140, w - 16);
            title.setText((read ? "✓ " : "") + item.displayTitle());
            meta.setText(item.displayMeta());
            title.setSize(textWidth, 4000);
            meta.setSize(textWidth, 4000);
            int titleH = title.getPreferredSize().height;
            int metaH = meta.getPreferredSize().height;
            title.setMaximumSize(new Dimension(Integer.MAX_VALUE, titleH));
            meta.setMaximumSize(new Dimension(Integer.MAX_VALUE, metaH));
            // BoxLayout 会缓存子控件的尺寸要求，仅改 JTextArea 宽度不会让它重算
            // （缩窄后仍按旧行数占高）。清掉缓存，并把整行的首选高度直接交给 JList。
            ((BoxLayout) getLayout()).invalidateLayout(this);
            setPreferredSize(new Dimension(textWidth + 16, titleH + 2 + metaH + 10));
            return this;
        }
    }
}
