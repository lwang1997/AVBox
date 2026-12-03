# 桌面端（Windows x64）复刻计划（v2，2026-12-04 修订）

- 目标：在**不破坏现有 Android 版**的前提下，产出与上游同形态的 Windows 包（`AVBox.exe` + `app/` + `runtime/`）。
- 对照对象：`XiaochangXu/AVBox` v1.4.0 的 `AVBox_1.4.0_win-x64.zip`（275,460,330 B）。
- 范围：仅 Windows x64。
- **v1 的前提是错的，v2 已整体改写。** v1 认为"上游桌面端另写了一套 UI"，据此设计了"桌面壳重写页面"的路线；
  实测证明上游是**同一套 Compose UI 的 KMP 构建**，桌面端只提供平台差异实现。修订依据见 §2.4。

## 一、结论先行

1. **上游桌面版 = 同一套代码 + 同一套 Compose UI，由 KMP 多模块编译出两端**，不是两套实现。
2. 架构（实测类清单反推）：

   | 模块 | 产物 | 内容 | 两端关系 |
   |---|---|---|---|
   | `shared:core` | 编进 `core-jvm` | `PlatformEnv` / `KeyValueStore` / `AppFiles` / `Logger` / `Trace` | 平台抽象 |
   | `core` | `core-jvm` 303 类 | `osc.data` `osc.bean` `osc.util` `osc.net` `osc.player.core` | **共用** |
   | `source` | `source-jvm` 269 类 | `osc.api` `osc.sourcedata` `osc.subtitle` `catvod.crawler.js` | **共用** |
   | `ui` | `ui-jvm` 627 类 | `osc.ui.*`（page/components/player/navbar/theme/settings/platform）+ `osc.player.state/danmu/effect` | **共用** |
   | `app` | APK | Android 入口 + Media3 播放实现 + `androidMain` actual | Android 专属 |
   | `desktop` | `desktop-1.4.0.jar` 497 类 | `com.github.avbox.desktop.*`：窗口壳、PIP、JavaFX WebView、libmpv、CPython/node 宿主 | 桌面专属 |

3. **桌面专属代码只占 497 类，其中真正的"页面"很少**（`DesktopFolderPage` / `DesktopLogPage` /
   `DesktopWebPage` / `DesktopPipWindow` / 播放设置页），其余是控制器与平台实现。
   `设置 / 历史 / 收藏 / 追剧 / 记录 / TMDB 配置 / 订阅管理` 这些页面**在共享 `ui` 模块里**。
4. 本仓库现在只有 Android 端，且 `osc/ui` 直接依赖 Android。所以复刻的实质是：
   **把本仓库拆成上游同构的模块**，桌面端就只剩薄壳。不需要重写 UI。
5. 之前"M2 搬 68 个文件"不是白干：它就是 `core` 模块的雏形。差别是目标必须是 **KMP**（commonMain + platform actual），
   而不是我原先设定的"jvm-only"。

## 二、事实基线

### 2.1 上游 win-x64.zip 组成（解包实测）

| 路径 | 内容 | 说明 |
|---|---|---|
| `AVBox/AVBox.exe` | 545,792 B | jpackage launcher |
| `AVBox/app/` | 109 文件 | 应用 jar + 依赖 jar + `AVBox.cfg` + `.jpackage.xml` |
| `AVBox/app/skiko-windows-x64.dll` | 13.29 MB | Compose Multiplatform 渲染后端（**不是** Compose Desktop 单独一套） |
| `AVBox/app/runtime/mpv/libmpv-2.dll` | 121 MB | 播放内核 |
| `AVBox/app/runtime/quickjs/*.dll` | 1.98 MB | JS 引擎 Windows wrapper |
| `AVBox/runtime/` | 188 文件 | jlink 精简 JRE |
| `AVBox/desktop/runtime/cpython/` | 735 文件 | 便携 CPython 3.10 |
| `AVBox/pyramid/` | 10 文件 | Python 源支持层 |

### 2.2 当前仓库可移植性（`app/src/main/java/com/github/avbox/osc`）

| 包 | kt 文件 | 含 Android 专有 import | 目标模块 |
|---|---|---|---|
| `bean` | 27 | 1 | `:core` commonMain（几乎零改动） |
| `net` | 11 | 1 | `:core` |
| `sync` / `event` | 10 / 1 | 0 / 0 | `:core` |
| `data` | 33 | 14 | `:core`（Room 部分下沉 androidMain，common 出接口） |
| `util` | 67 | 30 | `:core` + `shared:core` 拆分 |
| `api` | 20 | 9 | `:source` |
| `sourcedata` | 20 | 11 | `:source` |
| `subtitle` | 22 | 4 | `:source` |
| `ui` | 172 | 99（364 处 import） | **`:ui` commonMain** |
| `player` | 138 | 80 | `player/core+state+danmu+effect` → `:core`/`:ui`；Media3 实现留 `:app` |
| `proxy` / `dlna` / `download` / `server` | 13 / 6 / 9 / 6 | 12 / 10 / 35 / 8 | 后置，先 `:app` |

`ui` 的 364 处 Android import 集中在少数 API 族：`Context` 32、`Toast` 30、`Intent` 23、
`res` 12、`Uri` 11、`Build` 11、`Looper` 10、`Handler` 8、`ViewGroup` 7、`Activity` 7、
`DrawableRes` 10、`StringRes` 6、`WebView` 4。平均每个文件不到 4 处——
这正是上游用 21 个 `osc.ui.platform` 类就能兜住的原因。

### 2.3 已完成（M1 / M2 / M3 第一步，均通过回归）

| 项 | 结果 |
|---|---|
| `:desktop` 工具链 | `packageAppImage` 通过，空壳窗口可渲染（JVM 21.0.8） |
| `:core`（jvm） | 88 个 kt，`:core:test` 46 用例全过 |
| 桌面端读上游配置 | 真实 `~/.avbox/kv.properties` → `api_url` → 拉取 → 解析 **67 个站点 / 12718 B / 1177 ms** |
| `:app:assembleDebug` | BUILD SUCCESSFUL，无回归 |

### 2.4 新增证据：上游桌面包的模块结构（2026-12-04 实测）

用 Range 请求只取 zip 中央目录 + 4 个 jar 的条目数据（共 ~5.7 MB，不必下载 275 MB），
解压后统计类清单：

| jar | 类数 | 包分布 |
|---|---|---|
| `core-jvm` | 303 | `osc.data` 117、`osc.bean` 51、`osc.util` 46、`osc.player.core` 19、`osc.util.kv` 17、`osc.net` 14、`osc.util.net` 10、`osc.player.gesture` 8、`shared.core` 6、`osc.util.kvcodec` 5、`osc.event` 4、`osc.util.parser` 3、`osc.player` 1、`osc.player.usecase` 1、`osc.util.live` 1 |
| `source-jvm` | 269 | `osc.api` 103、`osc.sourcedata` 88、`catvod.crawler.js` 53 + `js.rsa` 4、`osc.server` 12、`osc.subtitle` 9 |
| `ui-jvm` | 627 | `osc.ui` 161、`osc.ui.page` 128、`osc.ui.components` 89、`osc.ui.player` 71、`osc.ui.navbar` 44、`osc.player.danmu` 32、`osc.player.state` 23、`osc.ui.platform` 21、`osc.ui.theme` 21、`shared.ui.resources` 16、`osc.player.effect` 12、`osc.ui.settings` 5 |
| `desktop-1.4.0` | 497 | `com.github.avbox.desktop` 458 + `.node` 29 + `.python` 10 |

**三条硬证据**

1. **desktop jar 引用共享 UI**：常量池里 `com/github/avbox/osc/ui/page` 出现 205 次、
   `osc/ui/components` 138、`osc/ui/platform` 34、`osc/ui/theme` 25、`osc/ui/settings` 22、
   `osc/ui/navbar` 9、`shared/ui/resources` 164。桌面端自己在用的页只有窗口壳那 497 类。
2. **共享 UI 就是手机 UI**：`ui-jvm` 里的 `CollectPage` / `HistoryPage` / `FollowingPage` /
   `RecordsPage` / `SettingsPage` / `ThemeSettingsPage` / `PlaySettingsPage` / `ConfigManagePage` /
   `ConfigTmdbPage` 等页面与 Android 端同名同构；`osc.ui.components` 里还有 `MouseDragScrollKt`
   ——共享组件明确为鼠标/桌面输入做了适配。
3. **平台接缝就是 21 个类**：`osc.ui.platform` 下只有
   `PlatformBackDispatcher` `PlatformBackHandler` `PlatformExpressive` `PlatformGraphics`
   `PlatformImageRequest` `PlatformInsets` `PlatformLifecycle` `PlatformMetrics` `PlatformNavigator`
   `PlatformText` `PlatformToast` `PlatformWindow` `PlatformSettings(PlaySettingsPort)` 等，
   加上 `DanmuSource` / `ParseListSource` / `DohOptions` 三个源侧接口。
   文件命名用 CMP 的 `<Name>.jvm.kt` / `<Name>.android.kt` 约定。

> 附带确认：上游公开仓库 `main` 树 1174 个文件里只有 `app/`、`libs/`、`pyramid/`、`quickjs/`，
> **没有** `core/ui/source/desktop` 目录。KMP 拆分发生在上游未公开的分支上，所以只能按 jar 反推结构，
> 不能直接拿源码。
>
> 四个 jar 已缓存到 `.temp/out/upstream-jars/`（`.temp/` 在 gitignore 内，仅本机参考）。
> S2 做 `osc.ui.platform` 时，可直接反编译 `ui-full.jar` 里对应的 `_jvmKt` 类，看上游 jvm actual 的写法。

## 三、目标架构（与上游同构）

> 修正（同日复核）：`shared:core` / `shared:ui` **不是**独立 Gradle 模块，只是包名分层
> （`AVBox/app/` 里没有 `shared-core-*.jar`，而 `core-jvm` 内含 `com.github.avbox.shared.core`）。
> 因此实际是 5 个模块，明细见 `desktop-port-tasks-20261204.md` §零。

```
AVBox/
├── core/              # KMP(androidTarget+jvm): com.github.avbox.shared.core(平台抽象)
│                      #                        + osc.bean / osc.data / osc.util / osc.net / osc.player.core / osc.event
├── source/            # KMP: osc.api / osc.sourcedata / osc.subtitle / osc.server / catvod.crawler.js
├── ui/                # KMP + Compose Multiplatform: osc.ui.* / osc.player.state|danmu|effect
│                      #      + osc.ui.platform(21 个 expect/actual) + com.github.avbox.shared.ui.resources
├── app/               # Android only: Activity 宿主 / Service / Media3 实现 / androidMain actual
├── desktop/           # Desktop only: 窗口壳 / libmpv / JavaFX WebView / CPython 宿主 / jpackage
├── pyramid/           # Python 源码（两端共用，宿主不同）
└── quickjs/           # Android 专属（桌面另有 quickjs-jvm）
```

依赖方向：`app → ui → source → core`，`desktop → ui → source → core`。
`:app` 与 `:desktop` 互不依赖，也都不含业务逻辑。

## 四、迁移路线（5 刀，每刀保持 `:app` 绿）

原则：**不新建重复实现，直接改造现有文件所在模块**；每刀以 `:app:assembleDebug` + `:desktop:compileKotlin`
双绿为完成条件，失败即回退单刀。

### S0 建 KMP 骨架（最小步）
- 新建 `shared/core`，把现有 `:core` 里的 `AppLog`/`KV`/`KeyValueStore` 拆成
  `PlatformEnv`(expect: 数据目录/文件系统/日志 sink) + `Logger` + `KeyValueStore`。
- `:core` 由 `kotlin("jvm")` 改为 `kotlin("multiplatform")`，新增 `androidTarget()` + `jvm()`，
  先把 `bean`/`net`/`event`/`util` 干净部分放 `commonMain`，Android 依赖部分放 `androidMain`。
- 验收：`:core` 两端都编译；`:app` 依赖 `:core` 后 assembleDebug 通过；`:desktop` 仍能读 `~/.avbox`。
- 回退：`:app` 改回不依赖 `:core`（当前就是这种状态，零成本）。

### S1 `:source`
- `api` / `sourcedata` / `subtitle` 迁入 `:source` commonMain；`Context` 相关的入口
  （`SpiderLoader` 的 jar 加载、`SourceDebugger`）留 `androidMain`，common 只留接口。
- 验收：Android 端搜索/详情/播放四链路功能不变；桌面端能解析同一份配置的站点列表。

### S2 `:ui` KMP 化（最大的一刀）
- 把 `app/.../osc/ui` 整体移入 `:ui/commonMain`；`player` 拆成 `player.core`(core)、
  `player.state|danmu|effect`(ui)、Media3 实现（app/androidMain）。
- 新建 `osc/ui/platform`，按上游那 21 个类做 expect/actual；Android actual 就是现在代码里
  那些 `Context`/`Toast`/`Intent`/`res`/`Uri`/`Build`/`Looper`/`Handler`/`WebView` 调用点。
- `res/drawable`、`strings.xml` 迁 Compose Resources（`shared/ui`），Android 侧保留 `icons` 之外的引用。
- 验收：Android 全部页面可跑（逐页截图对比）；桌面端能编译出 `ui` 模块。
- 回退：单页级回退，`ui` 与 `app` 在同一 git 提交内可二分。

### S3 `:app` 收薄
- `:app` 只剩 `MainActivity`/`Service`/`Application`/Media3 播放实现/权限与通知，
  包体应明显缩小（业务类已在 `:ui`/`:core`）。
- 验收：APK 功能等价；`assembleRelease` 通过。

### S4 `:desktop` 薄壳
- 按上游 497 类的职责补：窗口壳与 `desktop_window_*` 持久化、PIP 窗口、JavaFX WebView 页、
  libmpv（JNA，`--wid` 嵌 SwingPanel）、CPython 子进程宿主（复用 `pyramid/src/python/app.py`）、
  quickjs-jvm、npm/node 源宿主（可选）。
- 验收：能导入 py 源、搜索、详情、播放闭环；历史/收藏与 Android 同构落盘 `~/.avbox`。

## 五、风险（对照 v1 修正）

| 编号 | 风险 | v1 判断 | v2 判断 |
|---|---|---|---|
| R3 | UI 复用 | 「153/172 依赖 Android，等于重写」→ 高 | **改为：364 处 import，集中在 15 个 API 族，上游已用 21 个接缝类解决；工作量在"迁移+接缝"，不在"重写页面"** |
| R8 | `:ui` KMP 化会动到全部 172 个 UI 文件 | 未识别 | 中高：靠"整体迁移 + 接缝替换"批量处理，不做逐文件逻辑改动 |
| R9 | Compose Resources 迁移会改 `R.drawable`/`R.string` 全部引用 | 未识别 | 中：与 R8 同批做，用脚本批量替换 |
| R10 | Android 无回归验证手段（`:app:testDebugUnitTest` 本机能跑不起来） | 中 | 保持：用真机截图逐页对比 + `assembleRelease` 双门禁 |
| R1/R2 | jar 源 / JS 源 | 第一版不支持 | 上游桌面有 `catvod.crawler.js` + quickjs-jvm，**可支持**；jar 源仍后置 |
| R5 | 体积 | mpv 115 MB + cpython + JRE | 不变，`jlink` 精简 + mpv 按需 |

## 六、验收门禁

每刀结束跑：

```bash
export JAVA_HOME="/c/Users/15937/.jdks/jbr-21.0.8"
./gradlew :core:jvmTest :app:assembleDebug :desktop:compileKotlin --init-script gradle/local-mirrors.init.gradle
```

> T0 之后 `:core` 是 KMP 模块，任务名变更：`:core:test` → `:core:jvmTest`、
> `:core:compileKotlin` → `:core:compileKotlinJvm`。`:app:assembleDebug` 若在
> `:pyramid:findDebugPythonCommand` 报 `Illegal char <">`，加 `-PbuildPython=C:/Python310/python.exe`。

- 判定：双端 BUILD SUCCESSFUL + 真机逐页截图无回归 + 桌面端可启动。
- **反向验收（新增）**：以上游 jar 的类清单为基准，逐包比对我们的 commonMain 类数
  （`core` 303 / `source` 269 / `ui` 627）。差距只允许出现在"我们未支持的功能"上，
  不允许出现"我们另写了一遍"。

## 七、进度与下一步

### 已完成
- M1 `:desktop` 工具链、M2 `:core`(jvm) 88 kt + 46 测试、M3 第一步配置链路（67 站点）——均通过。
- 本轮：上游模块结构反推完成（§2.4），v1 计划书前提错误已修正。

### 待确认（下一步的岔口）
1. **是否走 S0→S4 的 KMP 路线**（推荐，终局与上游同构，桌面端不再重写 UI）。
2. 若走：S0 先做（只动 `shared:core` + `:core` 转 KMP，风险最低），还是直接冲 S2（`:ui`，收益最大但一次动 172 文件）。
3. 现有 `:desktop` 里我写的站点列表窗口，S4 时会被共享 `ui` 替换，可暂留作调试入口。

### 细化清单已出（2026-12-04）
`desktop-port-tasks-20261204.md`：T0~T8 九批任务，含 21 个接缝的落点与调用点数、
172 个 UI 文件的分类（90 Composable / 26 Activity 宿主）、资源迁移规模（1104 串 / 146 图 / 1437 处引用）、
每批的验收命令与回退粒度。**按该清单执行，本节的 S0~S4 以其为准。**
