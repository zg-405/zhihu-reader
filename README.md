# 知乎阅读 · IntelliJ IDEA 原生文档视图插件

[![JetBrains Marketplace](https://img.shields.io/badge/JetBrains-Marketplace-6E56CF?logo=jetbrains&logoColor=white)](https://plugins.jetbrains.com/plugin/37232-zhihu-reader-native-document-view-)
[![Validate](https://github.com/zg-405/zhihu-reader/actions/workflows/validate.yml/badge.svg)](https://github.com/zg-405/zhihu-reader/actions/workflows/validate.yml)
[![IDE 2023.1+](https://img.shields.io/badge/IDE-2023.1%2B-orange)](https://www.jetbrains.com/idea/)
[![Java 8](https://img.shields.io/badge/Java-8-007396?logo=openjdk&logoColor=white)](https://adoptium.net/)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Platform: IntelliJ](https://img.shields.io/badge/Platform-IntelliJ%20IDEA-6E56CF?logo=jetbrains&logoColor=white)](https://www.jetbrains.com/idea/)

> 首个公开版本（1.0.0）。版本号从内部开发版重新编为 1.0.0，功能保持一致。

**在 IDE 侧边栏里刷知乎——不开浏览器，也不往 IDE 里塞一个网页。**

![知乎阅读插件主界面：左侧热榜/推荐，右侧按段落渲染的回答](marketplace/01-main.png)

![知乎阅读插件在 IDE 中的完整工作区视图：左侧代码编辑器，右侧知乎阅读侧边栏](marketplace/02-full-window.jpg)

左侧是 IDE 原生的 `JList` 列表，右侧是把正文拆成段落和图片后、用普通 Swing
组件逐块拼出来的文档视图，字体和配色跟着 IDE 主题走。内容来自知乎 Web 端同源接口，
登录靠**你自己浏览器里的 Cookie**——不转发、不上传、不计算签名。

## 为什么是它

- **真原生，不是套壳**：没有 JCEF、没有 WebView、没有塞进侧边栏的网页；正文由普通
  Swing 组件逐块渲染，跟随 IDE 主题。
- **数据只留在本机**：Cookie 只存在本机 IDE 配置里，点「清空Cookie」即删除；图片请求
  不带 Cookie、不发给第三方域。
- **轻依赖**：Java 8 字节码，只依赖 `com.intellij.modules.platform`，不依赖 JCEF 或其他插件。
- **按需联网**：所有请求由你的点击触发，不轮询、不后台自动刷新。

## 功能

**内容浏览**

- **左右分栏**：左侧热榜 / 推荐与搜索结果，右侧按段落渲染的文档视图，跟随 IDE 主题。
- **完整回答列表**：点左侧条目展开该问题的全部回答，支持「默认 / 最新」排序与「加载更多回答」。
- **评论**：每条回答可展开评论区，含楼中楼。
- **长回答**：可「展开全文 / 收起该回答」，切换时保持阅读位置。
- **专栏文章**：在插件内直接读全文，含正文、配图、作者与计数。
- **图片三档**：「纯文字 / 缩略图 / 原图」循环切换，选择与阅读位置都会保留。
- **视频卡片**：封面、标题、时长、播放数、作者以原生卡片展示；「▶ 播放（浏览器）」打开真实 mp4 直链，也可一键复制直链。

**发现与检索**

- **搜索**：顶部搜索框支持「全部 / 用户」范围。
- **最近浏览**：读取当前登录账号在知乎的浏览记录，与网页「最近浏览」一致。
- **答主主页**：显示答主头像，点头像或作者名进入主页，按 20 条/页分页查看回答。

**互动与个性化**

- **写回答**：问题页内嵌编辑器，支持纯文本与基础 Markdown，可存草稿或发布。发布会把内容真实提交到你的账号并公开展示，提交前有二次确认。
- **设置**：IDE 设置 → 工具 → 知乎阅读，可调字号倍率、长回答折叠阈值、推荐首条数、图片档位与最近浏览回写开关。
- **快捷键**：一键隐藏 / 呼出整个窗口（老板键）、一键循环切换图片档位，均可自定义。

## 快速开始

**推荐：从 JetBrains Marketplace 安装**

打开插件页 [Zhihu Reader (Native Document View)](https://plugins.jetbrains.com/plugin/37232-zhihu-reader-native-document-view-)，点 **Install**；或在 IDE 内 `Settings / Preferences` → `Plugins` → `Marketplace` 搜索「Zhihu Reader」，安装后重启即可。后续更新也会在 IDE 内直接提示。

**手动安装（离线 zip）**

1. 卸载 / 禁用旧的「知乎摸鱼」插件（旧版快捷键会冲突）。
2. 从 [GitHub Releases](https://github.com/zg-405/zhihu-reader/releases) 下载安装 zip（内含 `lib/*.jar`）。
3. IDEA → `Settings / Preferences` → `Plugins` → ⚙ → **Install Plugin from Disk...** → 选中该 zip。
4. 重启 IDE，右侧边栏出现「知乎阅读」。

> 请选择安装 zip，不要选源码包；源码包没有 `lib/`，会报「无法加载描述符」。

**第一次必须设置 Cookie**：浏览器登录 `https://www.zhihu.com` → `F12` → `Network` →
刷新 → 任选一个 `www.zhihu.com` 请求 → `Request Headers` → 复制整串 `Cookie:`
→ 插件里点「Cookie」粘贴确定。清空文本框再确定 = 退出登录。

兼容范围：最低 IDE 2023.1（build 231），不设 `until-build`；产物是 Java 8 字节码，
只依赖 `com.intellij.modules.platform`。本机实测环境：IntelliJ IDEA Ultimate 2026.2.1。

## 怎么用

| 操作 | 说明 |
| --- | --- |
| 「热榜」/「推荐」 | 热榜默认 30 条；推荐默认 12 条，左下「加载更多」继续单页翻 |
| 点左侧条目 | 直接展开该问题的回答列表，当前这条回答置顶并去重 |
| 文章条目（含「历史」里的文章） | 留在插件内读全文：先就地展开标题 / 摘要，再异步拉完整正文、配图、作者与计数；失败时正文里给「重新加载全文」入口，不会自动跳浏览器 |
| 「排序：默认 / 最新」 | 问题页与用户主页都有效，切换会重新拉一遍 |
| 「上一页 / 下一页」 | 用户主页按 20 条/页分页，底部翻页；问题页仍用「加载更多回答」 |
| 「查看评论 (N)」 | 在该回答下方展开评论区，含楼中楼，可再点收起 |
| 「展开全文 / 收起该回答」 | 长回答超过设定字数才出现，切换时按钮位置保持不动 |
| 顶部搜索框 / 点头像 | 选「全部 / 用户」后回车；点头像或作者名进入 TA 的主页分页查看回答 |
| 视频条目 / 正文里的视频卡片 | 显示封面、标题、时长、播放数、作者；「▶ 播放（浏览器）」打开 mp4 直链，「复制直链」放进剪贴板（约 1 小时有效，过期重新点一次）。纯文字档只留 `[视频] 标题`，不发封面请求 |
| 「历史」 | 读取当前知乎账号的浏览记录，列表显示账号浏览时间与类型；左下「加载更多历史」翻页，再点一次「历史」回热榜 / 推荐 |
| 「当前：纯文字 / 缩略图 / 原图」 | 点一下循环一档（快捷键 `Ctrl + Alt + M` 同效）。纯文字不发任何图片请求，配图留 `[配图]`、表情留 `[捂脸]` 等文字标记；缩略图取小图；原图最清晰也最慢。切换时按当前阅读位置锚定 |
| 「收起工具栏」/「展开工具栏」 | 只折叠 / 恢复上方按钮行与搜索栏，正文照常可读；隐藏整个窗口用老板键 |
| 「清空Cookie」/「老板键」 | 一键退出登录 / 自定义两个快捷键：隐藏整个窗口（默认 `Ctrl + Alt + Z`）、循环切换图片三档（默认 `Ctrl + Alt + M`） |

## 数据与隐私

- 内容来自知乎自身的 Web 接口；插件内**不计算签名**，只携带你粘贴的 Cookie 与固定 UA。
- Cookie 只保存在本机 IDE 配置中，不上传、不写进插件包；点「清空Cookie」即删除。
- 「历史」是从知乎账号侧读取的浏览记录，只读、不往本机写阅读记录。
- 头像 / 配图请求不带 Cookie，只缓存在内存里；Cookie 不会发给第三方域。
- 写回答会真实公开发布，请确认内容无误后再点「发布」。
- 本插件为个人第三方工具，与知乎官方无关联。内容版权归原作者与知乎所有。

## 网络与限流

- 只请求知乎自有域下的公开 Web 接口；文章全文使用 `zhuanlan.zhihu.com` 的同源接口。
- 所有请求由你的点击触发，不轮询、不后台自动刷新。
- 带 Cookie 的 JSON 请求有错峰与退避重试，仍失败就在界面上说明原因，不自动跳浏览器。
- 401 / 404 / 业务错误如实报错；遇到验证码或滑块请在浏览器里手动完成，插件不会尝试绕过。
- 不伪造 UA / 指纹、不使用代理池、不批量抓取。

## 构建

推荐离线脚本，不联网、不需要 Gradle：

```bash
./build-offline.sh
# 或指定 IDE：IDEA_HOME=/path/to/idea/Contents ./build-offline.sh
```

它直接拿本机 IDEA 的类库编译成 Java 8 字节码并打出可安装的 zip 包。
Gradle 工程是标准 IntelliJ Platform Gradle Plugin 配置，网络正常时
`./gradlew buildPlugin` 也能用；交付包由离线脚本产出。

## 排错

| 现象 | 处理 |
| --- | --- |
| 「无法加载描述符」 | 确认选的是 Releases 里的安装 zip，不是源码包；zip 里要有 `zhihu-reader/lib/*.jar` |
| 视频播放没反应 / 地址打不开 | 点「▶ 播放（浏览器）」或「复制直链」获取 mp4；直链带时效签名（约 1 小时），过期后重新点一次 |
| 401「身份未经过验证」 | Cookie 过期或没粘全，重新从浏览器复制整串；或点「清空Cookie」后重新粘贴 |
| 403「暂时限制本次访问」 | 插件会自动错峰 + 退避重试；若仍失败，在浏览器里正常浏览一次、完成可能出现的验证，再重新复制 Cookie |
| HTTP 302（无响应体） | 跳登录页就是 Cookie 失效，重新复制一次 |
| 「历史」列表为空 / 加载失败 | 需要有效 Cookie；先在浏览器打开 `https://www.zhihu.com/recent-viewed` 确认账号有浏览记录 |
| 文章显示「全文加载失败」 | 多半是 Cookie 失效：重新登录知乎后复制新 Cookie，或稍等片刻再点重试；正文里有「重新加载全文」入口 |
| 视频卡片没有封面 | 当前是「纯文字」档（不发图片请求），切到「缩略图 / 原图」即可 |
| 用户主页没有「加载更多回答」 | 用户主页已按 20 条/页分页，用底部「上一页 / 下一页」翻页 |
| 搜索没结果 / 用户主页空白 | 看状态栏报错并反馈 |
| 图片 / 头像显示不出来 | 图片 CDN 偶尔会拒；纯文字模式不受影响，图片位置有「[配图]」占位 |
| 点头像没反应 | 匿名用户或接口没返回主页标识，状态栏会提示；彩色作者名才可点 |
| 顶部按钮 / 搜索栏不见了 | 是「收起工具栏」生效了，点最上面那行「展开工具栏」；状态会记住 |
| 与旧插件快捷键冲突 | 卸载旧的「知乎摸鱼」，或用「老板键」按钮把本插件改成别的组合 |

## License

[MIT](LICENSE) © moyu
