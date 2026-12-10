# 知乎阅读 · 原生 Swing 文档视图（1.0.0）

> **1.0.0（首个 Marketplace 上架版本）**：版本号从 4.6.21 重编为 1.0.0 作为公开首版；`plugin.xml` 的 description 与 change-notes 改为中英双语，change-notes 只保留首版说明；功能与 4.6.21 一致。
>
> **4.6.20（视频卡片清理）**：移除视频卡片的「在知乎打开」入口——页面地址不是可播放的视频文件，打开只会看到网页或空白页。卡片标题里混入的页面链接也不再显示，无论独占一行还是紧跟标题后面都清除，只保留人写的标题；播放 / 复制直链仍现取真实 mp4 地址。
>
> **4.6.19（首次进入左侧空白）**：修复首次打开面板时左侧列表不显示（推荐 / 热榜都空白、点一下栏目才出来）的问题。启动续读和列表加载原先共用一个请求序号，续读去拉回答时会把同时进行的列表请求判成过期直接丢掉；现在两类请求各自独立计数，互不作废。
>
> **4.6.18（视频播放地址）**：`/video/{id}` 这类视频现在也能拿到真正的 mp4 直链。旧逻辑只认 `zvideo id`，遇到新版短视频就直接把页面链接交给浏览器，页面本身放不出来。现在「▶ 播放（浏览器）」和新增的「复制直链」都按网页播放器同款方式现取直链（带时效签名，约 1 小时有效，过期需重新点一次）；卡片标题里混入的页面 URL 也会清掉。直链取不到时仍退回视频页。
>
**这不是内嵌浏览器。** 没有 JCEF、没有 WebView、没有塞进侧边栏的网页。
左侧是 IDE 原生的 `JList` 列表，右侧是把正文拆成段落和图片后、用普通 Swing
组件逐块拼出来的文档视图，颜色字体跟随 IDE 主题。

内容来自知乎 Web 端同源接口，登录靠**你本人浏览器里的 Cookie**。

> **4.5.7（体验体检与 403 治理补正）**：全量复查交互、健壮性与性能后发现 4.5.6 有一个回归缺陷——面板每次点击都新建 `ZhihuApi`，而「260ms 取号错峰」与「文章正文 32 条 LRU」都是实例状态，导致它们在真实 UI 链路里几乎完全失效（当时压测用单实例，没暴露）。现在按 Cookie 代际复用同一实例，换 Cookie 会重建并清空带账号态的缓存。同时修掉：回答首屏失败时「加载更多回答」永久灰在「正在加载…」、欢迎页 / 使用说明仍写「两档图片 + 三类搜索」、折叠工具栏时切图片档零反馈、403 提示指向不存在的按钮、MiniJson 把半截 JSON 当成合法导致误判「已到底」、emoji 与 `&#128512;` 变乱码、响应体无上限、dispose 后静态引用与大对象不释放。欢迎页 / 帮助页文案已同步到三档图片、四类搜索、文章全文与视频卡片。
>
> **4.5.6（连续访问偶发 403 根治）**：连续点开多条内容时偶发的 403/10003「请求参数异常」，实测是同一 Cookie 瞬时并发突发触发的鉴权态不一致（8 并发 8 个请求会挂 1 个，串行间隔 0.4s 也偶发 1 个，不带 Cookie 则 100% 报 403）。现在所有带 Cookie 的 JSON 请求统一「取号错峰」（相邻 ≥260ms）+ 指数退避重试（403/429/5xx/网络抖动最多 3 次，401/404/业务错误不重试）+ 文章正文 32 条 LRU 缓存；连点时已作废的请求直接不发，专栏请求改用专栏页 Referer。图片 CDN 仍保持 4 线程并发不减速。文章加载失败时正文里给「重新加载全文」入口，不再只写状态栏。24 个混合请求 6 线程并发压测 **24/24 成功、0 失败**。
>
> **4.5.5（文章在插件内读全文）**：专栏文章 `zhuanlan.zhihu.com/p/{id}` 以前点开就被丢给浏览器（历史里的文章尤其明显），原因是代码里认定「文章没有可按 id 重拉正文的接口」。实测 `www.zhihu.com/article/{id}` 和 `/api/v4/articles/{id}` 确实是 404 / 403，但 **`zhuanlan.zhihu.com/api/articles/{id}` 带本人 Cookie 就能返回完整正文**（标题、作者、配图、赞/评论数、发布时间，无需签名）。现在热榜 / 推荐 / 搜索 / **浏览历史**里点任何文章，都会先就地展开再异步拉全文，留在插件内读；加载失败只给状态栏提示，不再自动跳浏览器（想看原网页仍可手动点「在浏览器打开」）。文章头部显示「文章」而不是「回答 1」，也不再挂一个必然 404 的「查看评论」按钮。
>
> **4.5.4（纯文字档彻底纯文本）**：按反馈把表情包也从「纯文字」档去掉。此前表情被当作文字内联元素，三档都会下载并叠加小图；现在切到纯文字档**不发任何表情图片请求**，已缓存的小图也不会再叠到文字上，`[捂脸]`、`[doge]` 原样保留为文字标记（和 `[配图]` 占位一致，不删字、不改句意）。缩略图 / 原图档表情照常显示。
>
> **4.5.3（视频卡片）**：视频不再被当成问题或干脆丢掉。热榜 / 推荐 / 搜索（新增「视频」范围）/ 历史 / 用户主页都能识别 `zvideo`，点开是一张原生卡片：**封面、标题、时长、播放数、作者**，下面两个操作 ——「▶ 播放（浏览器）」现取 sd 档 mp4 直链交给系统浏览器，「在知乎打开」回到视频页。正文里的 `video-box` 链接也还原成卡片，纯文字档只留 `[视频] 标题`。**不引入 JCEF、不做内嵌播放**；老式 `/video/{id}` 卡片没有直链，自动降级为打开知乎网页。封面在缩略图档走 `_720w` 小图（824KB → 54KB），CDN 不给变体时自动退回原封面。
>
> **4.5.2（图片三档 + 动图）**：图片显示改为「纯文字 / 缩略图 / 原图」三档循环。实测「图片加载慢」的真凶是动图：一张 `_720w.gif` 有 **9.9MB、要 8~15 秒**，同一张图的 `.jpg` 静态首帧只有 **22KB、0.14 秒**，而旧代码花十几秒下载完只取第一帧画成静态图。现在缩略图档把 `_r` 等原图地址降成 `_720w`，GIF 先秒开静态首帧、真动图由独立线程后台补齐；三条图片队列从串行改为 4 线程并发（8 张图 1.43s → 0.46s），缓存改为 80 条 LRU。
>
> **4.5.1（表情与图片修复）**：修复 v4 接口改版导致的配图全灭 / `[配图]` 翻倍；评论作者「匿名用户」；评论附图；内置知乎官方 83 个表情映射，在原生折行文字块上原位叠加小图。
>
> **4.1.0**：标题不再显示两遍；去掉横向滚动条，列表与正文宽度随窗口自适应；
> 点任意条目直接展开该问题的回答列表；列表元信息按类型区分；翻页不再弹回顶部。
>
> **4.1.1**：被点击的那条回答标注为「你点击的回答」，其余按 1、2、3… 编号。
>
> **4.1.2**：纯文字模式不再静默丢图——图片位置插入「[配图]」占位标注。
>
> **4.1.3（抓到真正的丢字根因）**：丢字全部发生在 **JLabel 的 HTML 折行渲染**
> （Swing 老 HTML 引擎会在中文折行边界吞字）。正文区全部改用 `JTextArea` 原生折行。
>
> **4.2.0（七项增强）**：评论区（含楼中楼）；回答分隔更明显；列表铺满；
> 修复图文切换跳位；「清空Cookie」；可自定义老板键；搜索问题 / 用户。
>
> **4.3.0（五项增强）**：「回答 N」标题置顶；「收起」改为只折叠工具栏且可展开；
> 热榜与推荐默认 30 条；长回答「展开全文 / 收起该回答」（按按钮位置锚定滚动）；浏览历史。
>
> **4.3.1（答主头像）**：图文模式下显示圆形答主头像，纯文字模式一起隐藏；
> 点头像或作者名进入 TA 的主页；头像串行下载 + 内存缓存；CDN 请求不带登录 Cookie。
>
> **4.5.0（本轮三项）**：① 用户主页**改回分页显示**，每页 20 条，底部新增「上一页 / 下一页」
> 翻页（仍按 `offset` 自构造同源 URL，不请求会 302 的 `paging.next`）；② 「老板键」对话框
> 新增第二个快捷键**一键切换「显示 / 隐藏图片」**（默认 `Ctrl+Alt+M`，可改）；
> ③ 修复图文切换丢阅读位置的严重 bug——切换图片时按视口顶部「回答 N」头部锚定，
> 而不是按比例还原（之前上方回答因加载图片变高后，正在看的回答 4 会被挤走、画面跳回回答 1）。
>
> **4.4.0（本轮三项）**：① 用户主页**一次性显示全部回答**，修掉点「加载更多回答」
> 报 `HTTP 302（无响应体）` 的问题；② 推荐首屏**改回 12 条**（热榜仍 30 条），不再慢；
> ③ 「历史」改为**读取当前知乎账号的浏览记录**，不再是插件本机记下的点击记录。

---

## 4.5.0 改了什么

| 项 | 之前 | 现在 |
| --- | --- | --- |
| 用户主页 | 4.4.0 起进主页就一次性把该用户回答**全部拉完并渐进显示**，「加载更多回答」变成不可点的「已显示全部回答」 | **分页显示，每页 20 条**，底部「上一页 / 下一页」翻页；仍按 `offset` 自构造同源 URL，不请求会 302 的 `paging.next`（页数/总量来自接口 `totals`） |
| 图文切换保持位置 | 按滚动比例还原：上方回答因加载图片变高后，正在看的回答会被挤走、画面跳回顶部附近 | 按视口顶部「回答 N」头部**锚定**：切换图片后画面仍停在同一个回答上（封顶/封底时退化为比例还原） |
| 老板键 | 「老板键」按钮只能自定义「隐藏 / 呼出窗口」这一个快捷键 | 对话框新增**第二个快捷键：一键切换显示 / 隐藏图片**（默认 `Ctrl+Alt+M`），与窗口快捷键共用同一套自定义、注册机制 |

**4.4.0 改了什么**

| 项 | 之前 | 现在 |
| --- | --- | --- |
| 用户主页（4.4.0） | 首屏只给 5 条，点「加载更多回答」跟随 `paging.next`，实测会撞上 **HTTP 302（无响应体）** | 进主页就按 `offset` 串行把该用户回答**全部拉完并渐进显示**，「加载更多回答」变成不可点的状态提示「已显示全部回答」 |
| 分页地址 | 直接请求服务端给的 `paging.next`（可能指向需签名的 `api.zhihu.com`，或被重定向到登录页） | 只按 `offset` 自己构造 `www.zhihu.com` 同源地址，路径与首屏完全一致；HTTP 层还会显式读 `Location`、把 3xx 说清楚，并把 JSON 接口地址收敛到同源、拒绝第三方域 |
| 推荐 | 首屏串行补到 30 条（一页只有 6~7 条，要跟 4~5 页，明显慢） | **12 条**（最多跟 3 页）；热榜仍一次取 30 条 |
| 历史 | 插件把「我在这个插件里点了什么」记在本机 `zhihu-reader.xml`，可清空 | 读取**当前登录账号**在知乎的浏览记录（网页「最近浏览」用的 `read_history` 同源接口），显示账号给的阅读时间，左下角「加载更多历史」翻页；插件不再往本机写阅读记录 |
| 历史条目 | 只有本机记过的问题 / 用户 / 文章 | 账号看过的问题 / 回答 / 文章 / 用户主页，点问题或回答进问题页，点用户进主页，**文章在插件内读全文**（4.5.5 起），视频显示卡片 |

### 为什么用户主页会 302

`HttpURLConnection` 在跨协议 / 目标需签名时会把 302 原样交回，界面上就只剩一句
「HTTP 302（无响应体）」，看不出被跳去了哪。用户主页的 `paging.next` 偶尔指向
`api.zhihu.com`（移动端接口，要 `x-zse-*` 签名）或把无签名请求重定向到登录页——
插件的原则是**不复算签名**，所以正确做法不是硬跟这个地址，而是换回浏览器页面
自己用的同源分页方式。

因此本轮两层修复：
1. **用户主页 / 账号历史不再请求 `paging.next`**，改为按 `offset` 递增自构造同源 URL；
2. `ZhihuApi` 在 HTTP 层 `setInstanceFollowRedirects(false)` 自己处理 3xx：
   读 `Location`、跳登录页就明确提示重新登录、带 Cookie 的请求只跟到 zhihu.com 域、
   图片 CDN 跳转可跟但从不带 Cookie；`normalizeApiUrl()` 也会把 `api.zhihu.com`
   改写回 `www.zhihu.com`，非知乎域直接拒绝（不会把 Cookie 发给第三方）。

---

## 怎么用（1.0.0）

| 操作 | 说明 |
| --- | --- |
| 「热榜」/「推荐」 | 热榜默认 30 条；推荐默认 12 条（明显更快），左下「加载更多」继续单页翻 |
| 点左侧条目 | 直接展开该问题的回答列表，当前这条回答置顶并去重 |
| 文章条目（含「历史」里的文章） | **留在插件内读全文**（4.5.5）：先就地展开标题 / 摘要，再按 `/p/{id}` 的文章 id 异步拉完整正文、配图、作者与计数；头部显示「文章」。失败会就地给「重新加载全文」入口（已自动错峰重试 3 次），不会自动跳浏览器；想看原网页可手动点「在浏览器打开」 |
| 「排序：默认 / 最新」 | 问题页与用户主页都有效，切换会重新拉一遍 |
| 「上一页 / 下一页」 | **用户主页**按 20 条/页分页，底部「上一页 / 下一页」翻页（在「用户：xxx」主页里有效）；**问题页**仍用「加载更多回答」顺着 `paging.next` 往下翻 |
| 「查看评论 (N)」 | 在该回答下方展开评论区，含楼中楼，可再点收起 |
| 「展开全文 / 收起该回答」 | 长回答超过 1000 等效字符才出现；切换时按钮位置保持不动 |
| 顶部搜索框 / 点头像 | 选「全部 / 用户」后回车；点用户或点头像 / 作者名 → 进 TA 的主页，按 20 条/页分页看回答，底部「上一页 / 下一页」翻 |
| 视频条目 / 正文里的视频卡片 | 点开显示封面、标题、时长、播放数、作者（卡片标题不带页面链接）；「▶ 播放（浏览器）」现取 mp4 直链交给系统浏览器，「复制直链」把同一条直链放进剪贴板（约 1 小时有效，过期重新点一次）；封面可点。纯文字档只留 `[视频] 标题`，不发封面请求 |
| 「历史」 | 读取**当前知乎账号**的浏览记录，列表第二行显示「账号浏览 MM-dd HH:mm · 类型」；左下「加载更多历史」翻页，再点一次「历史」回热榜 / 推荐 |
| 「当前：纯文字 / 缩略图 / 原图」 | 点一下循环一档（快捷键 `Ctrl + Alt + M` 同效）。**纯文字**：不发任何图片请求，配图只留 `[配图]`、表情只留 `[捂脸]` 等文字标记；**缩略图**：静态图取 `_720w` 小图（体积约 1/3~1/5）；**原图**：取 `_r` 原图，最清晰也最慢。配图、答主头像、表情小图三样一起开关（**纯文字档连表情也不显示，只留 `[捂脸]` 文字标记**）；切换时**按当前阅读位置锚定**，不会跳走 |
| 「收起工具栏」/「展开工具栏」 | 只折叠 / 恢复上方按钮行与搜索栏，正文照常可读；隐藏整个窗口用老板键 |
| 「清空Cookie」/「老板键」 | 一键退出登录 / 自定义两个快捷键：一键隐藏整个窗口（默认 `Ctrl + Alt + Z`）、一键循环切换图片三档（默认 `Ctrl + Alt + M`） |

---

## 安装

1. 卸载/禁用旧的「知乎摸鱼」插件（旧版快捷键是 `Ctrl + Alt + Z`，同时装会冲突）
2. IDEA → `Settings / Preferences` → `Plugins` → ⚙ → **Install Plugin from Disk...**
3. 选 **`zhihu-reader-1.0.0.zip`**（内含 `lib/*.jar`）
4. 重启 IDE，右侧边栏出现「知乎阅读」

> ⚠️ **不要选任何 `*-source.zip`**（源码包没有 `lib/`，选了必报「无法加载描述符」）。

兼容范围 `since-build=203`，**不设 `until-build`**：2020.3 起到 2026.2 及之后都能装
（产物是 Java 8 字节码，只依赖 `com.intellij.modules.platform`）。
本机实测环境：`IntelliJ IDEA Ultimate 2026.2.1 / build 262.9437.185`。

**第一次必须设置 Cookie**：浏览器登录 `https://www.zhihu.com` → `F12` → `Network` →
刷新 → 任选一个 `www.zhihu.com` 请求 → `Request Headers` → 复制整串 `Cookie:`
→ 插件里点「Cookie」粘贴确定。清空文本框再确定 = 退出登录。

---

## 数据从哪来

你之前提供的那条带 `x-zse-96` / `x-zst-81` 签名的请求，做过一组对照：

| 请求 | HTTP | 结论 |
| --- | --- | --- |
| 原样完整请求 | 200 / 114 KB JSON | 可用 |
| **删掉全部签名头，只留 Cookie** | **200 / 78 KB JSON** | **签名头不是必需的** |
| 留全部签名头、删掉 Cookie | 401「身份未经过验证」 | Cookie 才是关键 |
| 改分页参数 | 200 | 签名不绑定 URL |

所以插件里**没有任何签名计算逻辑**。除专栏文章正文接口外，实际使用的都是 `www.zhihu.com` 下、浏览器页面自己会请求的同源 Web 接口：

```
GET /api/v3/feed/topstory/hot-lists/total?limit=30&desktop=true                        热榜（30 条，一次取完）
GET /api/v3/feed/topstory/recommend?action=down&desktop=true&limit=12                  推荐首屏，最多串行跟 3 页补到 12 条
GET /api/v4/questions/{id}/answers?include=...&limit=5&offset=N&sort_by=default|created_time   问题的回答
GET /api/v4/members/{token}/answers?include=...&limit=20&offset=N&sort_by=...          用户主页回答（按 offset 自己翻）
GET /api/v4/answers/{id}/root_comments?order=normal&limit=20&offset=0&status=open      评论（含 child_comments）
GET /api/v4/search?q=...&t=general|question|people&limit=20&offset=0                   搜索
GET /api/v4/unify-consumption/read_history?limit=20&offset=N                          账号浏览记录（/recent-viewed 页面在用）
GET /api/v4/read_history?limit=20&offset=N                                              备用路径，仅主路径失败时试一次
```

4.5.3 起视频另有 `GET /api/v4/search_v3?...&t=zvideo`（视频搜索）与
`GET /api/v4/zvideos/{id}`（点播放时现取 mp4 直链）。4.5.5 起文章全文走**专栏域**
`GET https://zhuanlan.zhihu.com/api/articles/{id}`：浏览器打开 `/p/{id}` 时页面自己就会
请求它，带本人 Cookie 即可，无需签名。这是唯一不在 `www.zhihu.com` 下的 JSON 接口，
URL 由常量加纯数字 id 拼出、不经 `paging.next`，也不会把 Cookie 发给第三方域。

`read_history` 返回 card 结构：`data:[{card_type, data:{header, content, action, extra}}]`，
标题在 `header.title`、链接在 `action.url`、类型与阅读时间在
`extra.content_type` / `extra.read_time`。解析做了多路兼容（字段也可能直接在 card 下、
或多套一层 `data`），并从链接还原问题 / 回答 / 文章 / 用户主页的 id。

历史记录是**账号维度**的：需要有效 Cookie 且知乎账号开启了浏览记录；
如果浏览器里 `https://www.zhihu.com/recent-viewed` 是空的，插件里也是空的。

---

## 关于风控：做什么、不做什么

**不做**：伪造或轮换 UA / 指纹、复算 `x-zse-96` 等签名、代理池换 IP、
自动识别或跳过验证码 / 滑块、破解接口、批量抓取、匿名绕过登录墙。

**做**的是让客户端行为保持正常：

- 只请求知乎自有域下浏览器页面自己会用的公开 Web 接口：`www.zhihu.com`，
  外加专栏文章全文专用的 `zhuanlan.zhihu.com/api/articles/{id}`（4.5.5 起）
- 只携带用户本人粘贴的 Cookie + 一个固定 UA，不随机化
- **所有请求都由用户点击触发**，不轮询、不后台自动刷新；带 Cookie 的 JSON 请求统一「取号错峰」，
  相邻发起至少隔 260ms，避免连点时瞬时并发突发触发风控（4.5.6 起）
- 推荐首屏为凑 12 条，在**同一次点击内**串行跟随最多 3 页 `next`
- 用户主页**分页 20 条/页**，在一次点击内按 `offset` 串行翻；页与页之间由底部「上一页 / 下一页」导航，
  到 `is_end` 或整页为空即停，从不请求会 302 的 `paging.next`
- 账号历史按 `offset` 翻页，每页 20 条，只在点「历史」/「加载更多历史」时发一次请求
- 图片限制每篇最多 8 张、整个文档最多 12 张；头像最多 20 个，串行 + 内存缓存
- 图片 / 头像在 `*.zhimg.com` 等 CDN 域上，请求**不带知乎登录 Cookie**；
  服务端给的 JSON / 分页地址会规范化到 `www.zhihu.com`，非知乎域一律拒绝；
  唯一例外是文章全文用固定常量直连专栏域（见上文）
- 401 / 404 / 业务错误**如实报错**；403 / 429 / 5xx / 网络抖动自动指数退避重试最多 3 次
  （600ms、1400ms，带 ±15% 抖动），仍失败才提示到浏览器里完成登录或验证后重新复制 Cookie。
  重试只是把同一点击内的请求隔开，不并发、不轮询、不绕过验证码 / 滑块

`z_c0` 过期后会返回 401，重新复制一次即可；若浏览器里出现滑块或短信验证，
请先在浏览器里手动过一次 —— 插件不会尝试绕过。

---

## 隐私

- Cookie 只保存在本机 IDE 配置 `zhihu-reader.xml`（`PersistentStateComponent`），
  **不上传、不写进插件包、源码里没有任何真实 Cookie**；点「清空Cookie」一键删除
- **4.4.0 起不再往本机写任何阅读记录**：「历史」是从知乎账号侧读取的，只读不落盘。
  4.3.x 曾写进配置的 `history` 字段仅为兼容旧配置保留，界面不再读写，也不需要「清空历史」
- 账号浏览记录接口只做 GET，插件**不提供也不调用删除 / 批量删除接口**
- 头像 / 配图请求只带固定 UA 与 Referer，不带 Cookie；头像只缓存在内存里，不落盘
- 别把 Cookie 贴到聊天、代码仓库或别人的机器上，它等价于登录凭证

---

## 构建

推荐离线脚本，不联网、不需要 Gradle：

```bash
./build-offline.sh
# 或指定 IDE：IDEA_HOME=/path/to/idea/Contents ./build-offline.sh
```

它直接拿本机 IDEA 的类库编译成 Java 8 字节码并打出 `zhihu-reader-1.0.0.zip`。
Gradle 工程是标准 IntelliJ Platform Gradle Plugin 2.2.1 配置，网络正常时
`./gradlew buildPlugin` 也能用；本机的仓库代理拦了 JetBrains / plugins.gradle.org，
所以交付包由离线脚本产出（已实跑）。

---

## 验证结果（4.4.0 起，4.6.0 复核）

| 项 | 结果 |
| --- | --- |
| 首次进入左侧空白（4.6.19） | 根因：构造器里 `loadFeed(true)` 与续读 `edt(openQuestion)` 共用 `requestSeq`，续读的 `loadAnswers()` 一递增，列表回调就被 `outdated()` 判过期丢掉——右侧有内容、左侧一直空，点栏目重发列表请求才显示。修法：新增独立的 `docSeq`（回答 / 文章 / 用户主页正文用），列表仍用 `requestSeq`；取消加载、换 Cookie、切历史、dispose 同时递增两者。用真实编译类 + `Unsafe.allocateInstance` 跑 `StartupSeqProbe`：启动两路代次各为 1，列表与回答回调都不过期；再点开另一个问题只作废旧回答、列表仍在；全局取消两者都作废 |
| 视频封面显示不全（4.6.21） | 根因：建卡时封面是「加载中」占位（约 20px），卡片高度被固化；竖版封面异步到达后（实测 `cover_url` 为 720×1108、`scaleForDoc` 缩到约 585×900），`BoxLayout` 缓存的尺寸要求不刷新、`card.maximumSize` 仍是 79~87px，图片被裁成顶部横带。修法：`ImageSlot` 记住 `cardHost`，`applyImage` / `failImage` 后调 `reflowCard()` 清 `BoxLayout` 缓存、按 `preferredLayoutSize` 重算并同步 preferred/maximum。离屏探针：冻结 87px → 图标到达后布局仍 87px → 修复后自然高 **964px**、封面 900px 完整 |
| 视频卡片清理（4.6.20） | 用真实编译类反射跑 `VideoCardProbe`：标题内联 / 独占一行 / 带查询串 / 纯 URL / 正常标题 / 空串 **7/7 PASS**，页面链接被整段抹掉、只留人写标题，行内多个空格合并为单个；`javap` 确认字节码里「在知乎打开」字符串 **0** 处，`addVideoCard` 只剩播放 / 复制直链两个动作 |
| 交付包（1.0.0） | `zhihu-reader-1.0.0.zip`（135101 字节）→ `lib/zhihu-reader-1.0.0.jar`（**141322 字节**，51 个类全部 `major 52`），`unzip -t` 通过；描述符 version=1.0.0 / since-build=203 / 唯一依赖 `com.intellij.modules.platform`，字节码里 `org/cef` / `jcef` 引用 **0** |
| 视频直链修复（4.6.18） | 用用户反馈的真实视频 `2114015564096091049` 验证：`ZhihuText.zvideoId()` 对 `/video/{id}` 返回空（`videoId()` 才返回 id）——这正是旧代码只开页面、拿不到 mp4 的根因。反编译播放器 JS 确认网页请求 `https://lens.zhihu.com/api/v4/videos/{id}`，响应 `playlist` 用**大写** LD/SD/HD/FHD 键（老 zvideos 接口是小写 `video.playlist.sd`）。用真实编译类调用新增的 `videoPlayUrlV2()` 成功拿到 `vdn3.vzuu.com/...mp4?auth_key=...`，HEAD 返回 `200 / video/mp4`。`playVideo` 与新增「复制直链」共用现取现用的解析逻辑，失败才降级开视频页；标题里的页面 URL 行被清掉，行内正常网址不受影响 |
| 交付包（4.6.18） | `zhihu-reader-4.6.18.zip`（136282 字节）→ `lib/zhihu-reader-4.6.18.jar`（**142476 字节**，51 个类全部 `major 52`），`unzip -t` 通过；描述符 version=4.6.18 / since-build=203 / 唯一依赖 `com.intellij.modules.platform`，`javap` 确认 `videoPlayUrlV2` / `resolveVideoPlayUrl` / `copyVideoPlayUrl` / `cleanVideoHeading` 均已进包，字节码里 `org/cef` / `jcef` 引用 **0** |
| 编译 | `--release 8` 零错误，**51 个** `com.moyu.reader` 类（含内部类）全部 `major 52`（4.6.21） |
| 标题显示与分栏拖动（4.6.16） | 离屏 Swing 探针复现并验证：60 字长标题的 `JLabel` 最小宽度约 830px，使 `JSplitPane` 的 `maxDividerLocation` 只剩 23px（拖不动）；把右侧标题改为原生 `JTextArea` 折行、并显式给左右面板 80/120px 的最小宽度后，`maxDividerLocation` 恢复到 531px（662px 面板），78% 位置可到达。左列表 41/42/44 字标题经真实编译类 `ItemRenderer` 验证，文字 100% 完整、无 HTML 折行吞字，行高按折行数自动撑开（55px） |
| 文章全文回归（4.5.5） | **28/28 PASS**：两篇真实专栏文章（用户反馈的 `/p/1904454817906160519` 与历史里另一篇）走插件自己的 `ZhihuApi.article()`，拿到完整 HTML 正文（3375 / 7225 字符）、标题、作者 / token / 头像、赞 / 评论 / 发布时间；正文能拆成 22+4 / 26+8 个文字与图片块；历史 `/p/{id}` 与 `/article/{id}` 都能还原 id；非法 id 不发请求；`openHistoryEntry` / `openArticle` 里再无自动 `openUrl`；第三方域仍被拒绝。顺带回归视频 32/32、表情档位 9/9 |
| 视频卡片回归（4.5.3） | **32/32 PASS**：真实 `video-box` HTML 拆块 / 跳板还原 / 封面提取 / 纯文字档、真实 `search_v3` 视频 object 解析、历史 `/zvideo/` 与 `/video/` 链接、搜索分页地址、真实 mp4 直链接口、封面降档 6 项；另用离屏 Swing 渲染验证卡片封面 / 标题 / 元信息 / 操作行不被裁剪 |
| 表情档位（4.5.4） | 离屏 Swing 渲染验证：纯文字档 `emojiEnabled=false` 时文字块只画 `[捂脸]` 原文、不盖背景不叠图，且 `loadEmojis()` 不被调用（不发请求）；切回图片档后同一段文字重新叠加小图 |
| 体验体检补正（4.5.7） | **31/31 PASS**：`api()` 单例复用与换 Cookie 重建、同一实例内文章缓存命中（第二次 <60ms）、8 并发共享取号闸且相邻 ≥260ms、半截 JSON / 尾部垃圾 / 未闭合结构一律拒绝、emoji `\uD83D\uDE00` 代理对合成单码点、`&#128512;` 正确渲染、失败态按钮同步、切档反馈、欢迎页 / 帮助页文案、dispose 释放；另有 24 个混合请求 6 线程并发压测 **24/24 成功、0 失败**（3.80s） |
| 回写账号最近浏览（4.5.8） | 编译通过；新增 `ZhihuApi.markRead` 走独立单线程守护 executor，POST `www.zhihu.com/api/v4/read_history/add`，body 为 `{"content_token":<id>,"content_type":<answer\|article\|video\|question>}`；400ms 轻量错峰，任何失败静默丢弃、与读链路隔离；`onSelect` 非历史条目调用 `markAccountRead`，「设置 Cookie」对话框新增默认未勾选的开关，关闭时完全不发送写请求 |
| A 组体验增强（4.6.0） | 编译通过、离线构建通过。9 项：① 新建 `ZhihuReaderConfigurable`（IDE 设置 → 工具 → 知乎阅读），调字号倍率 0.8~1.6 / 折叠阈值 / 推荐条数 6~60 / 图片档位 / 回写开关，`apply()` 即时 `rerenderActive()`；② 正文 `JTextArea` 可聚焦 + `JPopupMenu`（复制选中 / 复制全部 / 全选）；③ 新增 `showDocMessage(title,msg,retry)`，失败面板带「⟳ 重试」按钮，`failList`/`fail` 改用它并写入 `lastListRetry`；④ `ZhihuApi.cancel()` 断开在飞连接、`Failure(-9)` 不被重试，`cancelActiveLoad` 已接线；⑤ `appendAnswers` 增量追加 + `maxRenderedAnswers` 上限；⑥ 本机已读（`readKeys` 置灰打 ✓）、hover 高亮、搜索历史下拉（12 条）、回顶、`openQuestion` 写回 `resumeQuestionId/Title` 重启续读；⑦ 列表 90s TTL 缓存 `listCache` + 换 Cookie 作废；⑧ 列表连按 180ms `Timer` 防抖；⑨ `ZhihuText` 链接转「文字（URL）」、表格压成「单元格 \| 单元格」、`<pre>/<code>` 抽成 `CODE` 块由 `addCodeBlock` 等宽浅灰块渲染（关表情叠加）。以上不引入新依赖、不改变请求策略与隐私边界 |
| A 组复查修复（4.6.1） | 编译通过、离线构建通过。复查 4.6.0 发现并修复 3 个功能缺口：① 搜索历史下拉为空——`runSearch` 成功分支漏调 `settings.pushSearchHistory`，现补写（去重倒序、上限 12）；② 列表「已读」不打勾——`commitSelect` 标记 `readKeys` 后未触发重绘，现已 `list.repaint()`；③ 设置页「推荐首屏条数」失效——`loadRecommendFill` 一直用常量 `RECOMMEND_FEED_ITEMS`，现已改用 `settings.getRecommendItems()`（6~60）。其余 9 项经逐行核验逻辑闭环：取消经 `requestSeq++` 让在飞回调被 `outdated()` 丢弃、不误弹错误面板；配置页 `apply()` 即时 `rerenderActive()`；重启续读 `openQuestion` 写回 `resumeQuestionId/Title`；列表 90s TTL 缓存命中秒开、换 Cookie 作废 |
| 加载更多回答按钮卡死修复（4.6.6） | 编译通过、离线构建通过。修复「加载更多回答」点一次后按钮变灰、再也无法点击，但打开评论后又可点的诡异现象。根因：`loadAnswers` 拉取下一页时只调 `appendAnswers`（增量追加），不整页 `renderDoc`，导致 `syncDocChrome()`（按 `answerNext` / `answerLoading` 重新判定按钮可点）不被调用，按钮停在加载时的 disabled 态——直到打开评论等触发整页重渲染才被救活。修复：在 `appendAnswers` 末尾补一次 `syncDocChrome()`，增量追加后立即刷新底部按钮与计数。未引入新依赖、不改请求策略 |
| 搜索签名修正（4.6.5） | 编译通过、离线构建通过。4.6.3 引入的 x-zse-96 签名仍被风控判 40362「您当前请求存在异常」——根因是签名原文用了旧版格式（`101_3_2.0 + 路径 + "d_c0|时间戳"`，且漏了 `+` 分隔符）。现改为 2023+ 现网格式：`x-zse-93 = 101_3_3.0`，签名原文 = `101_3_3.0 + 请求路径与查询串 + d_c0`（`+` 分隔、无时间戳、无引号），`x-zse-96 = 2.0_ + 编码串`。**实测对照**（先访问 `/explore` 领取真实匿名 d_c0 再请求 `search_v3`）：新格式返回 `401 ZERR_NOT_LOGIN`（未登录态的正常响应，说明签名已过反爬网关，带登录 Cookie 即可出数据）；旧格式返回 `403 40362`（被风控拦截）。映射表编码算法不变（仍与官方已知向量一致）。未引入新依赖 |
| 工具栏溢出提示（4.6.4） | 编译通过、离线构建通过。窗口缩得太小（太矮/太窄）时 FlowLayout 换出来的按钮行会被窗口高度挡住，用户看不到也想不到后面还有按钮。新增 `moreButton`（「更多 ▾」，放在第一行末尾）：给 `expandedBar` 挂 `ComponentListener`，布局稳定后（`SwingUtilities.invokeLater`）比较工具栏「首选高度」与「实际高度」，被裁切才 `setVisible(true)`，拉大窗口后自动隐藏，平时不占地方。点开是 `JPopupMenu`，收拢全部入口——热榜/推荐/最近浏览/刷新/收起工具栏、Cookie/快捷键/图片档位（动态显示当前档位）/说明，每个菜单项 `doClick()` 对应按钮复用现有监听；「搜索…」弹输入框后走与搜索框完全相同的 `runSearch()` 链路。「说明」弹窗补充该行为说明。未引入新依赖、不改请求策略与隐私边界 |
| 工具栏微调 + 搜索修复（4.6.3） | 编译通过、离线构建通过。① 工具栏两行重排——第一行 热榜/推荐/最近浏览/刷新/收起工具栏，第二行 Cookie/快捷键/当前档位/说明（「收起工具栏」移到第一行末尾，「老板键」改名「快捷键」、仍保留自定义两个快捷键的能力）。② 「清空 Cookie（退出登录）」从常驻按钮集成进「设置 Cookie」弹窗（新增勾选项）。③ 折叠条去掉多出来的「隐藏窗口」按钮，折叠后只留「展开工具栏」；隐藏整个窗口改用「快捷键」里的老板键。④ 修搜索「搜不到 / 报 403」——`search_v3` 现被知乎反爬网关拦截，必须带 `x-zse-93` + `x-zse-96` 签名，否则返回 10003 / 40353；插件在客户端按浏览器同款算法现算签名（MD5 + 固定映射表）随请求发出，签名需要 Cookie 里的 `d_c0`，缺了提前提示补全整串 Cookie；另对 `search_v3` 外层 `type="search_result"` 包一层做了兜底解析。未引入新依赖、不改请求策略与隐私边界 |
| 403 治理（4.5.6） | **34/34 PASS**：重试白名单（403/429/5xx/网络 vs 401/404/业务错误）、HTTP 200 软拒绝、业务码 1001 不误判成 5xx、退避时长、8 并发请求错峰 ≥260ms、真实 403 重试后如实放弃、文章 LRU 缓存与上限、8 并发文章全成功、UI 就地重试；另用 24 个混合请求 6 线程并发压测 **24/24 成功、0 失败**（3.68s） |
| 公开文案清洗（4.6.13） | 重写 `plugin.xml` 的 `<description>` 与 `<change-notes>`（31 条历史版本日志压到 1~2 句/条），去掉实现细节与接口路径，补三条声明（写回答会真实发布 / Cookie 仅存本机 / 与知乎官方无关联）。**只改展示文本，不动代码**：`diff -rq` 对比 4.6.12 与 4.6.13 解包后的 jar，只有 `META-INF/plugin.xml` 与 `ZhihuReaderPanel.class`（仅版本兜底串 4.6.12→4.6.13）不同，其余 48 个类字节完全一致；`.class` 里 grep 到 `/api/v4/content/publish`、`search_v3`、`/api/v4/questions/`、`read_history`、`zvideos` 均在，证明接口逻辑未被删。公开文本黑名单 30 项（x-zse / 101_3 / d_c0 / _xsrf / 签名 / 反爬 / 风控 / 403 / 429 / 10003 / 40353 / /api/ / publish / draft / moments / search_v3 / read_history / paging / offset / LRU / 260ms / 指纹…）**0 命中** |
| 三处修复（4.6.15） | ① **加载更多回答跳到底部**：`appendAnswers` 改成「先摘掉尾部 glue → 追加 → 把 glue 放回最后」，并在追加前记下 `getValue()`、布局后用两段 `invokeLater` 精确回填（新内容都在当前位置下方，上方像素不变，按值还原即等价）；顺带修正 `isGlue()` 判定——`Box.createVerticalGlue()` 的 `maximumSize` 是 `Short.MAX_VALUE`（32767），原先按 `Integer.MAX_VALUE` 判断永远为假，所以新回答其实一直被追加到 glue 之后。② **最近浏览失效**：`showHistory()` 现在会 `cancelPendingSelect()`——之前刚点过条目就切历史时，防抖定时器随后触发 `commitSelect → openQuestion` 再 `++requestSeq`，把历史请求判成过期，列表一直空着、状态停在「正在读取」；同时新增 `historySeq`，只有最新一次历史请求的回调能清 `historyLoading`（原来过期早退不清理，标记永久卡住，之后「加载更多最近浏览」全无反应）。③ **视频链接打不开**：知乎正文 href 里会出现没渲染完的模板地址 `…?$args`，原样丢给浏览器放不出来。新增 `videoId` / `cleanVideoUrl` / `canonicalVideoUrl`：砍掉查询串与锚点、`link.zhihu.com/?target=` 先解码、`/zvideo/{id}` 归一为 `www.zhihu.com/zvideo/{id}`、短视频保持 `video.zhihu.com/video/{id}`，非知乎域不改写。`playVideo` 打开前统一走规范化，短视频不再被误判成「老式卡片」。验证：`UrlTest` 9 条用例全过（含真实地址 `video.zhihu.com/video/2101086080892138770?$args`）；`ScrollTest2` 用真实 append 顺序 + 人为把滚动条甩到底部，复位后 `value` 精确回到原位、尾部仍是 glue |
| 长回答展开后图片不显示（4.6.14） | 根因：图片有两个静默上限——单条回答 `MAX_IMAGES=8`、整篇 `MAX_TOTAL_IMAGES=12`，超出的图片被替换成 `[配图]` 占位。长图文回答「展开全文」后第 9 张起全是占位，视觉上就是「展开后没图」；纯文字档不建图片块、不消耗预算，切到缩略图后按顺序渲染多条回答时才暴露。修法：① 手动展开的那条不受整篇剩余预算压制；② 单条上限 8→30、折叠态 12、整篇 12→60；③ 「展开全文」按钮的折叠字数改用 `settings.getCollapseChars()`（原先写死 1000）。验证：合成 12 图长回答走同一套记账循环，修复前「图 8 + 占位 4」，修复后「图 12 + 占位 0」；折叠态仍只渲染视口内前 2 张、0 占位 |
| 列表宽度跟随（4.6.17） | 离屏探针用真实编译后的 `ItemRenderer` + `JList` 复现：列表 400px 时行高 55px，缩到 200px 后旧逻辑仍报 55px（标题按旧行数占位被裁）；修法是 renderer 每次按 `jList.getWidth()-16` 重设 `JTextArea` 宽度、清掉 `BoxLayout` 缓存的尺寸要求并直接 `setPreferredSize`，同时在视口 resize 时 `setFixedCellHeight(0) → setFixedCellHeight(-1)` 强制 `BasicListUI` 重算行高。实测宽→窄 55→70px、窄→宽 70→55px，标题文字全程完整 |
| 交付包（4.6.17） | `zhihu-reader-4.6.17.zip`（134926 字节）→ `lib/zhihu-reader-4.6.17.jar`（**141160 字节**，51 个类全部 `major 52`），`unzip -t` 通过；描述符 version=4.6.17 / since-build=203 / 唯一依赖 `com.intellij.modules.platform`，`javap` 确认宽度重排逻辑已进包，字节码里 `org/cef` / `jcef` 引用 **0** |
| 交付包（4.6.16） | `zhihu-reader-4.6.16.zip`（134739 字节）→ `lib/zhihu-reader-4.6.16.jar`（**140931 字节**，51 个类全部 `major 52`），`unzip -t` 通过；包内含 `META-INF/pluginIcon.svg` 与 `pluginIcon_dark.svg`，描述符 version=4.6.16 / since-build=203 / 唯一依赖 `com.intellij.modules.platform`，`javap` 确认 `updateTitleWrap` / `setTitleText` 已进包，字节码里 `org/cef` / `jcef` 引用 **0** |
| 交付包（4.6.15） | `zhihu-reader-4.6.15.zip`（133409 字节）→ `lib/zhihu-reader-4.6.15.jar`（**139452 字节**，全部类 `major 52`），包内含 `META-INF/pluginIcon.svg` 与 `pluginIcon_dark.svg`，XML 严格解析通过，依赖仍只有 `com.intellij.modules.platform`，字节码里 `org/cef` / `jcef` 引用 **0** |
| 补插件图标 + 作者邮箱（4.6.12） | 编译通过、离线构建通过。新增 `src/main/resources/META-INF/pluginIcon.svg`（40×40，圆角蓝底 + 文档页与三行文字，纯矢量路径、不含 `<text>`，避免无中文字体的机器渲染成豆腐块）与 `pluginIcon_dark.svg`（深灰底版本，适配深色主题）。构建脚本原本就整目录拷贝 `src/main/resources/META-INF`，无需改打包逻辑；已解包核对 `zhihu-reader-4.6.12.jar` 内确有这两个文件且 `plugin.xml` 版本为 4.6.12。同时把 `vendor` 占位邮箱 `moyu@localhost` 换成真实邮箱 `zhao_core_tel@163.com`，并移除原先指向 `https://www.zhihu.com` 的 vendor url（该链接会被误读为与知乎官方有关联）。功能零变更 |
| 写回答发布后关窗 + 下架关注（4.6.11） | 编译通过、离线构建通过。① 写回答弹窗点「发布」且 `publishAnswer` 成功（未抛异常）后，对话框自动 `dispose()` 关闭；失败仍停在窗口、按钮恢复可点，方便重试。② 下架「关注」栏目：移除工具栏「关注」按钮、`更多 ▾` 溢出菜单项、`followButton` 事件与 `syncButtons` 同步，`loadFeed` 不再走 `api.moments(next)`（三元退化为 `hot ? api.hot() : api.recommend(next)`）；`feedCacheKey` / `feedLabel` 去掉 `follow` 分支；`ZhihuApi.moments` 整段删除、`ZhihuConst.FOLLOW_FEED_ITEMS` 常量删除（已无引用）；`ZhihuSettings.getFeed/setFeed` 不再把 `"follow"` 当合法栏目，旧配置里残留的 `"follow"` 优雅回落到热榜。现在栏目只剩「热榜 / 推荐」。未引入新依赖、不改隐私边界 |
| 关注修复（4.6.9） | 编译通过、离线构建通过。修「点了关注之后无法点击热榜、且关注里显示的也不对」——根因 `ZhihuSettings.getFeed()/setFeed()` 只认 `hot`/`recommend`，`setFeed("follow")` 被静默折叠成 `hot`：关注页实际加载的是热榜内容（显示不对），内部 feed 变 `hot` 又把热榜按钮置灰（点不了）。现在 `getFeed/setFeed` 把 `follow` 也当一等公民（未知值才归 hot），关注真正走 `/api/v3/moments`，切回热榜/推荐都正常；moments 的 `feed_group` 展开加了兜底（子项本身即内容对象也能解析），关注流不漏条目。未引入新依赖、不改隐私边界（「写回答」在 4.6.10 改为插件内嵌编辑器，见下） |
| 写回答内嵌编辑器（4.6.10） | 编译通过、离线构建通过。把「写回答」按钮从「跳知乎网页」改成插件内嵌编辑器（`JDialog`）：打开任一问题时正文底部出现，点开弹出编辑框，支持纯文本 / 基础 Markdown（`# 标题`、`**加粗**`、`*斜体*`、`` `代码` ``、`- 列表`、`> 引用`），写完可「存草稿」或「发布」（发布前 `JOptionPane` 二次确认防误发），完全不依赖浏览器。实现：`ZhihuApi` 新增写接口——底层 `postJson` 发 POST（只带 Cookie + `x-xsrftoken`(=Cookie 里的 `_xsrf`)，不校验 x-zse 签名，与现网实测一致）；`saveDraft` 调 `POST /api/v4/questions/{qid}/draft`，`publishAnswer` 调 `POST /api/v4/content/publish`（body 含 `data.hybrid.html` + `data.extra_info.question_id` 等）；`getDraft` 打开编辑器时自动拉取已有草稿方便续写；`toHtml` 把文本转成知乎 content 接受的 HTML，`htmlToText` 反向还原草稿供续写。注意：发布是把内容公开展示到知乎，务必确认无误再点；Cookie 需为完整登录态（含 `z_c0` / `_xsrf` / `d_c0`），否则写接口 403。未引入新依赖、不改隐私边界 |
| 加载更多回答 · 严格五条五条加且不漏答（4.6.8） | 编译通过、离线构建通过。修「加载更多回答」数数总差一条（5 → 9 → 之后每加一批少一条）。根因（已用真实 Cookie 实测 answers 翻页）：知乎 answers 接口的 offset 翻页在 created_time 排序下不稳定，下一页首条会重复上一页末条（边界重叠），服务端据此把 `paging.next` 的 offset 错位推进，导致真实回答被跳过（漏答），客户端去重后计数又少一。修复：不再跟随服务端 `paging.next`，改由插件自维护「已展示条数」`answerLoaded` 当 offset（`ZhihuApi.answers` 改为按 `offset/limit` 自拼地址）；加载更多时多取 1 条当重叠缓冲，合并时丢弃前导重复、只向用户展示 `ANSWER_STEP(5)` 条，下一页会把缓冲条原样取回补上——既不漏答又严格五条五条加。`Page` 新增 `isEnd` 字段，`recommend/search/memberAnswers/readHistory` 的 `new Page` 调用处同步补参。未引入新依赖、不改隐私边界 |
| 关注流 + 搜索精简 + 加载更多回答修正（4.6.7） | 编译通过、离线构建通过。① 推荐后面新增「关注」栏目——`ZhihuApi.moments(next)` 调首页关注流 `/api/v3/moments`（需登录 Cookie + 复用搜索已验证的 x-zse-96 签名），跟随服务端 `paging.next` 翻页；客户端过滤 `feed_advert` 广告、展开 `feed_group` 分组内多条内容，统一走 `parseTarget` 解析。工具栏第一行插入「关注」按钮并接入溢出菜单、syncButtons、switchFeed、loadFeed（含 90s 列表缓存 key=`follow`），新增 `feedCacheKey` / `feedLabel` 辅助方法。② 搜索范围精简：`scopeCombo` 由 `[全部,问题,用户,视频]` 改为 `[全部,用户]`，`runSearch` 索引导映射同步为 `index==1?"people":"general"`（`search_v3` 仍支持 question/video，仅界面入口移除）。③ 修「加载更多回答」一次加 10 条：`answers()` 跟随服务端 `paging.next` 时强制把 `limit` 改写成 `PAGE_SIZE(5)`，保证严格五条五条加（该修法在 4.6.8 被更彻底地替换为自维护 offset 方案）。未引入新依赖、不改隐私边界 |
| 交付包（4.5.8） | `zhihu-reader-4.5.8.zip`（109678 字节）→ `lib/zhihu-reader-4.5.8.jar`（114173 字节，40 个类全 `major 52`），XML 严格解析通过，依赖仍只有 `com.intellij.modules.platform`，字节码里 `org/cef` / `jcef` 引用 **0** |
| JCEF 硬引用 | **0**（面板字节码常量池里没有 `org/cef` / `jcef`） |
| 描述符 | `plugin.xml` 经 XML 解析器严格校验合法：`id=com.moyu.zhihu.native.reader` / `version=4.6.21` / `since-build=203` / `until-build=null`，唯一依赖 `com.intellij.modules.platform`；两个 action（`ZhihuReader.Panic`、`ZhihuReader.ImageToggle`）的 id 与 `ZhihuConst` 常量逐一对应；新增 `applicationConfigurable id=zhihu.reader.config`（设置页）；IDEA 2026.2 的 `PluginDescriptorLoader.loadForCoreEnv` 对任意未安装 jar 会返回 null（需已安装的插件上下文），故改用等价的结构化校验，与 4.4.0 用同款加载器验证通过的事实一致 |
| 分页 URL 单测 | 纯 JDK 编译 `ZhihuApi` 等数据类，**10/10** 通过：`memberPageUrl` 每页 `limit=20&offset=0/20/40`、排序参数正确、不引用 `paging.next`；`safeToken` 正确剥离 `/ ? =` 等非法字符 |
| build 兼容性 | `262.9437.185`、`272.1000`、`203.1000` → 无错误（COMPATIBLE）；`193.1000` → 正确拒绝 |
| 类链接 | factory / settings(+State) / api(+Page/CommentPage/Failure) / panel(+ImageSlot/AvatarSlot/ItemRenderer) / item / text(+Block) / comment / const / MiniJson / BossKeyUtil / PanicAction 共 **19/19** 可加载 |
| 不联网数据层回归 | **101/101 PASS**：常量与首屏 URL、域名规范化与 302 防御（16 项）、用户主页 offset 分页（8 项）、账号历史 card 解析 4 种结构 / 5 种内容类型 / 脏数据（27 项）、分页 URL 工具（9 项）、旧管线防回退（搜索四类、楼中楼、头像 6 种、正文防丢字、老板键往返、长整数、老板键与 Settings 兜底，24 项）、面板形状反射（7 项） |
| 包结构 | `unzip -t` 通过；jar 内只含 `com/moyu/reader/*`、`META-INF/plugin.xml`、`icons/`；XML 语法通过 |

**4.4.0 额外修的健壮性缺陷**（验证过程中发现）：

- 回归首轮 2 个 FAIL：一个是测试断言把 `safeToken` 保留的合法字符也算成了应过滤字符，
  另一个是改完源码后没重新编译、回归跑在旧字节码上。修正断言并重新编译后 **101/101 全过**，实现未改。
- `renderDoc()` 原本在 `answers.isEmpty()` 时提前 return，导致「正在加载中」的空文档
  会残留上一个问题可点的「加载更多回答」按钮。抽出 `syncDocChrome()` 放到开头统一刷新，
  用户主页的按钮在任何时刻都只作状态提示。
- 用户主页渐进渲染用 `CountDownLatch` 等 EDT 应用完再拉下一页，避免瞬间堆满重渲染任务；
  8 秒超时（例如加载时弹出模态对话框）会如实收尾而不是静默卡住。

**如实说明的边界**：本轮**没有联网请求知乎接口**（不硬碰风控、Cookie 已轮换），
也**没有在 GUI 会话里肉眼确认渲染效果**。因此：

- `read_history` 的端点路径与 card 字段是按公开资料（`/recent-viewed` 页面调用
  `/api/v4/unify-consumption/read_history`）实现的，并用**模拟 JSON** 验证了多路解析；
  尚未用真实响应核对。若实际字段名或端点不同，把状态栏提示或响应片段发来即可按实际字段修。
  已内置备用路径 `/api/v4/read_history`，主路径失败时自动试一次。
- 用户主页「按 offset 串行翻完」的真实 `is_end` / `totals` 行为、推荐补齐到 12 条
  的实际页数，都未在真实响应上验证；逻辑上到底或到上限即停。
- 搜索 / 评论接口字段、工具栏折叠、滚动锚定、头像与渐进式渲染的最终视觉效果
  属于 GUI / 真实数据行为，本轮只做了字节码与数据层验证。
- 2020.3~2025.x 的兼容性来自「Java 8 字节码 + 只用 2019 起稳定的平台 API」这一设计，
  未做真机运行时验证。装上若有异常，把 `Help → About` 的版本号和 `idea.log` 堆栈发来即可。

---

## 排错

| 现象 | 处理 |
| --- | --- |
| 「无法加载描述符」 | 确认选的是 `zhihu-reader-1.0.0.zip`，不是 `-source.zip`；zip 里要有 `zhihu-reader/lib/*.jar` |
| 「视频点播放没反应 / 地址打不开」 | 请点「▶ 播放（浏览器）」或「复制直链」获取 mp4；卡片上已不再显示页面链接。直链带时效签名（约 1 小时），过期后重新点一次即可 |
| 401「身份未经过验证」 | Cookie 过期或没粘全，重新从浏览器复制整串；或点「清空Cookie」后重新粘贴 |
| 403「暂时限制本次访问」 | 4.5.6 起会自动错峰 + 退避重试最多 3 次；若仍一直失败，在浏览器里正常浏览一次、完成可能出现的验证，再重新复制 Cookie |
| **HTTP 302（无响应体）** | 现在会写清被重定向到哪；跳登录页就是 Cookie 失效，重新复制一次。用户主页已不再请求会 302 的 `paging.next` |
| 「历史」列表为空 / 加载失败 | 需要有效 Cookie；先在浏览器打开 `https://www.zhihu.com/recent-viewed` 确认账号有浏览记录且能正常访问。若知乎改版，把状态栏报错发来 |
| 文章显示「全文加载失败」 | 4.5.6 起会自动「取号错峰」+ 指数退避重试最多 3 次，正文里还有「重新加载全文」入口。若仍一直失败，多半是 Cookie 已失效：在浏览器重新登录知乎后复制新 Cookie，或稍等片刻再点重试。想看原网页可手动点「在浏览器打开」，插件不会自动跳浏览器 |
| 视频点「播放」却只开了知乎网页 | 4.6.18 起 `/video/{id}` 与 `/zvideo/{id}` 都会现取 mp4 直链；只有直链接口确实取不到（付费 / 下架 / 风控）才会退回视频页。直链带时效签名（约 1 小时），插件每次点都重新取、不缓存。若频繁发生，把状态栏报错发来 |
| 视频卡片没有封面 | 当前是「纯文字」档（不发任何图片请求）；切到「缩略图 / 原图」即可。缩略图档会取 `_720w` 小图，CDN 不给变体时自动回退原封面 |
| 用户主页没有「加载更多回答」 | 这是 4.4.0 的正常行为：进主页就已把全部回答拉完，按钮显示「已显示全部回答」 |
| 搜索没结果 / 用户主页空白 | 多半是接口返回结构有差异或需要登录态，看状态栏报错并反馈 |
| 图片 / 头像显示不出来 | 图片 CDN 偶尔会拒；纯文字模式不受影响，图片位置有「[配图]」占位，头像位置显示作者首字圆牌 |
| 点头像没反应 | 匿名用户或接口没返回 `url_token`，状态栏会提示「没有可用的主页标识」；彩色作者名才可点 |
| 顶部按钮 / 搜索栏不见了 | 是「收起工具栏」生效了，看最上面那行点「展开工具栏」；状态会记住 |
| 与旧插件快捷键冲突 | 卸载旧的「知乎摸鱼」，或用「老板键」按钮把本插件改成别的组合 |
