---
name: 桌面端 spider.jar 兼容性还原计划（活计划）
description: 以「尽量复用 jar 自身逻辑」为目标，桌面端对 spider.jar 的兼容缺口清单（Android 符号 117 类 / 1873 次引用实测）与四阶段落地计划：桩补齐、Spider API 补全（action / liveContent / manualVideoCheck / homeVideoContent）、平台强绑定能力等价实现、防回归门禁
---

# 0. 目标与判据

**目标**：凡 spider.jar 会走到的分支，桌面端都要有等价实现，**不要自己重写一套**；桌面端只负责「jar 跑不动的平台能力」的替代。

**判据**（两条都要满足才算兼容）：

1. **不静默失败**：jar 调用的 `android.*` 符号都有桩，不再出现 `NoClassDefFoundError` 被 jar 的 `try/catch` 吞掉、表现为「点了没反应」。
2. **行为可观测**：每个 Spider API 分支都能用 `.temp/probe/` 下的探针验证（jar 真的弹了/真的返回了），不靠肉眼点按钮。

**范围**：`desktop/` 侧；不改 `app/`、`ui/`、`source/` 的 Android 行为，只补桌面宿主能力。

# 1. 现状基线（2026-12-13 实测）

扫描口径：`.temp/out/spider-classes.jar` 共 **3203 个 .class**，对常量池做二进制扫描（排除 `androidx/`、`kotlin/`、`java/`）。

| 项 | 实测值 | 备注 |
| --- | --- | --- |
| jar 引用 `android.*` 类型 | **117 个 / 1873 次** | 去重后按类型计 |
| 现有桩覆盖 | **112 → 132 个类型**（90 个 java 文件展开内部类） | `desktop/src/main/java/android/**`；阶段 0 已补齐 A 类 |
| 缺口 | **31 → 12 个** | 剩余全是 B 类（Canvas/Paint/Path + WebView 系），见 §4 |
| 缺口分类 | A 类可桩 19 个 / 67 次（**已清零**）；B 类平台绑定 12 个 / 27 次；**C 类 JNI 0 个** |   |
| 高频已覆盖 | `TextUtils` 209、`Context` 187、`View` 105、`TextView` 94、`DialogInterface` 87、`EditText` 84、`Uri` 59、`AlertDialog$Builder` 54 |   |

**已真正走 jar 的部分**（基线，不作为本计划工作项）：

| 能力 | 入口 |
| --- | --- |
| 分类树 + 首页推荐 `list` | `desktop/.../data/DesktopSourceClient.kt` `homeContent(true)` |
| 分类/筛选 | 同文件 `categoryContent` |
| 详情 / 搜索 / 播放解析 | 同文件 `detailContent` / `searchContent` / `playerContent` |
| 初始化 | `desktop/.../jarhost/DesktopJarSpiderLoader.kt` `initApi` / `init` |
| 配置中心 | `desktop/.../data/DesktopJarConfigCenter.kt`：列表问 jar，点击转发 `detailContent` 让 jar 自己弹窗 |

**桌面自实现（已确认，不属缺口）**：网盘直链解析（反射 `merge.F.a.c`，解析逻辑仍是 jar 的）、网盘拉流 `DesktopPanStream`、B 站 `DesktopBiliResolver`、5266 弹幕 `DesktopDanmuServer`（替代 `pvideo`）、播放器内核 mpv、下载 `DesktopDownloadManager`、网页嗅探 `DesktopSniffer`（替代 `WebParseUseCase`）、详情页拆解/选集、历史收藏（Room）。

**关键事实**：jar 内**没有** native 方法、没有 `.so`、没有 `System.loadLibrary`。所谓「Go 多线程引擎」是 `Init.startGoProxy()` 按 `Build.SUPPORTED_ABIS` 下载**外部 ELF** `pvideo-<abi>` 再 `ProcessBuilder` 拉起 —— Windows 无对应，这条路彻底不通，且整段被 `try/catch` 包住，只会打日志。

# 2. 阶段 0：补齐 A 类桩（一次性清零符号缺口）

先做的理由：缺口表现形式是静默失败（百度登录的 `BitmapFactory`、夸克扫码的 `zxing` 都是这一类），补齐后再谈行为兼容才有意义。

新增文件（`desktop/src/main/java/android/`）：

| 文件 | 次数 | 用途 / 实现要点 |
| --- | --- | --- |
| `app/ProgressDialog.java` | 14 | `Market` / `PanQuark` / `PanUC` 下载进度；`(Context)` + `setProgressStyle(int)` + `setProgress(int)`，继承现有 `Dialog` |
| `widget/FrameLayout.java` + `$LayoutParams` | 13 | `merge/C0/j/k` 网页登录弹窗容器；继承现有 `ViewGroup`，LP 与 `LinearLayout$LayoutParams` 同构 |
| `graphics/drawable/ColorDrawable.java` | 6 | `new ColorDrawable(int)` 当背景 |
| `view/Display.java` | 4 | `getWidth/getHeight/getMetrics(DisplayMetrics)`；同时给 `WindowManager` 补 `getDefaultDisplay()` |
| `widget/HorizontalScrollView.java` | 4 | `merge/Z/e` 平台列表横滑；`smoothScrollTo` 可空实现 |
| `text/TextUtils$TruncateAt` | 3 | 纯枚举，配合 `TextView.setEllipsize` |
| `graphics/drawable/BitmapDrawable.java` | 2 | `new BitmapDrawable(Resources, Bitmap)` 当背景 |
| `content/res/ColorStateList.java` | 2 | 包一层 int，配合 `TextView.getTextColors/setTextColor` |
| `os/IBinder.java` | 2 | `InputMethodManager.hideSoftInputFromWindow` 形参；空接口 + `View.getWindowToken()` |
| `view/ViewTreeObserver.java` + `$OnGlobalLayoutListener` | 3 | `add/removeOnGlobalLayoutListener`；可立即回调 |
| `view/inputmethod/InputMethodManager.java` | 2 | `getSystemService` 取得，只做空实现 |
| `widget/TextView$OnEditorActionListener` | 2 | TV 软键盘「搜索」键 |
| `app/Application$ActivityLifecycleCallbacks` | 1 | `merge/Z/a` 悬浮球生命周期；只登记不回调 |
| `content/ContentProvider.java` | 1 | `merge/FM/o/d` 直接继承；抽象基类占位 |
| `content/res/XmlResourceParser.java` | 1 | 纯接口（`XmlPullParser` + `AttributeSet`） |
| `util/AttributeSet.java` | 1 | 纯接口，配合 `Button(Context, AttributeSet, int)` |
| `annotation/SuppressLint.java` | 6 | 源码级注解，非必需但补上无成本 |

已有桩需补的方法：`View.getViewTreeObserver()/getWindowToken()`、`TextView.setEllipsize/getTextColors/setTextColor(ColorStateList)/setOnEditorActionListener`、`Button(Context,AttributeSet,int)`、`PackageItemInfo.loadXmlMetaData`、`Application.registerActivityLifecycleCallbacks`。

**验收**（2026-12-13 已全部通过）：

- `.temp/probe/android_gap.py` 复跑 → A 类缺口 0（117 个引用类型里只剩 12 个 B 类）；
- `:desktop:classes`（Java + Kotlin）BUILD SUCCESSFUL；
- `.temp/probe/LinkProbe.java`：把 3203 个 jar 类全部链接一遍（`getDeclaredMethods/Fields/Constructors` 强制解析描述符），
  唯一缺的 android 类型是 `android.webkit.WebView`（B 类）；其余失败都是 dex→class 转换时丢掉的 jar 内部类，与桩无关；
- `.temp/probe/stub_gap_check.py`：422 条成员引用（412 可解析 + 8 个 B 类），桌面桩按「类 + 父类链 + 子类」口径全部命中。

# 3. 阶段 1：补全 Spider API（行为兼容核心）

按用户可感知程度排序。**共同约束**：返回结构随 jar 版本漂移，实现时不要自己解析语义（例如把 `action` 返回硬编码成几个字段），统一搬 App 侧分支。

## 3.1 `action(action)` —— 最高优先

App 依据：`app/.../sourcedata/SourceViewModel.kt:99`、`ui/page/HomeViewModel.kt:551`、`ui/page/PartitionListViewModel.kt:139` —— **列表项 `video.action` 非空时点进去要调 jar 的 action**，而不是进详情页。

桌面改动：

- `DesktopSourceClient` 增加 `action(source, action): String?`（type=3 走 `spider.action()`；py 源走已有 `DesktopSpiderHost.action`）；
- `DesktopBrowsePage` / 搜索页卡片点击：`video.action` 非空 → 调 action，按返回处理（`refresh` / JSON / URL / 空）；
- 与 App 语义对齐：`refresh` 刷新当前列表，JSON 走详情渲染，URL 交给播放/浏览器。

**验收**：用带 action 的源（配置中心里「备份/关于」一类按钮）点按不再无反应；探针可直接断言 `spider.action(x)` 的返回被消费。

## 3.2 `manualVideoCheck()` + jar 的 `isVideoFormat`

App 依据：`app/.../player/PlayUrlResolver.kt:559`。

- type=3 源播放前先问 `spider.manualVideoCheck()`；为 true 时**只用** jar 的 `isVideoFormat(url)` 判定，不叠加宿主 `DesktopSniffer` 的猜测；
- 收益：消除「jar 明确不是视频的地址被桌面强行嗅探成视频」的误判。

## 3.3 `liveContent(url)`

App 依据：`app/.../ui/LiveProxyLoader.kt:90`。

- `DesktopLiveParser` 增加 type=3 分支：`spider.liveContent(url)` 取 JSON，转成现有 `LiveSource` 结构（`class` / `urls`）；
- 同时映射 `playerType`（0/1）、`ua`、`epg` 字段；
- 废弃「对 jar 源用 m3u 猜测」的旧路径。

**验收**：带 type=3 直播的订阅在桌面能看到与手机相同的分组与频道（探针断言频道数 > 0）。

## 3.4 `homeVideoContent()`

桌面现在只有 `homeContent` 的 `list`。补「首屏视频推荐单独请求」分支，缺失时回退 `homeContent.list`。

# 4. 阶段 2：平台强绑定能力的等价实现

## 4.1 网页登录（WebView 分支）

`merge/C0/j/k` 用 WebView 加载登录页并拦 Cookie，桌面没有 WebView。

**实测补充（2026-12-13）**：本版本 jar 的 `merge/C0/j/a`…`i`（`k` 里的按钮/取消回调与 WebChromeClient/WebViewClient）
**在 dex 里根本不定义**——`k.A` 自己的 `try/catch` 会把 `NoClassDefFoundError` 吞掉，
所以手机端这条「内置网页浏览器」登录同样表现为「点了没反应」。桌面端能做的是：
符号补全（不再抛错）+ 把 jar 的凭证契约实现出来，等 jar 补齐这几个类即可直接生效。

- **A（已完成）**：`android.webkit.WebView/WebSettings/WebViewClient/WebChromeClient` 桩 +
  Compose 登录面板（`AndroidDialogHost` 的 `WebViewNode`）：显示 jar 给的登录地址、
  用系统浏览器打开、把 Cookie 粘回 `CookieManager`；失败有文字提示，不静默；
- **关键语义**：`CookieManager` 的 `removeAllCookie/removeSessionCookie` 改为**延迟删除**，
  因为 `k.b` 是「先删全部 Cookie 再立刻 `getCookie`」——手机端靠异步删除的竞态取到刚登录的 Cookie，
  桌面桩必须照抄这个顺序（挂起期间写入则先落地删除再写）；
- **B（单独立项）**：内嵌 JCEF / WebView2。


## 4.2 pvideo 的剩余职责

`pvideo` 除弹幕接口外，注释里还承担「直播弹幕 / 媒体缓存」。桌面 5266（`desktop/.../danmaku/DesktopDanmuServer.kt`）目前只实现弹幕路由，逐个端点对账（2026-12-13，反编译 `Danmu` / `ALLLive` / `Config` / `merge.F.a` 得到调用方）：

| pvideo 端点 | jar 调用方 | 桌面覆盖 |
| --- | --- | --- |
| `/danmu/auto`、`/danmu`、`/danmu/search`、`/danmu/get` | `Danmu` / `Danmu.getDanmuFrom5266` / `merge.Z.h` | `DesktopDanmuServer`（4 条路由，XML 带声明） |
| `/api/ping` | `Config.is5266GoProxyActive`、`ALLLive`、`merge.F.a` | **故意 404**。回 `ok` 会让 `merge.F.a` 把网盘地址改写成 `127.0.0.1:5266?url=…&thread=…`，而桌面拉流是 `/panstream/<token>`，5266 上没有该代理 → 播放必挂。保持 404 才会落到 `do=pan` 的 Java 分支（jar 会弹一句「GO代理未启用」提示，属预期） |
| `/`（`?url=&thread=` Go 多线程拉流） | `merge.F.a.a/b` | 语义等价实现是 `DesktopPanStream`（`/panstream/<token>`，有界 Range 代理） |
| `/alllive/*`（含 `ws://…/alllive/danmaku/ws`） | `ALLLive`（直播聚合源） | **不支持**：pvideo 内是一整套各直播平台后端，桌面不重写，源在桌面表现为列表为空 |

结论：不需要新增实现，只需把「不要实现 `/api/ping`」写进代码注释（已加在 `DesktopDanmuServer` 头部），避免后来者「顺手补齐」把网盘播放弄挂。

## 4.3 悬浮球 / Canvas 系（B 类）

`merge/Z/c`、`merge/Z/e` 是 Android 悬浮球（`Canvas`/`Paint`/`Path` 绘制）。桌面无意义：

- 给 `Canvas`/`Paint`/`Path` 空实现（已做，`drawPath`/`moveTo`/`cubicTo` 全为 no-op，图标透明）；
- 悬浮球逻辑注册后不渲染即可。

**实测补充（2026-12-13）**：本版本 jar 的 `merge/Z/a`（`Init.startFloatBall` 的注册入口）和
`merge/Z/c`（图标）都是 dex2jar 产出的 v50 无栈帧类，JVM 一链接就
`VerifyError: Expecting a stackmap frame at branch target …`。后果是 `Init.startFloatBall()`
抛的是 `Error` 而不是 `Exception`，jar 自己的 `catch (Exception)` 拦不住，`Init.init` 在悬浮球这一步
**提前中止**（后续 `startGoProxy` / 三个后台线程不再执行；现有功能未观察到受影响）。
这是 jar 字节码缺陷，与桌面桩无关：桩已就绪，等 jar 修好或后续在 `JarBytecodeFixer` 里做无栈帧类修补即可生效。

# 5. 阶段 3：防回归门禁

新增 `.tools/android_stub_gate.py`：

- 扫 `spider-classes.jar` 常量池里的 `android/*` 引用，与 `desktop/src/main/java/android/**` 做差集；
- 输出「A 类缺口数」，阈值在阶段 0 完成后固定为 **0**，超过即 FAIL；
- 挂进 `.github/workflows/checks.yml` 的 `Run gates` 步骤（与 `ui_layer / null_assert / i18n / udf / pkg_cycles` 同列）。

意义：jar 升级引入新符号时 CI 直接拦下，而不是等用户点按钮发现没反应。

# 6. 执行顺序与每阶段验收

```
阶段 0（桩补齐）→ 阶段 3（桩缺口门禁挂上）
        ↓
阶段 1.1 action → 1.2 manualVideoCheck → 1.3 liveContent → 1.4 homeVideoContent
        ↓
阶段 2.1 网页登录 → 2.2 pvideo 剩余职责 → 2.3 悬浮球 no-op
```

每阶段共同验收：

1. `:desktop:createDistributable` BUILD SUCCESSFUL（构建命令见 `BUILD.local.md` / AGENTS「交付前必跑」）；
2. `.temp/probe/` 探针对应行为可观测（jar 真的弹窗 / 真的返回数据）；
3. `.tools/` 既有五个闸门保持 PASS（`ui_layer_gate` / `null_assert_gate` / `i18n_gate` / `udf_gate` / `pkg_cycles`）；
4. 结论写回本文「§7 进度」而不是散落在会话里。

# 7. 进度（按阶段推进时更新）

| 阶段 | 状态 | 备注 |
| --- | --- | --- |
| 0 桩补齐 | **完成** | 桩 112 → 132 类型；A 类缺口 0，剩 12 个 B 类（Canvas/Paint/Path + WebView 系）。`LinkProbe` 全量链接 3203 个 jar 类，唯一缺的 android 类型是 `android.webkit.WebView` |
| 1.1 action | **完成** | `DesktopSourceClient.action`（type=3 jar + py 桥两条路，重写 `desktop_runner.py` 的 `op_action`）；首页/分区/搜索卡片统一走 `openVideo`，只消费返回的 `msg`（Toast）并刷新当前列表；探针 `.temp/probe/ActionProbe.java` + 假 jar 断言返回体被带回，PASS |
| 1.2 manualVideoCheck | **完成** | `DesktopSourceClient.videoFormatCheck` 取代 `normalizePlayResult` 里的 `DefaultConfig.isVideoFormat`：type=3 源先问 `manualVideoCheck()`，为 true 就只用 jar 的 `isVideoFormat(url)`（`url=http` / `.html` 先否掉，与手机端 `checkVideoFormat` 同口径）；py 源走 `DesktopSpiderHost.flag` + `desktop_runner` 新增的 `manualVideoCheck` / `isVideoFormat` 两个 op。探针 `.temp/probe/VideoCheckProbe.java`（假 jar `ProbeVideo` / `ProbeVideoPlain`）+ `.temp/probe/py_video_check.py` 双 PASS |
| 1.3 liveContent | **完成** | 仓库 `refreshLive` 放行 `type=3`：`spiderLiveBody` 按 `.py` / jar 两条路取 `liveContent(url)`，返回体直接走 `DesktopLiveListParser` 的 JSON 分支（与手机端 `loadLives` 同一契约），成功写 `live_cache`、失败回落内联分组；`lives[].url` 对 type=3 不再被 `resolveLiveUrl` 误拼成 `http://host/csp_…`；`LiveSource` 新增 `ext`（对象/数组保留 JSON 文本，对齐 `SpiderLoader.liveExt`）。探针 `.temp/probe/LiveSpiderProbe.java`（假 jar `ProbeLive`）PASS：2 组 / 3 频道、频道地址与 epg 全部对上 |
| 1.4 homeVideoContent | **完成** | `DesktopSourceClient.homeVideo(source)`（jar `homeVideoContent()` / py `homeVideo` op，`SourceJsonParser.parseList` 取 `list`；非 type=3 返回 `Ok(null)`）；首页推荐位两处兜底：`refresh()` 里「只有分类没有 `list`」时、`loadRec` 里「my0 分类为空」时，都改问 `homeVideoContent`。探针 `.temp/probe/HomeVideoProbe.java`（假 jar `ProbeHomeVideo`）PASS：2 条推荐 + 非 type=3 回退 null |
| 2.1 网页登录 | **完成（jar 侧入口缺失）** | 补 `android.webkit.WebView/WebSettings/WebViewClient/WebChromeClient` 四个桩；`CookieManager` 的 `removeAllCookie/removeSessionCookie` 改成**延迟删除**（200ms，挂起期间写入先落地删除），复刻 `k.b`「先删全部再 getCookie」依赖的 Android 异步竞态；`AndroidDialogHost` 新增 `WebViewNode`：显示 jar 给的登录地址、用系统浏览器打开、把 Cookie 粘回 `CookieManager`，失败有文字提示。探针 `.temp/probe/WebLoginProbe.java` PASS（UA#Cookie$$$验证码 + 删后立刻读 + 延迟落地 + 删除挂起期间写入顺序）。**实测本版本 jar 缺 `merge/C0/j/a`…`i` 九个辅助类，`k.A` 的 try/catch 会吞掉 `NoClassDefFoundError`，手机端这条登录同样「点了没反应」** |
| 2.2 pvideo 剩余职责 | **完成（对账，无新增实现）** | 四个弹幕端点已覆盖；`/api/ping` 必须保持 404（否则网盘地址被改写到不存在的 5266 代理，已把原因写进 `DesktopDanmuServer` 头部注释）；Go 多线程拉流由 `DesktopPanStream`（`/panstream`）等价实现；`/alllive/*` 明确不支持（直播聚合源列表为空），详见 §4.2 |
| 2.3 悬浮球 no-op | **完成** | `android/graphics/{Canvas,Paint,Path}` 空实现（`drawPath`/`moveTo`/`rLineTo`/`cubicTo`/`close`/`setFillType` 全 no-op，`Paint$Style`、`Path$FillType` 同步补齐）；`android_stub_gate` 显示 jar 引用的 117 个 android 类型 **缺口 0**，成员级 `stub_gap_check.py` 422 条 **missing 0**。探针 `.temp/probe/GraphicsProbe.java` PASS（绘制不抛异常、图标透明）。附带发现：jar 的 `merge/Z/a`、`merge/Z/c` 本身是 v50 无栈帧类，JVM 校验 VerifyError，`Init.init` 会在 `startFloatBall()` 提前中止（详见 §4.3） |
| 3 桩缺口门禁 | **完成** | `.tools/android_stub_gate.py` 已挂进 `.github/workflows/checks.yml`；没 jar 时打印 SKIP 不拦 CI |

# 8. 复现扫描的命令口径

```bash
# jar 类文件（若不存在，用 .temp/probe 下 dex→jar 的既有工具重新解出）
ls .temp/out/spider-classes.jar

# 缺口扫描脚本（本次分析产出，仍在 .temp/probe 下）
python .temp/probe/android_gap.py      # 存量桩 vs jar 引用差集 → .temp/out/android_gap.json
python .temp/probe/android_usage.py    # 全量 android 引用计数
python .temp/probe/gap_stats.py        # 按 A/B/C 归类统计
```

注意：`.temp/` 已被 gitignore，扫描脚本属临时产物；阶段 3 的门禁脚本要落到 `.tools/`（入库），不要依赖 `.temp/probe`。
