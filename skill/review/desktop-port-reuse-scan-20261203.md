# 桌面端复用扫描报告（2026-12-03）

配套计划：`skill/review/desktop-port-plan-20261203.md`。本报告是 M2 的依据，**只读扫描**，未改任何生产代码。

## 一、口径

1. 扫描范围：`app/src/main/java/com/github/avbox/osc` 下 `bean`、`net`、`player/core`、`api`、`util`、
   `sourcedata`、`data`、`proxy` 八个包，共 206 个 `.kt`。
2. 第一层：按 `import` 前缀判定硬阻塞 —— `android.*`、`androidx.*`、`com.chaquo.*`、
   `com.tencent.mmkv`、`com.github.catvod.*`、`com.google.android.*`。
   `androidx.compose.runtime` / `ui.unit` / `ui.geometry` 视为软依赖（JVM 有对应产物）。
3. 第二层：传递闭包 —— 若文件 import 了被判定阻塞的项目内类，或同包内出现了阻塞类的类名，
   同样判为不可用。
4. **不含**：反射、全限定名（FQN）直接调用、资源/XML 引用。所以结果偏乐观，
   最终以 `:core:compileKotlin` 实际编译为准（见 §四）。

## 二、结果

| 包 | 文件总数 | 闭包后可用 | 代码行 |
|---|---|---|---|
| `bean` | 27 | **23** | 1524 |
| `util` | 67 | **20** | 1421 |
| `player/core` | 15 | **11** | 407 |
| `data` | 33 | **4** | 143 |
| `net` | 11 | **4** | 64 |
| `api` | 20 | **3** | 39 |
| `sourcedata` | 20 | **3** | 135 |
| `proxy` | 13 | **1** | 103 |
| 合计 | 206 | **69** | 3836 |

实际进 `:core` 的是 **68** 个（`util/CoilBridge.kt` 需要 Coil3 的 `NetworkFetcher`，桌面端图片加载另写，
已排除）。`bean` 与 `player/core` 的复用率最高（85% / 73%），`api` 与 `sourcedata` 最低（15%）。

> 注：本表是**门面之前**的口径。补上门面并修正闭包规则后，最终为 **79** 个进 `:core`，
> 详见 §七。本表保留以便对照"补门面到底带来了多少增量"。

## 三、可用清单（M2 第一批 68）

`bean`（23）：AbsJson、AbsSortJson、AbsSortXml、AbsXml、CastVideo、DanmuSearchResult、DownloadTask、
EpgInfo、FollowTmdbInfo、LiveChannelGroup、LiveChannelItem、LiveSettingGroup、LiveSettingItem、Movie、
MovieSort、SiteHealth、SourceBean、SourceSubtitle、SubtitleData、TmdbModels、TmdbPosterCache、VodInfo、VodStyle

`util`（19）：ApiLineSignal、EpisodeTitleCleaner、HeaderGuard、KVKeys、LocalAddress、MediaBadges、
RegexUtils、SearchKeywords、SearchVariants、SourceBodyCheck、SourceSearchKeywords、StringUtils、TimeAgo、
UnicodeReader、kv/KVKeySpec、kvcodec/KVDecoder、kvcodec/KVLog、net/HttpPolicy、update/UpdateModels

`player/core`（11）：CodecPreferences、DecodeDecision、DecodeKindRule、EffectCanvas、PlayState、
PlayerDecodeKind、RedrawPolicy、SlowOpenSignal、TrackInfo、TrackInfoBean、VideoCodecInfo

`data`（4）：CurrentSubscription、EpisodeMatcher、EpisodeTotals、FollowDays
（另有 FollowSiteInfo / FollowWatched / LineRuleStore / PlaybackPorts / SyncTombstones / WatchProgressIndex /
WatchProgressRules 直接阻塞点在协程以外，需单独看）

`net`（4）：ProxyHeaderPolicy、ProxyResponsePolicy、SearchSettings、SiteSearch

`api`（3）：BootGeneration、ConfigContentDiff、LoadEpoch

`sourcedata`（3）：SourceChannel、SourceRuntimeState、debug/DebugModels

`proxy`（1）：ProxyModels

## 四、实证（编译结果）

- `:core:compileKotlin` **BUILD SUCCESSFUL**（68 文件，JVM 21）。
- 首轮按"无 android import"直接搬的 90 个文件里有 21 个编译不过，根因都是引用了
  `AppLog` / `KV` / `AppGraph` / `TmdbImages` / `LanguageManager` —— 即传递闭包被漏掉的那批。
  修正包名推导后重扫，降到 69，再排除 `CoilBridge` 后通过。
- `:app:assembleDebug` 同时验证 **BUILD SUCCESSFUL**（4m27s），确认新增 `:core` 与条件 include 未破坏 APK 构建。

M2 第二批（补门面 + 补搬）的实证：

- 补搬 11 个：`bean/SourceDepot`、`data/{EpisodeMatcher,FollowSiteInfo,FollowWatched,LineRuleStore,SyncTombstones}`、
  `proxy/{ClashProfileParser,EngineApi,ProxyModels,SubscriptionFetcher}`、`sourcedata/SubtitleFilePicker`
  → `:core` 共 **83 个 kt**，`:core:compileKotlin` BUILD SUCCESSFUL。
- 撤回 2 个：`sourcedata/debug/{SourceHealthCache,SourceHealthModels}` —— 它们的 `redact()` 走
  `SourceDebugger` → `com.github.catvod.crawler`，为 2 个文件去拆业务结构不划算。
- `:core:test` **14 个用例全过**（KV 类型往返 / 原始串搬运 / Properties 写读 / 读上游无前缀格式 / 前缀枚举）。
- `:desktop` 依赖 `:core` 后 `packageAppImage` 成功，运行时读到了上游桌面版写在
  `~/.avbox/kv.properties` 的 `api_url`，证明门面不只是"编译能过"。

## 五、阻挡面（按引用文件数）

| 类 | 引用文件数 | 性质 | 解耦成本 |
|---|---|---|---|
| `util/AppLog` | **163** | `android.util.Log` 门面 | 低：抽 `LogSink` 接口，Android 写 logcat、桌面写文件 |
| `util/KV` | **68** | MMKV 封装 | 低：抽 `KeyValueStore` 接口，Android 用 MMKV、桌面用 Properties/JSON |
| `util/LanguageManager` | 21 | 读系统语言/地区 | 低：抽 `LocaleSource` |
| `data/AppGraph` | 19 | 全局依赖图（Android Context） | 中：桌面端另建 DI |
| `util/TmdbImages` | 8 | 图片 URL 拼装（含 Context?） | 低：可直接参数化 |
| `Media3` 相关 | 43 | 播放器 | 高：M5 用 mpv 重写 |

**预估已作废（2026-12-03 修正）**：`AppLog` + `KV` 合计覆盖 231 处引用，但"引用数"不等于
"可解锁文件数"。补齐全部门面后实测只从 **67 抬到 80**（+13），远不是 150。

原因：引用 `AppLog` 的文件绝大多数**同时** import `android.text` / `androidx.room3` / `android.content`，
门面只是"最后一个卡点"，不是"唯一卡点"。详细量化见 §七。

## 六、不打算搬的

| 包/类 | 原因 |
|---|---|
| `ui/`（172 文件） | 153 个直接依赖 Android，桌面端按页重写 |
| `player/` 除 `core` 外 | Media3 / Surface / 播放器服务 |
| `sourcedata/SourceHelper`、`SourceViewModel` | 依赖 Context、Room、协程调度器 |
| `data/*Dao`、`AppDataBase` | Room（Android 注解处理器） |
| `proxy/ProxyRuntime` 等 | 内嵌 mihomo 是 arm64 二进制，桌面需另取 x64 版（`EngineApi` 控制器客户端本身可搬，已搬） |
| `api/SpiderLoader`、`api/ApiConfig` | dex 加载 + catvod 类签名约束（见 `AGENTS.md` 红线） |
| `api/TmdbApi`、`data/*Repository` 等 20 个 | 挂在 `util/net/Http`（Android 网络栈包装）与 Room 上，符号级替换解不开 |

## 七、M2 收尾实测（2026-12-03）

### 7.1 门面齐全后到底能解锁多少

用闭包重算（把 `AppLog` / `KV` / `KVKeys` / `Probe` / `LanguageManager` / `AppLanguage` / `BuildConfig`
都视为 `:core` 已提供）：

| 指标 | 文件数 |
|---|---|
| 候选（bean / net / player-core / api / util / sourcedata / data / proxy） | 206 |
| 无门面时可用 | 67 |
| 门面齐全后可用 | **80（+13）** |
| 实际搬进 `:core` | **79**（`CoilBridge` 需 Coil3 `NetworkFetcher`，排除） |

`:core` 目录现有 83 个 kt = 79 业务 + 4 个门面实现（`AppLog` / `KV` / `KeyValueStore` / `kv/KVCodec`）。

### 7.2 符号级替换的天花板

把 Android API 按"可在纯 JVM 等价替换"逐个放开，重算可编译文件数：

| 假设已替换 | 可编译文件数 | 增量 |
|---|---|---|
| 基线 | 81 | — |
| `android.text.TextUtils` | 82 | +1 |
| + `android.util.Base64` | 82 | +0 |
| + `android.net.Uri` | 87 | +6 |
| + `Build` / `SystemClock` / `Log` | 89 | +8 |
| + `Environment` / `Handler` / `Looper` | 89 | +8（无新增） |

`TextUtils` 实际只用了三种方法：`isEmpty`(93)、`join`(2)、`equals`(1)，全是纯函数；
即便如此单独替换也只多解锁 1 个文件。

### 7.3 结论

**"搬文件进 `:core`" 在 89/206 ≈ 43% 见顶**。剩余阻挡是结构性依赖：

| 阻挡 | 文件数 | 性质 |
|---|---|---|
| `android.content.Context` | 15 | 资源 / 文件 / SharedPreferences |
| `androidx.room3.*` | 13 | DAO / Entity 注解 |
| `android.app.Activity` | 7 | 生命周期 |
| `com.github.catvod.crawler.*` | 10+ | jar 源加载器（第一版明确不支持 jar 源） |
| `androidx.media3.*` | 3+ | 播放器 |

所以 M3 起放弃"提升可搬文件数"这个目标，改为**写桌面自己的壳 + 只做必要适配**。

## 八、修订（2026-12-04）：本节结论只在"jvm-only"口径下成立

§7 的 89/206 天花板有个隐含前提：**目标模块是 `kotlin("jvm")`，被搬代码必须零 Android 依赖**。
换成 KMP 口径（commonMain + expect/actual）后这个天花板不成立 —— 上游正是这么做的：

- 上游桌面包里 `ui-jvm` 有 **627 个 `osc.ui.*` 类**，含 `CollectPage`/`HistoryPage`/`SettingsPage`
  等手机页面，说明 172 个 `osc/ui` 文件是可以整体共享的；
- 上游把 Android 依赖收进 **21 个 `osc.ui.platform` 接缝类**（`PlatformToast`/`PlatformWindow`/
  `PlatformText`/`PlatformImageRequest`/`PlatformBackHandler` 等），靠 `expect/actual` 分叉；
- 证据与模块结构见计划书 v2 §2.4。

所以"89 见顶"只是"用纯 JVM 替换 Android API"这条路的天花板，不是复用的天花板。
路线已改为 KMP 多模块拆分（计划书 v2 §四 S0~S4），本报告的扫描数据仍可作为
"哪些文件需要接缝、接缝落点在哪"的依据。
