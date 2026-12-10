package com.moyu.reader;

public final class ZhihuConst {

    /** plugin.xml 中 toolWindow 的 id，必须完全一致 */
    public static final String TOOL_WINDOW_ID = "知乎阅读";

    /** 按钮直接显示「当前是什么」，不再用容易误读的「开 / 关」 */
    public static final String MODE_TEXT = "当前：纯文字";
    public static final String MODE_THUMB = "当前：缩略图";
    public static final String MODE_FULL = "当前：原图";

    /** 静态图并发下载线程数；动图走独立单线程，避免 10MB 大文件堵住小图 */
    public static final int IMAGE_CONCURRENCY = 4;
    /** 图片内存缓存上限（LRU），防止长时间挂着看几百篇后内存无限涨 */
    public static final int MAX_CACHED_IMAGES = 80;

    /**
     * 一条回答最多渲染几张图（展开态）。原先 8 张：长图文回答一展开，第 9 张往后
     * 全被替换成 [配图]，看着就像「展开后图片不显示」。图片走 4 线程池 + LRU 缓存，
     * 30 张的量级不会打爆请求。
     */
    public static final int MAX_IMAGES = 30;

    /** 折叠态 / 未展开的单条回答上限：只显示前 1000 字，用不到那么多图 */
    public static final int MAX_IMAGES_FOLDED = 12;

    /**
     * 整个文档一次最多下载几张图：回答数变多时防止「30 回答 × 30 图」瞬间发上百个请求。
     * 原先 12 太小——前两条回答就能吃光，后面的回答（包括用户刚展开的那条）只能显示 [配图]。
     * 现在按默认首屏 5 条 × 12 张留量。
     */
    public static final int MAX_TOTAL_IMAGES = 60;

    /** 评论区附图的整篇预算（评论图是 comment_img 链接，不是正文 img） */
    public static final int MAX_COMMENT_IMAGES = 8;

    /** 答主头像边长（px），圆形裁剪 */
    public static final int AVATAR_SIZE = 32;

    /** 整个文档一次最多下载几个答主头像；超出的显示首字占位圆，不再发请求 */
    public static final int MAX_AVATARS = 20;

    /** 热榜首屏默认展示条数（一次请求就能拿到，不慢） */
    public static final int HOT_FEED_ITEMS = 30;

    /**
     * 推荐首屏默认展示条数。推荐一页只有 6~7 条，补齐到 30 要串行跟 4~5 页，
     * 实测明显变慢；按用户要求回到 12 条（只需 1~2 页）。
     */
    public static final int RECOMMEND_FEED_ITEMS = 12;

    /**
     * 「加载更多回答」每次增量追加的条数（用户要求严格五条五条加）。
     * 翻页时实际多取 1 条当重叠缓冲（知乎 answers 的 offset 翻页在 created_time 排序下
     * 下一页首条常重复上一页末条，需丢弃前导重复），但只向用户展示 ANSWER_STEP 条。
     */
    public static final int ANSWER_STEP = 5;

    /** 推荐首屏为凑够条数最多顺序跟随几页 next；到顶就停，绝不无限翻 */
    public static final int MAX_FILL_PAGES = 3;

    /** 正文超过这么多「等效字符」就默认折叠，提供「展开全文 / 收起该回答」 */
    public static final int COLLAPSE_CHARS = 1000;

    /** 一张配图在折叠预算里折算成多少字符 */
    public static final int IMAGE_COST = 200;

    /** 用户主页回答每页条数（知乎 v4 的 limit 上限是 20） */
    public static final int MEMBER_PAGE_SIZE = 20;

    /** 用户主页一次性最多顺序翻几页（20 × 15 = 300 条），防止极端账号卡死 */
    public static final int MAX_USER_ANSWER_PAGES = 15;

    /** 账号浏览记录每页条数 */
    public static final int HISTORY_PAGE = 20;

    /** plugin.xml 里老板键 action 的 id，动态改键时需要 */
    public static final String BOSS_ACTION_ID = "ZhihuReader.Panic";

    /** plugin.xml 里「切换图片显示」快捷键 action 的 id，动态改键时需要 */
    public static final String IMAGE_TOGGLE_ACTION_ID = "ZhihuReader.ImageToggle";

    /** 搜索首屏与「加载更多」每页条数 */
    public static final int SEARCH_PAGE = 20;

    /** 评论每页条数 */
    public static final int COMMENT_PAGE = 20;

    /** 单次渲染正文最多展开多少条回答；超过则在末尾给出提示，避免超长回答串卡死 UI */
    public static final int MAX_RENDERED_ANSWERS = 120;

    /** 列表（热榜/推荐/搜索）短时效缓存的存活毫秒数；切回 Tab 秒开，过期或刷新则重新请求 */
    public static final long LIST_CACHE_TTL_MS = 90_000L;

    /** 图片缓存 key 的「渲染宽度分桶」步长（px）：窗口小幅变化时复用缓存，大幅变化才重新下载 */
    public static final int IMAGE_KEY_BUCKET = 80;

    /** 列表选中防抖时长（ms）：连按/长按方向键只认最后一次，不狂发请求 */
    public static final int SELECT_DEBOUNCE_MS = 180;

    /** 重启后续读：默认自动恢复上次在看的账号浏览记录之外的普通问题（空串表示不恢复） */
    public static final int MAX_SEARCH_HISTORY = 12;

    private ZhihuConst() {
    }
}
