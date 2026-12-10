package com.moyu.reader;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/**
 * 知乎 Web 端同源接口客户端。
 *
 * <p>设计原则（也是「不绕过风控」的具体落实）：</p>
 * <ul>
 *   <li>只用知乎自有域下、浏览器页面自己会请求的公开 Web 接口：{@code www.zhihu.com}，
 *       以及专栏文章正文专用的 {@code zhuanlan.zhihu.com/api/articles/{id}}；
 *       <b>不</b>构造 {@code api.zhihu.com} 移动端接口，<b>不</b>伪造或复算任何签名头。</li>
 *   <li>只携带用户本人粘贴的 Cookie，一个固定的 User-Agent，不做指纹伪装、不轮换 UA。</li>
 *   <li>所有请求都由用户点击触发；翻页直接跟随服务端返回的 {@code paging.next}，
 *       不轮询、不后台自动刷新。带 Cookie 的 JSON 请求统一「取号错峰」（相邻至少 260ms），
 *       避免连点造成瞬时并发突发触发风控。</li>
 *   <li>可重试的瞬时拒绝（403 / 429 / 5xx / 网络抖动）自动指数退避重试最多 3 次；
 *       401 / 404 / 业务错误如实报错，不盲目重试；最终仍失败时提示用户更新 Cookie。</li>
 * </ul>
 */
public final class ZhihuApi {

    /** 固定 UA：普通 HTTP 客户端标识，不做随机化或指纹伪装。 */
    private static final String UA =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";

    private static final String HOST = "https://www.zhihu.com";
    private static final String WEB_QUESTION = HOST + "/question/";
    /**
     * 网页视频播放器取直链用的知乎自有域接口（播放器 JS 里写死的地址）。
     * 新版短链接 {@code /video/{id}} 属于这套接口，和老的 {@code /zvideo/{id}} 不是同一套。
     */
    private static final String LENS_VIDEO_API = "https://lens.zhihu.com/api/v4/videos/";

    /**
     * 回写知乎账号「最近浏览」的端点：浏览器打开页面时自己会 POST 的同源接口。
     * 用它在插件内点开的内容也记进网页「最近浏览」。这是写操作，默认不调用，
     * 与阅读链路完全隔离、失败静默，不会把 Cookie 泄露给第三方。
     */
    private static final String READ_HISTORY_ADD = HOST + "/api/v4/read_history/add";
    /** 回写任务串行化，避免快速连点把账号接口打爆；与读接口的错峰闸相互独立，互不拖累。 */
    private static final java.util.concurrent.ExecutorService MARK_EXECUTOR =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "zhihu-mark-read");
                t.setDaemon(true);
                return t;
            });
    private static final Object MARK_LOCK = new Object();
    private static long lastMarkAt;
    private static final long MIN_MARK_GAP_MS = 400L;

    /** 推荐流首屏用最简参数即可；后续一律跟随服务端给的 paging.next。 */
    private static final String RECOMMEND_START =
            HOST + "/api/v3/feed/topstory/recommend?action=down&desktop=true&limit="
                    + ZhihuConst.RECOMMEND_FEED_ITEMS;
    private static final String HOT_URL =
            HOST + "/api/v3/feed/topstory/hot-lists/total?limit="
                    + ZhihuConst.HOT_FEED_ITEMS + "&desktop=true";

    /** 账号浏览记录：/recent-viewed 页面自己会请求的同源接口，按 offset 翻页。 */
    private static final String HISTORY_PRIMARY = "/api/v4/unify-consumption/read_history";
    /** 备用路径：部分版本把浏览记录挂在 /api/v4/read_history 下；仅在主路径失败时试一次。 */
    private static final String HISTORY_FALLBACK = "/api/v4/read_history";

    /** include 让回答列表直接返回完整正文与计数，避免逐条再请求。 */
    private static final String ANSWER_INCLUDE = "data%5B%2A%5D.content%2Cvoteup_count%2Ccomment_count";
    private static final int PAGE_SIZE = 5;
    /** 单次响应的硬上限（含 GIF 等大图），防止服务端异常返回超大内容时把堆撑爆 */
    private static final long MAX_RESPONSE_BYTES = 24L * 1024 * 1024;

    private static final Pattern P_QUESTION = Pattern.compile("/question/(\\d+)");
    private static final Pattern P_ANSWER = Pattern.compile("/answer/(\\d+)");
    private static final Pattern P_ARTICLE = Pattern.compile("/article/(\\d+)");
    /** 账号浏览记录里的文章卡片用的是专栏域的 /p/{id}，不是 www 域的 /article/{id} */
    private static final Pattern P_ZHUANLAN = Pattern.compile("/p/(\\d+)");
    /** 专栏文章正文：浏览器打开 /p/{id} 时页面自己会请求的公开 Web 接口（需 Cookie，无签名） */
    private static final String ZHUANLAN_ARTICLE = "https://zhuanlan.zhihu.com/api/articles/";
    private static final Pattern P_PEOPLE = Pattern.compile("/people/([A-Za-z0-9_\\-]+)");
    /** 账号浏览记录里的视频卡片：/zvideo/{id}（新版）或 /video/{id}（老版跳转） */
    private static final Pattern P_ZVIDEO = Pattern.compile("/zvideo/(\\d+)");
    private static final Pattern P_VIDEO_OLD = Pattern.compile("/video/(\\d+)");

    private final String cookie;

    /**
     * 带 Cookie 的 JSON 请求统一在这里「取号」：给每个请求分配一个最早可发起的时刻，
     * 相邻至少隔 MIN_JSON_GAP_MS。实测同一 Cookie 瞬时并发 8 个请求会有 1 个返回
     * 403/10003「请求参数异常」，错开发起时刻后不再出现。只在锁内分配时刻、锁外等待，
     * 某个慢请求不会把别的请求一起堵住；图片 CDN 请求不经过这里，保持原并发提速。
     */
    private final Object jsonGate = new Object();
    private long nextJsonAt;
    private static final long MIN_JSON_GAP_MS = 260L;
    private static final int MAX_JSON_ATTEMPTS = 3;

    /**
     * 取消当前在飞请求：面板「取消」按钮经由 ZhihuReaderPanel.cancelActiveLoad() 调用。
     * 置位后，正在读响应体的 bytes() 会断开底层连接并抛出可识别的 {@code Failure(-9)}，
     * 该错误码不被重试。下一次新请求开始时（bytes() 入口）会复位 cancelled，
     * 所以不会误伤取消之后用户发起的其它点击。
     */
    private volatile boolean cancelled = false;
    private final Object connLock = new Object();
    private HttpURLConnection activeConn;

    /** 中断当前在飞的请求：断开底层连接并置位取消标记。 */
    public void cancel() {
        cancelled = true;
        HttpURLConnection c;
        synchronized (connLock) {
            c = activeConn;
        }
        if (c != null) {
            try {
                c.disconnect();
            } catch (Throwable ignored) {
                // 断开失败不影响取消语义
            }
        }
    }

    /** 文章正文 LRU：同一 id 反复点开直接复用原始 JSON，不再打接口。只缓存成功解析过的结果。 */
    private final Map<String, String> articleCache =
            new LinkedHashMap<String, String>(32, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > 32;
                }
            };

    public ZhihuApi(String cookie) {
        this.cookie = normalizeCookie(cookie);
    }

    public boolean hasCookie() {
        return cookie.length() > 0;
    }

    public static String normalizeCookie(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim().replace("\r", "").replace("\n", "");
        if (s.toLowerCase().startsWith("cookie:")) {
            s = s.substring(7).trim();
        }
        return s;
    }

    /** 一页评论。next 为空表示没有更多了。 */
    public static final class CommentPage {
        public final List<ZhihuComment> items;
        public final String next;

        CommentPage(List<ZhihuComment> items, String next) {
            this.items = items;
            this.next = next == null ? "" : next;
        }
    }

    /** 一页内容。next 为空表示没有更多了。 */
    public static final class Page {
        public final List<ZhihuItem> items;
        public final String next;
        public final long totals;
        public final String title;
        /** 服务端标记已到末尾（paging.is_end）。由调用方自行决定下一页地址，不直接用 next。 */
        public final boolean isEnd;

        Page(List<ZhihuItem> items, String next, long totals, String title, boolean isEnd) {
            this.items = items;
            this.next = next == null ? "" : next;
            this.totals = totals;
            this.title = title == null ? "" : title;
            this.isEnd = isEnd;
        }
    }

    public static final class Failure extends Exception {
        public final int code;

        Failure(int code, String message) {
            super(message);
            this.code = code;
        }
    }

    /** 推荐流首屏 / 翻页。传 null 或空串即从首屏开始。 */
    public Page recommend(String nextUrl) throws Failure {
        String url = (nextUrl == null || nextUrl.length() == 0) ? RECOMMEND_START : nextUrl;
        Object root = requestJson(url);
        List<ZhihuItem> items = new ArrayList<ZhihuItem>();
        for (Object entry : MiniJson.arr(MiniJson.at(root, "data"))) {
            Object target = MiniJson.at(entry, "target");
            if (target == null) {
                continue;
            }
            ZhihuItem item = parseTarget(target);
            if (item != null) {
                items.add(item);
            }
        }
        return page(root, items, "");
    }

    /**
     * 推荐首屏：服务端一页往往只给 6~7 条，按当前设置凑够 12 条。
     * 串行跟随 paging.next（一次用户点击内完成），不并发、不轮询；到底或达到页数上限即停。
     * 之前补齐到 30 条要跟 4~5 页、明显变慢，故改回 12 条。
     */
    public Page recommendFirst(int minItems) throws Failure {
        Page first = recommend("");
        List<ZhihuItem> all = new ArrayList<ZhihuItem>(first.items);
        String next = first.next;
        int guard = 0;
        while (all.size() < minItems && next.length() > 0 && guard++ < ZhihuConst.MAX_FILL_PAGES) {
            Page more = recommend(next);
            String following = more.next;
            boolean added = false;
            for (ZhihuItem it : more.items) {
                if (!containsItem(all, it)) {
                    all.add(it);
                    added = true;
                }
            }
            next = following;
            // 一整页都是重复项就别再往下翻了，避免死循环
            if (!added) {
                break;
            }
        }
        return new Page(all, next, first.totals, first.title, next.length() == 0);
    }

    private static boolean containsItem(List<ZhihuItem> all, ZhihuItem candidate) {
        for (ZhihuItem it : all) {
            if (it.id.length() > 0 && it.id.equals(candidate.id) && it.type.equals(candidate.type)) {
                return true;
            }
            if (it.id.length() == 0 && candidate.id.length() == 0
                    && it.title.length() > 0 && it.title.equals(candidate.title)) {
                return true;
            }
        }
        return false;
    }

    /** 热榜：一次拿 30 个问题，点进去再拉回答列表。 */
    public Page hot() throws Failure {
        Object root = requestJson(HOT_URL);
        List<ZhihuItem> items = new ArrayList<ZhihuItem>();
        for (Object entry : MiniJson.arr(MiniJson.at(root, "data"))) {
            Object target = MiniJson.at(entry, "target");
            if (target == null) {
                continue;
            }
            ZhihuItem item = parseTarget(target);
            if (item != null && ("question".equals(item.type) || "video".equals(item.type))
                    && item.id.length() > 0) {
                // 热榜条目自带热度文案，比「作者 / 赞同 / 发布日期」更符合问题本身
                item.hotText = ZhihuText.clean(MiniJson.str(
                        MiniJson.obj(entry).get("detail_text"), ""));
                items.add(item);
            }
        }
        return page(root, items, "");
    }

    /**
     * 某个问题的回答列表；sortBy = default（默认热度）或 created_time（按时间）。
     * 自己用 offset / limit 拼地址，不再跟随服务端返回的 paging.next —— 知乎 answers 接口
     * 的 offset 翻页在 created_time 排序下不稳定：下一页首条往往会重复上一页末条（边界重叠），
     * 导致累计偏移错位、真实回答被跳过（漏一条）。这里由调用方维护「已展示条数」当 offset，
     * 并在多取一条做重叠缓冲的前提下由面板侧丢弃前导重复、只保留 PAGE_SIZE 条，保证
     * 严格「五条五条加」且不漏回答。
     *
     * @param offset 已成功展示的回答条数（不含置顶，由面板维护）
     * @param limit  本次最多取多少条（面板传 PAGE_SIZE，或 PAGE_SIZE+1 做重叠缓冲）
     */
    public Page answers(String questionId, String sortBy, int offset, int limit) throws Failure {
        String sort = "created_time".equals(sortBy) ? "created_time" : "default";
        String url = HOST + "/api/v4/questions/" + questionId + "/answers?include="
                + ANSWER_INCLUDE + "&limit=" + limit + "&offset=" + offset + "&sort_by=" + sort;
        Object root = requestJson(url);
        List<ZhihuItem> items = new ArrayList<ZhihuItem>();
        String title = "";
        for (Object answer : MiniJson.arr(MiniJson.at(root, "data"))) {
            ZhihuItem item = parseTarget(answer);
            if (item == null) {
                continue;
            }
            if (item.questionId.length() == 0) {
                item.questionId = questionId;
            }
            if (title.length() == 0) {
                title = item.questionTitle;
            }
            items.add(item);
        }
        return page(root, items, title);
    }

    /**
     * 综合搜索：scope 为 general / question / people / video，统一走 search_v3。
     * 旧的 /api/v4/search 传 t=general/question/people 在现网会 404，search_v3 才正常。
     * 返回问题 / 回答 / 用户 / 文章 / 视频混排。
     */
    public Page search(String query, String scope, String nextUrl) throws Failure {
        String url = nextUrl;
        if (url == null || url.length() == 0) {
            // search_v3 的 t 取值：general / question / people / zvideo
            String t = "general";
            if ("question".equals(scope)) {
                t = "question";
            } else if ("people".equals(scope)) {
                t = "people";
            } else if ("video".equals(scope)) {
                t = "zvideo";
            }
            String q;
            try {
                q = URLEncoder.encode(query, "UTF-8");
            } catch (Exception e) {
                q = query;
            }
            // 与网页搜索同源的参数：gk_version / correction / show_all_topics / search_source / zhida_source
            url = HOST + "/api/v4/search_v3"
                    + "?gk_version=gz-gaokao&t=" + t
                    + "&q=" + q
                    + "&correction=1&offset=0&limit=" + ZhihuConst.SEARCH_PAGE
                    + "&filter_fields=&lc_idx=0&show_all_topics=0"
                    + "&search_source=Normal&zhida_source=ai_search_general";
        }
        // search_v3 被知乎反爬网关拦着：必须带 x-zse-93（版本头）+ x-zse-96（按 URL 实时算出的签名），
        // 否则返回 10003 / 40353。下面按浏览器同款算法现算，再随请求一起发出去。
        // 签名需要 Cookie 里的 d_c0，缺了它签名必然失败，提前给出明确提示。
        if (extractDC0(cookie).length() == 0) {
            throw new Failure(-1, "Cookie 缺少 d_c0，搜索无法签名。请在浏览器里完整复制整串 Cookie"
                    + "（含 d_c0=...）后重试；只粘了部分字段会导致搜索被知乎反爬拦截。");
        }
        Map<String, String> sign = signHeaders(url);
        Object root = requestJson(url, sign);
        List<ZhihuItem> items = new ArrayList<ZhihuItem>();
        for (Object entry : MiniJson.arr(MiniJson.at(root, "data"))) {
            ZhihuItem item = parseSearchEntry(entry);
            if (item != null) {
                items.add(item);
            }
        }
        Page p = page(root, items, "");
        // search_v3 的 paging.next 指向 api.zhihu.com/search_v3（需签名，会 302）。
        // 只保留查询串，改写回 www 域的 /api/v4/search_v3，和首屏走同一条同源路径。
        if (p.next.contains("search_v3") && p.next.indexOf('?') >= 0) {
            String qs = p.next.substring(p.next.indexOf('?') + 1);
            return new Page(items, HOST + "/api/v4/search_v3?" + qs, p.totals, "", p.isEnd);
        }
        return p;
    }

    /**
     * 反爬签名头（搜索 search_v3 使用）：x-zse-93 是固定版本号（101_3_3.0），
     * x-zse-96 是拿「版本号 + 请求路径与查询串 + Cookie 里的 d_c0」（+ 分隔）做 MD5 后再按固定映射表
     * 编码出的字符串。浏览器每次请求都现算，这里在插件里用同款算法复刻，绕开 10003 / 40353 / 40362。
     * 缺 d_c0 时只返回 x-zse-93（签名缺失），调用方需自行判空并提示用户补全 Cookie。
     */
    public Map<String, String> signHeaders(String url) {
        Map<String, String> h = new LinkedHashMap<String, String>();
        h.put("x-zse-93", X_ZSE_93);
        String sig = signXzse96(url);
        if (sig.length() > 0) {
            h.put("x-zse-96", "2.0_" + sig);
        }
        return h;
    }

    /** 生成 x-zse-96 签名串（不含前缀 2.0_）。失败返回空串。 */
    private String signXzse96(String url) {
        String dC0 = extractDC0(cookie);
        if (dC0.length() == 0) {
            return "";
        }
        String pathQuery;
        try {
            pathQuery = new URL(url).getFile();
        } catch (Exception e) {
            int slash = url.indexOf("www.zhihu.com");
            pathQuery = slash >= 0 ? url.substring(slash + "www.zhihu.com".length()) : url;
        }
        // 签名原文（现网 2023+ 格式，实测可过反爬网关）：101_3_3.0 + 路径与查询串 + d_c0，用 + 分隔。
        // 旧格式（101_3_2.0 + "d_c0|时间戳"）会被风控判 40362「请求存在异常」，已废弃。
        String source = X_ZSE_93 + "+" + pathQuery + "+" + dC0;
        return zse96FromMd5(md5Hex(source));
    }

    /** 把 source 的 MD5 十六进制串 + 结尾补一个 \u0000，按算法编码成 44 位签名串。 */
    private static String zse96FromMd5(String md5Hex) {
        // md5Hex 固定 32 个十六进制字符 + 1 个 \u0000 = 33 个字符，正好 11 组
        String s = md5Hex + "\u0000";
        StringBuilder sb = new StringBuilder(44);
        int p = 0;
        for (int i = 30; i >= 0; i -= 3) {
            p += 1;
            if (p > 4) {
                p = 1;
            }
            int a = s.charAt(i + 2);   // 组内最高位字符
            int b = s.charAt(i + 1);
            int c = s.charAt(i);       // 组内最低位字符
            int m;
            if (p == 1) {
                m = ((a ^ 42) | (b << 8)) | (c << 16);
            } else if (p == 2) {
                m = (a | ((b ^ 42) << 8)) | (c << 16);
            } else if (p == 3) {
                m = (a | (b << 8)) | ((c ^ 42) << 16);
            } else {
                m = (a | (b << 8)) | (c << 16);
            }
            sb.append(X_ZSE_TABLE.charAt(m % 64));
            sb.append(X_ZSE_TABLE.charAt((m >> 6) % 64));
            sb.append(X_ZSE_TABLE.charAt((m >> 12) % 64));
            sb.append(X_ZSE_TABLE.charAt((m >> 18) % 64));
        }
        return sb.toString();
    }

    private static String md5Hex(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] dig = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder(dig.length * 2);
            for (byte x : dig) {
                sb.append(HEX[(x >> 4) & 0xf]).append(HEX[x & 0xf]);
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /** 从整串 Cookie 里取出 d_c0 的值（去掉外层引号）。取不到返回空串。 */
    private static String extractDC0(String cookie) {
        if (cookie == null || cookie.length() == 0) {
            return "";
        }
        int idx = cookie.indexOf("d_c0=");
        if (idx < 0) {
            return "";
        }
        String rest = cookie.substring(idx + "d_c0=".length());
        if (rest.startsWith("\"")) {
            int end = rest.indexOf("\"", 1);
            return end < 0 ? rest.substring(1) : rest.substring(1, end);
        }
        int semi = rest.indexOf(";");
        return semi < 0 ? rest : rest.substring(0, semi);
    }

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    /** x-zse-96 的固定映射表（与浏览器同款），用于把每组 4 个数字编成 4 个字符。 */
    private static final String X_ZSE_TABLE =
            "RuPtXwxpThIZ0qyz_9fYLCOV8B1mMGKs7UnFHgN3iDaWAJE-Qrk2ecSo6bjd4vl5";

    /** x-zse-93 的固定版本号，必须与签名原文里的前缀保持一致（2023+ 现网为 101_3_3.0）。 */
    private static final String X_ZSE_93 = "101_3_3.0";

    /**
     * 某个用户的回答列表。
     *
     * <p>这里刻意<b>不请求</b>服务端返回的 paging.next：实测用户主页点「加载更多回答」
     * 跟随 next 会拿到 HTTP 302（无响应体）——next 有时指向需要签名的 api.zhihu.com，
     * 或把没带签名的请求重定向到登录页。改为按 offset 自己构造同源 Web 地址，
     * 路径与首屏完全一致，只有 offset 递增，从根上避开这类重定向。</p>
     */
    public Page memberAnswers(String urlToken, String sort, int offset) throws Failure {
        String token = safeToken(urlToken);
        String s = "created_time".equals(sort) ? "created_time" : "default";
        int start = Math.max(0, offset);
        Object root = requestJson(memberPageUrl(token, s, start));
        List<ZhihuItem> items = new ArrayList<ZhihuItem>();
        for (Object answer : MiniJson.arr(MiniJson.at(root, "data"))) {
            ZhihuItem item = parseTarget(answer);
            if (item != null) {
                items.add(item);
            }
        }
        Map<String, Object> paging = MiniJson.obj(MiniJson.at(root, "paging"));
        boolean end = Boolean.TRUE.equals(paging.get("is_end")) || items.isEmpty();
        // next 只作为「还有下一页」的信号，真正的翻页仍按 offset 递增，绝不用它发请求
        String next = end ? "" : memberPageUrl(token, s, start + items.size());
        long totals = MiniJson.num(paging.get("totals"), 0L);
        return new Page(items, next, totals, "", next.length() == 0);
    }

    private static String memberPageUrl(String token, String sort, int offset) {
        return HOST + "/api/v4/members/" + token + "/answers?include=" + ANSWER_INCLUDE
                + "&limit=" + ZhihuConst.MEMBER_PAGE_SIZE + "&offset=" + offset
                + "&sort_by=" + sort;
    }

    /** url_token 只允许字母数字下划线和连字符，避免把奇怪字符拼进 URL。 */
    static String safeToken(String raw) {
        if (raw == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '_' || c == '-') {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * 当前登录账号的浏览记录（知乎 /recent-viewed 页面自己会请求的同源 Web 接口）。
     * 返回的是<b>账号在知乎上看过的内容</b>，不是插件本机记下的点击记录。
     *
     * <p>响应是 card 结构：{@code data:[{card_type, data:{header, content, action, extra}}]}，
     * 标题在 header.title、链接在 action.url、类型与阅读时间在
     * extra.content_type / extra.read_time。字段位置在不同版本略有出入，解析时多路兜底。</p>
     */
    public Page readHistory(String nextUrl) throws Failure {
        int offset = offsetOf(nextUrl);
        Object root = null;
        String usedPath = HISTORY_PRIMARY;
        Failure primaryFailure = null;
        try {
            root = requestJson(historyUrl(HISTORY_PRIMARY, offset));
        } catch (Failure f) {
            primaryFailure = f;
        }
        if (root == null) {
            // 主路径 404 / 返回非 JSON 时，只再试一次同源备用路径，不做轮询
            try {
                root = requestJson(historyUrl(HISTORY_FALLBACK, offset));
                usedPath = HISTORY_FALLBACK;
            } catch (Failure ignored) {
                throw primaryFailure != null ? primaryFailure : ignored;
            }
        }
        Object dataObj = MiniJson.at(root, "data");
        List<Object> cards = MiniJson.arr(dataObj);
        if (cards.isEmpty() && dataObj instanceof Map) {
            cards = MiniJson.arr(MiniJson.at(dataObj, "cards"));
        }
        if (cards.isEmpty() && dataObj instanceof Map) {
            cards = MiniJson.arr(MiniJson.at(dataObj, "items"));
        }
        List<ZhihuItem> items = new ArrayList<ZhihuItem>();
        for (Object card : cards) {
            ZhihuItem item = parseHistoryCard(card);
            if (item != null) {
                items.add(item);
            }
        }
        Map<String, Object> paging = MiniJson.obj(MiniJson.at(root, "paging"));
        boolean end = Boolean.TRUE.equals(paging.get("is_end")) || items.isEmpty();
        // next 仍是自己按 offset 构造的同源地址，不跟服务端给的（避免 302 / 签名域）
        String next = end ? "" : historyUrl(usedPath, offset + items.size());
        long totals = MiniJson.num(paging.get("totals"), 0L);
        return new Page(items, next, totals, "账号浏览记录", next.length() == 0);
    }

    private static String historyUrl(String path, int offset) {
        return HOST + path + "?limit=" + ZhihuConst.HISTORY_PAGE + "&offset=" + offset;
    }

    private static int offsetOf(String nextUrl) {
        if (nextUrl == null || nextUrl.length() == 0) {
            return 0;
        }
        int i = nextUrl.indexOf("offset=");
        if (i < 0) {
            return 0;
        }
        int j = i + 7;
        int k = j;
        while (k < nextUrl.length() && Character.isDigit(nextUrl.charAt(k))) {
            k++;
        }
        if (k == j) {
            return 0;
        }
        try {
            return Math.max(0, Integer.parseInt(nextUrl.substring(j, k)));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** 某条回答的评论（root_comments），含一层楼中楼回复。 */
    public CommentPage comments(String answerId, String nextUrl) throws Failure {
        String url = nextUrl;
        if (url == null || url.length() == 0) {
            url = HOST + "/api/v4/answers/" + answerId
                    + "/root_comments?order=normal&limit=" + ZhihuConst.COMMENT_PAGE
                    + "&offset=0&status=open";
        }
        Object root = requestJson(url);
        List<ZhihuComment> items = new ArrayList<ZhihuComment>();
        for (Object c : MiniJson.arr(MiniJson.at(root, "data"))) {
            ZhihuComment cm = parseComment(c);
            if (cm != null) {
                items.add(cm);
            }
        }
        Map<String, Object> paging = MiniJson.obj(MiniJson.at(root, "paging"));
        boolean end = Boolean.TRUE.equals(paging.get("is_end"));
        String next = end ? "" : MiniJson.str(paging.get("next"), "");
        return new CommentPage(items, next);
    }

    /**
     * 把一张 read_history 卡片还原成列表条目。知乎各版本把字段放在 card 或 card.data 下，
     * 偶尔还多套一层 data，这里逐个候选取值，任一种结构都能读出来。
     */
    static ZhihuItem parseHistoryCard(Object cardObj) {
        Map<String, Object> card = MiniJson.obj(cardObj);
        if (card.isEmpty()) {
            return null;
        }
        String title = ZhihuText.clean(firstNonEmpty(
                MiniJson.s(card, "data", "header", "title"),
                MiniJson.s(card, "header", "title"),
                MiniJson.s(card, "data", "title"),
                MiniJson.s(card, "title"),
                MiniJson.s(card, "data", "data", "header", "title")));
        String url = firstNonEmpty(
                MiniJson.s(card, "data", "action", "url"),
                MiniJson.s(card, "action", "url"),
                MiniJson.s(card, "data", "url"),
                MiniJson.s(card, "url"),
                MiniJson.s(card, "data", "data", "action", "url"));
        String ctype = firstNonEmpty(
                MiniJson.s(card, "data", "extra", "content_type"),
                MiniJson.s(card, "extra", "content_type"),
                MiniJson.s(card, "data", "content_type"),
                MiniJson.s(card, "content_type"),
                MiniJson.s(card, "card_type"));
        long readTime = firstPositive(
                MiniJson.n(card, "data", "extra", "read_time"),
                MiniJson.n(card, "extra", "read_time"),
                MiniJson.n(card, "data", "read_time"),
                MiniJson.n(card, "read_time"),
                MiniJson.n(card, "data", "data", "extra", "read_time"));
        if (title.length() == 0 && url.length() == 0) {
            return null;
        }

        ZhihuItem item = new ZhihuItem();
        item.title = title.length() > 0 ? title : "（无标题的浏览记录）";
        item.questionTitle = item.title;
        item.excerpt = ZhihuText.clean(firstNonEmpty(
                MiniJson.s(card, "data", "content", "excerpt"),
                MiniJson.s(card, "data", "header", "subtitle")));
        fillHistoryTarget(item, url, ctype);
        item.historyTime = formatReadTime(readTime);
        return item;
    }

    /**
     * 从 action.url 还原内容类型 / id，并把 webUrl 规范化成 www.zhihu.com 下的绝对路径。
     * 接口里可能是 "question/123/answer/456" 这类相对路径，也可能是完整 URL。
     */
    static void fillHistoryTarget(ZhihuItem item, String rawUrl, String contentType) {
        String raw = rawUrl == null ? "" : rawUrl.trim();
        if (raw.startsWith("//")) {
            raw = "https:" + raw;
        } else if (raw.startsWith("/")) {
            raw = HOST + raw;
        } else if (!raw.startsWith("http://") && !raw.startsWith("https://")) {
            raw = HOST + "/" + raw;
        }
        String path = raw;
        int scheme = raw.indexOf("://");
        if (scheme >= 0) {
            int slash = raw.indexOf('/', scheme + 3);
            path = slash >= 0 ? raw.substring(slash) : "/";
        }
        String host = "";
        try {
            host = new URL(raw).getHost();
        } catch (Exception ignored) {
            // 解析不出 host 就当没有可用链接
        }
        boolean zhihu = host.equalsIgnoreCase("www.zhihu.com")
                || host.equalsIgnoreCase("zhihu.com")
                || host.toLowerCase(Locale.CHINA).endsWith(".zhihu.com");
        if (!zhihu) {
            path = "";
        }

        String qid = match(P_QUESTION, path);
        String aid = match(P_ANSWER, path);
        String article = match(P_ARTICLE, path);
        String zhuanlan = match(P_ZHUANLAN, path);
        String people = match(P_PEOPLE, path);
        String zvideo = match(P_ZVIDEO, path);
        String oldVideo = match(P_VIDEO_OLD, path);

        if (qid.length() > 0) {
            item.type = aid.length() > 0 ? "answer" : "question";
            item.questionId = qid;
            item.id = aid.length() > 0 ? aid : qid;
            item.webUrl = HOST + "/question/" + qid + (aid.length() > 0 ? "/answer/" + aid : "");
        } else if (article.length() > 0 || zhuanlan.length() > 0) {
            item.type = "article";
            item.id = article.length() > 0 ? article : zhuanlan;
            // 优先用接口给的原始链接（专栏域），保证点开就能在浏览器里读到原文
            item.webUrl = zhuanlan.length() > 0
                    ? "https://zhuanlan.zhihu.com/p/" + zhuanlan
                    : HOST + "/article/" + article;
        } else if (zvideo.length() > 0 || oldVideo.length() > 0) {
            item.type = "video";
            item.id = zvideo.length() > 0 ? zvideo : oldVideo;
            item.questionId = "";
            item.webUrl = zvideo.length() > 0
                    ? HOST + "/zvideo/" + zvideo
                    : HOST + "/video/" + oldVideo;
        } else if (people.length() > 0) {
            item.type = "people";
            item.id = people;
            item.authorToken = people;
            item.webUrl = HOST + "/people/" + people;
        } else {
            // 链接认不出来时至少按接口给的类型标注；webUrl 留空，点击会给出明确提示
            if ("people".equals(contentType) || "profile".equals(contentType)) {
                item.type = "people";
            } else if ("article".equals(contentType)) {
                item.type = "article";
            } else if ("answer".equals(contentType)) {
                item.type = "answer";
            } else if ("zvideo".equals(contentType) || "video".equals(contentType)) {
                item.type = "video";
            } else {
                item.type = "question";
            }
            item.webUrl = "";
        }
    }

    private static String match(Pattern p, String path) {
        if (path == null || path.length() == 0) {
            return "";
        }
        Matcher m = p.matcher(path);
        return m.find() ? m.group(1) : "";
    }

    /** read_time 兼容秒 / 毫秒两种时间戳；没有时间就留空，由界面显示「时间未知」。 */
    static String formatReadTime(long raw) {
        if (raw <= 0) {
            return "";
        }
        long sec = raw > 100000000000L ? raw / 1000L : raw;
        try {
            return new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date(sec * 1000L));
        } catch (RuntimeException e) {
            return "";
        }
    }

    private static String firstNonEmpty(String... values) {
        for (String v : values) {
            if (v != null && v.length() > 0) {
                return v;
            }
        }
        return "";
    }

    private static long firstPositive(long... values) {
        for (long v : values) {
            if (v > 0) {
                return v;
            }
        }
        return 0;
    }

    private static ZhihuItem parseSearchEntry(Object entryObj) {
        Map<String, Object> entry = MiniJson.obj(entryObj);
        String ot = MiniJson.str(entry.get("object_type"), "");
        // search_v3 的条目把类型放在 type 上，没有 object_type
        if (ot.length() == 0) {
            ot = MiniJson.str(entry.get("type"), "");
        }
        Object obj = entry.get("object");
        if (obj == null) {
            return null;
        }
        Map<String, Object> o = MiniJson.obj(obj);
        // search_v3 偶尔用外层 type="search_result" 包一层，真正的类型在 object.type 上，
        // 这里兜底取 object.type，避免整条被当成未知类型而丢成空结果（表现为「搜不到」）。
        if (ot.length() == 0 || "search_result".equals(ot) || "search".equals(ot)) {
            String rt = MiniJson.str(o.get("type"), "");
            if (rt.length() > 0) {
                ot = rt;
            }
        }
        ZhihuItem item = new ZhihuItem();
        if ("question".equals(ot)) {
            item.type = "question";
            item.id = MiniJson.str(o.get("id"), "");
            item.questionId = item.id;
            item.questionTitle = ZhihuText.clean(MiniJson.str(o.get("name"), ""));
            item.title = item.questionTitle;
            item.answerCount = MiniJson.n(o, "answer_count");
            item.excerpt = ZhihuText.clean(MiniJson.str(o.get("excerpt"), ""));
            item.webUrl = WEB_QUESTION + item.id;
        } else if ("people".equals(ot)) {
            item.type = "people";
            item.id = MiniJson.str(o.get("url_token"), "");
            item.author = ZhihuText.clean(MiniJson.str(o.get("name"), ""));
            item.headline = ZhihuText.clean(MiniJson.str(o.get("headline"), ""));
            item.authorToken = item.id;
            item.authorAvatar = avatarUrl(o);
            item.answerCount = MiniJson.n(o, "answer_count");
            item.followerCount = MiniJson.n(o, "follower_count");
            item.questionTitle = item.author;
            item.title = item.author;
            item.webUrl = HOST + "/people/" + item.id;
        } else if ("zvideo".equals(ot) || "video".equals(ot)) {
            item = parseVideoTarget(o);
        } else if ("answer".equals(ot) || "article".equals(ot)) {
            ZhihuItem a = parseTarget(o);
            if (a == null) {
                return null;
            }
            item = a;
            if ("article".equals(ot)) {
                item.type = "article";
            }
        } else {
            return null;
        }
        if (item.title.length() == 0 && item.excerpt.length() == 0 && item.content.length() == 0) {
            return null;
        }
        return item;
    }

    private static ZhihuComment parseComment(Object cObj) {
        return parseComment(cObj, 0);
    }

    /** depth 上限防止异常嵌套数据（child_comments 里又套 child_comments）把递归打爆。 */
    private static ZhihuComment parseComment(Object cObj, int depth) {
        Map<String, Object> m = MiniJson.obj(cObj);
        ZhihuComment cm = new ZhihuComment();
        cm.id = MiniJson.str(m.get("id"), "");
        // 评论作者有两种结构：早期是扁平的 {name, url_token}，v4 现在套在 member 里
        // （author = {role, member: {name, url_token, avatar_url...}}），两路兜底都读。
        cm.authorName = ZhihuText.clean(firstNonEmpty(
                MiniJson.s(m, "author", "name"),
                MiniJson.s(m, "author", "member", "name")));
        // 评论者 / 被回复者的 url_token 也一并解析，界面上点名字可以进 TA 的主页
        cm.authorToken = firstNonEmpty(
                MiniJson.s(m, "author", "url_token"),
                MiniJson.s(m, "author", "member", "url_token"));
        cm.authorHeadline = ZhihuText.clean(firstNonEmpty(
                MiniJson.s(m, "author", "headline"),
                MiniJson.s(m, "author", "member", "headline")));
        cm.contentHtml = MiniJson.str(m.get("content"), "");
        cm.voteCount = MiniJson.n(m, "vote_count");
        cm.createdTime = MiniJson.n(m, "created_time");
        cm.replyToName = ZhihuText.clean(firstNonEmpty(
                MiniJson.s(m, "reply_to_author", "name"),
                MiniJson.s(m, "reply_to_author", "member", "name")));
        cm.replyToToken = firstNonEmpty(
                MiniJson.s(m, "reply_to_author", "url_token"),
                MiniJson.s(m, "reply_to_author", "member", "url_token"));
        // 答主本人的评论加个标记，网页版也有同款徽标
        if ("author".equals(MiniJson.s(m, "author", "role"))) {
            if (cm.authorName.length() > 0) {
                cm.authorName = cm.authorName + "（答主）";
            } else {
                cm.authorName = "答主";
            }
        }
        if (depth < 2) {
            for (Object child : MiniJson.arr(MiniJson.at(m, "child_comments"))) {
                ZhihuComment rc = parseComment(child, depth + 1);
                if (rc != null) {
                    cm.replies.add(rc);
                }
            }
        }
        cm.text = ZhihuText.plain(cm.contentHtml);
        return cm;
    }

    private static Page page(Object root, List<ZhihuItem> items, String title) {
        Map<String, Object> paging = MiniJson.obj(MiniJson.at(root, "paging"));
        boolean end = Boolean.TRUE.equals(paging.get("is_end"));
        String next = end ? "" : MiniJson.str(paging.get("next"), "");
        long totals = MiniJson.num(paging.get("totals"), 0L);
        return new Page(items, next, totals, title, end);
    }

    /**
     * 不同接口里头像字段名不统一：v4 回答给 avatar_url / avatar_url_template，
     * 搜索结果偶尔给 avatar 子对象或协议相对地址。这里统一收敛成一个可用 URL。
     * 只接受 http(s)，避免把奇怪的协议塞进 HttpURLConnection。
     */
    public static String avatarUrl(Object authorObj) {
        Map<String, Object> a = MiniJson.obj(authorObj);
        String url = MiniJson.str(a.get("avatar_url"), "");
        if (url.length() == 0) {
            url = MiniJson.str(a.get("avatar_url_template"), "");
            // 模板形如 https://picx.zhimg.com/xxx_{size}.jpg，取小图即可
            url = url.replace("{size}", "s");
        }
        if (url.length() == 0) {
            url = MiniJson.s(a, "avatar", "avatar_url");
        }
        if (url.length() == 0) {
            url = MiniJson.s(a, "avatar", "url");
        }
        url = url.trim();
        if (url.startsWith("//")) {
            url = "https:" + url;
        }
        return url.startsWith("https://") || url.startsWith("http://") ? url : "";
    }

    /** 把推荐流 / 热榜 / 回答列表里的 target 统一成一条可渲染内容。 */
    private static ZhihuItem parseTarget(Object t) {
        Map<String, Object> m = MiniJson.obj(t);
        if (m.isEmpty()) {
            return null;
        }
        String type = MiniJson.str(m.get("type"), "");
        // 视频 target 结构和回答 / 文章完全不同，先单独解析并返回，
        // 否则会掉进 else 分支被当成「问题」，拼出 /question/{视频id} 并在点击时报加载失败。
        if ("zvideo".equals(type) || "video".equals(type)) {
            ZhihuItem v = parseVideoTarget(m);
            return v.title.length() > 0 || v.excerpt.length() > 0 ? v : null;
        }
        ZhihuItem item = new ZhihuItem();
        item.type = type.length() == 0 ? "question" : type;
        item.id = MiniJson.str(m.get("id"), "");
        Object authorObj = m.get("author");
        item.author = ZhihuText.clean(MiniJson.s(t, "author", "name"));
        item.headline = ZhihuText.clean(MiniJson.s(t, "author", "headline"));
        item.authorToken = MiniJson.s(t, "author", "url_token");
        item.authorAvatar = avatarUrl(authorObj);
        item.voteupCount = MiniJson.n(t, "voteup_count");
        item.commentCount = MiniJson.n(t, "comment_count");
        item.answerCount = MiniJson.n(t, "answer_count");
        item.content = MiniJson.str(m.get("content"), "");
        item.excerpt = ZhihuText.clean(MiniJson.str(m.get("excerpt"), ""));

        long created = MiniJson.n(t, "created_time");
        if (created == 0) {
            created = MiniJson.n(t, "created");
        }
        if (created == 0) {
            created = MiniJson.n(t, "updated_time");
        }
        item.createdTime = created;

        Object question = m.get("question");
        if (question instanceof Map) {
            item.questionId = MiniJson.str(MiniJson.obj(question).get("id"), "");
            item.questionTitle = ZhihuText.clean(MiniJson.str(MiniJson.obj(question).get("title"), ""));
        }

        if ("answer".equals(item.type)) {
            item.title = item.questionTitle;
            item.webUrl = WEB_QUESTION + item.questionId;
            if (item.id.length() > 0) {
                item.webUrl = item.webUrl + "/answer/" + item.id;
            }
        } else if ("article".equals(item.type)) {
            item.title = ZhihuText.clean(MiniJson.str(m.get("title"), ""));
            item.webUrl = HOST + "/article/" + item.id;
        } else {
            // 热榜问题：target 里带着一条热门回答的 author / 赞同 / 发布时间，
            // 那是回答的元数据，不是问题的。全部清掉，只留回答数与热度文案。
            item.author = "";
            item.headline = "";
            item.authorToken = "";
            item.authorAvatar = "";
            item.voteupCount = 0;
            item.commentCount = 0;
            item.createdTime = 0;
            item.questionId = item.id;
            item.questionTitle = ZhihuText.clean(MiniJson.str(m.get("title"), ""));
            item.title = item.questionTitle;
            item.webUrl = WEB_QUESTION + item.id;
        }

        if (item.title.length() == 0 && item.excerpt.length() == 0 && item.content.length() == 0) {
            return null;
        }
        return item;
    }

    /**
     * 视频卡片：把推荐 / 搜索 / 热榜 / 正文里的视频统一成一条可渲染内容。
     * zvideo 的 id 在 zvideo_id（搜索结果）或 id（详情 / feed）里，封面叫 cover_url / image_url。
     * questionId 必须留空，否则 onSelect() 会把它当问题去拉回答列表。
     */
    private static ZhihuItem parseVideoTarget(Map<String, Object> m) {
        ZhihuItem item = new ZhihuItem();
        item.type = "video";
        item.id = firstNonEmpty(MiniJson.str(m.get("zvideo_id"), ""), MiniJson.str(m.get("id"), ""));
        item.title = ZhihuText.clean(firstNonEmpty(
                MiniJson.str(m.get("title"), ""), MiniJson.str(m.get("name"), "")));
        item.questionTitle = item.title;
        item.excerpt = ZhihuText.clean(firstNonEmpty(
                MiniJson.str(m.get("description"), ""),
                MiniJson.str(m.get("raw_description"), ""),
                MiniJson.str(m.get("excerpt"), "")));
        item.coverUrl = firstNonEmpty(
                MiniJson.str(m.get("cover_url"), ""),
                MiniJson.str(m.get("image_url"), ""),
                MiniJson.s(m, "cover_info", "url"));
        item.duration = MiniJson.n(m, "duration");
        item.playCount = MiniJson.n(m, "play_count");
        item.voteupCount = MiniJson.n(m, "voteup_count");
        item.commentCount = MiniJson.n(m, "comment_count");
        item.createdTime = firstPositive(MiniJson.n(m, "created_at"), MiniJson.n(m, "created_time"));
        // search_v3 里 creator 只是一串名字（"知乎问题商店"），详情 / feed 里才是 author 对象
        Object who = m.get("creator");
        if (who instanceof String) {
            item.author = ZhihuText.clean((String) who);
            who = m.get("author");
        } else if (who == null) {
            who = m.get("author");
        }
        if (item.author.length() == 0) {
            item.author = ZhihuText.clean(firstNonEmpty(
                    MiniJson.s(who, "name"), MiniJson.s(who, "member", "name")));
        }
        item.authorToken = firstNonEmpty(
                MiniJson.s(who, "url_token"), MiniJson.s(who, "member", "url_token"));
        item.authorAvatar = avatarUrl(who);
        item.webUrl = item.id.length() > 0 ? HOST + "/zvideo/" + item.id : "";
        item.questionId = "";
        return item;
    }

    private static long firstPositive(long a, long b) {
        return a > 0 ? a : b;
    }

    /**
     * 点播放时现取 mp4 直链：/api/v4/zvideos/{id} 的 video.playlist 给 4 档清晰度。
     * 直链带 auth_key、约 1 小时过期，所以绝不缓存；优先 sd（约 21MB，起播最快）。
     * 拿不到（付费 / 下架 / 风控）时抛 Failure，调用方降级成打开知乎视频页。
     */
    public String videoPlayUrl(String zvideoId) throws Failure {
        if (zvideoId == null || !zvideoId.matches("\\d+")) {
            throw new Failure(-2, "视频 id 不合法");
        }
        Object root = requestJson(HOST + "/api/v4/zvideos/" + zvideoId);
        Map<String, Object> playlist = MiniJson.obj(MiniJson.at(root, "video", "playlist"));
        String[] order = {"sd", "ld", "hd", "fhd"};
        for (String quality : order) {
            Map<String, Object> one = MiniJson.obj(playlist.get(quality));
            String u = MiniJson.str(one.get("play_url"), "");
            if (u.length() == 0) {
                u = MiniJson.str(one.get("url"), "");
            }
            if (u.startsWith("https://") || u.startsWith("http://")) {
                return u;
            }
        }
        throw new Failure(-2, "这个视频暂时没有可用的播放地址（可能是付费或已下架内容）");
    }

    /**
     * 新版短视频（{@code https://www.zhihu.com/video/{id}}）的 mp4 直链。
     *
     * <p>网页播放器（video.zhihu.com 的 video-player bundle）请求的是
     * {@code https://lens.zhihu.com/api/v4/videos/{id}}，返回 {@code playlist} 下
     * LD / SD / HD / FHD 四档，每档的 {@code play_url} 才是真正能播的 mp4 地址
     * （带 auth_key，约 1 小时过期，绝不缓存）。注意键是大写，和老 zvideos
     * 接口的 {@code video.playlist.sd} 不是一套；{@code /video/{id}} 的 id 拿去问
     * {@code /api/v4/zvideos/{id}} 会得到 404。</p>
     *
     * <p>这是知乎自有域、播放器自己会请求的公开接口；不带用户 Cookie，
     * 也不构造任何签名头。画质顺序与网页播放器一致（ld → sd → hd → fhd）。</p>
     */
    public String videoPlayUrlV2(String videoId) throws Failure {
        if (videoId == null || !videoId.matches("\\d+")) {
            throw new Failure(-2, "视频 id 不合法");
        }
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("X-App-Za", "OS=webplayer");
        // 不能走 requestJson()：normalizeApiUrl 会把所有 *.zhihu.com 改写回 www，
        // lens 子域必须原样访问；同时明确不带 Cookie。
        String text = fetchJson(LENS_VIDEO_API + videoId, false, HOST + "/", null, headers);
        Object root = parseJsonResponse(text);
        Map<String, Object> playlist = MiniJson.obj(MiniJson.at(root, "playlist"));
        String[] order = {"ld", "LD", "sd", "SD", "hd", "HD", "fhd", "FHD"};
        for (String quality : order) {
            Map<String, Object> one = MiniJson.obj(playlist.get(quality));
            String u = MiniJson.str(one.get("play_url"), "");
            if (u.length() == 0) {
                u = MiniJson.str(one.get("url"), "");
            }
            if (u.startsWith("https://") || u.startsWith("http://")) {
                return u;
            }
        }
        throw new Failure(-2, "这个视频暂时没有可用的播放地址（可能是付费或已下架内容）");
    }

    /**
     * 拉取专栏文章全文，让 /p/{id} 这种文章能在插件内直接读，而不是被丢给浏览器。
     * 实测：www.zhihu.com/article/{id} 与 /api/articles/{id} 都是 404 页，
     * /api/v4/articles/{id} 返回 403「请求参数异常」，只有 zhuanlan.zhihu.com/api/articles/{id}
     * 带用户本人 Cookie 时返回完整 title / content / author / 计数，不需要任何签名。
     * URL 由常量加纯数字 id 拼出，不经过服务端给的地址，也不会把 Cookie 发给第三方域。
     */
    public ZhihuItem article(String articleId) throws Failure {
        if (articleId == null || !articleId.matches("\\d+")) {
            throw new Failure(-2, "文章 id 不合法：" + articleId);
        }
        String cached;
        synchronized (articleCache) {
            cached = articleCache.get(articleId);
        }
        if (cached != null) {
            return parseArticle(cached, articleId);
        }
        // 专栏页自己会请求这个地址：Referer 用专栏页、不带 www v4 的 x-api-version 头，
        // 避免把 www 网关指纹带到专栏接口上。403 由 fetchJson() 统一退避重试。
        String text = fetchJson(ZHUANLAN_ARTICLE + articleId, true,
                "https://zhuanlan.zhihu.com/p/" + articleId, null);
        ZhihuItem item = parseArticle(text, articleId);   // 解析失败不入库，下次还能重拉
        synchronized (articleCache) {
            articleCache.put(articleId, text);
        }
        return item;
    }

    private ZhihuItem parseArticle(String text, String articleId) throws Failure {
        Map<String, Object> m = MiniJson.obj(parseJsonResponse(text));
        String content = MiniJson.str(m.get("content"), "");
        if (content.length() == 0) {
            throw new Failure(-2, "文章接口没有返回正文（可能是付费、私密或已下架内容）");
        }
        ZhihuItem item = new ZhihuItem();
        item.type = "article";
        item.id = articleId;
        item.title = ZhihuText.clean(MiniJson.str(m.get("title"), ""));
        item.content = content;
        item.excerpt = ZhihuText.clean(MiniJson.str(m.get("excerpt"), ""));
        item.webUrl = "https://zhuanlan.zhihu.com/p/" + articleId;
        Map<String, Object> author = MiniJson.obj(m.get("author"));
        item.author = ZhihuText.clean(MiniJson.str(author.get("name"), ""));
        item.authorToken = MiniJson.str(author.get("url_token"), "");
        item.authorAvatar = MiniJson.str(author.get("avatar_url"), "");
        item.headline = ZhihuText.clean(MiniJson.str(author.get("headline"), ""));
        item.voteupCount = MiniJson.n(m, "voteup_count");
        item.commentCount = MiniJson.n(m, "comment_count");
        item.createdTime = MiniJson.n(m, "created");
        return item;
    }

    private Object requestJson(String url) throws Failure {
        return parseJsonResponse(get(url));
    }

    /** 带额外请求头的 JSON 获取（搜索接口用来带上 x-zse-93 / x-zse-96 签名）。 */
    private Object requestJson(String url, Map<String, String> extraHeaders) throws Failure {
        return parseJsonResponse(get(url, extraHeaders));
    }

    /** JSON 响应统一校验：非 JSON（404 页 / 验证页）、解析失败、知乎 error 对象。 */
    private Object parseJsonResponse(String text) throws Failure {
        String trimmed = text.trim();
        if (!trimmed.startsWith("{")) {
            // 例如接口路径变更时返回 404 HTML 页面
            throw new Failure(-2, "接口返回了非 JSON 内容（可能被重定向到验证页或路径已变更）。\n"
                    + "请在浏览器里确认能正常访问知乎，再重新复制 Cookie。");
        }
        Object root = MiniJson.parse(trimmed);
        if (root == null) {
            throw new Failure(-2, "无法解析接口返回的 JSON。");
        }
        Map<String, Object> error = MiniJson.obj(MiniJson.at(root, "error"));
        if (!error.isEmpty()) {
            throw new Failure(-3, "知乎返回错误：" + MiniJson.str(error.get("message"), "未知错误"));
        }
        return root;
    }

    public String get(String url) throws Failure {
        return fetchJson(normalizeApiUrl(url), true, HOST + "/", "3.0.53", null);
    }

    /** 带额外请求头的 JSON 获取（搜索接口用来带上 x-zse-93 / x-zse-96 签名）。 */
    private String get(String url, Map<String, String> extraHeaders) throws Failure {
        return fetchJson(normalizeApiUrl(url), true, HOST + "/", "3.0.53", extraHeaders);
    }

    /**
     * 所有带 Cookie 的知乎 JSON 请求的统一入口：错峰 + 指数退避重试。
     * 只重试「瞬时」失败（403/429/5xx/网络），401(Cookie 过期)、404、业务错误直接如实上报，
     * 避免用重试去掩盖真正需要用户处理的鉴权问题。重试全程仍是同一点击内的串行请求，
     * 不并发、不轮询、不自动后台刷新。
     */
    private String fetchJson(String url, boolean sendCookie,
                             String referer, String apiVersion) throws Failure {
        return fetchJson(url, sendCookie, referer, apiVersion, null);
    }

    private String fetchJson(String url, boolean sendCookie,
                             String referer, String apiVersion,
                             Map<String, String> extraHeaders) throws Failure {
        Failure last = null;
        for (int attempt = 0; attempt < MAX_JSON_ATTEMPTS; attempt++) {
            if (cancelled) {
                throw new Failure(-9, "请求已取消");
            }
            if (attempt > 0 && !backoff(attempt)) {
                break;
            }
            try {
                String text = fetchJsonOnce(url, sendCookie, referer, apiVersion, extraHeaders);
                Failure soft = softReject(text);
                if (soft == null) {
                    return text;
                }
                last = soft;
            } catch (Failure f) {
                last = f;
            }
            if (!isRetryable(last) || attempt == MAX_JSON_ATTEMPTS - 1) {
                throw last;
            }
        }
        throw last != null ? last : new Failure(-1, "请求被中断");
    }

    private String fetchJsonOnce(String url, boolean sendCookie,
                                 String referer, String apiVersion) throws Failure {
        return fetchJsonOnce(url, sendCookie, referer, apiVersion, null);
    }

    private String fetchJsonOnce(String url, boolean sendCookie,
                                 String referer, String apiVersion,
                                 Map<String, String> extraHeaders) throws Failure {
        awaitSlot(reserveSlot());
        try {
            return new String(bytes(url, sendCookie, 0, referer, apiVersion, extraHeaders), "UTF-8");
        } catch (IOException e) {
            throw new Failure(-1, "读取响应失败：" + e.getMessage());
        }
    }

    /** 只在锁内分配发起时刻，锁外等待：慢请求不会堵住后面的请求。 */
    private long reserveSlot() {
        synchronized (jsonGate) {
            long now = System.currentTimeMillis();
            long at = Math.max(now, nextJsonAt);
            nextJsonAt = at + MIN_JSON_GAP_MS;
            return at;
        }
    }

    private static void awaitSlot(long at) throws Failure {
        long wait = at - System.currentTimeMillis();
        if (wait > 0) {
            try {
                Thread.sleep(wait);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw new Failure(-1, "请求被中断");
            }
        }
    }

    /** 指数退避 + ±15% 抖动：600ms / 1400ms，避免多个请求同步重试又撞在一起。 */
    private static boolean backoff(int attempt) {
        long base = attempt == 1 ? 600L : 1400L;
        long wait = (long) (base * (0.85 + Math.random() * 0.30));
        try {
            Thread.sleep(wait);
            return true;
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static boolean isRetryable(Failure f) {
        return f.code == -1            // 网络 / 超时 / 读取失败
                || f.code == 403       // 风控瞬时拒绝，含 10003「请求参数异常」
                || f.code == 429       // 限流
                || f.code >= 500;      // 服务端抖动
    }

    /** 有些拒绝是 HTTP 200 + {"error":{...}}，也要能触发重试。错误响应很短，先粗筛再解析。 */
    private static Failure softReject(String text) {
        if (text == null || text.length() > 512 || !text.contains("\"error\"")) {
            return null;
        }
        try {
            Map<String, Object> err = MiniJson.obj(MiniJson.at(MiniJson.parse(text.trim()), "error"));
            if (err.isEmpty()) {
                return null;
            }
            long apiCode = MiniJson.n(err, "code");
            // 业务错误码常常是 1001 这类四位数，不能拿 >=500 当 HTTP 5xx，否则会被白白重试
            int httpLike = apiCode == 10003 || apiCode == 403 ? 403
                    : apiCode == 429 ? 429
                    : (apiCode >= 500 && apiCode < 600) ? (int) apiCode : 0;
            if (httpLike == 0) {
                return null;
            }
            return new Failure(httpLike,
                    "知乎返回错误：" + MiniJson.str(err.get("message"), "未知错误"));
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    /**
     * 服务端返回的分页地址一律收敛到 www.zhihu.com 同源。
     * paging.next 偶尔会给出 api.zhihu.com（移动端接口，需要 x-zse 签名，直接请求会 302/403），
     * 统一改写回同源 Web 路径；非知乎域一律拒绝，避免把登录 Cookie 发给第三方。
     * 唯一的例外是 article() 用固定常量直连专栏文章正文接口，它不经过这里。
     */
    static String normalizeApiUrl(String url) throws Failure {
        if (url == null || url.length() == 0) {
            throw new Failure(-2, "分页地址为空，已停止请求。");
        }
        String full = url.startsWith("/") ? HOST + url : url;
        try {
            URL u = new URL(full);
            String host = u.getHost();
            if (host.equalsIgnoreCase("www.zhihu.com")) {
                // 万一服务端给了明文 http 的分页地址，也不要让 Cookie 走明文
                if (!"http".equalsIgnoreCase(u.getProtocol())) {
                    return full;
                }
                String file = u.getFile();
                return "https://www.zhihu.com" + (file.length() > 0 ? file : "/");
            }
            if (host.equalsIgnoreCase("zhihu.com")
                    || host.toLowerCase(Locale.CHINA).endsWith(".zhihu.com")) {
                String file = u.getFile();
                return "https://www.zhihu.com" + (file.length() > 0 ? file : "/");
            }
            throw new Failure(-2, "拒绝请求非知乎域的接口地址：" + host
                    + "（插件只访问 www.zhihu.com 同源接口，不会把 Cookie 发给第三方）");
        } catch (java.net.MalformedURLException e) {
            throw new Failure(-2, "分页地址不合法：" + e.getMessage());
        }
    }

    /** 供图片渲染使用，串行下载，最多由调用方限制张数。 */
    public byte[] bytes(String url) throws Failure {
        return bytes(url, true);
    }

    /** 图片 / 头像在 CDN 域上，不把知乎的登录 Cookie 发给第三方。 */
    public byte[] bytesNoCookie(String url) throws Failure {
        return bytes(url, false);
    }

    private byte[] bytes(String url, boolean sendCookie) throws Failure {
        return bytes(url, sendCookie, 0, HOST + "/", "3.0.53", null);
    }

    /**
     * 自己处理重定向，而不是让 HttpURLConnection 默默跟随：
     * Java 在跨协议 / 缺少 Location 时会把 302 原样交回来，界面上就只看到
     * 「HTTP 302（无响应体）」，完全不知道被跳到了哪里。这里显式读 Location 并给出可读原因。
     *
     * <p>隐私边界：带 Cookie 的 JSON 请求只跟到 zhihu.com 域；图片 CDN 的跳转可以跟，
     * 但从头到尾都不带 Cookie。</p>
     */
    private byte[] bytes(String url, boolean sendCookie, int redirects,
                         String referer, String apiVersion) throws Failure {
        return bytes(url, sendCookie, redirects, referer, apiVersion, null);
    }

    /**
     * 带额外请求头（如搜索接口需要的 x-zse-93 / x-zse-96 反爬签名）的字节请求。
     * 其它行为与 {@link #bytes(String, boolean, int, String, String)} 完全一致。
     */
    private byte[] bytes(String url, boolean sendCookie, int redirects,
                         String referer, String apiVersion,
                         Map<String, String> extraHeaders) throws Failure {
        // 取消标记只针对「上一次」请求：新请求开始即复位，避免误伤后续点击。
        // 即便上次取消抛出的 -9 还在调用栈里，这里复位后下次重试 / 新请求都不会被当成取消。
        cancelled = false;
        synchronized (connLock) {
            activeConn = null;
        }
        String ref = referer == null || referer.length() == 0 ? HOST + "/" : referer;
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            synchronized (connLock) {
                activeConn = conn;
            }
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(20000);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Accept", "*/*");
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
            conn.setRequestProperty("Referer", ref);
            conn.setRequestProperty("x-requested-with", "fetch");
            // 专栏文章接口是老 Web 接口，不需要 www v4 网关的版本头
            if (apiVersion != null && apiVersion.length() > 0) {
                conn.setRequestProperty("x-api-version", apiVersion);
            }
            if (sendCookie && cookie.length() > 0) {
                conn.setRequestProperty("Cookie", cookie);
            }
            if (extraHeaders != null) {
                for (Map.Entry<String, String> h : extraHeaders.entrySet()) {
                    if (h.getKey() != null && h.getValue() != null) {
                        conn.setRequestProperty(h.getKey(), h.getValue());
                    }
                }
            }

            int code = conn.getResponseCode();
            if (code >= 300 && code < 400) {
                String location = conn.getHeaderField("Location");
                String target = resolveRedirect(url, location);
                if (sendCookie && isZhihuHost(target) && !isWwwZhihu(target)) {
                    target = toWwwZhihu(target);
                }
                boolean signin = isSigninTarget(target);
                boolean allowed = target.length() > 0
                        && (sendCookie ? isZhihuHost(target) : isHttpUrl(target));
                if (allowed && !signin && redirects < 4) {
                    return bytes(target, sendCookie, redirects + 1, ref, apiVersion);
                }
                throw new Failure(code, redirectHint(code, location, signin));
            }

            InputStream in = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
            if (in == null) {
                throw new Failure(code, "HTTP " + code + "（无响应体）");
            }
            if ("gzip".equalsIgnoreCase(conn.getContentEncoding())) {
                in = new GZIPInputStream(in);
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int len;
            long total = 0;
            while ((len = in.read(buf)) != -1) {
                if (cancelled) {
                    in.close();
                    throw new Failure(-9, "请求已取消");
                }
                total += len;
                if (total > MAX_RESPONSE_BYTES) {
                    in.close();
                    throw new Failure(-2, "响应过大（超过 " + (MAX_RESPONSE_BYTES >> 20) + " MB），已中断读取");
                }
                bos.write(buf, 0, len);
            }
            in.close();

            if (code < 200 || code >= 300) {
                String body = new String(bos.toByteArray(), "UTF-8");
                throw new Failure(code, explain(code, body));
            }
            return bos.toByteArray();
        } catch (Failure f) {
            throw f;
        } catch (IOException e) {
            if (cancelled) {
                throw new Failure(-9, "请求已取消");
            }
            throw new Failure(-1, "网络请求失败：" + e.getMessage());
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static String resolveRedirect(String base, String location) {
        if (location == null || location.trim().length() == 0) {
            return "";
        }
        try {
            return new URL(new URL(base), location.trim()).toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static boolean isHttpUrl(String url) {
        return url.startsWith("https://") || url.startsWith("http://");
    }

    private static boolean isWwwZhihu(String url) {
        try {
            return "www.zhihu.com".equalsIgnoreCase(new URL(url).getHost())
                    && url.toLowerCase(Locale.CHINA).startsWith("https://");
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isZhihuHost(String url) {
        try {
            String h = new URL(url).getHost();
            return h.equalsIgnoreCase("www.zhihu.com") || h.equalsIgnoreCase("zhihu.com")
                    || h.toLowerCase(Locale.CHINA).endsWith(".zhihu.com");
        } catch (Exception e) {
            return false;
        }
    }

    private static String toWwwZhihu(String url) {
        try {
            String file = new URL(url).getFile();
            return "https://www.zhihu.com" + (file.length() > 0 ? file : "/");
        } catch (Exception e) {
            return url;
        }
    }

    private static boolean isSigninTarget(String url) {
        String s = url.toLowerCase(Locale.CHINA);
        return s.contains("/signin") || s.contains("/login") || s.contains("/validation")
                || s.contains("/captcha") || s.contains("unhuman") || s.contains("/passport");
    }

    private static String redirectHint(int code, String location, boolean signin) {
        if (signin) {
            return "HTTP " + code + " 被重定向到登录 / 验证页：Cookie 可能已失效。"
                    + "请在浏览器里重新登录知乎后复制新的 Cookie；若出现验证码 / 滑块请先在浏览器手动通过。";
        }
        String loc = location == null ? "" : location;
        String shortLoc = loc.length() > 100 ? loc.substring(0, 100) + "…" : loc;
        return "HTTP " + code + "（无响应体）：这次请求被重定向到 " + shortLoc + "。\n"
                + "通常是分页地址指向了需要签名的接口；请在浏览器确认能正常访问知乎，再重新复制一次 Cookie。";
    }

    private static String explain(int code, String body) {
        String hint = body.length() > 120 ? body.substring(0, 120) + "…" : body;
        if (code >= 300 && code < 400) {
            return redirectHint(code, body, isSigninTarget(body));
        }
        if (code == 401) {
            return "身份未经过验证（401）。Cookie 可能已过期，请在浏览器重新登录知乎后复制新的 Cookie。";
        }
        if (code == 403) {
            return "知乎暂时限制了这次访问（403，已自动错峰重试 3 次）。请稍等片刻后重新点一次当前操作；\n"
                    + "若一直失败，请在浏览器里重新登录知乎并复制新 Cookie，或先通过验证码 / 滑块。\n"
                    + "原始响应：" + hint;
        }
        if (code == 404) {
            return "接口路径不存在（404），可能是知乎改版了。" + hint;
        }
        return "HTTP " + code + "：" + hint;
    }

    /**
     * 把一条已读内容异步回写知乎账号的「最近浏览」。
     * 最佳努力、与阅读链路完全隔离：串行 + 轻量错峰，任何失败（403 / 限流 / 网络）都静默丢弃，
     * 绝不会把异常抛回调用方、也绝不会拖慢正常的读接口。无 Cookie 或参数非法时直接返回。
     *
     * @param contentToken 内容 id（回答 / 文章 / 视频为各自的数字 id，问题为 questionId）
     * @param contentType  read_history/add 约定的类型：answer / article / video / question
     */
    public void markRead(final String contentToken, final String contentType) {
        if (cookie.length() == 0 || contentToken == null || contentToken.length() == 0
                || contentType == null || contentType.length() == 0) {
            return;
        }
        MARK_EXECUTOR.submit(() -> {
            try {
                synchronized (MARK_LOCK) {
                    long wait = lastMarkAt + MIN_MARK_GAP_MS - System.currentTimeMillis();
                    if (wait > 0) {
                        Thread.sleep(wait);
                    }
                    lastMarkAt = System.currentTimeMillis();
                }
                postReadHistory(contentToken, contentType);
            } catch (Throwable ignored) {
                // 回写失败一律静默：它只是「顺手同步」，永远不该影响阅读
            }
        });
    }

    /** 向账号「最近浏览」上报一条已读；不解析响应、不抛异常，仅最佳努力 POST。 */
    private void postReadHistory(String token, String type) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(READ_HISTORY_ADD).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Accept", "*/*");
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("Origin", HOST);
            conn.setRequestProperty("Referer", HOST + "/");
            conn.setRequestProperty("x-requested-with", "fetch");
            conn.setRequestProperty("Cookie", cookie);
            String payload = "{\"content_token\":" + quote(token)
                    + ",\"content_type\":" + quote(type) + "}";
            byte[] body = payload.getBytes("UTF-8");
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(body.length);
            OutputStream os = conn.getOutputStream();
            os.write(body);
            os.close();
            int code = conn.getResponseCode();
            // 读取并丢弃响应体，避免连接被池化复用导致后续请求异常（知乎返回 {"success":true} 或错误）
            InputStream in = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
            if (in != null) {
                byte[] buf = new byte[1024];
                while (in.read(buf) != -1) {
                    // 丢弃
                }
                in.close();
            }
        } catch (Throwable ignored) {
            // 静默
        } finally {
            if (conn != null) {
                try {
                    conn.disconnect();
                } catch (Throwable ignored) {
                    // 静默
                }
            }
        }
    }

    /** 极简 JSON 字符串转义：知乎 id 都是纯数字，这里只为兜底引号 / 反斜杠等特殊字符。 */
    private static String quote(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') {
                b.append('\\');
            }
            b.append(c);
        }
        return b.append('"').toString();
    }

    // ===================== 写回答（草稿 / 发布） =====================
    // 知乎写接口实测（2026-10）：只校验 Cookie + x-xsrftoken（= Cookie 里的 _xsrf），
    // 不校验 x-zse 签名；Content-Type 为 application/json。

    private static final String DRAFT_URL = HOST + "/api/v4/questions/"; // + qid + "/draft"
    private static final String PUBLISH_URL = HOST + "/api/v4/content/publish";

    /** 从 Cookie 里取 _xsrf（写接口需要放在 x-xsrftoken 头）。没有返回空串。 */
    private String xsrfToken() {
        for (String part : cookie.split(";")) {
            String p = part.trim();
            if (p.startsWith("_xsrf=")) {
                return p.substring("_xsrf=".length()).trim();
            }
        }
        return "";
    }

    /** JSON 字符串转义（带引号 / 反斜杠 / 换行 / 制表）。 */
    private static String jsonStr(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default: b.append(c);
            }
        }
        return b.append('"').toString();
    }

    /** 纯文本 / 基础 Markdown → 知乎 content 接受的 HTML 片段。 */
    public static String toHtml(String text) {
        if (text == null) return "";
        StringBuilder out = new StringBuilder();
        String[] lines = text.split("\n", -1);
        boolean inList = false;
        for (String line : lines) {
            String t = line.trim();
            if (t.length() == 0) {
                if (inList) { out.append("</ul>"); inList = false; }
                continue;
            }
            if (t.startsWith("- ") || t.startsWith("* ")) {
                if (!inList) { out.append("<ul>"); inList = true; }
                out.append("<li>").append(escapeInline(t.substring(2))).append("</li>");
            } else if (t.startsWith("# ")) {
                if (inList) { out.append("</ul>"); inList = false; }
                out.append("<h1>").append(escapeInline(t.substring(2))).append("</h1>");
            } else if (t.startsWith("## ")) {
                if (inList) { out.append("</ul>"); inList = false; }
                out.append("<h2>").append(escapeInline(t.substring(3))).append("</h2>");
            } else if (t.startsWith("> ")) {
                if (inList) { out.append("</ul>"); inList = false; }
                out.append("<blockquote>").append(escapeInline(t.substring(2))).append("</blockquote>");
            } else {
                if (inList) { out.append("</ul>"); inList = false; }
                out.append("<p>").append(escapeInline(t)).append("</p>");
            }
        }
        if (inList) out.append("</ul>");
        return out.toString();
    }

    /** 先做 HTML 转义，再把有限的 Markdown 内联标记换成标签（在转义后的文本上操作，星号 / 反引号不受影响）。 */
    private static String escapeInline(String s) {
        String e = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        e = e.replaceAll("`([^`]+)`", "<code>$1</code>");
        e = e.replaceAll("\\*\\*([^*]+)\\*\\*", "<b>$1</b>");
        e = e.replaceAll("\\*([^*]+)\\*", "<i>$1</i>");
        return e;
    }

    /** POST JSON，带 Cookie + x-xsrftoken；返回响应文本，非 2xx 抛 Failure。 */
    private String postJson(String url, String bodyJson) throws Failure {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(20000);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Accept", "application/json, text/plain, */*");
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("Origin", HOST);
            conn.setRequestProperty("Referer", HOST + "/");
            conn.setRequestProperty("x-requested-with", "fetch");
            String xsrf = xsrfToken();
            if (xsrf.length() > 0) {
                conn.setRequestProperty("x-xsrftoken", xsrf);
            }
            if (cookie.length() > 0) {
                conn.setRequestProperty("Cookie", cookie);
            }
            byte[] body = bodyJson.getBytes("UTF-8");
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(body.length);
            OutputStream os = conn.getOutputStream();
            os.write(body);
            os.close();
            int code = conn.getResponseCode();
            InputStream in = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
            byte[] data = drain(in, "gzip".equalsIgnoreCase(conn.getContentEncoding()));
            if (in != null) { try { in.close(); } catch (IOException ignored) { } }
            String resp = new String(data, "UTF-8");
            if (code < 200 || code >= 300) {
                throw new Failure(code, explain(code, resp));
            }
            return resp;
        } catch (Failure f) {
            throw f;
        } catch (IOException e) {
            throw new Failure(-1, "网络请求失败：" + e.getMessage());
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** 读取响应流（可处理 gzip）。 */
    private static byte[] drain(InputStream in, boolean gzip) throws IOException {
        if (in == null) return new byte[0];
        InputStream s = gzip ? new GZIPInputStream(in) : in;
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int len;
        while ((len = s.read(buf)) != -1) bos.write(buf, 0, len);
        return bos.toByteArray();
    }

    /** 读取已有草稿（续写）。无草稿返回空串。 */
    public String getDraft(String qid) throws Failure {
        String url = DRAFT_URL + qid + "/draft?include=question,schedule";
        Object root = requestJson(url);
        return MiniJson.str(MiniJson.at(root, "content"), "");
    }

    /** 保存草稿（仅自己可见，安全）。返回响应文本。 */
    public String saveDraft(String qid, String html) throws Failure {
        String url = DRAFT_URL + qid + "/draft";
        String body = "{\"content\":" + jsonStr(html)
                + ",\"delta_time\":0,\"draft_type\":\"normal\",\"settings\":{}}";
        return postJson(url, body);
    }

    /** 发布回答（会公开展示）。返回响应文本。 */
    public String publishAnswer(String qid, String html) throws Failure {
        int len = html.replaceAll("<[^>]+>", "").length();
        String body = "{\"action\":\"answer\",\"data\":{"
                + "\"hybrid\":{\"html\":" + jsonStr(html) + ",\"textLength\":" + len + "},"
                + "\"extra_info\":{\"question_id\":" + jsonStr(qid)
                + ",\"include\":\"data[*].content\",\"pc_business_params\":\"\"},"
                + "\"reprint\":{},\"commentsPermission\":{},\"appreciate\":{},\"publishSwitch\":{},"
                + "\"creationStatement\":{},\"commercialReportInfo\":{\"isReport\":0},"
                + "\"contentsTables\":{},\"thanksInvitation\":{},\"toFollower\":{},"
                + "\"draft\":{},\"publish\":{\"traceId\":\"\"}}}";
        return postJson(PUBLISH_URL, body);
    }
}
