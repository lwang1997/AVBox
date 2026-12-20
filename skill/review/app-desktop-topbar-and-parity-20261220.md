# App / 桌面两端顶栏修复与桌面端补齐留档（2026-12-20）

> 给后续 Agent 读的变更说明书。范围：截至 `b521db3f`（配置页去网盘登录 + Toast 宿主）之后的
> 未提交改动，共 7 个改动文件 + 1 个新增辅助文件。所有路径均相对仓库根。
>
> 背景：桌面端有一批「只有按键没功能」的空回调（A 类）与共享顶栏的两处体验问题。A 类中 A4 经用户
> 确认属于误判、跳过；其余均已落地并打包验证。
>
> **影响面**：A1/A2/A3/A5/A6 仅改 `desktop/`，只影响桌面端；**顶栏修复与毛玻璃改在 `ui/` 共享层
> （`AppTopBarScaffold`），App 端与桌面端同时生效**（手机端 17 页中的 5 个共享设置子页 + 5 个
> App 页面一并在内，Android 12+ 走玻璃模糊、旧系统退化纯色）。

## 变更总览

| 编号 | 问题 | 主要文件 | 影响端 |
|---|---|---|---|
| — | 带返回键顶栏滚动被收起 → 回不去；固定后内容透出 → 毛玻璃（仅限受影响页面，上浓下淡渐变） | `ui/.../components/EdgeToEdgeTopBar.kt` | **App + 桌面** |
| A1 | 播放器参数面板空回调：画面预设/调校、时间标记、搜索弹幕、睡眠定时 | `desktop/.../page/DesktopPlayerPage.kt`、`desktop/.../player/DesktopMpvPlayer.kt` | 桌面 |
| A2 | 搜索「全部」结果长按无菜单 | `desktop/.../page/DesktopSearchPage.kt` | 桌面 |
| A3 | 分区页卡片长按无菜单 | `desktop/.../page/DesktopBrowsePage.kt` | 桌面 |
| A5 | 配置中心页重试/长按空回调 | `desktop/.../page/DesktopJarConfigPage.kt` | 桌面 |
| A6 | 追剧重绑搜索「加载更多」永不显示 | `desktop/.../page/DesktopFollowingPage.kt` | 桌面 |
| 整理 | 抽取桌面端长按菜单工厂，去重 3 处样板 | 新增 `desktop/.../page/DesktopVodCardMenu.kt` | 桌面 |

---

## 一、顶栏：带返回键页不再折叠 + 固定时的毛玻璃背幕

### 1.1 根因

`AppTopBarScaffold` 原签名 `collapseEnabled: Boolean = true`，默认一律
`TopAppBarDefaults.exitUntilCollapsedScrollBehavior()`。除 `HomeScreen`、`SearchScreen`、
`DesktopSearchPage` 显式传 `false` 外，其余带 `navigationIcon` 的页面滚动时整条顶栏（含返回键）
被压到 0 高度，用户无法返回。改成 `pinnedScrollBehavior()` 后顶栏始终固定，页面内容会从顶栏下方
穿过并透出文字（旧 `TopScrim` 只覆盖顶部一小段渐变）。

### 1.2 最终实现（`EdgeToEdgeTopBar.kt`）

1. **默认值**（约 L82–L95）
   - `collapseEnabled: Boolean? = null`；
   - `val shouldCollapse = collapseEnabled ?: (navigationIcon == null)`：
     无返回键（首页 / tab 根页）仍可折叠；有返回键默认固定；显式传 `false` / `true` 保持向后兼容。
2. **毛玻璃范围**（约 L120）
   - 新增显式开关 `frostedChrome: Boolean = collapseEnabled == null`，
     `val frostedChromeEnabled = frostedChrome && !shouldCollapse`。
   - 默认值让带返回键的页面自动开启；首页、两端搜索页显式传 `collapseEnabled = false`，
     默认值即为 `false`，保持原观感（**不要**简化成 `!shouldCollapse`，会把它们一起卷进来）。
   - 记录 / 追剧三类根 tab 页（`FollowingScreen`、app `RecordsPage`、`DesktopRecordsPage`）
     显式传 `collapseEnabled = false, frostedChrome = true`：顶栏固定 + 滚动时毛玻璃。
   - 不符合条件的页面：不挂重叠监听、不渲染毛玻璃、不录制内容层。
3. **重叠检测**（约 L127–L164）
   - `NestedScrollConnection.onPostScroll` 累计 `overlapPx -= consumed.y`（下限 0），
     `> 1dp` 视为内容已滚入顶栏下方；
   - `animateFloatAsState` 180ms 淡入淡出（`TOP_BAR_CHROME_FADE_MS`）；`graphicsLayer alpha`
     在绘制期读取，避免每帧重组；
   - `nestedScroll(overlapConnection)` 只在 `frostedChromeEnabled` 时挂载。
4. **毛玻璃面板 `TopBarFrostedChrome`**（约 L239–L300）
   - 复用已有 `rememberPlatformLayerBackdrop` + `platformDrawBackdrop`（Skia 高斯模糊），
     模糊半径 `blurDp × 3`、上限 48dp；叠加与液态玻璃一致的 `colorControls`
     与半透明 `containerColor` 着色（`tintAlpha = 0.52 + 0.36 × translucency`，夹在 0.45–0.92）；
   - **上浓下淡渐变**：整块面板 `CompositingStrategy.Offscreen`，`drawWithContent` 后叠
     `Brush.verticalGradient` + `BlendMode.DstIn`（0 → 55% 满强度，55% → 100% 线性到透明），
     底部与清晰内容无缝衔接，**不要**加回分割线；
   - 渐变起点由 `TOP_BAR_CHROME_HOLD_FRACTION = 0.55f` 控制（越小越早开始淡出）；
   - 无玻璃支持（旧安卓）退化为 `containerColor alpha = 0.94` 的纯色，同样套渐变遮罩。
5. **内容录制条件**（约 L205）
   - `if (glassEnabled || frostedChromeEnabled)` 才挂 `platformLayerBackdrop`：
     `glassEnabled` 供 `TopBarActionBox` 等玻璃按钮采样，`frostedChromeEnabled` 供毛玻璃采样；
   - 不要写成 `glassSupported`，否则关闭液态玻璃控件效果时首页等页面白做 Skia 录制。
6. **影响范围审计**（全仓 `AppTopBarScaffold(` 调用点）
   - 固定 + 毛玻璃（20 页）：桌面 8（`DesktopBrowsePage` 分区页、`DesktopConfigManagePage`、
     `DesktopLivePage`、`DesktopLocalPage`、`DesktopPanLoginPage`、`DesktopProxyPage`、
     `DesktopSourceToolsPage`、`DesktopRecordsPage`）；共享 6（`Play/Preference/Proxy/Sync/ThemeSettingsPage`、
     `FollowingScreen`）；app 5（`PartitionListActivity`、`DownloadScreen`、`ConfigManagePage`、
     `LogViewScreen`、`SourceToolsScreen`）+ `RecordsPage`。
   - 不动：`HomeScreen`、`DesktopSearchPage`（2 处）、app `SearchScreen`（显式 `false`、不挂毛玻璃）；
     `DesktopSettingsPage`、`SettingsPage`（无返回键、仍可折叠的根 tab 页）。
   - 注意：组件位于共享层，**手机端同样生效**（Android 12+ 走玻璃，旧系统走纯色退化）。

---

## 二、A1 播放器参数面板（`DesktopPlayerPage.kt` + `DesktopMpvPlayer.kt`）

此前 `paramsSheet(...)` 中 `onPresetSelected/onTuningChanged/onReset` 全传空，时间标记固定
`formatTime(0L)`、`onSearchDanmu`/`onSleepTimer` 为 `null`，控制条 `onTimeStartClicked` 等 5 个
回调为 `Unit`。

### 2.1 画面预设 / 调校

- `DesktopMpvPlayer.setPictureProfile(profile)` 把 `PictureProfile` 映射为 mpv `vf` 的
  **lavfi 滤镜链**（`eq` 饱和度/对比度/亮度/gamma、`hue` 色相、`colorchannelmixer` 红蓝色温、
  `unsharp` 锐化；`shadowLift` 无等价项忽略）；与 Anime4K 的 `glsl-shaders` 互不冲突。
- `PictureProfile.isNoOp`（默认 / 全默认参数）时**不下发滤镜**，只把 `pictureFilter` 与 mpv 的 `vf` 清空：
  `eq` 是软件滤镜，与 `hwdec` 同时存在会多一次 hwdownload → software → upload，白白拖慢硬解播放。
- 滤镜串存 `pictureFilter`；`vf` 是 **per-file 选项**，`load()` 必须在 `mpv_command("loadfile")` **之后**
  再写一次 —— 写在 loadfile 之前会被「加载新文件时的 per-file 重置」吃掉，表现为换集后画面预设失效。
- 面板状态 `picturePreset` / `pictureTuning` 提到 `DesktopPlayerPage`，`applyPictureProfile()`
  即时下发；`LaunchedEffect(player)` 中补一次，覆盖面板先改、内核后建的情况。
- `onTuningChanged` 触发 `PicturePreset.Custom` 且**不重建面板**（否则滑块被重置）。
- `PictureParamsState.unavailableReason` 固定 `None`（lavfi 不依赖 GPU），Anime4K 是否可用仍由
  面板内独立字段提示；`compareSupported = false` 保持。

### 2.2 时间标记（起点 / 终点）

- KV 键：`desktop.time_mark.<progressKey>.<st|et>`（与观看进度同源 key，跨会话保留）。
- `markTimeStart()`：限视频前半段，否则 Toast「请在视频前半段设置起点」；
  `markTimeEnd()`：限后半段，记录的 `et` 是**距片尾剩余秒数**（与站点 st/et 口径一致）。
- 播出时 `playStSeconds = maxOf(result.stSeconds, localSt)`、`playEtSeconds = maxOf(...)`，
  `startMs` 复用 `playStSeconds`，并同步传给 `introEvaluator.resetForEpisode(...)`。
- 控制条 5 个回调（单击设置/长按清除、重置）接入 `DesktopPlayerController`，操作后重开参数面板。

### 2.3 搜索弹幕 / 睡眠定时

- `onSearchDanmu`：关参数面板并打开 `DesktopDanmuSearchSheet`（`danmuSearchOpen`）；
  控制条 `onDanmuSearchClicked` / `LongClicked` 同入口。
- 睡眠定时：`SLEEP_TIMER_MINUTES = listOf(15, 30, 60, 90)` + 「本集播放完」「关闭定时」，
  状态 `sleepTimerEndAtMs` / `sleepTimerEndOfEpisode`；`LaunchedEffect(sleepTimerEndAtMs)` 每秒
  `ui.updateSleepTimerRemainingMs(...)` 驱动 `PlayerSleepTimerBadge`，到点 `pause()` + Toast；
  `endFileHolder.onEof` 内优先处理「本集播完」并阻止自动下一集。
  截止时间用文件级 `monotonicMs()`（`System.nanoTime()/1e6`，等价手机端 `SystemClock.elapsedRealtime()`），
  **不要**换回 `System.currentTimeMillis()`：墙钟被 NTP 校准 / 手动改时间会让定时提前或无限延后。
- `DesktopPlayerController` 是普通类，Composable 内局部函数通过 `controller.markTimeStart = { ... }`
  等函数指针注入（与既有 `controller.openParams` 同一模式）。

---

## 三、A2 / A3 长按菜单（收藏 / 搜相似）

- `DesktopSearchPage.DesktopSearchPartitionPage`（「全部」结果页）新增 `onSearchSimilar` 参数，
  卡片 `onLongClick = { vodMenu.show(video) }`，挂 `VodCardMenu(vodMenu, onSearchSimilar)`；
  宿主传入「退出分区页 + 打开搜索页 + 搜剧名」。注意 `VodCard.onLongClick` 签名是 `() -> Unit`，
  需捕获外层 `video`。
- `DesktopBrowsePage` 私有 `PartitionPage` 同样加 `onSearchSimilar` 与长按菜单，调用点按各自
  状态分别清空 `searchPartitionTarget` / `partitionTarget` 后 `searchController.search(keyword)`。
- 代码整理：三处（含主搜索页原有的一处）重复的 `rememberVodCardMenuState(...)` 样板抽成
  `DesktopVodCardMenu.kt` 的 `internal fun rememberDesktopVodCardMenu()`（收藏仓储用
  `DesktopGraph.collectRepository`），调用方只需 `val vodMenu = rememberDesktopVodCardMenu()`。

---

## 四、A5 配置中心页（`DesktopJarConfigPage.kt`）

- `onRetryPartition = { reload++ }`（原先空，虽当前 `PartitionState` 不会进 Error 态，防御未来）。
- `onCardLongClick = { video -> openItem(video.id) }`：配置项没有收藏/搜相似语义，长按与点击一致。
- `onLoadMore` / `onOpenContinue` 保持空并加注释：配置项一次性全量加载（`nextPage=2/maxPage=1`
  → `hasMore=false`），页面不显示继续观看行。

---

## 五、A6 追剧重绑翻页（`DesktopFollowingPage.kt`）

- 原 `beginRebindSearch` 写死 `hasMore = false`，界面「加载更多」根本不出现。
- 新增文件级 `REBIND_MAX_PAGE = 3` 与 `rebindHasMore(currentPage, pageCount)`：
  `currentPage >= 3` 返回 false；站点给了 `pagecount` 时按 `currentPage < pageCount` 收口，
  否则（0 = 未知）返回 true，由空回包判到底。口径对齐手机端 `FollowingViewModel`。
- 局部 `rebindPageCount` 记住命中搜索的 `movie.pagecount`；`loadMoreRebind()` 调用
  `client.search(source, keyword, nextPage)`，空回包即到底、结果 `distinctBy { id ?: name }` 去重、
  `rebindToken` 变化（关闭面板）丢弃在途回包；`loadMoreRebind = ::loadMoreRebind` 接入 UI。
- 坑：Composable 内局部函数不能前向引用，`rebindHasMore` 必须放文件级。

---

## 六、A4（跳过，勿重复排查）

`DetailHeroPoster` 的 `onBackdropPic` / `DetailContentScreen` 的 `onPosterPic` 不是「点击看大图」，
而是轮播切换时回传当前图片 URL 给宿主背幕；桌面端走 flat 版式、背幕由 `DetailHeroPoster` 自绘，
不消费该 URL，传空无可见影响。用户已确认跳过。

---

## 七、代码整理记录

- 新增 `desktop/.../page/DesktopVodCardMenu.kt`，替换 `DesktopBrowsePage`、`DesktopSearchPage`（2 处）
  的重复菜单状态代码；
- 清理两文件中因此不再使用的 import（`rememberVodCardMenuState`、`toVodInfo`，搜索页另删 `DesktopGraph`）；
- `DesktopMpvPlayer` 用 `import kotlin.math.abs` 替代 3 处全限定 `kotlin.math.abs(...)`；
- `DesktopPlayerPage` 睡眠定时选项抽成文件级 `SLEEP_TIMER_MINUTES`，`when` 改按 `indices` / 偏移判断；
- `TopBarFrostedChrome` 过时 KDoc（分割线）已更新。

---

## 八、验证

- `:desktop:compileKotlin` BUILD SUCCESSFUL；
- `:desktop:test`（A1–A6 落地时）21 个测试类 / 154 例，0 失败 0 错误 0 跳过；
- `:desktop:packageAppImage` 多次打包成功，产物 `desktop/build/compose/binaries/main/app/AVBox/`
  中 `ui-jvm-*.jar`、`desktop-*.jar` 均与 `app/AVBox.cfg` 的 `app.classpath` 一致；
- 历史产物自检（打包后）：`--selftest`、`--selftest-proxy ck`、`--selftest freeok` 均 exit=0。

打包注意：
- 打包前必须 `taskkill //F //IM AVBox.exe`，否则 `createDistributableImpl` 清理产物目录失败；
- 本仓库构建命令见 `AGENTS.md`「交付前必跑」与 `BUILD.local.md`（如存在）；
- 毛玻璃观感（模糊强度 `TOP_BAR_BLUR_SCALE`、淡出起点 `TOP_BAR_CHROME_HOLD_FRACTION`、着色
  `tintAlpha`）只能运行 exe 人工确认，无自动化断言。

## 九、未做 / 后续可选项

- B 类风格差异未改（桌面独有设置项硬编码中文、详情页「搜索」按钮行为与 app 不一致）；
- 播放器独立窗口 `DesktopPlayerWindow` 未挂 Toast 宿主；
- 正式安装包（`:desktop:packageExe`，需 `INNO_SETUP_HOME`）未打；
- 手机端 APK 已另构建签名至 `.temp/out/AVBox_signed.apk`（本次顶栏改动共享层，手机端同时生效）。
