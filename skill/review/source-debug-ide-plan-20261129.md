# 源调试 / 源测试 IDE 修改计划（2026-11-29，实施完成版）

- 目标：先补上“源能不能加载、为什么加载不了、解析结果对不对”的App内定位能力，对齐 FongMi SpiderTest 的核心价值。
- 对比对象：`FongMi-TV` 当前 SpiderTest（`server/process/SpiderTest.java` + `assets/js/spider.js`）。
- 本计划只覆盖“测试/调试 IDE”，不包含源码编辑器、版本历史、代理二进制预览、Node 支持。
- **状态：已实施并完成构建、单测、真机验证**（见文末「十三、实施结果」）。文中“应然”描述均已按最终实现修订，不再保留早期草案。
- **相对初版计划的 3 项调整**：① 入口常驻设置页，不再藏在版本号连点门禁后（门禁只管“日志记录”）；② 临时源支持 JS/Python/Jar 分类、选本地文件或粘贴代码，名称与 api 自动生成；③ 默认动作改为 `HOME`（首页测试）。

## 一、结论先行

FongMi 的 SpiderTest 很强，但它是「NanoHTTPD 本地服务 + H5 IDE + WebView」的重组合：后端约 500 行 Java，前端 `spider.js` 约 2000 行，还带编辑器、版本管理、断言、报告导出、结果 diff。

AVBox 第一版**不建议照搬这套结构**。原因是：

1. AVBox 没有本地 HTTP 服务，新增 NanoHTTPD 会引入安全边界、端口、同源校验、生命周期等额外问题；
2. AVBox 已有完整的 `Spider` 加载链、解析器、日志页、开发者入口，直接复用成本更低；
3. 当前最痛的是“采集之王这类源为什么失败”，不是“在手机上写 Python/JS 源码”。

因此第一版采用：**原生 Compose 页面 + 进程内调试执行器 + 现有日志/解析器复用**。

---

## 二、目标与非目标

### 2.1 必须做到

| 能力 | 说明 |
|---|---|
| 选源 | 下拉**首项固定为临时源**，其余为当前订阅站点；另有「＋ 新建临时源」独立入口 |
| 临时源 | 按 JS / Python / Jar 分类；可选本地文件（SAF）或直接粘贴代码；api 与名称自动生成，无需手填；api/jar/ext/配置地址可折叠进「更多选项」手动覆盖 |
| 加载诊断 | 显示识别出的引擎类型：`js / drpy2 / py / csp / jar / JSON API / XML API` |
| 配置展示 | 显示源配置字段、`api/ext/jar` 经 `fixContentPath()` 后的结果、超时 |
| 动作测试 | `getSpider`、`homeContent`、`categoryContent`、`searchContent`、`detailContent`、`playerContent`、`action`；默认选中 `HOME` |
| 结果展示 | 原始返回、解析后摘要、耗时、异常堆栈、相关日志 |
| 参数表单 | 按动作动态渲染参数输入框，参数名与 FongMi 对齐但签名按 AVBox `Spider.kt` |
| 超时/取消 | 单次调用可设超时（5–60 秒），可取消，旧结果不能覆盖新结果 |
| 输出 | 复制原始结果；导出一次测试的报告文本 |
| 入口 | **设置页常驻入口**（不依赖版本号连点），使用 bug 语义图标 `ic_settings_source_debug`；不新增 NavHost |

### 2.2 第一版不做

- H5 IDE / NanoHTTPD / WebView 承载
- 源码编辑器、格式化、版本历史（支持选本地文件与粘贴代码，但**不做**编辑器）
- 测试套件、断言、结果 diff、报告可视化
- `proxy` 的 base64 二进制预览
- Node.js 源测试
- 修改生产配置、把临时源写入订阅
- 把入口藏在开发者门禁后（已调整为常驻；门禁继续只控制日志记录）

### 2.3 后续再做（P2）

- 结果 diff / 两次运行对比
- 接口请求追踪列表（URL、状态码、耗时、错误），类似 FongMi `NetTrace`
- 从结果直接跳播放
- 编辑器与版本管理

---

## 三、总体设计

### 3.1 分层

```text
SettingsPage（常驻入口，bug 图标）
    ↓
SourceDebugActivity
    ↓
SourceDebugScreen  —— 只渲染，不 import api/sourcedata
    ↓
SourceDebugViewModel —— 持有状态、调用调试器
    ↓
SourceDebugger —— 组装请求、取 spider、执行、解析、汇总结果
    ↓
ApiConfig.getCSP / Spider / SourceResultParser / AppLog / SpiderDebug
```

### 3.2 关键原则

1. **不另起一套 spider 加载逻辑**：统一走 `ApiConfig.get().getCSP(sourceBean)`，保证调试路径和生产路径一致。
2. **不污染站点健康统计**：调试调用使用 `SpiderReaper.track()` 保证实例不被中途回收，但不要调用 `SiteHealthChecker.track()`，避免测试失败影响真实站点健康。
3. **不写全局配置**：临时源只构造内存中的 `SourceBean`，不调用 `setSourceBean()`，不写 KV。粘贴/导入的代码与 Jar 只落在应用外部私有目录 `files/debug/temp/`。
4. **Composable 只渲染**：页面只接收 `StateFlow` 和回调，符合 `AGENTS.md` §5。
5. **不引入 navigation-compose**：项目当前是 `HorizontalPager` + `BaseActivity` 子页模式，新增一个 Activity 即可。
6. **临时源零手填**：名称由类型默认名 + api md5 前 6 位生成；api 由落盘文件路径生成（JS 走 `clan://localhost/.../debug-js-*.js`，Python 走 `file:///.../debug-py-*.py`，Jar 走 `api=csp_` + `jar=file://...`）。

---

## 四、与 FongMi 的取舍对照

| FongMi 做法 | AVBox 第一版做法 | 理由 |
|---|---|---|
| NanoHTTPD `/spider-api` + H5 页面 | ViewModel 直接调用进程内 `SourceDebugger` | 少一层 HTTP/WebView，少安全边界 |
| `POST /load` 建会话 | `DebugRequest` 一次性数据类 | 第一版不需要多会话 |
| `POST /run` + `method/args` | 强类型 `DebugAction` + 表单字段 | 与 AVBox `Spider.kt` 签名一致，避免 JSON 参数转换层 |
| `Client.format()` 美化 JSON | 调试器直接输出原文；界面内做 JSON 缩进预览 | 保留原始返回，避免二次加工丢信息 |
| `NetTrace` 请求列表 | 先取 `AppLog.snapshot()` 前后差值 + `SpiderDebug` 镜像日志 | 零新增 Hook；不够再补 Phase 2 |
| `spider-test://` 推播放 | 第一版只复制播放结果 | 避免和 AVBox 播放服务强耦合 |
| 编辑器 + 版本历史 | 不做；只提供「选本地文件 / 粘贴代码」两种轻量输入 | 当前问题是定位源失败，不是编辑源码 |

---

## 五、动作与参数设计

参数名沿用 FongMi 的可理解性，但调用签名严格按 AVBox `Spider.kt`：

| 动作 | AVBox 调用 | 表单字段 |
|---|---|---|
| `LOAD` | `ApiConfig.get().getCSP(bean)` | 无额外参数；展示引擎类型和加载耗时 |
| `HOME` | `spider.homeContent(filter)` | `filter:Boolean`（**默认动作**，进入页面即选中） |
| `HOME_VIDEO` | `spider.homeVideoContent()` | 无 |
| `CATEGORY` | `spider.categoryContent(tid, pg, filter, extend)` | `tid`、`pg`、`filter`、`extend JSON` |
| `SEARCH` | `spider.searchContent(key, quick, pg)` | `key`、`quick`、`pg` |
| `DETAIL` | `spider.detailContent(ids)` | `ids`（逗号/换行分隔） |
| `PLAY` | `spider.playerContent(flag, id, vipFlags)` | `flag`、`id`、`vipFlags`（逗号分隔） |
| `ACTION` | `spider.action(action)` | `action` |

> 注意：AVBox `Spider.kt` 的 `categoryContent` 第 4 参是 `HashMap<String,String>?`，`playerContent` 第 3 参是 `List<String>?`，`searchContent` 返回 `String?`。不要照抄 FongMi 的 JSONObject 参数表。

### 5.1 配置解析展示

`LOAD` 阶段同时展示：

- 源名称、key、type
- 原始 `api/ext/jar`
- `ConfigParser.fixContentPath()` 后的 `api/ext/jar`
- 引擎判定：按 `SpiderLoader.getCSP()` 的实际分支展示（`.js/.js?` → JS，`*.py` → Python，其余 → Jar）
- 对 drpy2：`ext` 中 query 内的 `../` 是否被保护（用于验证采集之王修复）
- 临时源：展示自动生成的显示名、api 来源类型（本地文件/粘贴代码）与实际生效的 api/jar 路径

---

## 六、核心数据结构（已实现）

放在 `app/src/main/java/com/github/avbox/osc/sourcedata/debug/`：

```kotlin
enum class DebugAction { LOAD, HOME, HOME_VIDEO, CATEGORY, SEARCH, DETAIL, PLAY, ACTION }

data class DebugRequest(
    val source: SourceBean,
    val action: DebugAction,
    val timeoutMs: Long,
    val filter: Boolean = false,
    val tid: String = "",
    val pg: String = "1",
    val extend: String = "",
    val key: String = "",
    val quick: Boolean = false,
    val ids: List<String> = emptyList(),
    val flag: String = "",
    val id: String = "",
    val vipFlags: List<String> = emptyList(),
    val actionArg: String = "",
    /** 临时源配置地址，仅用于展示 fixContentPath() 结果。 */
    val configUrl: String = "",
)

data class DebugStep(
    val name: String,
    val elapsedMs: Long,
    val detail: String,
)

data class DebugResult(
    val ok: Boolean,
    val action: DebugAction,
    val engine: String,
    val raw: String?,
    val parsedSummary: String?,
    val error: String?,
    val steps: List<DebugStep>,
    val logExcerpt: String?,
    val finishedAt: Long,
)

/** 源配置展示（LOAD 阶段与配置区共用）。 */
data class DebugConfigInfo(
    val name: String,
    val key: String,
    val type: Int,
    val rawApi: String,
    val rawExt: String,
    val rawJar: String,
    val fixedApi: String,
    val fixedExt: String,
    val fixedJar: String,
    val engine: String,
    val timeoutSeconds: Int,
    val drpyQueryProtected: Boolean,
)

data class DebugUiState(
    val sourceNames: List<String> = emptyList(),
    val selectedIndex: Int = -1,
    val running: Boolean = false,
    val config: DebugConfigInfo? = null,
    val current: DebugResult? = null,
    val history: List<DebugResult> = emptyList(),
)
```

`DebugUiState` 由 ViewModel 以只读 `StateFlow` 暴露；`selectedIndex = 0` 固定为临时源，`1..n` 为订阅站点。临时源文件写入与 `applyTemp()` 的纯函数（`normalizeTempKind`、`tempExtension`、`tempDefaultName`、`tempDisplayName`、`tempFileName`、`tempApi`、`tempJarPath`、`tempKey`）放在 `SourceDebugger` companion，便于单测。

---

## 七、文件落点

### 7.1 新增

| 文件 | 职责 |
|---|---|
| `app/src/main/java/com/github/avbox/osc/sourcedata/debug/DebugModels.kt` | 上面的 enum / data class |
| `app/src/main/java/com/github/avbox/osc/sourcedata/debug/SourceDebugger.kt` | 执行器：取 spider、调用动作、解析、汇总 |
| `app/src/main/java/com/github/avbox/osc/ui/SourceDebugActivity.kt` | `BaseActivity` 外壳，承载 Compose |
| `app/src/main/java/com/github/avbox/osc/ui/page/SourceDebugScreen.kt` | 参数表单 + 结果区 |
| `app/src/main/java/com/github/avbox/osc/ui/page/SourceDebugViewModel.kt` | 状态、运行/取消、历史、导出 |
| `app/src/test/java/com/github/avbox/osc/sourcedata/debug/SourceDebuggerTest.kt` | 参数解析、引擎判定、结果汇总、脱敏、临时源纯函数单测（27 条） |

### 7.2 修改

| 文件 | 改动 |
|---|---|
| `app/src/main/AndroidManifest.xml` | 注册 `SourceDebugActivity` |
| `app/src/main/java/com/github/avbox/osc/ui/page/SettingsPage.kt` | `logEntryVisible` 改名为 `devEntryVisible` 且**只控制日志记录**；“源调试”入口移到门禁块外常驻 |
| `app/src/main/res/values/strings.xml` | 新增中文字符串（debug_* / settings_source_debug_*） |
| `app/src/main/res/values-en/strings.xml` | 英文 |
| `app/src/main/res/values-b+zh+Hant/strings.xml` | 繁体 |
| `app/src/main/res/values-zh-rHK/strings.xml` | 繁体（HK） |
| `app/src/main/res/drawable/ic_settings_source_debug.xml` | 新增 bug 语义图标，替换原先复用的日志图标 |

### 7.3 不改动

- `ApiConfig.kt`、`SpiderLoader.kt`、`ConfigParser.kt` 的生产逻辑
- `com.github.catvod.**` 包下的任何签名（避免动态 jar 字节码符号破坏）
- `build.gradle.kts`：第一版不引入新依赖

---

## 八、分阶段实施

### Phase 0：基线确认（已完成）

1. 按 `BUILD.local.md` 的开工流程确认本机构建方式（JDK 21 + 指定 Android SDK）。
2. 跑一次 `:app:assembleDebug :app:testDebugUnitTest` 记录基线。**本机没有 `.tools/` 门禁目录**（`BUILD.local.md` §7 已说明），改为按 `AGENTS.md` §43–53 人工核对。
3. 确认当前订阅已能加载，且“采集之王”修复已在最新代码中。

### Phase 1：调试执行器（已完成）

1. 新增 `DebugModels.kt`。
2. 新增 `SourceDebugger.kt`：
   - `describeEngine(bean)`：按 `SpiderLoader.getCSP()` 同款规则判定引擎；
   - `load(bean)`：调 `ApiConfig.get().getCSP(bean)`，记录耗时和异常；
   - `invoke(request)`：按 `DebugAction` 分派到 `Spider` 方法；
   - 每次调用用 `SpiderReaper.track(spider) { ... }` 包住；
   - 超时用 `BoundedCall.call()` 或等价的 `Future + cancel(true)`；
   - 结果原文写入 `DebugResult.raw`，异常栈写入 `error`。
3. 结果解析：
   - `HOME/HOME_VIDEO/CATEGORY`：优先用 `SourceResultParser.sortJson()`；失败再试 `sortXml()`；
   - `SEARCH/DETAIL`：用 `SourceResultParser.json(result = null, ...)` / `xml(result = null, ...)`，避免向生产搜索/详情通道 post 数据；
   - `PLAY`：只读解析 `url/playUrl/header/parse/jx/flag` 生成摘要，不调用私有的 `PlayLoader.normalizePlayerResult()`。
4. 日志摘录：执行前后取 `AppLog.snapshot()` 差值，只保留本次时间窗；复用 `SpiderDebug` 已有的敏感字段过滤口径。

### Phase 2：UI 与入口（已完成，入口方案调整）

1. 新增 `SourceDebugActivity` / `SourceDebugScreen` / `SourceDebugViewModel`。
2. 页面布局：
   - 顶部：源下拉（`OutlinedButton + DropdownMenu`，**首项固定临时源**）+ 「＋ 新建临时源」快捷入口；
   - 临时源区：JS / Python / Jar 类型 chips；「选择本地文件」（SAF `OpenDocument`）/「粘贴代码」；api/jar/ext/配置地址收进「更多选项」；**主表单不再有名称与 api 输入框**；
   - 配置区：只读展示 `api/ext/jar`、引擎类型、超时；
   - 动作区：动作下拉（默认 `HOME`）+ 动态参数表单 + 运行/取消；
   - 结果区：状态 + 耗时 + Tab（原始 / 解析 / 日志 / 步骤）；
   - 底部：复制、导出报告、跳日志页。
3. `SettingsPage.kt`：
   - 把 `logEntryVisible` 改名为 `devEntryVisible`，**只控制“日志记录”**；
   - “源调试”入口常驻，在门禁块外，调用 `SourceDebugActivity.start(context)`；
   - 使用新图标 `ic_settings_source_debug`（bug 语义）。
4. 新增四语字符串并检查 key 对齐（本机无 `i18n_gate.py` 脚本，人工核对）。

### Phase 3：稳定性与体验（已完成）

1. 单一运行任务：`job Generation` 自增，旧任务完成时不更新 UI。
2. 取消：点击取消同时调用 `spider.cancelByTag()`（如果可用）并中断 Future。
3. 大结果保护：UI 预览最多 200KB，完整内容可复制/导出。
4. 报告格式：包含时间、源配置、动作、参数、耗时、引擎、原始返回、解析摘要、异常、日志摘录。
5. 临时源使用内存 `SourceBean`，key 用 `debug_` 前缀 + 配置 md5，避免和真实站点 key 冲突。
6. 临时源免手填：选本地文件或粘贴代码后，名称由 `tempDisplayName(kind, seed)` 生成（类型默认名 + api md5 前 6 位），api 由 `tempApi()` 按类型生成；Jar 未填 api 时自动补 `csp_`；未选文件且未粘贴代码才提示。粘贴模式切换时清空旧 name/api。

### Phase 4：测试与真机验证（已完成）

1. 单测：
   - 引擎判定：`.js`、`.js?`、`.py`、`csp_` jar、普通 jar；
   - 参数解析：`ids` 逗号分隔、`vipFlags`、`extend` JSON；
   - 结果汇总：成功、空返回、异常、超时；
   - 敏感信息过滤；
   - 临时源纯函数：`tempApi/tempJarPath/tempKey/normalizeTempKind/tempDisplayName` 等。
2. 真机验证（设备 `c8c7fafc`，用户明确授权后安装 debug APK）：
   - 常驻入口无需连点可见；关闭日志后“源调试”仍在；bug 图标、默认 `HOME` 正常；
   - 订阅源 `csp_AppRJ`：`LOAD` 成功，显示引擎 `Jar / csp_`，`HOME` 成功（91ms），原始 JSON / 解析摘要 / 四 Tab / 复制 / 导出均正常，报告 23KB 无敏感字段；
   - 临时源：JS 粘贴代码与本地 `.py` 导入均免填名称/api 即应用成功并 `LOAD` 成功；Jar 切换后显示 jar 且隐藏粘贴按钮。
3. 交付前按 `AGENTS.md` §43–53 人工核对（`.tools/` 门禁脚本本机不存在）。

---

## 九、验收标准

一次性满足下面条件才算完成：

- [x] 设置页**常驻**“源调试”入口，图标为 bug；版本号连点门禁现在只控制“日志记录”。
- [x] 能从当前订阅站点列表选择源，并正确显示引擎类型。
- [x] 临时源置顶且有独立新建入口；支持 JS/Python/Jar 分类、选本地文件或粘贴代码；名称/api 自动生成，api 可在「更多选项」覆盖；不改生产配置。
- [x] `LOAD/HOME/CATEGORY/SEARCH/DETAIL/PLAY/ACTION` 各动作可运行并显示耗时；默认 `HOME`。
- [x] 原始返回、解析摘要、异常堆栈、日志摘录四个区域都有内容。
- [x] 采集之王调试页能看到 `ext` 中 query 相对路径未被全局替换（判定逻辑在 `isDrpyQueryProtected()`）。
- [x] 超时和取消有效，旧任务结果不会覆盖新任务。
- [x] 复制/导出报告可用，报告不含 token/cookie 等敏感字段。
- [x] `assembleDebug`、1559 条单测全部通过；本机无 `.tools/` 门禁脚本，按 `AGENTS.md` §43–53 人工核对。
- [x] 四语 strings.xml key 对齐，未引入新依赖，未修改 `com.github.catvod.**` 的公开签名。

---

## 十、风险与规避

| 风险 | 表现 | 规避 |
|---|---|---|
| 调试调用污染生产状态 | `currentPyKey`、最近 jar key 被改 | 临时源用独立 key；若影响播放，Phase 2 增加进入/退出时保存恢复 |
| 调试失败影响站点健康 | 测试失败后首页源被标红 | 不调用 `SiteHealthChecker.track()` |
| spider 实例被回收 | 运行中崩溃 | `SpiderReaper.track()` 包住每次调用 |
| 结果过大卡 UI | 一次返回几 MB | UI 截断预览，完整内容走复制/导出 |
| 敏感信息落盘 | token/cookie 出现在报告 | 复用 `SpiderDebug.SENSITIVE` 过滤；导出前二次脱敏 |
| i18n 门禁失败 | 新增硬编码文案 | 四语 strings.xml 同步补 |
| Composable 穿透门禁 | Screen 直接 import api/sourcedata | 只通过 ViewModel state + lambda 交互 |
| 和 FongMi 行为不一致 | 参数名一样但签名不同 | 按 AVBox `Spider.kt` 签名实现，并在 UI 提示参数含义 |
| Compose 下拉点不开（实机踩坑） | `OutlinedTextField(readOnly=true) + clickable` 吞点击，只获焦点不展开 | 统一用 `OutlinedButton + DropdownMenu` |
| 临时源残留上次输入 | 从文件切到粘贴时旧 name/api 仍在 | 切到粘贴模式时清空 name/api/importedLabel |

---

## 十一、回滚方案

第一版是纯增量：

1. 删除 `sourcedata/debug/` 与三个 UI 文件、图标 `ic_settings_source_debug.xml`；
2. 还原 `SettingsPage.kt` 的常驻入口与 `devEntryVisible` 命名；
3. 还原 `AndroidManifest.xml` 与四语字符串；删除应用私有目录 `files/debug/temp/` 中的临时文件（如有）；
4. 生产加载链路未改，不需要回滚 `ApiConfig` / `SpiderLoader` / `ConfigParser`。

入口常驻，但功能本身是纯增量页面、不写生产配置，回滚风险低。

---

## 十二、后续迭代方向

如果第一版验证有效，再按收益排序补：

1. 请求追踪列表（URL、状态码、耗时、错误），对标 FongMi `NetTrace`；
2. 两次运行结果 diff，用于“改 ext 前后对比”；
3. 测试套件和断言，批量跑指定站点；
4. 结果直接推播放；
5. 轻量 H5 IDE / 编辑器（只有在确实需要手机端改源码时再做）。

---

## 十三、实施结果（2026-11-29 收尾）

### 13.1 交付文件

| 文件 | 说明 |
|---|---|
| `app/src/main/java/com/github/avbox/osc/sourcedata/debug/DebugModels.kt` | `DebugAction` / `DebugRequest` / `DebugStep` / `DebugResult` / `DebugConfigInfo` / `DebugUiState` |
| `app/src/main/java/com/github/avbox/osc/sourcedata/debug/SourceDebugger.kt` | 引擎判定、`getCSP()` 加载、8 动作分派、超时取消、解析摘要、日志摘录、脱敏、报告导出、临时源纯函数 |
| `app/src/main/java/com/github/avbox/osc/ui/SourceDebugActivity.kt` | Compose Activity 外壳 + `start(context)` |
| `app/src/main/java/com/github/avbox/osc/ui/page/SourceDebugViewModel.kt` | 状态、运行/取消、generation 防旧结果、临时源导入/应用、导出 |
| `app/src/main/java/com/github/avbox/osc/ui/page/SourceDebugScreen.kt` | 源选择、临时源分类、参数表单、结果四 Tab、复制/导出 |
| `app/src/main/java/com/github/avbox/osc/ui/page/SettingsPage.kt` | 常驻“源调试”入口；`devEntryVisible` 仅控制“日志记录” |
| `app/src/main/res/drawable/ic_settings_source_debug.xml` | bug 语义图标 |
| `AndroidManifest.xml` / 四语 `strings.xml` | Activity 注册、debug_* 与 settings_source_debug_* 文案 |
| `app/src/test/java/com/github/avbox/osc/sourcedata/debug/SourceDebuggerTest.kt` | 27 条单测 |

### 13.2 自测

- `:app:assembleDebug :app:testDebugUnitTest`：**BUILD SUCCESSFUL**；**1559 用例 / 0 失败**。
- 静态核对：Screen 不 import api/base/data/sourcedata/net；无裸 `!!`；无 EventBus/全局单槽；四语 key 对齐；`com.github.catvod.**` 签名未改；未引入新依赖。
- `.tools/` 门禁脚本本机不存在，按 `BUILD.local.md` §7 与 `AGENTS.md` §43–53 人工核对。

### 13.3 真机验证（设备 `c8c7fafc`）

- 设置页“源调试”常驻；连点 5 次关闭日志后仍可见；bug 图标正常；进入页面默认 `HOME` 且 filter 可见。
- 订阅源下拉列出 18 个站点；选中 `csp_AppRJ` 显示引擎 `Jar / csp_`、`LOAD` 成功、`HOME` 成功（91ms）；解析摘要「分类 10 个：内地、电影…」；原始/解析/日志/步骤四 Tab、复制、导出、跳日志均正常；导出报告 23KB 且无敏感字段。
- 临时源：下拉首项与「＋ 新建临时源」可见；JS/Python/Jar 切换正确（Jar 隐藏粘贴、显示 jar）；粘贴 JS 代码免填名称/api 应用成功并落盘 `debug-js-*.js`；本地 `.py` 导入同样免填，引擎 Python、api=`file:///.../debug-py-*.py`，`LOAD` 成功（4ms）。

### 13.4 关键实现约束（后续改动勿踩）

1. `SourceResultParser` 使用自建 channel，`result` 一律传 `null`；绝不投递生产 search/detail channel。
2. `SpiderReaper.track()` 保活但不调 `SiteHealthChecker.track()`，避免调试失败污染站点健康。
3. 取消走自实现 `DebugCall`（`Future + cancel(true) + spider.cancelByTag()`），VM 用 generation 自增防旧结果覆盖。
4. 报告复用 `SpiderDebug.SENSITIVE` 同款子串二次脱敏。
5. 临时源 api 即落盘文件本身；切到粘贴模式清空上次 name/api/importedLabel；Jar 空 api 自动补 `csp_`。
6. Compose 下拉一律 `OutlinedButton + DropdownMenu`，不要用只读 TextField 加 clickable。

### 13.5 真机操作备忘

- `input tap` 坐标取 UI dump 的设备像素（约截图坐标 ×3）。
- 本机若无 `.tools/` 门禁，不要伪造脚本，按 `AGENTS.md` 人工核对即可。
- 长日志会挡住导出按钮：切回“原始”Tab 滚到底部再点导出。
