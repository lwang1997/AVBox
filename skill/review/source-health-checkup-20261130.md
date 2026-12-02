# 源体检（批量站点检查）as-built（2026-11-30）

- 目标：一次扫完当前订阅的全部可见站点，直接给出「谁挂了、谁慢、为什么」，并让结果同步进站点健康状态。
- 前置：源调试（`skill/review/source-debug-ide-plan-20261129.md`）解决单站点定位，本功能解决全量盘查。
- 状态：已实现，构建与单测通过（`assembleDebug` / `testDebugUnitTest` 1606 用例 / 0 失败）。

## 一、入口与页面

| 项 | 内容 |
|---|---|
| 入口 | 设置 → 源诊断（常驻，与日志同组，图标沿用 `ic_settings_source_debug`） |
| 页面 | `SourceToolsActivity` → `SourceToolsScreen`，顶部分段控件切换：**批量体检（默认）** / 单源调试（与记录页同款 `CapsuleSegmentedButton` + `AnimatedContent`） |
| 状态 | `SourceHealthViewModel` 持有，`StateFlow` 只读暴露 |
| 执行 | `sourcedata/debug/SourceHealthRunner` 批量探测 |
| 纯逻辑 | `sourcedata/debug/SourceHealthModels.kt`（定档 / 排序 / 汇总 / 报告文本） |

与源调试融合：同一入口、同一 Activity，`SourceHealthPanel` 与 `SourceDebugPanel` 各自持有 ViewModel，
切换 Tab 不销毁状态（ViewModel 挂在 Activity 的 store 上），返回键行为不变。体检排在前、默认选中。

## 二、判据

- **可用**：该站点首轮加载能解析出非空分类（`AbsSortXml.classes.sortList` 非空）。
- **偏慢**：可用且耗时 > 8s（与 `SiteHealthChecker.GOOD_MAX_MS` 同口径）。
- **失败**：请求异常、超时、返回 `SpiderNull`、空返回。
- **跳过**：无 key / 无 api / `custom_` 控制类源 / `push_agent` / 不支持的类型 / **`hide=1` 的隐藏线路（首页源除外）**；以及**能返回但没有分类、且试搜可用**的站点——记「无分类，搜索可用（仅搜索源）」，线路状态记 `NO_LIST`（灰底「仅搜索」）。
- **无分类且试搜也搜不到**：判失败（不放过真问题），线路状态 `BAD`。
- **跳过**：无 key / 无 api / `custom_` 控制类源 / `push_agent` / 不支持的类型（除 0、1、3、4 之外）。
- 列表顺序：失败 → 偏慢 → 跳过 → 正常，桶内按耗时降序。

各类型走与生产一致的入口，不另起一套解析：

| type | 请求 | 解析 |
|---|---|---|
| 3（spider） | `getCSP` + `homeContent(true)` | `SourceResultParser.sortJson`，失败回退 `sortXml` |
| 0（XML 接口） | `SourceHelper.siteGet` | `sortXml` |
| 1（JSON 接口） | `SourceHelper.siteGet` | `sortJson` |
| 4（扩展接口） | `siteGet` + `filter=true` | `sortJson` |

## 三、与线路状态的关系

体检结论通过 `SiteHealthChecker.recordManualCheck(key, ok, latencyMs)` 直接写入线路状态（首页「线路/站点」标识、换源列表读同一份 `results`）：

| 体检结论 | 线路状态 |
|---|---|
| 失败 | `BAD`（异常，红色）——单次结论即定档，不等连续两次失败 |
| 超过 8s | `SLOW`（偏慢，黄色） |
| 其余成功 | `GOOD`（良好，绿色） |

与源调试不同（调试明确不污染健康统计），体检的目的就是刷新线路状态；取消时不写任何结论（`CancellationException` 先于记账抛出）。

闲时补查（`SiteHealthChecker` 每 3 分钟一轮、每轮最多 10 个）也已覆盖接口类站点：type 3 走 `homeContent`，type 0/1/4 走分类接口（0 判 `<class><ty>`，1/4 判 `class[].type_id/type_name`，判据抽到 `util/SourceBodyCheck` 以便单测）。此前接口源没有任何自动采样，只能等真实使用。

**2026-11-30 修复**：`SiteHealth.State` 的反序列化只认历史名（`OK`/`DEEP_OK`/`WARN`/…），而写入用的是 Gson 默认枚举名（`GOOD`/`SLOW`/`BAD`），导致重启后 `GOOD`/`SLOW` 被读成 `UNKNOWN`、三色徽章只剩红色。现已统一由 `SiteHealth.stateFromName()` 识别两代名字，并在加载时丢弃 `UNKNOWN` 空壳（下次闲时补查会重新采样）。修复前已经写成 `UNKNOWN` 的缓存条目会一直空白到下次采样；跑一次批量体检即可全量重建。
注意：一次全量体检失败会把对应线路直接标红，不再走「连续两次失败才判异常」的防抖。

## 三·附：自动检测策略（2026-11-30 重构）

| 项 | 策略 |
|---|---|
| 触发 | 启动后 10s 起跑；回到前台 3s 补一轮；之后每 60s 一轮（`scheduleWithFixedDelay`，不叠跑） |
| 前提 | 应用在前台 + 无播放页附着 + **无播放会话** + 距最近一次真实请求 ≥12s；后台不探测 |
| 每轮 | 最多 10 个待检站点，当前首页源优先，其余按 `checkedAt` 从旧到新，站间 1s，**单轮 45s 预算**；`hide=1` 的隐藏线路不补查 |
| 新鲜度 | 良好 30 分钟、偏慢/异常 5 分钟、从未检测立即 |
| 切源 | `ensureFresh()` 1s 后单站点补查（过期才发请求） |

**修掉的两个问题**：

1. **`ensureFresh` 被饿死**：原来闲时循环用 `idleExecutor`（单线程）无限跑，`ensureFresh` 也提交到同一个线程池 ⇒ 永远排在循环后面，从未执行过。现改为 `ScheduledExecutorService`：轮次与切源补查各一个调度线程。
2. **只认“3 分钟一轮 + 10 个”**：每秒都在算但 3 分钟才动一次，大订阅要一小时才轮到一圈；且良好状态 1 小时才复检，看起来“一直不更新”。现按 60s 一轮、良好 30 分钟、异常 5 分钟。

## 三·附二：对性能与播放的影响（2026-11-30 评估）

| 风险 | 说明 | 处置 |
|---|---|---|
| 抢网络 | 补查走独立 `probeClient`（与主客户端分离 Dispatcher/连接池，2 并发、每 host 1、15s 超时） | 真实请求到来立刻取消在跑补查；播放页/播放会话存在时不补查；12s 静默；每分钟最多 10 次、单轮 45s 预算 |
| 占内存 | spider 补查要 `getCSP`，JS 每个实例一个 QuickJSContext，Python 同理，且 static 缓存不回收 | **不为补查新建引擎**：只有已加载过引擎的 JS/PY 源才补查（`ApiConfig.isEngineLoaded`），未用过的源交给真实使用 |
| 改 proxy 路由 | `SpiderLoader.getCSP` 会写 `currentPyKey`，可能打断正在走的 `/proxy` | 播放会话存在时不补查；补查只在真正空闲时进行 |
| CPU | 解析首页 JSON、创建引擎 | 补查线程 `MIN_PRIORITY`，站间 1s，单轮封顶 45s，随时被用户操作打断 |
| 体检（显式） | 接口源 4 并发；spider 源**串行**并临时加载引擎；HTTP 走 `probeClient` | 探测临时拉起的 **JS 引擎用完即释放**（`JsLoader.release` → `SpiderReaper.retire` 等在途调用归零后销毁）；当前首页源与播放中不释放；有播放页/会话时自动挂起，可随时取消 |

结论：常规补查对首屏/播放的影响被限制在「空闲 12s 后、每分钟 ≤10 次、不建引擎、有播放就停、用户一操作就掐断」；
真正可能造成卡顿的是用户主动发起的批量体检（会加载全部引擎），以及接口类源补查会拉完整首页 JSON。

## 四、超时、并发与取消

- 单站超时 15s（`SourceHealthRunner.DEFAULT_TIMEOUT_MS`）。并发分两档：接口/jar 源 4 并发（`httpSlots`），spider 源 **1 个**（`spiderSlots`，JS/Python 引擎创建本来就串行，也避免 4 个引擎同时初始化）。
- 接口源排在前面先跑，spider 源排在后面逐个加载；完成一个上屏一个。
- spider 是阻塞调用：`Future.get(timeout)` 拿结果，超时 `cancel(true)` + `spider.cancelByTag()`；
  HTTP 源是挂起调用：`withTimeoutOrNull`，取消随协程走。
- 页面「取消」短路：先生成代际再取消 Job + `runner.cancel()`，旧结果不会覆盖新状态。
- 已完成的行即时上屏（`onProgress` 逐个回调），取消后保留已完成部分。

## 五、结果缓存

- 每次结束（完成或取消）把行结果 + 完成时间 + 耗时写 `KV(SITE_HEALTH)` 的 `source_health_snapshot`（Gson JSON，最多 500 行）。
- 进入页面先读缓存并渲染，不必等一次完整扫描；「重新体检」覆盖缓存。
- 订阅变过之后，缓存里已不存在的站点在加载时被过滤，不会出现幽灵行。
- 缓存只保留最近一次快照，不做历史对比（见 §七）。

## 六、输出

- 概览：总数 / 可用 / 偏慢 / 失败 / 跳过 + 总耗时 + 完成时间。
- 筛选：全部 / 失败 / 偏慢 / 跳过 / 正常，带计数。
- 行详情：点行展开错误原因（分类数、影片数、超时或异常摘要）。
- 导出：`files/documents/debug/source-health-<ts>.txt`，复用 `SourceDebugger.redact` 二次脱敏（token/cookie/bearer 等）。
- 复制：只复制失败清单。

## 七、刻意未做（下一版候选）

1. ~~只重检失败站点（当前只能全量重跑）~~ → **2026-12-03 已实现**，见 `follow-and-health-enhance-20261203.md` §一。
2. 从失败行直接跳进源调试并预选该源。
3. 多次体检的历史对比（现在只缓存最近一次快照）。
4. ~~HTTP 扩展源（type 4）带 `ext` 的完整参数链：当前只用 `filter=true`，个别依赖 ext 的站点可能误报失败~~ →
   **体检侧已补 `filter` + `extend`（2026-12-03）**，见 `follow-and-health-enhance-20261203.md` §三；
   `SiteHealthChecker` 闲时补查受包依赖约束仍未接。
5. 可配置超时与并发数（目前是常量）。

## 八、验证

| 项 | 结果 |
|---|---|
| `:app:compileDebugKotlin` | BUILD SUCCESSFUL（融合后复核） |
| `:app:testDebugUnitTest` | BUILD SUCCESSFUL；1606 用例 / 0 失败 / 3 跳过（新增 `SourceHealthReportTest` 11 条） |
| `:app:assembleDebug` | BUILD SUCCESSFUL |
| UI 层穿透 | Screen 不 import api/base/data/sourcedata/net |
| 空断言 | 新文件无裸 `!!` |
| i18n | 新增文案四语齐全；ui 层无硬编码中文 |
| UDF | `MutableStateFlow` 私有，页面只读 state |

`.tools/` 门禁脚本不在本机（见 `AGENTS.md`），上述按人工口径核对。真机走查（入口、扫描、导出、取消）待做。
