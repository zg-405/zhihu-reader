package com.moyu.reader;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;

import java.util.ArrayList;
import java.util.List;

/** 应用级配置：Cookie、图片三档、排序方式、默认栏目、工具栏折叠、老板键。 */
@State(name = "ZhihuReaderSettings", storages = @Storage("zhihu-reader.xml"))
public final class ZhihuSettings implements PersistentStateComponent<ZhihuSettings.State> {

    /** 纯文字：不发任何图片请求，配图位置只留 [配图] */
    public static final String IMAGE_TEXT = "text";
    /** 缩略图：静态图取 _720w 小图；动图先秒开静态首帧，再后台补真动图 */
    public static final String IMAGE_THUMB = "thumb";
    /** 原图：静态图取 _r 原图；动图同样显示真动图 */
    public static final String IMAGE_FULL = "full";

    public static final class State {
        /** 用户本人从浏览器复制的 Cookie，仅保存在本机 IDE 配置中 */
        public String cookie = "";
        /** 4.5.2 以前只有这个布尔值；保留只为读取旧配置，运行时以 imageMode 为准 */
        public boolean textOnly = true;
        /** 图片显示档位：text / thumb / full */
        public String imageMode = "";
        public String sortBy = "default";
        /** hot / recommend */
        public String feed = "hot";
        /** 老板键："modifiers:keyCode"（见 BossKeyUtil.DEFAULT_SPEC） */
        public String bossKey = BossKeyUtil.DEFAULT_SPEC;
        /** 一键循环切换图片档位的快捷键："modifiers:keyCode" */
        public String imageToggleKey = BossKeyUtil.IMG_TOGGLE_DEFAULT_SPEC;
        /** 顶部工具栏（按钮行 + 搜索行）是否处于折叠状态 */
        public boolean toolbarCollapsed = false;
        /**
         * 4.3.x 曾把「插件内看过什么」记在这里。4.4.0 起「历史」改为读取知乎账号自己的
         * 浏览记录，不再往本机写任何阅读记录。字段保留只为兼容旧配置文件，运行时不读写。
         */
        public List<String> history = new ArrayList<String>();
        /**
         * 实验开关（默认关）。开启后，在插件里点开的回答 / 文章 / 视频 / 问题会异步回写
         * 到知乎账号的「最近浏览」（POST /api/v4/read_history/add）。这是写操作，默认关闭；
         * 与阅读链路完全隔离、失败静默，绝不拖累正常刷知乎。
         */
        public boolean writeAccountHistory = false;
        /** 正文字号缩放系数（1.0 = 跟随 IDE 主题）；范围 0.8~1.6 */
        public float fontScale = 1.0f;
        /** 长回答默认折叠的等效字符阈值；0 表示永不折叠（由设置页控制） */
        public int collapseChars = ZhihuConst.COLLAPSE_CHARS;
        /** 推荐首屏默认凑够多少条（服务器一页只有 6~7 条，需要串行补齐） */
        public int recommendItems = ZhihuConst.RECOMMEND_FEED_ITEMS;
        /** 单次渲染正文最多展开多少条回答；超过给提示不渲染，内存 / 卡顿双保险 */
        public int maxRenderedAnswers = ZhihuConst.MAX_RENDERED_ANSWERS;
        /** 搜索历史（最近输入的关键词，倒序，最多 MAX_SEARCH_HISTORY 条） */
        public List<String> searchHistory = new ArrayList<String>();
        /** 重启续读：上次在看的普通问题 id（空串表示不恢复）；只存问题，文章/视频不自动恢复 */
        public String resumeQuestionId = "";
        public String resumeQuestionTitle = "";
    }

    private State state = new State();

    public static ZhihuSettings getInstance() {
        return ApplicationManager.getApplication().getService(ZhihuSettings.class);
    }

    @Override
    public State getState() {
        return state;
    }

    @Override
    public void loadState(State loaded) {
        this.state = loaded == null ? new State() : loaded;
        // 旧配置迁移：原来「图文」档下载的是原图，升级后默认给更快的缩略图档
        if (state.imageMode == null || state.imageMode.length() == 0) {
            state.imageMode = state.textOnly ? IMAGE_TEXT : IMAGE_THUMB;
        }
    }

    public String getCookie() {
        return state.cookie == null ? "" : state.cookie;
    }

    public void setCookie(String cookie) {
        state.cookie = cookie == null ? "" : cookie;
    }

    /** 当前图片档位，永远返回三档之一。 */
    public String getImageMode() {
        String m = state.imageMode;
        return IMAGE_FULL.equals(m) || IMAGE_THUMB.equals(m) ? m : IMAGE_TEXT;
    }

    public void setImageMode(String value) {
        state.imageMode = IMAGE_FULL.equals(value) || IMAGE_THUMB.equals(value) ? value : IMAGE_TEXT;
    }

    /** 按钮 / 快捷键点一下：纯文字 → 缩略图 → 原图 → 纯文字。 */
    public void cycleImageMode() {
        String m = getImageMode();
        state.imageMode = IMAGE_TEXT.equals(m) ? IMAGE_THUMB
                : IMAGE_THUMB.equals(m) ? IMAGE_FULL : IMAGE_TEXT;
    }

    public boolean isTextOnly() {
        return IMAGE_TEXT.equals(getImageMode());
    }

    /** 兼容旧调用：非纯文字一律归到缩略图档。 */
    public void setTextOnly(boolean value) {
        setImageMode(value ? IMAGE_TEXT : IMAGE_THUMB);
    }

    /** 是否需要下载图片（纯文字档完全不发图片请求）。 */
    public boolean showImages() {
        return !isTextOnly();
    }

    /** 缩略图档：静态图降成 _720w，避免拉 100KB+ 的原图。 */
    public boolean isThumbnailMode() {
        return IMAGE_THUMB.equals(getImageMode());
    }

    public String getSortBy() {
        return "created_time".equals(state.sortBy) ? "created_time" : "default";
    }

    public void setSortBy(String value) {
        state.sortBy = "created_time".equals(value) ? "created_time" : "default";
    }

    public String getFeed() {
        String f = state.feed;
        // 栏目只有 hot / recommend 两种；关注(follow) 栏目已下架（4.6.11），
        // 旧配置里残留的 "follow" 一律回落到热榜，不会再去请求关注流。
        return "recommend".equals(f) ? f : "hot";
    }

    public void setFeed(String value) {
        // 只接受 recommend / hot 两者之一，其余（含 null / 空串 / "follow" / 拼写错误）一律归到 hot。
        state.feed = "recommend".equals(value) ? value : "hot";
    }

    public String getBossKey() {
        String v = state.bossKey == null ? "" : state.bossKey.trim();
        // 兼容旧配置：早期版本可能存过 "ctrl alt Z" 这类文字描述，统一归一到默认数值形式
        return v.indexOf(':') < 0 ? BossKeyUtil.DEFAULT_SPEC : v;
    }

    public void setBossKey(String value) {
        String v = value == null ? "" : value.trim();
        state.bossKey = v.indexOf(':') < 0 ? BossKeyUtil.DEFAULT_SPEC : v;
    }

    public String getImageToggleKey() {
        String v = state.imageToggleKey == null ? "" : state.imageToggleKey.trim();
        // 兼容旧配置：早期版本可能存过 "ctrl alt M" 这类文字描述，统一归一到默认数值形式
        return v.indexOf(':') < 0 ? BossKeyUtil.IMG_TOGGLE_DEFAULT_SPEC : v;
    }

    public void setImageToggleKey(String value) {
        String v = value == null ? "" : value.trim();
        state.imageToggleKey = v.indexOf(':') < 0 ? BossKeyUtil.IMG_TOGGLE_DEFAULT_SPEC : v;
    }

    public boolean isToolbarCollapsed() {
        return state.toolbarCollapsed;
    }

    public void setToolbarCollapsed(boolean value) {
        state.toolbarCollapsed = value;
    }

    /** 兼容旧配置用的兜底读取；4.4.0 起的界面逻辑不再调用。 */
    public List<String> getHistory() {
        return state.history == null ? new ArrayList<String>() : state.history;
    }

    public void setHistory(List<String> value) {
        state.history = value == null ? new ArrayList<String>() : new ArrayList<String>(value);
    }

    /** 是否把插件内读过的内容回写知乎账号「最近浏览」（实验功能，默认关）。 */
    public boolean isWriteAccountHistory() {
        return state.writeAccountHistory;
    }

    public void setWriteAccountHistory(boolean value) {
        state.writeAccountHistory = value;
    }

    public float getFontScale() {
        float f = state.fontScale;
        return f >= 0.8f && f <= 1.6f ? f : 1.0f;
    }

    public void setFontScale(float value) {
        state.fontScale = value < 0.8f ? 0.8f : value > 1.6f ? 1.6f : value;
    }

    /** 长回答折叠阈值；<=0 表示永不折叠。 */
    public int getCollapseChars() {
        int n = state.collapseChars;
        return n <= 0 ? 0 : n;
    }

    public void setCollapseChars(int value) {
        state.collapseChars = value <= 0 ? 0 : value;
    }

    public int getRecommendItems() {
        int n = state.recommendItems;
        return n >= 6 && n <= 60 ? n : ZhihuConst.RECOMMEND_FEED_ITEMS;
    }

    public void setRecommendItems(int value) {
        state.recommendItems = value < 6 ? 6 : value > 60 ? 60 : value;
    }

    public int getMaxRenderedAnswers() {
        int n = state.maxRenderedAnswers;
        return n >= 20 && n <= 500 ? n : ZhihuConst.MAX_RENDERED_ANSWERS;
    }

    public void setMaxRenderedAnswers(int value) {
        state.maxRenderedAnswers = value < 20 ? 20 : value > 500 ? 500 : value;
    }

    /** 最近搜索词（倒序）；最多保留 MAX_SEARCH_HISTORY 条去重。 */
    public List<String> getSearchHistory() {
        return state.searchHistory == null ? new ArrayList<String>() : state.searchHistory;
    }

    public void pushSearchHistory(String q) {
        if (q == null || q.trim().length() == 0) {
            return;
        }
        q = q.trim();
        List<String> h = state.searchHistory == null ? new ArrayList<String>() : state.searchHistory;
        h.remove(q);
        h.add(0, q);
        while (h.size() > ZhihuConst.MAX_SEARCH_HISTORY) {
            h.remove(h.size() - 1);
        }
        state.searchHistory = h;
    }

    public String getResumeQuestionId() {
        return state.resumeQuestionId == null ? "" : state.resumeQuestionId;
    }

    public void setResumeQuestionId(String value) {
        state.resumeQuestionId = value == null ? "" : value;
    }

    public String getResumeQuestionTitle() {
        return state.resumeQuestionTitle == null ? "" : state.resumeQuestionTitle;
    }

    public void setResumeQuestionTitle(String value) {
        state.resumeQuestionTitle = value == null ? "" : value;
    }
}
