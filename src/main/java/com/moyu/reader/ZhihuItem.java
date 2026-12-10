package com.moyu.reader;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 一条内容：可能是热榜问题、推荐流里的回答或文章、问题下的回答。 */
public final class ZhihuItem {

    /** question / answer / article / video / people */
    public String type = "question";
    public String id = "";
    public String questionId = "";
    public String questionTitle = "";
    public String title = "";
    public String excerpt = "";
    /** 原始 HTML 正文；热榜问题没有正文 */
    public String content = "";
    public String author = "";
    public String headline = "";
    /** 答主头像 URL（可能为空，匿名用户或接口没返回） */
    public String authorAvatar = "";
    /** 答主的 url_token，用于点头像 / 作者名进入 TA 的主页 */
    public String authorToken = "";
    public long voteupCount;
    public long commentCount;
    public long answerCount;
    public long followerCount;
    public long createdTime;
    /** 热榜条目自带的热度文案（如「438 万热度」），只有 question 才有 */
    public String hotText = "";
    public String webUrl = "";
    /** 被点击置顶的那条回答：正文里用「你点击的回答」标注，区别于问题下的其它回答 */
    public boolean isPinned = false;
    /** 非空表示这条来自「当前账号的浏览记录」，值是知乎返回的阅读时间文案 */
    public String historyTime = "";

    /** 视频（zvideo）：封面图地址、时长（秒）、播放次数。非视频内容保持空 / 0 */
    public String coverUrl = "";
    public long duration;
    public long playCount;

    public boolean hasQuestion() {
        return questionId != null && questionId.length() > 0;
    }

    /** 列表里显示的一行主标题。 */
    public String displayTitle() {
        if (title != null && title.length() > 0) {
            return title;
        }
        if (questionTitle != null && questionTitle.length() > 0) {
            return questionTitle;
        }
        return excerpt.length() > 40 ? excerpt.substring(0, 40) + "…" : excerpt;
    }

    /**
     * 列表里显示的第二行小字。
     *
     * <p>标题统一是「问题标题」，但推荐流里挂的是某条回答/文章。若把所有字段
     * 一视同仁地拼起来，问题标题下面会出现「作者 · 赞同 · 评论 · 日期」，
     * 看起来像问题本身有作者，数据和视觉都对不上。这里按内容类型分别渲染，
     * 并在开头标明类型。</p>
     */
    public String displayMeta() {
        StringBuilder sb = new StringBuilder();
        if (historyTime != null && historyTime.length() > 0) {
            // 账号浏览记录：标明这是知乎账号的阅读时间，类型按实际内容区分
            sb.append("账号浏览 ").append(historyTime).append(" · ");
            if ("people".equals(type)) {
                sb.append("用户主页");
            } else if ("article".equals(type)) {
                sb.append("文章");
            } else if ("answer".equals(type)) {
                sb.append("回答");
            } else if ("video".equals(type)) {
                sb.append("视频");
            } else {
                sb.append("问题");
            }
            return sb.toString();
        }
        if ("answer".equals(type)) {
            sb.append("回答");
            if (author.length() > 0) sb.append(" · ").append(author);
            if (voteupCount > 0) sb.append(" · 赞 ").append(compact(voteupCount));
            if (commentCount > 0) sb.append(" · 评 ").append(compact(commentCount));
            if (createdTime > 0) sb.append(" · ").append(date(createdTime));
        } else if ("article".equals(type)) {
            sb.append("文章");
            if (author.length() > 0) sb.append(" · ").append(author);
            if (voteupCount > 0) sb.append(" · 赞 ").append(compact(voteupCount));
            if (createdTime > 0) sb.append(" · ").append(date(createdTime));
        } else if ("video".equals(type)) {
            sb.append("视频");
            if (duration > 0) sb.append(" · ").append(durationText(duration));
            if (playCount > 0) sb.append(" · ").append(compact(playCount)).append("播放");
            if (author.length() > 0) sb.append(" · ").append(author);
        } else if ("people".equals(type)) {
            sb.append("用户");
            if (headline.length() > 0) sb.append(" · ").append(headline.length() > 30 ? headline.substring(0, 30) + "…" : headline);
            if (answerCount > 0) sb.append(" · ").append(answerCount).append(" 回答");
            if (followerCount > 0) sb.append(" · ").append(compact(followerCount)).append(" 关注");
        } else {
            sb.append("问题");
            if (hotText.length() > 0) sb.append(" · ").append(hotText);
            if (answerCount > 0) sb.append(" · ").append(answerCount).append(" 个回答");
        }
        return sb.length() == 0 ? " " : sb.toString();
    }

    /** 正文区顶部的一行作者信息。 */
    public String byline() {
        StringBuilder sb = new StringBuilder(author.length() == 0 ? "匿名用户" : author);
        if (headline.length() > 0) {
            sb.append("  ·  ").append(headline.length() > 48 ? headline.substring(0, 48) + "…" : headline);
        }
        sb.append("    赞同 ").append(compact(voteupCount));
        if (commentCount > 0) {
            sb.append("    评论 ").append(compact(commentCount));
        }
        if (createdTime > 0) {
            sb.append("    ").append(date(createdTime));
        }
        return sb.toString();
    }

    /** 秒 → m:ss / h:mm:ss，视频卡片和列表里显示时长用。 */
    public static String durationText(long seconds) {
        if (seconds <= 0) {
            return "";
        }
        long h = seconds / 3600;
        long m = (seconds % 3600) / 60;
        long sec = seconds % 60;
        return h > 0
                ? String.format(Locale.CHINA, "%d:%02d:%02d", h, m, sec)
                : String.format(Locale.CHINA, "%d:%02d", m, sec);
    }

    private static String compact(long n) {
        return n >= 10000 ? String.format(Locale.CHINA, "%.1f 万", n / 10000.0) : String.valueOf(n);
    }

    private static String date(long seconds) {
        try {
            return new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date(seconds * 1000L));
        } catch (RuntimeException e) {
            return "";
        }
    }

    /** 供评论区复用：把 Unix 秒转成 yyyy-MM-dd。 */
    public static String formatDate(long seconds) {
        return date(seconds);
    }

    @Override
    public String toString() {
        return displayTitle();
    }
}
