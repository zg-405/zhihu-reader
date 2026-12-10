package com.moyu.reader;

import java.util.ArrayList;
import java.util.List;

/** 一条评论，可能带一层回复（child_comments）。 */
public final class ZhihuComment {

    public String id = "";
    public String authorName = "";
    /** 评论者主页标识，点头像名进主页用（v4 接口在 author.member.url_token 里） */
    public String authorToken = "";
    /** 评论者一句话简介，进主页时显示在正文上方 */
    public String authorHeadline = "";
    public String contentHtml = "";
    /** 纯文本正文（由 ZhihuText.plain 计算得到，渲染时直接用） */
    public String text = "";
    public long voteCount;
    public long createdTime;
    /** 这条评论回复的是谁（楼中楼） */
    public String replyToName = "";
    /** 被回复者的主页标识，点名字也能进 TA 的主页 */
    public String replyToToken = "";
    /** 楼中楼回复，最多展示一层 */
    public final List<ZhihuComment> replies = new ArrayList<ZhihuComment>();

    /** 纯文本概要，用于列表 / 调试。 */
    public String summary() {
        String a = authorName.length() > 0 ? authorName : "匿名用户";
        String t = text.length() > 0 ? text : ZhihuText.plain(contentHtml);
        if (t.length() > 60) {
            t = t.substring(0, 60) + "…";
        }
        return a + "：" + t;
    }
}
