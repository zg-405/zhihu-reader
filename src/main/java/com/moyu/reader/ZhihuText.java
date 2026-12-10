package com.moyu.reader;

import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 把知乎返回的 HTML 正文拆成「文字段落 / 图片」两种块，
 * 交给普通 Swing 组件逐块渲染。这样界面是 IDE 原生控件，而不是一个网页视图。
 */
public final class ZhihuText {

    public static final int TEXT = 0;
    public static final int IMAGE = 1;
    /** 正文里的视频卡片：value = 视频页面 URL，extra = 封面 URL，label = 锚文本 */
    public static final int VIDEO = 2;
    /** 正文里的代码块：value = 多行代码文本（保留换行，交给等宽字体渲染） */
    public static final int CODE = 3;

    public static final class Block {
        public final int kind;
        public final String value;
        /** 视频块的封面 URL（纯文字档为空） */
        public final String extra;
        /** 视频块的锚文本（网页端视频卡片上的文字） */
        public final String label;

        Block(int kind, String value) {
            this(kind, value, "", "");
        }

        Block(int kind, String value, String extra, String label) {
            this.kind = kind;
            this.value = value;
            this.extra = extra;
            this.label = label;
        }
    }

    /** 拆块阶段的视频引用，记录页面地址 / 封面 / 锚文本。 */
    private static final class VideoRef {
        String pageUrl = "";
        String coverUrl = "";
        String label = "";
    }

    /** 纯文字模式下，图片在原位置插入的这个占位符，避免句子被拦腰截断 */
    public static final String IMG_PLACEHOLDER = "[配图]";
    /** 视频卡片链接无法还原时的纯文字占位 */
    public static final String VIDEO_PLACEHOLDER = "[视频]";

    /** 引号感知的 img 标签匹配：知乎 src 常是内联 SVG 占位符（自带 &gt;），[^&gt;]* 会在半截截断 */
    private static final Pattern IMG = Pattern.compile(
            "<img\\b(?:[^>\"']|\"[^\"]*\"|'[^']*')*>",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SRC = Pattern.compile(
            "(?:src|data-original|data-actualsrc)\\s*=\\s*[\"']([^\"']+)[\"']",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern NUM_ENTITY = Pattern.compile("&#(\\d+);");
    private static final Pattern HEX_ENTITY = Pattern.compile("&#[xX]([0-9a-fA-F]+);");

    /**
     * 评论里的附图不是 &lt;img&gt;，而是一个 &lt;a class="comment_img" href="图片地址"&gt;查看图片&lt;/a&gt;
     * 链接（知乎网页靠 JS 把它展开成图）。插件只取纯文本时就只剩「查看图片」四个字。
     */
    private static final Pattern COMMENT_IMG_A = Pattern.compile(
            "<a\\b(?=[^>]*\\bclass\\s*=\\s*[\"'][^\"']*comment_img)"
                    + "(?:[^>\"']|\"[^\"]*\"|'[^']*')*>[\\s\\S]*?</a>",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern HREF = Pattern.compile(
            "href\\s*=\\s*[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);

    /**
     * 正文里的视频不是 <img> 也不是 <video>，而是一个链接卡片：
     * <a class="video-box" href="https://link.zhihu.com/?target=.../video/{id}"
     *    data-poster="封面图" data-name="…">视频标题文字</a>
     * 老代码用 replaceAll("<[^>]+>","") 把它剥成一句没头没尾的文字，链接和封面全丢。
     */
    private static final Pattern VIDEO_BOX_A = Pattern.compile(
            "<a\\b(?=[^>]*\\bclass\\s*=\\s*[\"'][^\"']*video-box)"
                    + "(?:[^>\"']|\"[^\"]*\"|'[^']*')*>[\\s\\S]*?</a>",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern POSTER = Pattern.compile(
            "data-poster\\s*=\\s*[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_ZVIDEO_ID = Pattern.compile("/zvideo/(\\d+)");
    private static final Pattern P_VIDEO_ID = Pattern.compile("/video/(\\d+)");

    /**
     * 普通超链接：<a href="…">文字</a>。正文里这类标签被一刀切剥掉后，URL 会彻底丢失，
     * 读者既不知道有链接、也没法复制。这里在剥离前先把链接还原成「文字（URL）」可读文本，
     * 非 http(s) 的相对链接（站内路由）只保留可见文字。
     */
    private static final Pattern A_HREF = Pattern.compile(
            "<a\\b(?:[^>\"']|\"[^\"]*\"|'[^']*')*>[\\s\\S]*?</a>", Pattern.CASE_INSENSITIVE);

    /**
     * 表格：<table> 整张压成「单元格 | 单元格」的行，每行独占一行，拆块后变成独立的文字块，
     * 不至于被挤成一团看不出结构。行内 <td>/<th> 内容去掉标签后按竖线拼接。
     */
    private static final Pattern TABLE = Pattern.compile(
            "<table\\b(?:[^>]*?)>[\\s\\S]*?</table>", Pattern.CASE_INSENSITIVE);
    private static final Pattern TR = Pattern.compile(
            "<tr\\b(?:[^>]*?)>[\\s\\S]*?</tr>", Pattern.CASE_INSENSITIVE);
    private static final Pattern TD = Pattern.compile(
            "<t[dh]\\b(?:[^>]*?)>[\\s\\S]*?</t[dh]>", Pattern.CASE_INSENSITIVE);

    /** 代码块：<pre><code>…</code></pre>（或裸 <pre>）。内容保留换行，单独用等宽字体渲染。 */
    private static final Pattern PRE = Pattern.compile(
            "<pre\\b(?:[^>\"']|\"[^\"]*\"|'[^']*')*>[\\s\\S]*?</pre>", Pattern.CASE_INSENSITIVE);

    private ZhihuText() {
    }

    /**
     * @param html       知乎正文 HTML
     * @param keepImages false = 纯文字模式，图片块完全不生成
     * @param maxImages  图片模式下一篇文章最多渲染几张，避免一次发起过多请求
     */
    public static List<Block> blocks(String html, boolean keepImages, int maxImages) {
        List<Block> out = new ArrayList<Block>();
        if (html == null || html.length() == 0) {
            return out;
        }

        List<String> imageUrls = new ArrayList<String>();
        List<VideoRef> videoRefs = new ArrayList<VideoRef>();
        // 知乎 HTML 里每张图都会出现两次：正文 <figure><img> 一次 + <noscript><img> 兜底副本一次
        //（v4 接口现在还会把真实地址放在 noscript 里、正文 img 的 src 用 data: SVG 占位）。
        // 两处的尺寸变体地址并不相同（如 /50/v2-xxx_720w.jpg 与 /v2-xxx_r.jpg），
        // 所以去重不能比对完整 URL，要比对去掉尺寸后缀的图片 ID（见 imageKey）。
        // 不去重的话，纯文字模式一张图冒两个 [配图]，图文模式会重复下载渲染同一张图。
        // 同一张图的重复出现只保留第一次，其余整段去掉（连占位符都不留）；
        // 若后面的副本是更高清的地址（_r.jpg 原图），升级第一次记录的下载地址。
        Map<String, Integer> seenKeys = new HashMap<String, Integer>();
        String text = html;
        // 先整体摘掉 video-box 锚：它内部可能带着封面 <img>，否则封面会被当成正文配图再渲染一遍
        text = expandVideoBoxes(text, videoRefs, keepImages);
        // 表格 / 链接 / 代码块：在「一刀切剥标签」之前先转成可读文本，否则会被连同信息一起吃掉
        text = expandTables(text);
        text = expandLinks(text);
        List<String> codeBlocks = new ArrayList<String>();
        text = expandCodeBlocks(text, codeBlocks);

        Matcher m = IMG.matcher(text);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String tag = m.group();
            String url = bestUrl(tag);
            // 纯文字模式下图片不能静默丢掉：知乎大量正文语义在图里（配图、表情包、文字截图），
            // 直接替换成空格会让句子凭空缺一段，读起来像「丢字」。
            String replacement;
            String key = url != null && url.startsWith("http") ? imageKey(url) : null;
            if (key != null && seenKeys.containsKey(key)) {
                Integer idx = seenKeys.get(key);
                if (keepImages && idx != null && idx >= 0 && idx < imageUrls.size()
                        && preferUrl(url, imageUrls.get(idx))) {
                    // 渲染标记在拆块阶段才取 imageUrls.get(idx)，这里先升级地址来得及
                    imageUrls.set(idx, url);
                }
                replacement = "";
            } else if (keepImages && key != null && imageUrls.size() < maxImages) {
                seenKeys.put(key, imageUrls.size());
                imageUrls.add(url);
                replacement = "\n@@MOYUIMG" + (imageUrls.size() - 1) + "@@\n";
            } else {
                if (key != null) {
                    // 记住这张图见过了：后续副本（哪怕超出张数预算）也不该再冒占位符
                    seenKeys.put(key, -1);
                }
                // 独占一行，renderDoc() 才能把它识别成占位块（而不是混在正文行里）
                replacement = "\n" + IMG_PLACEHOLDER + "\n";
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        text = sb.toString();

        text = text.replaceAll("(?i)<br\\s*/?>", "\n");
        text = text.replaceAll("(?i)<li\\b[^>]*>", "\n· ");
        text = text.replaceAll("(?i)</(p|div|li|h[1-6]|blockquote|figure|section|tr|ul|ol|pre)>", "\n");
        text = text.replaceAll("<[^>]+>", "");
        text = unescape(text);

        String[] lines = text.split("\n");
        for (String raw : lines) {
            String line = raw.trim();
            if (line.length() == 0) {
                continue;
            }
            if (line.startsWith("@@MOYUVIDEO") && line.endsWith("@@")) {
                String digits = line.substring(11, line.length() - 2);
                try {
                    int idx = Integer.parseInt(digits);
                    if (idx >= 0 && idx < videoRefs.size()) {
                        VideoRef ref = videoRefs.get(idx);
                        out.add(new Block(VIDEO, ref.pageUrl, ref.coverUrl, ref.label));
                    }
                } catch (NumberFormatException ignored) {
                    // 占位符损坏就当普通文字忽略
                }
            } else if (line.startsWith("@@MOYUIMG") && line.endsWith("@@")) {
                String digits = line.substring(9, line.length() - 2);
                try {
                    int idx = Integer.parseInt(digits);
                    if (idx >= 0 && idx < imageUrls.size()) {
                        out.add(new Block(IMAGE, imageUrls.get(idx)));
                    }
                } catch (NumberFormatException ignored) {
                    // 占位符损坏就当普通文字忽略
                }
            } else if (line.startsWith("@@MOYUCODE") && line.endsWith("@@")) {
                String digits = line.substring(11, line.length() - 2);
                try {
                    int idx = Integer.parseInt(digits);
                    if (idx >= 0 && idx < codeBlocks.size()) {
                        out.add(new Block(CODE, codeBlocks.get(idx)));
                    }
                } catch (NumberFormatException ignored) {
                    // 占位符损坏就当普通文字忽略
                }
            } else {
                out.add(new Block(TEXT, line));
            }
        }
        return out;
    }

    /** 从视频页面 URL 里取 zvideo id；老式 /video/{id} 返回空（那种卡片拿不到 mp4 直链）。 */
    public static String zvideoId(String url) {
        if (url == null || url.length() == 0) {
            return "";
        }
        Matcher m = P_ZVIDEO_ID.matcher(url);
        return m.find() ? m.group(1) : "";
    }

    /**
     * 从视频页面 URL 里取数字 id：{@code /zvideo/{id}} 与短视频的 {@code /video/{id}} 都认。
     * 短视频（video.zhihu.com）id 和 zvideo 不是一套，只能用来拼页面地址，不能拿去问 zvideo 接口。
     */
    public static String videoId(String url) {
        String z = zvideoId(url);
        if (z.length() > 0) {
            return z;
        }
        if (url == null || url.length() == 0) {
            return "";
        }
        Matcher m = P_VIDEO_ID.matcher(url);
        return m.find() ? m.group(1) : "";
    }

    /**
     * 视频页面地址规范化：去掉查询串与锚点。
     *
     * <p>知乎正文里的视频卡片 href 偶尔是没渲染过的模板，长这样：
     * {@code https://video.zhihu.com/video/2101086080892138770?$args}。
     * 把这种地址原样丢给浏览器，页面自己解析不了这个占位查询串，视频是放不出来的。
     * 视频页地址本身不需要任何查询参数，所以统一砍掉 {@code ?…} 与 {@code #…}。</p>
     */
    public static String cleanVideoUrl(String url) {
        if (url == null) {
            return "";
        }
        String u = url.trim();
        int cut = u.length();
        int q = u.indexOf('?');
        int h = u.indexOf('#');
        if (q >= 0) {
            cut = Math.min(cut, q);
        }
        if (h >= 0) {
            cut = Math.min(cut, h);
        }
        return u.substring(0, cut);
    }

    /**
     * 规范化成「浏览器能直接打开」的视频页地址：
     * 短视频保持 {@code https://video.zhihu.com/video/{id}}，正式视频统一成
     * {@code https://www.zhihu.com/zvideo/{id}}；取不到 id 时只做去查询串处理。
     * 非知乎域地址原样返回（只去查询串），避免把普通外链改写成知乎链接。
     */
    public static String canonicalVideoUrl(String url) {
        String u = cleanVideoUrl(unwrapLinkRedirect(url));
        if (u.length() == 0) {
            return "";
        }
        if (!u.contains("zhihu.com/")) {
            return u;
        }
        String zid = zvideoId(u);
        if (zid.length() > 0) {
            return "https://www.zhihu.com/zvideo/" + zid;
        }
        String vid = videoId(u);
        if (vid.length() > 0) {
            return u.contains("video.zhihu.com/")
                    ? "https://video.zhihu.com/video/" + vid
                    : "https://www.zhihu.com/video/" + vid;
        }
        return u;
    }

    /** link.zhihu.com/?target=… 还原成目标地址；不是这种跳转链接就原样返回。 */
    private static String unwrapLinkRedirect(String url) {
        String u = url == null ? "" : url.trim();
        int target = u.indexOf("target=");
        if (target < 0) {
            return u;
        }
        String encoded = u.substring(target + 7);
        int amp = encoded.indexOf('&');
        if (amp >= 0) {
            encoded = encoded.substring(0, amp);
        }
        try {
            String decoded = java.net.URLDecoder.decode(encoded, "UTF-8");
            return decoded.length() > 0 ? decoded : u;
        } catch (Exception ignored) {
            return u;
        }
    }

    /** 把 <a class="video-box" …> 换成独占一行的视频块标记。 */
    private static String expandVideoBoxes(String html, List<VideoRef> refs, boolean keepImages) {
        Matcher m = VIDEO_BOX_A.matcher(html);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String tag = m.group();
            VideoRef ref = new VideoRef();
            Matcher hm = HREF.matcher(tag);
            String href = hm.find() ? unescape(hm.group(1)) : "";
            ref.pageUrl = normalizeVideoUrl(href);
            Matcher pm = POSTER.matcher(tag);
            if (keepImages && pm.find()) {
                String poster = unescape(pm.group(1));
                if (poster.startsWith("http")) {
                    ref.coverUrl = poster;
                }
            }
            // 锚内文字：网页端视频卡片上的标题，去掉内部标签后作为卡片标题
            String inner = tag.replaceFirst("(?is)^<a\\b[^>]*>", "");
            ref.label = clean(inner);
            refs.add(ref);
            String replacement = ref.pageUrl.length() > 0
                    ? "\n@@MOYUVIDEO" + (refs.size() - 1) + "@@\n"
                    : "\n" + VIDEO_PLACEHOLDER + "\n";
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** 把 <a href="…">文字</a> 还原成「文字（URL）」可读文本；非 http(s) 链接只留可见文字。 */
    private static String expandLinks(String html) {
        Matcher m = A_HREF.matcher(html);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String tag = m.group();
            Matcher hm = HREF.matcher(tag);
            String href = hm.find() ? unescape(hm.group(1)) : "";
            // 锚内文字：去标签 + 解实体（链接里偶尔套着 <b> / <span>）
            String inner = clean(tag.replaceFirst("(?is)^<a\\b[^>]*>", "")
                    .replaceFirst("(?is)</a>\\s*$", ""));
            String url = href.trim();
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                // 相对 / 非 http 链接（站内路由、javascript: 等）URL 没意义，只留文字
                m.appendReplacement(sb, Matcher.quoteReplacement(inner));
                continue;
            }
            String replacement = (inner.length() == 0 || inner.equals(url)) ? url : inner + "（" + url + "）";
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** 把 <table> 压成「单元格 | 单元格」的行，每行独占一行（拆块后变成独立文字块）。 */
    private static String expandTables(String html) {
        Matcher m = TABLE.matcher(html);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String table = m.group();
            StringBuilder rows = new StringBuilder("\n");
            Matcher rm = TR.matcher(table);
            while (rm.find()) {
                String row = rm.group();
                StringBuilder cells = new StringBuilder();
                Matcher cm = TD.matcher(row);
                boolean first = true;
                while (cm.find()) {
                    String cell = clean(cm.group().replaceFirst("(?is)^<t[dh]\\b[^>]*>", "")
                            .replaceFirst("(?is)</t[dh]>\\s*$", ""));
                    if (!first) {
                        cells.append(" | ");
                    }
                    cells.append(cell);
                    first = false;
                }
                rows.append(cells.toString().trim()).append("\n");
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(rows.toString()));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** 把 <pre> / <pre><code> 抽成保留换行的代码块占位，内容存进 codeBlocks 单独渲染。 */
    private static String expandCodeBlocks(String html, List<String> codeBlocks) {
        Matcher m = PRE.matcher(html);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String inner = m.group()
                    .replaceAll("(?is)<pre\\b[^>]*>", "")
                    .replaceAll("(?is)</pre>", "")
                    .replaceAll("(?is)<code\\b[^>]*>", "")
                    .replaceAll("(?is)</code>", "");
            // 去掉尾部空白与行尾多余空格，避免代码块前后出现多余空行；实体照常解回 < > 等
            String code = unescape(inner).replaceAll("[ \\t]+\\n", "\n").trim();
            codeBlocks.add(code);
            m.appendReplacement(sb, Matcher.quoteReplacement(
                    "\n@@MOYUCODE" + (codeBlocks.size() - 1) + "@@\n"));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** link.zhihu.com/?target=… 还原成知乎站内地址；只接受 zhihu.com 域。 */
    private static String normalizeVideoUrl(String href) {
        if (href == null) {
            return "";
        }
        String u = unwrapLinkRedirect(href);
        if (u.length() == 0) {
            return "";
        }
        if (u.startsWith("//")) {
            u = "https:" + u;
        }
        if (!u.startsWith("https://") && !u.startsWith("http://")) {
            return "";
        }
        if (!u.contains("zhihu.com/")) {
            return "";
        }
        // 只认真正的视频链接，避免把普通外链卡片误做成视频卡片
        if (!P_ZVIDEO_ID.matcher(u).find() && !P_VIDEO_ID.matcher(u).find()) {
            return "";
        }
        // 去掉 ?$args 这类没渲染完的模板查询串，否则浏览器打开是播放不了的坏地址
        return canonicalVideoUrl(u);
    }

    /**
     * 评论正文块：先把 comment_img 链接还原成 &lt;img&gt;，再走正文同一套拆块逻辑
     * （图文模式给图片块，纯文字模式给 [配图] 占位）。
     */
    public static List<Block> commentBlocks(String html, boolean keepImages, int maxImages) {
        return blocks(expandCommentImages(html), keepImages, maxImages);
    }

    /** 把 &lt;a class="comment_img" href="…"&gt;…&lt;/a&gt; 换成 &lt;img src="…"&gt;。 */
    static String expandCommentImages(String html) {
        if (html == null || html.length() == 0) {
            return "";
        }
        Matcher m = COMMENT_IMG_A.matcher(html);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String tag = m.group();
            Matcher hm = HREF.matcher(tag);
            String url = hm.find() ? unescape(hm.group(1)) : "";
            // 独占一行，才能被拆成独立的图片块 / 占位块，而不是混在文字里
            String replacement = url.startsWith("http")
                    ? "\n<img src=\"" + url + "\">\n"
                    : "\n" + IMG_PLACEHOLDER + "\n";
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** 只取文字，用于列表摘要 / 纯文字预览（摘要里不要 [配图] 噪音）。 */
    public static String plain(String html) {
        StringBuilder sb = new StringBuilder();
        for (Block b : blocks(html, false, 0)) {
            if (b.kind == VIDEO) {
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                sb.append(VIDEO_PLACEHOLDER);
                if (b.label.length() > 0) {
                    sb.append(' ').append(b.label);
                }
            } else if (b.kind == TEXT) {
                String t = b.value.replace(IMG_PLACEHOLDER, " ").trim();
                if (t.length() == 0) {
                    continue;
                }
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                sb.append(t);
            }
        }
        return sb.toString();
    }

    /** 去掉 HTML 标签并解实体，用于标题 / 摘要这类短文本。 */
    public static String clean(String raw) {
        if (raw == null) {
            return "";
        }
        return unescape(raw.replaceAll("<[^>]+>", "")).trim();
    }

    /**
     * 从一个 &lt;img&gt; 标签里挑出最可用的图片地址。
     * 知乎正文图的 src 常是 data:image/svg+xml 占位符，真实地址在 data-actualsrc /
     * data-original 里；只取第一个匹配会拿到占位符导致图片全灭。
     * 规则：优先返回第一个以 http 开头的地址，实在没有再退回第一个非空属性值。
     */
    private static String bestUrl(String tag) {
        Matcher sm = SRC.matcher(tag);
        String first = null;
        while (sm.find()) {
            String u = sm.group(1);
            if (first == null) {
                first = u;
            }
            if (u.startsWith("http")) {
                return u;
            }
        }
        return first;
    }

    /**
     * 同一张图在不同出现位置会带不同的尺寸变体地址（/50/v2-xxx_720w.jpg、/v2-xxx_r.jpg、
     * _1440w.jpg……），完整 URL 各不相同。这里剥掉尺寸路径前缀与 _尺寸 后缀，
     * 得到稳定的「图片 ID」作为去重键；解析不出来就退回完整 URL（退化为旧行为）。
     */
    static String imageKey(String url) {
        String path = url;
        int scheme = url.indexOf("://");
        if (scheme >= 0) {
            int slash = url.indexOf('/', scheme + 3);
            path = slash >= 0 ? url.substring(slash + 1) : "";
        }
        // 去掉查询串
        int q = path.indexOf('?');
        if (q >= 0) {
            path = path.substring(0, q);
        }
        // 只留文件名
        int slash = path.lastIndexOf('/');
        String name = slash >= 0 ? path.substring(slash + 1) : path;
        // 去扩展名
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            name = name.substring(0, dot);
        }
        // 去 _尺寸 后缀（_720w / _r / _hd / _b 等）
        int us = name.lastIndexOf('_');
        if (us > 0) {
            name = name.substring(0, us);
        }
        return us > 0 || dot > 0 ? name.toLowerCase(Locale.ROOT) : url;
    }

    /**
     * 同一张图的两个地址二选一时，是否该换成候选地址：
     * 知乎的 _r.jpg 是原图，/50/ 这类宽度前缀是小图。只在「现在是缩略变体、来的是原图」时换。
     */
    static boolean preferUrl(String candidate, String current) {
        return candidate.contains("_r.jpg") && !current.contains("_r.jpg");
    }

    /** 大图尺寸后缀：_r / _1440w / _1080w / _hd / _b / _xl 等，缩略图档统一降成 _720w */
    private static final Pattern BIG_SUFFIX = Pattern.compile(
            "_(?:r|b|hd|xl|l|[0-9]{3,4}w)\\.(jpg|jpeg|png|webp)$", Pattern.CASE_INSENSITIVE);

    /** 不带任何尺寸后缀的图片原地址（视频封面常是这种：v2-xxx.jpg） */
    private static final Pattern PLAIN_IMAGE = Pattern.compile(
            "\\.(jpg|jpeg|png|webp)$", Pattern.CASE_INSENSITIVE);

    /** 是否动图：知乎正文动图后缀统一是 .gif（可能带查询串） */
    public static boolean isGif(String url) {
        if (url == null) {
            return false;
        }
        int q = url.indexOf('?');
        String base = q >= 0 ? url.substring(0, q) : url;
        return base.toLowerCase(Locale.ROOT).endsWith(".gif");
    }

    /**
     * 动图的静态首帧：知乎 CDN 对同一张图同时提供 .gif 和 .jpg 两个版本，
     * .jpg 通常只有 20~30KB（gif 动辄 10MB），先拿它秒开画面，再后台补真动图。
     */
    public static String stillFrameUrl(String gifUrl) {
        if (!isGif(gifUrl)) {
            return "";
        }
        int q = gifUrl.indexOf('?');
        String base = q >= 0 ? gifUrl.substring(0, q) : gifUrl;
        String tail = q >= 0 ? gifUrl.substring(q) : "";
        return base.substring(0, base.length() - 4) + ".jpg" + tail;
    }

    /**
     * 按显示档位挑下载地址。缩略图档把原图 / 大尺寸变体降成 _720w（实测体积只有 1/3~1/5）；
     * 动图不在这里降级——CDN 对 gif 的各尺寸后缀返回的是同一个大文件，换了后缀没有意义。
     */
    public static String displayUrl(String url, boolean thumbnail) {
        if (url == null || url.length() == 0 || !thumbnail || isGif(url)) {
            return url;
        }
        int q = url.indexOf('?');
        String base = q >= 0 ? url.substring(0, q) : url;
        String tail = q >= 0 ? url.substring(q) : "";
        String lower = base.toLowerCase(Locale.ROOT);
        if (lower.endsWith("_720w.jpg") || lower.endsWith("_720w.png")
                || lower.endsWith("_720w.jpeg")) {
            return url;
        }
        Matcher m = BIG_SUFFIX.matcher(base);
        if (!m.find()) {
            return url;
        }
        return base.substring(0, m.start()) + "_720w." + m.group(1) + tail;
    }

    /**
     * 视频封面专用：搜索结果 / zvideos 详情给的 cover_url 是「不带尺寸后缀的原图」
     * （v2-xxx.jpg，实测 800KB+、最大 5236×2856），displayUrl() 认不出这种地址会原样下大图。
     * 实际 CDN 同一张图的 _720w 只要 30~55KB（824KB→54KB、836KB→52KB），
     * 所以缩略图档给它补上 _720w；原图档保持不动。
     * 已带小尺寸后缀（_720w / _qhd / _b / /50/…）的地址不动，避免二次降档或 404。
     * 万一 CDN 没有该变体，调用方会退回原始 cover_url 再下一次。
     */
    public static String videoCoverUrl(String url, boolean thumbnail) {
        String small = displayUrl(url, thumbnail);
        if (!thumbnail || small == null || small.length() == 0 || isGif(small)) {
            return small;
        }
        // displayUrl 已经处理过 _r / _1440w 这类大尺寸后缀，变过就不再动
        if (!small.equals(url)) {
            return small;
        }
        int q = small.indexOf('?');
        String base = q >= 0 ? small.substring(0, q) : small;
        String tail = q >= 0 ? small.substring(q) : "";
        Matcher m = PLAIN_IMAGE.matcher(base);
        if (!m.find()) {
            return small;
        }
        int slash = base.lastIndexOf('/');
        String name = base.substring(slash + 1, m.start());
        // 文件名里有下划线 = 已经带尺寸后缀（_qhd、_720w、_l 等），保持原样
        if (name.indexOf('_') >= 0) {
            return small;
        }
        return base.substring(0, m.start()) + "_720w." + m.group(1) + tail;
    }

    private static String unescape(String s) {
        String r = s.replace("&nbsp;", " ")
                .replace("&ensp;", " ")
                .replace("&emsp;", " ")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace("&#39;", "'")
                .replace("&amp;", "&");
        Matcher m = NUM_ENTITY.matcher(r);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            try {
                m.appendReplacement(sb, Matcher.quoteReplacement(new String(Character.toChars(Integer.parseInt(m.group(1))))));
            } catch (RuntimeException e) {
                m.appendReplacement(sb, "");
            }
        }
        m.appendTail(sb);
        r = sb.toString();
        m = HEX_ENTITY.matcher(r);
        sb = new StringBuffer();
        while (m.find()) {
            try {
                m.appendReplacement(sb, Matcher.quoteReplacement(new String(Character.toChars(Integer.parseInt(m.group(1), 16)))));
            } catch (RuntimeException e) {
                m.appendReplacement(sb, "");
            }
        }
        m.appendTail(sb);
        return sb.toString();
    }
}
