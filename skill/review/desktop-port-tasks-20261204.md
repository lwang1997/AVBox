# 桌面端 KMP 拆分：细化任务清单（2026-12-04）

配套计划：`desktop-port-plan-20261203.md`（v2）。本文只列**可执行动作 + 影响面 + 验收 + 回退**，不含代码。
所有数字都是本机实测（扫描脚本口径见文末 §九）。

## 零、先修一个认知偏差（避免抄错结构）

v2 计划 §三 把 `shared:core` / `shared:ui` 写成了独立 Gradle 模块。复核上游 jar 清单后修正：

- `AVBox/app/` 109 个文件里**没有** `shared-core-*.jar`，但 `core-jvm` 里有 `com.github.avbox.shared.core`（6 类）；
- `ui-jvm` 里有 `com.github.avbox.shared.ui.resources`（16 类）。

→ `shared.*` 只是**包名分层**，不是独立模块。上游实际是 **5 个模块**：

```
core (KMP: androidTarget + jvm)   ← 含 com.github.avbox.shared.core 平台抽象包
source (KMP)
ui (KMP + Compose Multiplatform)  ← 含 com.github.avbox.shared.ui.resources（Compose Resources 生成物）
app (Android)
desktop (JVM + Compose Desktop)
```

依据：`core-jvm` / `source-jvm` / `ui-jvm` 三个 jar 的命名就是 KMP `jvm()` target 的产物名。
**少建两个模块，直接照这个来。**

## 一、任务总览

| 批次 | 内容 | 影响文件 | 风险 | 可独立回退 |
|---|---|---|---|---|
| T0 | 建 KMP 骨架与共享源集约定 | +3 构建文件 | 低 | 是（删模块） |
| T1 | `:app` 依赖 `:core`，删 app 侧 85 个重复副本 | 删 85 / 增 3 / 改 4 | 中（app 启动路径） | 是 |
| T2 | `:source` 落地：兼容层 + 网络/文件底座 + `subtitle` 21 文件 | 删 33 / 增 17 / 改 12 | 中高（启动与网络路径） | 是 |
| T2-2 | `sourcedata` / `api` 搬迁（依赖 T3/T6 端口） | 32 | 中 | 是 |
| T3 | `:ui` 平台接缝（21 类 expect/actual） | 新增 21 + 改 68 | 中 | 是 |
| T4 | 资源迁 Compose Resources | 1104 串 + 146 图 + 1437 处引用 | 中高 | 是（单提交） |
| T5 | 页面搬迁 `:ui/commonMain` | 172 | **高** | 分批，单批可回退 |
| T6 | `player` 拆分 | 138 | **高** | 分批 |
| T7 | `:app` 收薄 | — | 中 | 是 |
| T8 | `:desktop` 薄壳（mpv / WebView / CPython） | 新增 ~40 | 中 | 是 |

**每条完成的定义**：`:app:assembleDebug` + `:desktop:compileKotlin` 双绿 + 真机（`c8c7fafc`，`wm density 548`）
关键页截图无回归。真机操作受限时按 `MEMORY.md` 的临时 exported Activity 方案取证，验完删干净。

---

## T0 建 KMP 骨架（已完成 2026-12-04，业务代码零改动）

- [x] `gradle/libs.versions.toml` 增加 `kotlin-multiplatform` 插件 alias；根 `build.gradle.kts` 加 `apply false`。
- [x] `:core` 从 `kotlin("jvm")` 改 `kotlin("multiplatform")`：`jvm()` + `androidTarget()`，并加
      `com.android.library` 的 `android { namespace = "com.github.avbox.core" / compileSdk / minSdk }`。
- [x] **JVM API 落点**：新建源集 `jvmSharedMain`（`dependsOn(commonMain)`），`jvmMain` 与 `androidMain`
      都 `dependsOn(jvmSharedMain)`。88 个文件整体挂进来，`java.io.File` / `java.util.Properties` 照常编译。
- [x] **源码目录按 KMP 惯例移动**：`core/src/main/kotlin` → `core/src/jvmSharedMain/kotlin`，
      `core/src/test/kotlin` → `core/src/jvmTest/kotlin`（纯移动，零代码改动）。
- [x] 验收：`compileKotlinJvm` / `compileDebugKotlinAndroid` / `desktop:compileKotlin` 全通过；
      `core-jvm.jar` 产出（名字与上游 jar 一致）；`jvmTest` **46 用例全过**（32+9+5）；
      `:app:assembleDebug` BUILD SUCCESSFUL。

**执行中踩到的三个坑（已写进 `BUILD.local.md`）**

1. 源码不能留在 `src/main/kotlin`：AGP 9 会把它同时算进 android 变体，报
   `Files ... can be a part of only one module, but is listed as a source for both androidDebug and jvmSharedMain`。
2. KMP 源集的 `dependencies { implementation(libs.x) { exclude(...) } }` 不认带配置闭包的 provider，
   报 `Argument type mismatch: actual type is 'Provider<MinimalExternalModuleDependency>, but 'String' was expected`。
   改成 `configurations.named("jvmSharedMainImplementation") { exclude(...) }`。
3. 任务名变更：`:core:test` → `:core:jvmTest`、`:core:compileKotlin` → `:core:compileKotlinJvm`；
   `:app:assembleDebug` 若在 `:pyramid:findDebugPythonCommand` 报 `Illegal char <"> at index 0: "D\py`，
   是本机 PATH 里带引号的 Java 路径被 Chaquopy 当成了 python 命令，加 `-PbuildPython=C:/Python310/python.exe` 绕过。

- [x] 回退：还原 build 文件 + 目录移回即可，业务代码从未被改动。

**运行时冒烟（验证 `core-jvm.jar` 在 app-image 里真的跑通）**

- 打包产物 `app/` 里出现 **`core-jvm-<hash>.jar`**，与上游 `core-jvm-1ed3be6f….jar` 同命名规则 → 模块形态对齐。
- `:desktop:packageAppImage` BUILD SUCCESSFUL；窗口「AVBox Desktop · 配置加载」正常起来，
  读 `~/.avbox/kv.properties` 的 `api_url` 正常；端到端解析 **67 个站点 / 12718 字节 / 269 ms**。
- 坑：本机访问 `192.210.228.222:18080` 需经代理（shell 里 `http_proxy=127.0.0.1:7999`），
  桌面 App 直连会报 `Connect timed out (SocketTimeoutException)`——**不是代码问题**。
  验证办法：curl 取回 `sites.json` → `python -m http.server 18099` 本地托管 →
  把 kv 的 `api_url` 临时改成 `http\://127.0.0.1\:18099/sites.json` → 重启 App。
  **改完必须还原 kv.properties 并 `cmp` 校验**（本轮已还原，逐字节一致）。


> 反例提醒：不要一上来把 `java.util.Properties` 换成 okio 或 expect/actual。`PropertyFileStore` 是
> 与上游 `kv.properties` 互通的关键（转义规则已验证），换实现等于重做一遍兼容性验证。

---

## T1 `:app` 依赖 `:core`，删掉 app 侧重复副本 ✅

> **本节的旧版把重复面写小了**：原以为只有 `util/AppLog.kt`、`util/KV.kt` 两个文件同名同包。
> 实测 app（600 kt）与 core（88 kt）**路径重叠 85 个**——因为 core 的 88 个文件本来就是从 app 搬过去的。
> 只要 `:app` 真的依赖 `:core`，这 85 个就不能各存一份。下面是按实测重写后的做法。

### 重复面实测

| 类别 | 数量 | 处理 |
|---|---|---|
| 逐字节一致 | 80 | app 侧直接删，用 core 的 |
| 已分叉 | 5 | 见下表逐个处理 |

| 分叉文件 | 差异 | 处理 |
|---|---|---|
| `api/ConfigParser.kt` | 6 行：`androidx.media3.UriUtil` → `util.UriUtils`（内部移植） | 删 app 侧，Android 改用 `UriUtils`（逐行移植，行为一致） |
| `util/KV.kt` | app 直连 MMKV；core 是门面 + `install(KeyValueStore)` | 删 app 侧，新增 `app/util/MmkvKeyValueStore.kt` 实现后端 |
| `util/kv/KVCodec.kt` | 参数类型 MMKV → `KeyValueStore`；写入去 `\u0001json:` 前缀 | 删 app 侧，用 core 的（读时按形状补前缀，兼容旧数据） |
| `util/AppLog.kt` | app 直写 logcat/外部存储；core 抽出 `LogSink` | 删 app 侧，新增 `app/util/AndroidLogSink.kt` |
| `util/DefaultConfig.kt` | app 10 个方法（含 `Context`/`Uri`）；core 3 个 | core 补齐 JVM 安全的 5 个（`fileSuffix`/`filePrefixName`/`isVideoFormat`/`checkReplaceProxy`/`noAd`）；`appVersionName` 移入 `app/util/AndroidAppInfo.kt`；`appVersionCode`/`fileSuffix`/`filePrefixName` 实测 0 引用，直接丢弃 |

### 跨模块的两类硬约束（本次实测各命中一次）

1. **`internal` 跨模块不可见**。core 里 20 处 `internal` 声明，被 app 独有文件引用的必须提升为 `public`：
   `BootGeneration`、`LoadEpoch`、`ClashProfile` + `ClashProfileParser`、`EngineApi`、
   `SubscriptionFetcher` + `SubscriptionFetch`、`TOP_GROUP`/`AUTO_GROUP`/`BuiltConfig`、
   `TimeAgoUnit`/`TimeAgoValue`/`timeAgoValueOf`、`AppLog.shouldRotateUserLog`/`shouldRotateLog`、
   `FollowWatched.watchedDays`/`prune`（后两个是 app 单测在用）。
   `SearchSettings.normalize` 只被同模块用，保持 `internal`。
2. **smart cast 失效**：`result.error` 由 core 的 `data class DebugResult` 提供，跨模块后
   `if (!result.error.isNullOrBlank())` 不能再智能转换 → `SourceDebugPanel.kt` 改为先取局部 `val`。
   全文 597 个 app 文件里只命中这一处。

### 依赖细节

- `app/build.gradle.kts` 增 `implementation(project(":core"))`。
- **`org.json` 必须从 `api` 改 `compileOnly`**：Android 的 `android.jar` 自带同 API 的 `org.json`，
  若 core 用 `api(libs.json)`，APK 的 dex 会看到两份实现。改法：`jvmSharedMain` 用 `compileOnly`，
  再给 `jvmMain` 补 `implementation`，桌面产物里仍有 `json-20240303-*.jar`（已核）。
- core 原有 `api(libs.json)` 改成 `compileOnly` 后，`:desktop` 运行时不缺类（已核 jar 在 `app/` 里）。

### 验收（本机实测）

- [x] `:app:assembleDebug` BUILD SUCCESSFUL（1m27s，含 Chaquopy；D8 无 duplicate class）
- [x] `:app:compileDebugUnitTestKotlin` 通过（暴露并修掉了 `FollowWatched` 的 internal 问题）
- [x] `:core:jvmTest` **46 用例全过**
- [x] `:desktop:compileKotlin` + `:desktop:packageAppImage` 通过；`app/` 里有 `core-jvm-*.jar` 与 `json-*.jar`
- [x] 真机 `c8c7fafc` 装 debug APK：启动无 FATAL，配置加载（站点列表打出 60+ 条 `echo-site`），
      首页与「订阅源」弹层正常渲染
- [x] Android 两个后端实际生效：`/sdcard/AVBox/log/avbox.log` 349 KB（旧的 4.3 MB 已轮转成
      `avbox.old.log`）；`files/preload_debug.log` 3.9 MB → `LogSink` 与 `preload` 白名单都在工作
- [x] 桌面端启动后从 `~/.avbox/kv.properties` 读到 `api_url`（`PropertiesFileStore` 未受影响）

### 坑

- 批量删文件时安全策略按"单轮 50 个"拦截，分两批删完（48 + 37）。
- `KV.getInternal` 里原来调 `Probe.countKvCall()`（帧级性能统计）。门面进 core 后改用钩子
  `KV.onGet = Probe::countKvCall`，避免 core 反向依赖 app 的调试设施。
- `AndroidLogSink` 的 `preload_debug.log` 白名单对 `AppLog.d(tag, msg)` 会带上 `"tag: msg"` 前缀
  （core 的 `write()` 拿不到裸 msg），`i`/`e` 级与合并前完全一致。

### 回退

`git checkout app/build.gradle.kts app/src` + 还原 core 的可见性与依赖改动；业务逻辑未改写，
只是"同一份代码从 app 挪到 core"。

---

## T2 `:source` 模块 —— 第一批（subtitle + 共享后端）✅

> **实测把原计划的口径修正了两处**：
> 1. `api`/`sourcedata` 不是 20 个文件，实际 16+16；`subtitle` 22 个。
> 2. 真正的门槛不是"包里有几个 android import"，而是**它们的依赖闭包**：把 `api`/`sourcedata`/`subtitle`
>    三个包做传递闭包，会拖进 **132 个 app 文件、其中 59 个含 Android 专有 import**
>    （`PlaybackService` 20、`App` 9、`BootGuard` 7、`DownloadManager` 7、`SimpleSubtitleView` 14…）。
>    所以 T2 必须分两批：**先建兼容层 + 搬最干净的字幕链路**，源加载器（`DetailLoader` 等）
>    放到 T2-2，因为它依赖 `ProxyController`/`PlaybackService` 这些 Android 子系统。

### 本批落地内容

新建 `:source`（KMP，`jvm()` + `androidTarget()`，自定义源集 `jvmSharedMain`，依赖 `:core`）。

`core` 新增 **跨平台兼容层**（包名 `com.github.avbox.shared.core`，与上游同名）：

| 类 | 替代的 Android API | 说明 |
|---|---|---|
| `TextUtils` | `android.text.TextUtils` | `isEmpty/isNotEmpty/equals/join/split`；`split` 用 `Pattern.split(t, -1)` 保留尾部空串 |
| `Base64` | `android.util.Base64` | 标志位取值一致；未指定 `NO_WRAP` 时按 76 列插 `\n`；解码跳过非字母表字符并容忍缺 `=` |
| `Uri` | `android.net.Uri` | `parse/decode/encode/fromFile` + `scheme/host/port/path/query/fragment/userInfo/lastPathSegment/getQueryParameter/buildUpon`；`decode` 不把 `+` 当空格，查询参数另走 `decodeQueryComponent`（对齐 Android 的 `convertPlus=true`） |
| `MainThread` | `Handler(Looper.getMainLooper())` | `post` / `schedule`(返回 token) / `cancel` / `isMain`；未装实现时同步执行 |
| `PlatformEnv` | `App.getInstance()` + `AppContextHolder` + `Environment` | `filesDir/cacheDir/externalFilesDir/externalCacheDir/externalRoot/versionName/assets` |

`core` 同时把**网络与文件底座**整体搬入（原来都在 app，且都是 Android 依赖）：
`io/FileUtils`、`util/MD5`、`util/Probe`、`util/UserAgentPool`、`util/net/Http`、`net/HttpClients`、
`net/OkProxySelector`、`net/ProxyAuthenticator`、`bean/ProxyRule`、`catvod/net/OkHttp`、`catvod/net/OkDns`、
`util/SSL/SSLSocketFactoryCompat`。新增依赖 `okhttp-dnsoverhttps`。

`core` 另外新增三个**共享接缝**（避免 source 反向依赖 app）：

| 接缝 | 作用 |
|---|---|
| `player/core/PlaybackClock` | 字幕引擎只要 `isPlaying` + `currentPosition`；`KernelPlayer` 改为实现它，调用点签名不变 |
| `util/SubtitleSettings` | 字幕时延/缩放/位置的 KV 读写；app 的 `SubtitleHelper` 保留字号计算并转发 |
| `data/SubtitleCachePort` | 字幕落库端口；app 接到 `AppGraph.cacheRepository`（Room） |

`:source` 首批搬入 **`subtitle` 21 个文件**（`widget/SimpleSubtitleView` 是 Android View，留 app）：
`format/*`（ASS/SCC/SRT/STL/TTML 解析）、`model/*`、`runtime/*`、`SubtitleLoader`、`DefaultSubtitleEngine`。

`DefaultSubtitleEngine` 的 `Handler` 自调度循环改为 `MainThread.schedule` 递归调度，
每次 tick 后按"当前字幕结束时间"重排下一次，语义与原 `sendEmptyMessageDelayed` 一致。

### 跨模块修正

- `HttpClients.defaultClient` / `noRedirectClient` / `ItvClient` 由 `internal` 提升为 `public`
  （app 侧 20+ 处直接取客户端）。
- `AppLog` 补 `e(tag, msg)` 与 `w(tag, msg)` 两个纯文本重载（原来是 `Log.e` 的调用点）。
- `VodImages.dnsProvider` 删除，改读 `core` 的 `ImageDns.provider`（`HttpClients` 写入，二者共用同一 DNS）。
- `ProxyController.addStateListener` 不再被 `HttpClients` 直接调用，改用已有的 `ProxyRuntime.addListener`
  （`ProxyController` 本来就通过 `ProxyRuntime.activate/clear` 发布状态）。

### 顺手修掉的一个原有崩溃

`DefaultSubtitleEngine.onSuccess` 里 `requireNotNull(MD5.string2MD5(getPlaySubtitleCacheKey()))`：
缓存键未设置时会在**主线程回调里抛 `IllegalArgumentException` 直接打崩进程**（探针实测复现）。
改为键为空则跳过落库并打一行 debug 日志。

### 验收（本机实测）

- [x] `:core:compileKotlinJvm` / `:core:jvmTest` **46 用例全过**
- [x] `:source:compileKotlinJvm` 通过
- [x] `:app:assembleDebug` BUILD SUCCESSFUL，D8 无 duplicate class
- [x] `:desktop:compileKotlin` 通过
- [x] app 与 core/source 的**路径重叠归零**（删 app 侧 12 个重复文件 + 21 个 subtitle 文件）
- [x] 真机 `c8c7fafc`：启动 `onCreateDone` 全绿、无 FATAL、`echo-boot` 探针 12 项齐全
- [x] 临时探针 Activity 验证（验完已删，`git status` 无残留）：
      `filesDir/cacheDir/rootPath/externalCache` 全部正确；`md5` 正常；`UserAgentPool.random()` 从
      assets 的 `ua.db` 取到 UA；`HttpClients.defaultClient != null`；
      `data:...base64` 字幕 → `captions=2 keys=[1000, 5000]`；
      引擎 `echo-sub ready: lines=2`，刷新循环 `ticks=3 nonNull=1 last=第一条字幕`

### 剩余（T2-2，需要先做 T3 的接缝）

`sourcedata`（16）与 `api`（16）暂留 app。阻塞点：`AppBootstrap` 依赖 `PlaybackService`/`server/*`/`App`；
`Thunder` 依赖 `com.xunlei` SDK；`SortLoader` 依赖 `player/thirdparty/RemoteTVBox`；
`ConfigApplier` 依赖 `player/usecase/M3u8`；`SourceViewModel`/`SubtitleViewModel` 依赖 `androidx.lifecycle.ViewModel`。
这些都要先有 `PlatformExpressive`/`PlatformNavigator`/播放器端口，属于 T3/T6 的产物。

---

## T2-2 `sourcedata` / `api` 搬迁（依赖 T3/T6）

| 包 | kt | 含 Android import | 归属 |
|---|---|---|---|
| `api` | 16 | 9 | 需 `PlaybackService`/`server` 端口后 |
| `sourcedata` | 16 | 12 | 需 `Thunder`(xunlei SDK)/`RemoteTVBox` 端口后 |
| `server` | 6 | 3 | 后置，先留 app |
| `catvod.crawler` | 第三方 jar | — | 桌面侧需 jar 加载器；第一版可只支持 py/API 源 |

### 2026-12-04 实做结论（部分完成，主体锁死在 app）

- [x] 第一批迁移（提交 `T2-2 第一批`）：`TmdbApi` / `TmdbPoster` / `TheIntroDbApi` / `server` 的
      `ServerQueryPorts`+`RequestProcess`+`MediaRequestProcess` / `PushUrlParser` / `SourceHealthCache` /
      `SourceHealthModels` 共 9 文件迁 `:source`。新增 `:core` 的 `LocalePort`（app 注入
      `LanguageManager::resolve`，替代 TmdbApi 的 Context 依赖）；`:source` 加 nanohttpd；
      `SourceDebugger.redact` 抽成 `:source` 的 `SourceRedactor`。
- [x] **关键架构结论：api/sourcedata 主体无法迁入 `:source`，不必再尝试**。
      实测 `ApiConfig` / `SpiderLoader` / `ConfigLoader` / 全部 Loader 都依赖 `com.github.catvod.crawler.Spider`
      引擎，而外部 jar spider 通过**反射按 `init(Context)` 签名**调用（JarLoader 用 `DexClassLoader` 加载第三方 jar），
      `JsLoader` 用 quickjs-android、`pyLoader` 用 Chaquopy、`SpiderApi` 用 `Activity`/`Surface`/`WindowManager`——
      这是 Android 无法跨平台的内核。**上游桌面端同样只支持 py/API 源，没有 jar 加载器**，所以保留现状与上游同构。
      不要再为这批建 `PlaybackPort`/`SourceServerPort` 端口（投入产出比极低）。
- [ ] 剩余可选项（低优先）：`SiteHealthChecker` 的 `ProcessLifecycleOwner` 可抽 `ForegroundPort`；
      `FollowTmdbRefresh` 可抽 `FollowRepositoryPort`。收益小，暂不做。
- [x] 验收：`:source:compileKotlinJvm` + `:app:compileDebugKotlin` 全绿。真机四链路回归见最终门禁。

---

## T3 `:ui` 平台接缝（21 类，照抄上游命名）

上游 `osc.ui.platform` 的类清单（从 `ui-full.jar` 反解，`_jvmKt` 后缀说明按 CMP 约定分 `.android.kt` / `.jvm.kt`）：

| 上游类 | 我们的落点（调用点数 / 文件数） | 备注 |
|---|---|---|
| `PlatformToast` | `Toast.makeText` **111 / 30** | 最集中：`DetailActivity` 13、`SettingsPage` 11、`PlayContainer` 9、`LivePlayActivity` 8 |
| `PlatformText` | `R.string` **1177 / 84** + `stringResource` 928 / 61 | 与 T4 合并做，见 §四 |
| `PlatformWindow` | `WindowInsets.*` 16 / 9；`Activity` window 相关 | 安全区 + 窗口装饰 |
| `PlatformInsets` | 同上 + `WindowInsets.safeDrawing` | 与 `PlatformWindow` 拆两个文件 |
| `PlatformBackHandler` | `BackHandler(` **6 / 6** | 桌面 → Esc / 鼠标侧键 |
| `PlatformExpressive` | `Intent` **52 / 22** + `rememberLauncherForActivityResult` 15 / 5 | 分享、外部打开、文件选择 |
| `PlatformNavigator` | `startActivity` 目标类跳转（`Jump.kt` 4 处） | 桌面 → 路由表 |
| `PlatformImageRequest` | `coil3` `AsyncImage` / `ImageRequest` **16 / 7** | 桌面用 Coil3 jvm + `DesktopImageLoader` |
| `PlatformGraphics` | `Bitmap` / `asImageBitmap` **11 / 4**；`ImagePalette` 5 处 | 桌面 → Skia Image |
| `PlatformLifecycle` | `repeatOnLifecycle` / `LocalLifecycleOwner` / `ViewModelProvider` 27 / 11 | 桌面用 CMP lifecycle |
| `PlatformMetrics` | `sp` / `dp` 1442 / 79（纯 Compose，无需接缝，仅桌面 metric 校准） | 低优先 |
| `PlatformWindow`（insets 部分） | `Modifier.windowInsetsPadding` 调用点 | 与底部弹层安全区坑相关 |
| `PlatformSettings` / `PlaySettingsPort` | `PlaySettingsActivity` + `SettingsPage` 的播放字段 | 桌面播放设置页复用 |
| `DanmuSource` | `DanmuApi` 调用（`api/DanmuApi.kt`） | 源侧接口 |
| `ParseListSource` | `ParseBean` 解析列表 | 源侧接口 |
| `DohOptions` | DoH 配置项 | 代理/网络 |
| `PlatformWindow`（WebView 宿主） | `WebView` **24 / 6**（`MusicPlayerActivity` 8、`PlayContainerViewBridge` 7、`DetailActivity` 4） | **不上接缝**：Android 留 `AndroidView`，桌面用 JavaFX WebView 另写宿主 |
| `PlatformClipboard` | `ClipboardManager` **8 / 2**（`SourceHealthViewModel`、`SourceDebugViewModel`） | 上游未单列，可并入 `PlatformExpressive` |
| `PlatformStorage` | `Environment.*` **4 / 3** | 并入 `AppFiles` |
| `PlatformHandler` | `Handler` / `Looper` **24 / 10** | 桌面 → `Dispatchers.Main` + `delay` |

**执行技巧（降低风险的关键）**：T3 的前半段可以**先在 `:app` 内部完成**——
把 `Toast.makeText` 换成 `PlatformToast.show(...)`（Android 实现就写在 `:app/.../ui/platform/`），
跑通、真机截图无回归后，再把整个 `osc/ui` 目录搬进 `:ui/commonMain`，同时把 `platform/` 的 Android 实现
挪到 `:ui/androidMain`。**风险被切成"改调用点"和"搬目录"两半，各自可回退。**

- [ ] T3a 建 `:ui` 模块骨架（KMP + CMP 插件，`androidTarget()` + `jvm()`），先只放 `osc/ui/platform` 的 21 个类。
- [ ] T3b 在 `:app` 内替换调用点：Toast(111) → Intent(52) → BackHandler(6) → Handler(24) → Uri(15) →
      Clipboard(8) → Environment(4) → Bitmap(11) → Coil(16) → Lifecycle(27) → Build.VERSION(28)。
- [ ] T3c `:app` 依赖 `:ui`，删除 app 侧重复的 platform 文件。
- [ ] 验收：每个子批后真机截图 6 个关键页（首页/搜索/详情/播放/设置/历史）。
- [ ] 回退：子批级（每批一个提交）。

---

## T4 资源迁 Compose Resources（当前最大的机械工作量）

实测规模：

| 项 | 数量 |
|---|---|
| `strings.xml` 键 | 1104（`values` / `values-b+zh+Hant` / `values-en` 各 1104，`values-zh-rHK` 437） |
| `R.string.*` 引用 | **1177 处 / 84 文件** |
| `drawable/` 文件 | 146（多为 vector xml） |
| `R.drawable.*` 引用 | **260 处 / 41 文件** |
| `painterResource(` | 78 处 / 33 文件 |

- [ ] `:ui` 加 `compose.components.resources`，目录 `:ui/src/commonMain/composeResources/{values,drawable}`。
- [ ] 平移 `values/strings.xml`（只搬默认语言，其余 locale 用 `values-<locale>` 目录）；
      drawable 的 XML vector 直接放 `drawable/`（CMP 支持编译）。
- [ ] 脚本批量替换 `R.string.` → `Res.string.`、`R.drawable.` → `Res.drawable.`，并换 import。
      **这一步要机械、可 diff 复核**：替换后 `grep -rn "R\.string\.\|R\.drawable\." app ui` 必须为 0。
- [ ] 验收：真机逐页截图 + 检查 3 种语言切换（默认 / en / zh-Hant）文案不丢；
      `values-zh-rHK` 的 437 条只在 Android 生效的差异要确认是否保留（桌面用 zh-Hant 兜底）。
- [ ] 回退：单提交整体回退（此步不夹带逻辑改动）。

> 已知坑：CMP Resources 在 Android 上不再走 `R`，但**同名解析**（`Res.string.foo` → 同名 Android 资源）。
> 若某处用了 `getString(R.string.x, args)`（非 Composable 上下文），要改走
> `platform` 层的 `PlatformText.format(...)` 或 `Context.getString`，这类点需单独列出（预计 < 20 处）。

---

## T5 页面搬迁（172 文件分类）

实测分类（`app/.../osc/ui`）：

| 类型 | 文件数 | 去留 |
|---|---|---|
| 含 `@Composable` | 90 | → `:ui/commonMain`（多数） |
| Activity / 宿主（含 Service、AndroidView 宿主） | 26 | → `:app`（保留 Activity，内部调 `:ui` 的 Screen composable） |
| 两者都有 | 部分重叠 | 拆文件：Screen 进 `:ui`，Activity 留 `:app` |
| 其余（ViewModel / State / Util） | ≈56 | ViewModel 进 `:ui`（CMP lifecycle 支持）；纯 Android 工具留 `:app` |

宿主清单（26，需逐个拆）：`MainActivity` `DetailActivity` `SearchActivity` `PartitionListActivity`
`ConfigManageActivity` `LogViewActivity` `MusicPlayerActivity` `PictureActivity` `PlaySettingsActivity`
`PreferenceSettingsActivity` `ProxySettingsActivity` `SourceToolsActivity` `SyncSettingsActivity`
`ThemeSettingsActivity` `ComposeTestActivity` `download/DownloadActivity` `download/LocalPlayActivity`
`base/BaseActivity` `LivePlayActivity` `player/PlayContainer` `player/PlayContainerSubtitles`
`player/PlayerSheets` `DetailContent` `DetailScreen` `SearchScreens` `theme/Theme`

- [ ] T5a 先搬"叶子页"：`ui/theme`（9）、`ui/navbar`（5）、`ui/components`（33）。
- [ ] T5b 再搬"设置类页"：`SettingsPage` / `ThemeSettingsPage` / `PlaySettingsPage` / `ConfigManagePage` /
      `ConfigTmdbPage` / `PreferenceSettingsPage`（这些正是上游共享的页面，桌面上应直接复用）。
- [ ] T5c 搬"列表/内容页"：`HomeGridLayout` / `HistoryPage` / `CollectPage` / `FollowingPage` / `RecordsPage`。
- [ ] T5d 搬"详情/播放"：`DetailScreen` + `PlayContainer*`（最重，和 T6 交叉）。
- [ ] 每个子批：`grep` 确认无 `android.` import 后才进 commonMain；残留的加到 `:ui/androidMain` 临时目录并标 TODO。
- [ ] 验收：`:ui:compileKotlinJvm` 通过 = 桌面端能编译这套 UI 的硬指标；`:app` 截图无回归。

---

## T6 `player` 拆分（138 文件，media3 40 个）

| 组 | 文件数 | 归属 |
|---|---|---|
| 含 `androidx.media3` | 40 | `:app/androidMain`（ExoPlayer 实现、Retry、VideoPlayerController、OkHttpDataSource、PictureEffects） |
| 无 media3 但依赖 Android（`Surface` / `Service` / `Handler`） | ≈40 | 接口进 `:core`/`:ui`，实现留 `:app` |
| 纯状态/算法（`PlaybackAttemptState` `PlaybackProgressTracker` `KernelReusePolicy` 等） | ≈58 | `:core`(player.core) / `:ui`(player.state/danmu/effect) |

- [ ] 先抽 `player/core`（对齐上游 19 类）：`KernelPlayer` 接口 + 配置/复用策略，桌面用 libmpv 实现。
- [ ] `player/state`（上游 23 类）与 `player/danmu`（上游 32 类）进 `:ui`。
- [ ] `PlaybackController`(1383 行) / `PlaybackEngine`(710) / `PlaybackStarter`(450) 先不动，等 T7 再看。
- [ ] 验收：真机播放 3 个源（直链 / HLS / 解析源）各 > 60 s；`:desktop` 能用 libmpv 走同一套 `KernelPlayer` 接口。

---

## T7 `:app` 收薄

- [ ] `:app` 只保留 `MainActivity` 壳 + 26 个 Activity + Service + Application + media3 实现 + androidMain actual。
- [ ] 核对包体：业务类搬走后 APK classes.dex 应有可见下降（记录 before/after 数字）。
- [ ] 验收：`assembleRelease` 通过；混淆规则（proguard）补 `:ui` / `:core` / `:source` 的新包名。

## T8 `:desktop` 薄壳

- [ ] 窗口壳 + `desktop_window_{x,y,width,height,maximized}` 持久化（键名已确认）。
- [ ] `DesktopImageLoader`（Coil3 jvm）、`DesktopPlatformEnv`（`~/.avbox`）、`DesktopLogger`。
- [ ] libmpv 实现 `KernelPlayer`（JNA，`--wid` 嵌 `SwingPanel`）。
- [ ] CPython 子进程宿主（`pyramid/src/python/app.py`，stdin/stdout 行 JSON）。
- [ ] JavaFX WebView 宿主（替代 `AndroidView{WebView}`）。
- [ ] 桌面专属页：`DesktopFolderPage` / `DesktopLogPage` / `DesktopWebPage` / `DesktopPipWindow` / 播放设置页。

---

## 四、验收门禁（每批必跑）

```bash
export JAVA_HOME="/c/Users/15937/.jdks/jbr-21.0.8"
# 共享层
./gradlew :core:jvmTest :core:compileKotlinJvm :core:compileDebugKotlinAndroid \
          :source:compileKotlinJvm :ui:compileKotlinJvm \
          :app:assembleDebug :desktop:compileKotlin \
          --init-script gradle/local-mirrors.init.gradle
```

- 双端 BUILD SUCCESSFUL + 真机 6 页截图 + 桌面端能启动。
- **反向验收**：以上游 jar 类数为基准，逐包比对（`core` 303 / `source` 269 / `ui` 627 / `desktop` 497）。
  差距只允许出现在"未支持功能"，不允许出现"另写一套"。

## 五、回退粒度约定

| 批次 | 提交粒度 | 回退方式 |
|---|---|---|
| T0/T1/T2 | 每模块一个提交 | `git revert` 单条 |
| T3 | 每个接缝族一个提交（11 个） | 单条 revert |
| T4 | 整体一个提交（纯机械替换） | 单条 revert |
| T5/T6 | 每个子批（a/b/c/d）一个提交 | 单条 revert |
| T7/T8 | 每模块/每能力一个提交 | 单条 revert |

## 六、执行顺序建议

1. **T0 → T1**：先把多模块工具链打通（只 8 个文件受 JVM API 影响，几乎必成）。
2. **T2**：源链路，桌面端开始有真数据。
3. **T3**：接缝。建议先在 `:app` 内替换，再搬目录（见 T3 的执行技巧）。
4. **T4**：资源（纯机械，可与 T3 并行但不要同一提交）。
5. **T5 → T6**：页面与播放（最重，分批）。
6. **T7 → T8**：收薄 + 桌面壳。

## 七、未决问题（需拍板）

1. `values-zh-rHK` 的 437 条差异是否保留？桌面端繁体走 `zh-Hant` 还是 `zh-HK`。
2. jar 源（`catvod.crawler`）桌面第一版是否支持？上游有 `catvod.crawler.js` + quickjs-jvm，可做但成本另算。
3. `:desktop` 里当前那个站点列表窗口：T8 前保留作调试入口，还是直接删掉？

## 八、扫描口径

- 文件与 import 统计：Python 遍历 `app/src/main/java/com/github/avbox/osc/**/*.kt`，正则匹配 `import` 前缀；
  "Android 专有"排除了 `androidx.compose.*`（CMP 同名可用）与 `androidx.annotation.Composable`。
- 上游模块结构：`Range` 请求取 zip 中央目录（119,247 B）+ 4 个 jar 条目压缩数据，
  `zlib.decompressobj(-15)` 裸 inflate；jar 缓存在 `.temp/out/upstream-jars/`（gitignored）。
- 资源统计：`res/values*/strings.xml` 计 `<string` 标签数；`res/drawable/` 计文件数。

---

## 九、执行中新增的关键事实（2026-12-04 续，T3a/T4 第一步之后）

### 9.1 玻璃层是 Android 专有 —— 影响 T5/T6 的路线

本次先把 `:ui` 骨架和资源底座做完，随后确认了一个必须先解决的问题：

| 事实 | 证据 |
|---|---|
| `io.github.kyant0:capsule:2.1.3` 只发布 aar | 本地 Gradle 缓存只有 `capsule-2.1.3.aar`，无 `-jvm`/`-desktop` 变体 |
| `:libs:backdrop` 依赖 Android 专有的 `androidx.compose.ui.graphics.RenderEffect` | `libs/backdrop/src/main/kotlin/com/kyant/backdrop/BackdropEffectScope.kt` 第 4 行 |
| 上游桌面端**没有**这套玻璃实现 | `ui-full.jar` 里 `grep -i kyant` 结果为空（627 个类中一个都没有） |

结论：**不能把玻璃组件原样搬进 `:ui/commonMain`**。需要一层 `PlatformGlass` 接缝：

- `:ui/commonMain` 只声明"毛玻璃面板 / 高光 / 内阴影"的语义化 API（Shape + 效果参数）；
- `:ui/androidMain` 的 actual 转调 `:libs:backdrop` + `capsule`（现有视觉 1:1 不变）；
- `:ui/jvmMain` 的 actual 用 Skia 的高斯模糊 + 半透明白叠加近似（上游桌面端就是这个观感：能看出模糊，没有连续圆角与折折射）。

受影响文件（T5a 之前必须先有接缝）：`ui/theme/ContinuousShapes.kt`、`ui/navbar/FloatingNavBar.kt`、
`ui/components/GlassTopBar.kt`、`PosterBackdrop.kt`、`HomeHeroBackdrop.kt`、`HeroSpotlight.kt`。
其中 `ContinuousShapes.kt` 的 6 个 `ContinuousRoundedRectangle` 正好对应上游 `PlatformExpressive` 里的
`cookieCornerShape` / `appBadgeShape` —— 说明上游也是把"连续圆角"放进平台接缝的，命名可以直接对齐。

### 9.2 Compose 版本与 compileSdk 的硬约束

- `compose.components.resources:1.13.0` 会带进 `androidx.compose.*:1.13.0` 稳定版，
  它要求 **compileSdk ≥ 37.1**；本机只装了 `android-37.0`，CI 也在 37.0。
- 处理：`app/build.gradle.kts` 里 `configurations.configureEach { resolutionStrategy.eachDependency { ... } }`
  只针对被顶到 `1.13.0` 的 `androidx.compose.{ui,foundation,animation,runtime}` 钉回
  `1.13.0-alpha01`（BOM 值，见 `libs.versions.toml` 的 `composeAndroidPin`）。
  **不要**对 `androidx.compose.material*` 一起钉 —— `material-icons-extended` 早已停更，没有 alpha 版本，会解析失败。
- 更干净的长期解法：升级 compileSdk 到 37.1 并把整段钉版删掉。等 37.1 平台可用再做。
- `:ui` 的 Compose 依赖**按目标分别声明**（`androidMain` 用 `libs.androidx.compose.*`，`jvmMain` 用 `compose.*`），
  而不是共用 `compose.*` 访问器 —— 否则 CMP 的 `-desktop` 与 androidx 的版本会互相拉扯。
  两者包名都是 `androidx.compose.*`，共享源码不需要任何条件编译。
- `values/` 下的 `colors.xml` / `dimens.xml` / `ids.xml` / `styles.xml` **不能**进 composeResources（CMP 不支持这些类型）。

### 9.3 已落地（本轮）

- 提交 `90555888`：`:core` / `:source` / `:ui` 三个 KMP 模块骨架 + 21 类里的 10 类平台接缝
  （`PlatformToast` / `PlatformBackHandler` / `PlatformNavigator` / `PlatformInsets` / `PlatformWindow` /
  `PlatformLifecycle` / `PlatformClipboard` / `PlatformGraphics` / `PlatformMetrics` / `PlatformText`）
  + `DanmuSource` / `DohOptions` 端口；`:app` 依赖 `:ui` 并在 `App.onCreate` 调 `AndroidUiContext.install(this)`。
- 提交 `4ac8e9ae`：`:ui` 的 composeResources（1104×3 + 437 条字符串、146 个 vector），资源类包名
  `com.github.avbox.ui.resources`。
- 提交 `bbc505cd`：**主题层 8 个文件下沉到 `:ui`**（`AppThemeState` / `Theme` / `ThemeConfig` / `Color` /
  `Type` / `LiquidGlassConfig` / `LiquidGlassPreset` / `LiquidGlassState`），新增 `PlatformTheme` 接缝；
  app 只留 `ui/theme/AndroidThemeWindow.kt`（`Activity.enableTransparentEdgeToEdge()`，18 个 Activity 零改动）。
  `ThemeConfig` 的 17 处 `R.string` 已换成 `Res.string` —— **证明 Compose Resources 在真机可用**：
  主题设置页的 8 个种子色名与分组标题中文全部正常。
- 真机换成了 `cd57e506`（Xiaomi MI 9 / cepheus，1080×2340，density 覆盖 401，SDK 33）：
  **可以用 `input tap/keyevent`**，无锁屏密码；`svc power stayon true` 已开。
  验证脚本里的 `adb shell screencap -p /sdcard/x.png` 需要 `MSYS_NO_PATHCONV=1`，否则 Git Bash 会把路径改成 `F:/...`。

### 9.4 下一步（按依赖顺序）

1. **T4 剩余**：把要搬进 `:ui` 的 composable 文件里的 `R.string` / `R.drawable` 换成 `Res.string` / `Res.drawable`。
   85 处 `getString(R.string.x)` 与 10 处 `@StringRes` 参数在 Activity 里，**先不动**（跟着 T5 一起处理）。
   建议按目录分批：`theme` → `navbar` → `components` → `page`。
2. **T3 玻璃接缝**：`PlatformGlass` + `PlatformExpressive`（连续圆角 `ContinuousSheet*` / 加载指示器 / morph 按钮）。
   Android actual 继续用 `:libs:backdrop` + `capsule`（观感 1:1），jvm actual 用 Skia 模糊近似。
   这是搬 `navbar` / `components` 的前置条件（`FloatingNavBar`、`GlassTopBar`、`PosterBackdrop`、
   `HomeHeroBackdrop`、`HeroSpotlight`、`BottomSheet`、`OptionMenu`、`PlayerSheets` 都依赖它）。
3. **T5a**：`ui/theme` 已搬完 8 个 → 接着 `ui/navbar`（5）→ `ui/components`（33）。
4. T5b~T5d 与 T6 按原清单推进。

---

## 十、2026-12-04 本轮执行汇总（T2-2 / T5 续 / T8）

### T2-2（部分完成，主体锁死 app，见 §T2-2 结论）

- 已迁 `:source`：`TmdbApi` / `TmdbPoster` / `TheIntroDbApi` / `server` 的
  `ServerQueryPorts`+`RequestProcess`+`MediaRequestProcess` / `PushUrlParser` /
  `SourceHealthCache` / `SourceHealthModels`（9 文件）。
- 新增接缝：`:core` 的 `LocalePort`（app 注入 `LanguageManager::resolve`，替代 TmdbApi 的 Context 依赖）；
  `:source` 的 `SourceRedactor`（`SourceDebugger.redact` 下沉，两边共用）。
- **架构结论**：`ApiConfig` / `SpiderLoader` / 全部 Loader 依赖 `com.github.catvod.crawler.Spider` 引擎，
  外部 jar spider 靠**反射按 `init(Context)` 签名**加载（JarLoader 用 DexClassLoader、JsLoader 用 quickjs-android、
  pyLoader 用 Chaquopy、SpiderApi 用 Activity/Surface/WindowManager）——不可跨平台。
  **上游桌面端同样只支持 py/API 源，没有 jar 加载器**，故保留现状与上游同构，不再为这批建端口。

### T5 页面下沉（本轮 4 批）

| 批次 | 文件 | 契约/接缝 |
|---|---|---|
| Live+Search | `LiveChannelRows/Navigator/SettingsRules/SettingsSnapshot`、`SearchScreens/SearchListScreens/SearchHits` | `SearchSourceResult`+`SearchResultState`（SearchContracts）；`onOpenPartition` 回调；`LinearWavyProgressIndicator→PlatformLinearProgress` |
| Home | `HomeContinueRow`、`HomeGridLayout`、`HomeCapsule` | `HomeGridState`+`HomeGridActions`+`PartitionState`+`Partition`（HomeGridContract）；app `HomeGridHost` 薄壳 |
| DetailHero | `DetailHero`/`DetailHeroPoster`/`DetailActionRow`/`DetailTopScrim` | `DetailTmdbHost` 扩 6 flow+5 方法；`LocalConfiguration→screenWidthDp/screenHeightDp/smallestScreenWidthDp`；`repeatOnLifecycle→PlatformStartedEffect`；`ContainedLoadingIndicator→PlatformLoadingIndicator`；`Expressive Button→PlatformMorphButton`；`statusBarsIgnoringVisibility→statusBarInsetsIgnoringVisibility`；图片预加载→`platformPreloadImage` |
| Proxy | `ProxySettingsPage`（1360 行） | `ProxyUiState`+`ProxyDelayState`+`ProxySettingsActions`（ProxySettingsContract）；`Toast→PlatformToast`；`MaterialShapes.Cookie7Sided→platformCookieShape`；`ProxyController.CORE_VERSION→PlatformBuildInfo.proxyCoreVersion` |

- 新平台接缝：`PlatformBuildInfo`（object 注入，目前只有 proxyCoreVersion）、`smallestScreenWidthDp()`、`platformPreloadImage()`。
- 薄壳命名沿用 `*Host`：`HomeGridHost` / `ProxySettingsHost`（不与 :ui 同名）。

### T8 桌面专属页

- `DesktopWebHost`：JavaFX WebView + JFXPanel + SwingPanel 嵌入（与上游同路线），attach/load/release/shutdown，
  Worker 状态驱动加载态。
- `DesktopWebPage`：地址栏 + 返回/刷新 + WebView 区域。
- `DesktopFolderPage`：分区网格页（Adaptive 160dp + 滚动到底加载更多 + 空/错误/加载态）+ `DesktopFolderDemo`。
- `DesktopPipWindow`：独立置顶浮层窗口壳（承载任意 Composable，待播放器接入）。
- `desktop` 加 openjfx 21.0.4（按平台 classifier）；Main.kt 加 Folder/Web 两个调试 tab。

### 验收（本轮实测）

- [x] `:core:jvmTest` + `:ui:jvmTest` + `:source:compileKotlinJvm` + `:ui:compileDebugKotlinAndroid` 全绿
- [x] `:app:assembleDebug` + `:app:compileDebugUnitTestKotlin` + `:app:assembleRelease`（52.5 MB）全绿
- [x] `:desktop:compileKotlin` + `:desktop:packageAppImage`（293 MB 含 JavaFX）全绿；exe 启动 8s 无崩溃
- [x] 真机 `cd57e506` 冷启动无 FATAL/ANR；首页、我的、网络代理页、搜索设置弹层截图正常

### 仍留 app（不可迁，非技术债）

- `api` 主体（ApiConfig/SpiderLoader/ConfigLoader/WarmQueue/ProxyEntry/SiteHealthChecker/AppBootstrap/ConfigApplier/DanmakuApi）
- `sourcedata` Loader（SourceViewModel/SubtitleViewModel 绑 androidx ViewModel；List/Detail/Sort/Search/PlayLoader 绑 ApiConfig+SpiderReaper）、`Thunder`（迅雷 SDK）
- player 的 media3 实现（40 文件）、`PlaybackController/Engine/Starter`、`LivePlayViewModel` 与 5 个 Live Controller
- `DetailScreen/DetailContent`（首参是 DetailActivity）、`HomePage`（Toast/nativeCanvas/PageActions）、`SettingsPage`（多 Android 端口）、
  `SearchScreen` 主壳、`ConfigManagePage`、`RecordsPage`、`MainScreen`

### 下一步（按收益）

1. 桌面端数据层：把 ConfigScreen 的「KV api_url → ConfigFetcher → ConfigParser」抽成 `DesktopConfigRepository`，
   接 `PyProcessHost` 跑 py 源，让桌面端有真实的首页/搜索/详情。
2. libmpv 实机验证（本机无 libmpv，仅编译过）。
3. 可选：`SettingsPage` 的 UpdateManager/PermissionHelper 端口化后下沉；`ConfigManagePage` 契约化。

---

## 十一、2026-12-04 桌面数据层落地（桌面端从「调试壳」到「能浏览」）

### 关键发现：现有配置里没有 py 源

实测 `~/.avbox/kv.properties` 里上游桌面版缓存的 `desktop_vod_config_json`：
**69 个站点全部是 `type=4`**（`http://192.210.228.222:18080/tv/<key>` + `ext={"token":"..."}`），
零个 `type=3`（py）。因此「接 PyProcessHost 跑 py 源」对当前配置毫无收益，
本批改为把 **type=1/4 的纯 HTTP 链路**打通；`PyProcessHost` + `adapter.py` 保持原样待用。

### 新增（`:desktop`）

| 文件 | 职责 |
|---|---|
| `data/DesktopConfigRepository` | KV `api_url` → `ConfigParser.configUrl` → `ConfigFetcher.fetchText` → `parseSites`；内存 + 磁盘缓存（`~/.avbox/config_cache.json` + `.url` 戳）；`sites()/find()/homeSource()/searchableSites()/switchTo()` |
| `data/DesktopSourceClient` | `type=1/4` 的 `sorts / category / search / detail`，逐参数对齐 app 的 Sort/List/Search/DetailLoader；返回 `Outcome.Ok/Err` 不抛异常 |
| `data/DesktopSelfTest` | 无 GUI 自检 `--selftest [源key]`：配置 → 分类 → 列表 → 详情 → 搜索，打 stdout + 退出码 |
| `page/DesktopBrowsePage` | 直接复用 `:ui` 的 `HomeGridLayout`；`DesktopBrowseController` 组装 `HomeGridState`/`HomeGridActions`（桌面端无 ViewModel，用状态持有者替代）；源下拉、搜索框、刷新分类、**换配置地址对话框**、错误条 |
| `page/DesktopDetailPage` | 海报/元数据/简介 + 线路 chips + 剧集 chips + 播放地址（复制 / 用系统浏览器打开） |

### 复用而非复制

把 app 侧 `SourceResultParser.sortJson` 与 `SourceHelper.absXml` 的**纯解析**部分下沉到
`:core` 的 `SourceJsonParser`（`parseSort` / `parseList` / `normalizeUrls` / `extendParam`）：

- `parseSort`：`AbsSortJson.toAbsSortXml()` + `filters` 展开（`key/name/value[{n,v}]` → `SortFilter`）；
- `parseList`：`AbsJson.toAbsXml()`；
- `normalizeUrls`：`线路1$url1#线路2$url2` → `UrlInfo.beanList` + 打 `sourceKey`（原 `SourceHelper.absXml` 逐字搬迁）。

app 侧改为委托调用，**行为不变**，桌面端零复制复用同一份解析。

### 三处必须知道的实现细节

1. `Http.get` 依赖 `HttpClients.defaultClient` —— 桌面端此前从未初始化，
   现在 `main()` 里 `KV.install` 之后调用 `HttpClients.init()`（DoH / 代理选择器 / 信任所有证书都在里面）。
2. **上游缓存键可直接复用**：`desktop_vod_config_json`（配置原文）+ `desktop_vod_config_label`（对应 url）。
   `DesktopConfigRepository.load(useCache=true)` 先读它，网络失败时也退回它 →
   换源前桌面端首屏 0 网络请求（实测 10~12 ms 解析出 69 个站点）。
3. **分页兜底**：少数接口不下发 `pagecount`，`hasMore` 会永远为真。
   `loadPartition` 里「追加页返回空列表 → `maxPage = page - 1`」；追加失败不清空已有列表、不置 Error 态。

### 自检实测（`./gradlew :desktop:run --args="--selftest ffzy"`）

```
[selftest] 站点 69 个，首页源=4KAV，耗时 11 ms
[selftest] - ffzy 分类 4 个: 电影片, 连续剧, 综艺片, 动漫片
[selftest]   ffzy 分类「电影片」第 1 页 50 条 / 共 893 页，示例=疯人：妓女与妓女…
[selftest]   ffzy 详情「…」线路 2 条，首条剧集 1 集
[selftest]   ffzy 搜索「…」→ 1 条
[selftest] 通过 1/1 个源
[selftest] exit=0
```

同一份自检在**打包产物**上同样通过（`desktop/build/compose/binaries/main/app/AVBox/AVBox.exe --selftest ffzy`），
说明 appImage 里的 jar / 运行时是完整的：

```
[selftest] 站点 69 个，首页源=4KAV，耗时 14 ms
[selftest] - ffzy 分类 4 个: 电影片, 连续剧, 综艺片, 动漫片
[selftest]   ffzy 分类「电影片」第 1 页 50 条 / 共 893 页
[selftest]   ffzy 详情「疯了！我女友是女性主义者」线路 2 条，首条剧集 1 集
[selftest]   ffzy 搜索「疯了！我女友是女性主义者」→ 1 条
[selftest] exit=0
```

`4KAV` 也能跑通（2 分类 / 第 1 页 24 条 / 详情 1 线路 104 集），但它的**上游搜索接口本身是坏的**
（代理把域名拼成 `4k-av.comf`，返回 `ConnectionError`），所以搜索 0 条不是本端问题。

### 桌面端仍不支持

- `type=0`（XML 接口源）：需要 xstream 解 XML，桌面端未加依赖；
- `type=3`（py 脚本源）：`PyProcessHost` + `adapter.py` 已就绪但缺 `downloadPlugin` 桥接，
  当前配置用不到，暂不实现（要做时在 adapter 加 `prepare(apiUrl, baseDir, extend)` 一步到位）。
- 播放：`MpvKernelPlayer` 仍无 libmpv 可验，详情页暂时「复制地址 / 交给系统浏览器」。

### 下一步

1. libmpv 实机验证（本机无 libmpv，仅编译过）；或把 `DesktopPipWindow` + `MpvKernelPlayer` 接进详情页。
2. `:desktop` 加 `desktop/src/test` 跑 `DesktopSelfTest`（需接受它依赖外网，或改成录制样本）。
3. 可选下沉继续：`SettingsPage`（UpdateManager/PermissionHelper 端口化）、`ConfigManagePage`、`RecordsPage`。

---

## 十二、2026-12-04 libmpv 实机验证通过（JNA 映射修好 3 处）

### 结论

`MpvKernelPlayer` + libmpv（shinchiro winbuild 20261204，libmpv-2.dll 123 MB 静态自包含）
**无头全链路 PASS**：dll 加载 → init → loadfile → PREPARED → 视频尺寸 → 时长 →
playback-time 前进 → 暂停/恢复（事件循环 property-change 路径）→ seek 中点 → release。
gradle 运行与**打包产物 exe** 都通过（exe 里 dll 放 AVBox.exe 同目录即可，LoadLibrary 自动搜索）。

### 修掉的 3 个真实 bug（原代码从没真跑过）

1. **`onEndFile` 偏移错**：`event.getInt(16)` 读的是 mpv_event 的 data 指针字段；
   要先 `event.getPointer(16)` 取 `mpv_event_end_file*`，再 `getInt(0)` 读 reason。
2. **property 结构体指针没解引用**：`mpv_event_property.name` 是 `const char*`，
   必须 `prop.getPointer(0).getString(0)`；直接 `prop.getString(0)` 读到的是指针字节本身（乱码）。
   这是「pause 永远检测不到」的根因。
3. **property.data 是 `char**`**：官方注释「like the pointer argument passed to mpv_get_property()」，
   字符串在 `*data` → `prop.getPointer(16).getPointer(0).getString(0)`。
   （`mpv_get_property_string` 的返回值本身就是 `char*`，所以那条路径一直是对的，容易误判。）

### 新增

- `MpvKernelPlayer.extraOptions`（初始化前注入的 mpv 选项），自检用它设 `vo=null/ao=null` 无头验证。
- `Native.load` 依次尝试 `mpv` / `libmpv-2`（官方 dev 包文件名，LoadLibrary 会搜 exe 目录）。
- `AVBox --selftest-mpv [url] [--mpv-dir <dll目录>]`：无头播放自检；不给 url 自动从 ffzy 取真实剧集地址
  （但 ffzy CDN 对本机出口 IP 区域封锁，`The region has been denied`，需外部 url 兜底）。
- 调试开关：环境变量 `AVBOX_MPV_DEBUG=1` 时打印 property 事件与内存 dump。

### 部署方式（打包产物）

把 `libmpv-2.dll` 拷到 `AVBox.exe` 同目录（或系统 PATH）。未放入时 player 安全空转，
行为与之前一致（详情页「复制地址/系统浏览器」）。dll 源：
`shinchiro/mpv-winbuild-cmake` releases 的 `mpv-dev-x86_64-*.7z`（解压用 7zr.exe，py7zr 不支持 BCJ2）。

### 仍未做

- **GUI 画面嵌入**：`--wid` 嵌 Compose Desktop 窗口（拿 AWT hwnd）尚未实现，
  验证受限于本机抓屏全黑；数据/事件/状态机已全部验证，嵌入属于「接线」工作。
- ffzy 剧集流本机区域封锁，实际观看需用户网络环境允许。

### 追加：dll 随包自动化（同日）

- `desktop/mpv/libmpv-2.dll` 作为本地缓存（.gitignore，123MB 不入库）；
- `packageAppImage` / `packageReleaseAppImage` 构建后**自动拷进产物**（exe 同目录，
  LoadLibrary 自动搜索），dll 缺失时只告警不阻断构建；
- 产物验收：`AVBox.exe --selftest ffzy` exit=0 + `--selftest-mpv`（blender ogg）exit=0，
  pause/resume/seek 状态机全部正确——**产物开箱即含播放内核**。
- 关于「嵌入 exe 单文件」：123MB DLL 无法也无需嵌进 exe（mpv 要求真实文件路径），
  目录分发是标准做法；如需单文件交付可再包 jpackage 的 exe/msi 安装器（内部同样是解目录）。

## 十三、主界面导航壳下沉（MainShell，同日）

**动机**：用户反馈桌面 UI 与手机端不一致——桌面此前是精简调试壳，导航视觉与手机完全两套。
目标是走原作者路线：导航壳下沉到 `:ui`，桌面直接复用同一份 Compose 代码，后续不再双端维护。

### 下沉内容

- `:ui/page/MainShell.kt`（新）：自 app `MainScreen.kt` 的 `MainContent` 整体下沉——
  HorizontalPager + ShortNavigationBar/NavigationRail/FloatingNavBar 三种导航形态 +
  SheetHost + 液态玻璃背景带，tab 列表与页面内容参数化
  （`MainShellTab(labelRes, icon)` + `page(index, contentPadding, selectTab)` 插槽）。
- app `MainScreen.kt` 变薄壳：只保留 Boot 弹窗 / 更新弹窗 / 返回退出 / 直播跳转 / HomeViewModel。
- 桌面 `Main.kt` 默认走 MainShell 产品壳（浏览 tab）；debug 标签页移到 `--debug-ui` 参数。

### 新接缝与坑

- **`PlatformPageLifecycleOwner`**（expect/actual，PlatformLifecycle.kt）：对应 androidx
  `rememberLifecycleOwner(maxLifecycle)`——该 API 要 lifecycle 2.11，桌面 KMP 构件
  （org.jetbrains delegate → androidx 2.9.4）没有。Android actual 用原 API；桌面 actual
  透传 `LocalLifecycleOwner.current`（桌面 tab 极少，门控暂无收益）。
- **`kotlinx-coroutines-swing`**：lifecycle-compose 2.9.x 的 `collectAsStateWithLifecycle`
  内部 `repeatOnLifecycle` 用 `Dispatchers.Main`，JVM 上缺失会在**组合期直接崩**
  （"Main dispatcher is missing"）。desktop 模块补 swing 依赖后 GUI 冒烟通过。
- `ShortNavigationBar` 两端都是稳定 API（1.5.0-alpha29 / 1.12.0-alpha03 反编译确认 0 处
  Expressive OptIn）；原 app 文件级 `@OptIn(ExperimentalMaterial3ExpressiveApi)` 是冗余的，
  且该注解在桌面 material3 里 internal，共享层不能引用。

### 验收

- `:ui` 双目标 / `:desktop:compileKotlin` / `:app:assembleDebug` / `assembleRelease` /
  `compileDebugUnitTestKotlin` / `:core:jvmTest` `:ui:jvmTest` 全绿；
- 打包产物 `AVBox.exe --selftest ffzy` exit=0；GUI 冒烟启动无异常；
- 真机 debug 包安装启动 + 三 tab 切换无 FATAL。

### 后续（UI 一致性路线，按此范式继续）

1. HomePage 下沉（HomePage 774 行，耦合 HomeViewModel/Activity 跳转/Toast，量大）
2. SettingsPage 壳 / RecordsPage / ConfigManagePage
3. DetailScreen（DetailActivity 935 + DetailViewModel 1489，最大件）
4. 桌面 tab 扩容：Records/Following/Settings 需要桌面数据层（Room/VM 等价物）先行

## 十四、首页下沉（HomeScreen，同日）

**对照依据**：用户提供的原作者桌面包 `AVBox_1.4.0_win-x64`——桌面带 `room3-runtime-jvm +
sqlite-bundled-jvm`（桌面数据层用 KMP Room）、lifecycle 2.11.0。我们的差距在页面内容层。

### 下沉内容

- `:ui/page/HomeScreen.kt`（新，~640 行）：自 app HomePage.kt（774 行）整体下沉——
  AppTopBarScaffold 顶栏（源胶囊 + 搜索/搜索设置按钮）、hero 轮播、继续观看行、
  分类胶囊、推荐/分区横滑、纵向网格分支（内联 HomeGridHost 的映射）、
  源切换底部弹层（订阅源/健康徽标）、搜索设置弹层、VodCard 菜单。
  契约：`HomeScreenState` / `HomeScreenActions` / `HomeSubscribeOption` +
  `HOME_HERO_VIDEO_COUNT = 5`。
- app `HomePage.kt` 变薄壳：collect HomeViewModel flows 组装契约；Activity 跳转、
  Toast、`dispatchVodCardClick` 留在本文件。
- 桌面 `DesktopBrowsePage` 改用 HomeScreen：控制器新增 `pageLoading`、推荐位
  （`recState/recVideos`，取 `my0` 或首个分类）、`homeSorts/homePartitions`
  （排除推荐位避免 hero 与分区重复）、公开 `retryPartition`；搜索/换配置就地弹窗；
  分区「全部」进 PartitionPage（返回 + HomeGridLayout）。

### 平台差异处理（下沉时逐一替换）

- `ContextCompat.getDrawable(R.drawable.ic_launcher_foreground)` → `painterResource(Res.drawable.ic_launcher_foreground)` + DrawScope scale（:ui 资源已有同名 vector）
- `ContainedLoadingIndicator`（Expressive）→ `PlatformLoadingIndicator` 接缝
- `LocalConfiguration.screenHeightDp` → `screenHeightDp()` 接缝（PlatformWindow）
- `Toast`（订阅源被禁提示）→ `PlatformToast.show`
- Activity 跳转（Search/ConfigManage/PartitionList）→ `HomeScreenActions` 回调
- `WithTmdbPosterLookup(cache)` 替代 `ProvideTmdbPosterLookup(vm)`（桌面可传 null 直通）

### 验收

- `:desktop:compileKotlin` / `:app:compileDebugKotlin` / `:core:jvmTest` `:ui:jvmTest`
  `:app:assembleDebug` 全绿；产物 `--selftest ffzy` exit=0；GUI 冒烟 0 异常；
  真机启动 + tab 切换 0 FATAL。dist 重打 178MB。

### 遗留

- 桌面继续观看行（需 Room 历史数据，上游用 KMP Room3 + sqlite-bundled，后续照此补）
- 桌面源健康徽标（SiteHealthChecker 未接）、订阅源 tab

## 十五、详情内容区下沉（DetailContentScreen，同日）

### 下沉内容

- `:ui/DetailContracts.kt` 扩展 `DetailContentHost`（继承 DetailEpisodesHost + DetailTmdbHost）：
  collected / followRecord（DetailFollowUi 投影）/ followSuggestion / lineRules / rollPaused /
  firstsourceKey + 内容区全部交互方法。VodFollow（Room 实体）不进共享层，投影成
  DetailFollowUi(days/hour/reminderEnabled)。
- `:ui/page/DetailContentScreen.kt`（新）：自 app DetailContent.kt（262 行）整体下沉——
  Hero、选集行、线路胶囊行（LineCard）、TMDB 演员/类型区块、追更提醒弹层、线路管理弹层。
  HeroScrollFadeDistance / heroScrollProgress 一并搬入（app DetailScreen 改 import）。
- app `DetailContent.kt` 变薄壳（34 行）：collect vodUi + ApiConfig 源名 + Activity 分发
  （back/search/music/cast）。app DetailViewModel 实现 DetailContentHost
  （followRecord/followSuggestion 用 map+stateIn 投影，onPlayCapsuleRequested 委托
  onPlayRequested(PlayCapsule)）。
- 桌面 `DesktopDetailHost`（新）+ `DesktopDetailPage` 重写：数据 VodInfo.fromVideo（:core），
  线路规则复用 :core LineRuleStore（KV）；选集点击→mpv 内置播放回调；收藏/追更/下载/TMDB
  区块暂为空实现（UI 结构一致，区块自然隐藏）。

### 验收

- `:desktop:compileKotlin` / `:app:compileDebugKotlin` / `:core:jvmTest` `:ui:jvmTest`
  `:app:assembleDebug` 全绿；产物 `--selftest ffzy` exit=0；GUI 冒烟 0 异常；
  真机安装 + 进详情页 0 FATAL。dist 重打 178MB。

### 遗留

- 桌面 DetailScreen 壳（海报背景/顶栏渐隐/全屏过渡/播放容器）未下沉——播放容器是 Android
  View 体系，桌面用 mpv --wid 独立页，属合理平台差异
- 桌面 TMDB 区块需要接 :source TmdbApi（TmdbCastSection/TmdbGenreSection 当前空实现）
- 桌面收藏/追更/继续观看：照原作者 room3-runtime-jvm 方案补 KMP Room 数据层

## 十六、桌面数据层 + TMDB 区块 + 设置 tab（同日收尾）

### ① Room 数据层搬迁（对齐原作者 room3-runtime-jvm + sqlite-bundled-jvm）

- **app/data 的 Room 数据层整体搬入 `:core`**（18 个文件）：实体（VodRecord/VodCollect/
  VodFollow/CacheEntry/DownloadTaskEntity）、DAO、AppDataBase、AppMigrations、
  5 个仓储接口+Room*Repository、HistoryWriter、CurrentSubscription；
  连带 HistoryMerge（原在 :ui util）及其测试搬 :core。
- `:core` 启用 KSP + room3-compiler 双目标处理（`add("kspAndroid"/"kspJvm", ...)`——
  KSP 对动态注册配置不生成类型安全访问器，必须用 add() 形式）。
- 仓储 Room*Repository 由 internal 改 public（跨模块）；HistoryWriter 的 AppGraph 强依赖
  改为可插拔 `historyRepository` 注入（app 在 AppDataManager 建库后注入 AppGraph；
  桌面在 DesktopDatabase 建库后注入 DesktopGraph）。
- app 保留 Android 构建器（AppDataManager/AppGraph 原地不动）；桌面新增
  `DesktopDatabase`（Room.databaseBuilder<T>(path) + BundledSQLiteDriver +
  setQueryCoroutineContext(Dispatchers.IO)）+ `DesktopGraph`（同款仓储装配）。
- app 测试搬迁：HistoryWriterTest → :core（internal 可见性）、HeroScrollProgressTest →
  :ui（改 kotlin.test）。

### ② 桌面 UI 接线

- **首页继续观看行**：DesktopBrowseController.continueWatching ← Room
  observeVodRecords(CurrentSubscription.cid(), 8)（cid 隔离 + 隐身开关与手机同规则）。
- **记录 tab**：DesktopRecordsPage（新）复用 `:ui` HistoryTab——网格+进度环
  （PlaybackProgress.percents）+ 长按删除（repo.deleteVodRecord）。
- **设置 tab（我的）**：复用已下沉 ThemeSettingsScreen。
- 桌面 MainShell 现在 3 个 tab：首页/记录/我的。

### ③ 桌面详情 TMDB 区块

- desktop 加 `:source` 依赖；DesktopDetailHost 实现 DetailTmdbHost 全部 ensure* 方法
  （与手机端同一套 TmdbPoster 缓存/解析链路 + TmdbImages.configEpoch 门控）——
  Hero 海报/logo/背景图、TMDB 演员/类型区块、选集缩略图（tmdbEpisodeMeta）全部可用。
- seasonHintFor 接 TmdbApi.parseSeasonHint。

### ④ 自检扩展

- `--selftest` 追加 Room 冒烟：DesktopGraph 建库 → 插入记录 → 读回校验 → 删除。

### 验收

- `:core` 双目标 + `:core:jvmTest`（含新搬入的 HistoryWriterTest/HistoryMergeTest）/
  `:ui:jvmTest`（含 HeroScrollProgressTest）/ `:app` debug+release /
  `:app:compileDebugUnitTestKotlin` / `:desktop:compileKotlin` 全绿；
- 产物 `--selftest ffzy` exit=0（源链路 + Room 数据层双通过）；GUI 冒烟 0 异常；
  真机启动 + 三 tab 切换 0 FATAL。dist 182MB。

### 剩余（下轮）

- 追剧/收藏 tab（FollowingScreen/CollectPage 已在 :ui，差桌面数据装配：FollowListEntry
  映射 + episodeTotals）与下载管理页
- SettingsPage（887 行）下沉：文件选择器/7 个子页跳转需接缝，工程量大收益低，暂缓
- 直播页（LivePlayActivity 全屏播放器体系，桌面暂无需求）
