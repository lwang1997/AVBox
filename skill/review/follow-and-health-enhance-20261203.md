# 源体检重测 / 换源翻页 / type 4 ext / 提醒策略 as-built（2026-12-03）

- 范围：四项独立增强，均为既有功能的补口子，不改动播放内核与契约层。
- 状态：已实现，`assembleDebug` + `testDebugUnitTest`（1681 用例 / 0 失败 / 3 跳过）+ 五道门禁全 PASS；
  **真机走查已做**（2026-12-03 02:00–02:20，设备 `c8c7fafc` M2011K2C / venus）：① ③ ④ 的 UI 侧通过，
  ② 在走查中发现并修复了一个**既有缺陷**——底部弹层不吃导航栏安全区，最后一行按钮落在系统导航区内点不到（见第七节）；
  ③ 因当前订阅无 type 4 站点，只能代码级对齐，设备侧无覆盖对象。

## 一、源体检：只重测失败站点

| 项 | 内容 |
| --- | --- |
| 入口 | 体检页「操作」卡片：有失败行且不在运行时，出现「重测失败 N 个」按钮 |
| 状态 | `SourceHealthViewModel.retestFailed()`：从 `rawRows` 取 `HealthOutcome.FAIL` 的 key，再与当前可检站点求交集 |
| 执行 | 复用 `SourceHealthRunner.run(beans)`，只传失败站点；进度分母 = 本次重测数 |
| 合并 | `publish()` 由「追加」改为「按 key 覆盖」（`rawRows.removeIf` + 行列表 `filter { it.key != row.key }`），全量体检行为不变 |
| 保留 | 未参与重测的行原样保留，汇总按合并后的全量行重算；`elapsedMs` 是本次重测耗时 |

`CopyOnWriteArrayList` 的迭代器不支持 `remove`，这里用 `removeIf` 而不是 Kotlin 的 `removeAll(predicate)`。

## 二、追剧换源：搜索结果翻页

| 项 | 内容 |
| --- | --- |
| 状态 | `RebindState` 新增 `page` / `hasMore` / `loadingMore` |
| 首屏 | 候选词回退逻辑不变（原名 → 续作变体 → 去装饰 → 去季），命中即停，`page = 1` |
| 翻页 | `loadMoreRebind()` 用 `matchedKeyword`（没有则用输入词）请求 `page + 1`，结果按 `id ?: name` 去重后追加 |
| 边界 | 空回包即到底（`hasMore = false`）；上限 `REBIND_MAX_PAGE = 3`；单页 10s 超时；代次沿用 `rebindToken`，关弹层/改词/换站点会让在途结果作废 |
| 请求层 | `SearchLoader` 的 type 0/1/4 搜索补 `pg` 参数；type 3 原本就支持 `searchContent(wd, false, page)` |

`AbsXml` 没有 `pagecount`，所以「还有下一页」不靠猜每页条数，而是「本页有结果就给一次加载入口」，
用户点了拿到空回包才收起。代价是最坏多一次点击，收益是不同站点每页 12/20/50 条都能翻到。

## 三、type 4 扩展接口的 ext 参数链

体检侧（`SourceHealthRunner`）的 type 4 请求与生产链路（`SortLoader.sortFromExtendedApi` / `ListLoader.listFromExtendedApi`）对齐：

- 分类探测：`filter=true` + `extend=<SourceHelper.getFixUrl(bean.ext)>`
- 试搜验证：`wd` + `ac=detail` + `quick=false` + `extend=...`
- `extend` 解析结果按 MD5 缓存（`extendCache`），同一轮体检只拉一次

**未接的一处**：`SiteHealthChecker`（闲时补查）的 type 4 探测仍只发 `filter=true`。
原因是 `api` 包不得依赖 `sourcedata`（`sourcedata → api` 已存在，反向会成环，`pkg_cycles` 会直接 FAIL）；
要收口只能走端口注入，属独立改造。影响面：依赖 ext 的 type 4 站点可能在闲时补查里被判失败，
用户跑一次主动体检即可纠正（体检结果写的是权威采样）。

## 四、追剧提醒：TMDB 播出日期对齐 + 静默追平

**先说边界**：TMDB 的 `air_date` 只有日期，没有时刻。所以「对齐播出时刻」实现为**日期级对齐**，
当天提醒的小时仍是用户在提醒面板里设的那个。

| 项 | 内容 |
| --- | --- |
| 设置项 | 偏好设置 → 新增「追剧提醒」组：「按 TMDB 播出日期提醒」「已看完不提醒」，两项**默认关闭**（不改变既有行为） |
| 存储 | `FollowReminderSettingsState`（KV: `follow_reminder_align_tmdb` / `follow_reminder_skip_caught_up`） |
| 日期判据 | `FollowReminderRules.isTmdbAirDateDue()`：`lastAirDate` / `nextAirDate` 任一落在「今天或昨天」⇒ 当天命中；命中后仍要落在 `[设定小时, +6h)` 窗口内 |
| 回退 | TMDB 没有可用日期（或条目没有 tmdbInfo）⇒ 退回原来的「星期 + 小时」判据，不会因为没日期就永不提醒 |
| 静默追平 | `isCaughtUp(updated, watched) = updated > 0 && watched >= updated`；**updated 未知（0）时不跳过**，保持「宁可多一条也不漏」 |
| Worker | 先做「时间窗口」预筛（不含追平），只对到点条目查观看进度库，避免每条追剧都读一次 history |

`Policy(alignToTmdbAirDate, skipCaughtUp)` 是纯数据类，判据全部集中在 `FollowReminderRules`，便于单测。

## 五、验证

| 项 | 结果 |
| --- | --- |
| `:app:assembleDebug` | BUILD SUCCESSFUL |
| `:app:testDebugUnitTest` | 1681 用例 / 0 失败 / 3 跳过（新增 `FollowReminderRulesTest` 9 条：静默追平 4 条、TMDB 日期 5 条） |
| `ui_layer_gate` / `null_assert_gate` / `udf_gate` / `i18n_gate` / `pkg_cycles` | 全部 PASS（包环仍 5 簇 / 316 边） |
| 真机走查 | 见第六节（①③④ 通过，② 修完缺陷后通过） |

## 六、真机走查记录（2026-12-03）

设备 `c8c7fafc`（Xiaomi M2011K2C / venus，1440×3200 @548dpi），装 `AVBox_debug.apk` 后逐项操作。

| 项 | 操作 | 实测结果 |
| --- | --- | --- |
| ① 重测失败 | 先跑全量体检（227 站点 / 487.9s / 失败 12）→ 点「重测失败 12 个」→ 再点一次（单失败场景） | 按钮按**失败行数**出现与收起；重测只覆盖失败行，其余行原样保留；汇总与耗时按本次重测重算（单站点场景 527ms） |
| ② 换源翻页 | 追剧 → 条目 ⋮ → 更换播放站点 → 选站点（自动带片名首搜）→ 点「加载更多结果」 | 点击后能发出 `page + 1` 的搜索（logcat 出现新的 `echo-spider: result`）；同一站点第 2、3 页返回的是同一条目，`distinctBy` 后列表不增长——这是去重的预期行为；到 `REBIND_MAX_PAGE = 3` 后入口自动收起 |
| ③ 提醒开关 | 我的 → 偏好设置 → 「追剧提醒」组 | 两项默认关闭；打开后 `MMKV` 记录 `json:true`；`force-stop` 重启后仍为开；分组位于「播放与搜索」之上，与规范一致 |
| ④ type 4 ext | 全量体检结束后看报告分类 | 当前订阅 227 站点里**没有 type 4（扩展接口）源**，报告只出现 2 个 `API / Jar`（都是 type 0 采集源）与大量 Python / csp Jar，因此设备侧无覆盖对象；该链路仅有代码级对齐证据 |

走查顺带确认的两个既有行为：换源弹层「换个站点」与站内搜索守卫正常；体检报告的失败原因分档（分类为空 / 超时 / `SpiderNull`）准确。

## 七、走查中修复：底部弹层不吃导航栏安全区

**症状**：换源弹层的「加载更多结果」看得见、点不动。三键导航下点它无反应，点偏一点反而把弹层关掉（落到 scrim）。

**取证**：`uiautomator dump` 显示按钮可点区域在 `[55,2981]-[1385,3146]`，而屏幕 3200 高、三键导航栏占底部约 164px —— 按钮中心正好落在系统导航区。切到手势导航（inset ≈ 60px）后点击同样无效。

**根因**：`ui/components/BottomSheet.kt` 的 `SheetSurface` 只对 CENTER 变体做了 `imePadding()`，BOTTOM / END 变体的内容列**没有任何底部安全区处理**，弹层贴屏幕底边，最后一行必然落进导航区。

**修复**：非 CENTER 变体的内容列改为
`Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))`。
`safeDrawing` 底部取「输入法」与「导航栏」的较大者，键盘弹出时不会重复叠加（原来的 `imePadding()` 一并被它取代）。

**验证**：三键导航下按钮上移 164px 后点击生效；恢复手势导航后同样可点；表单类弹层（追更记录、选项面板）底部留白仍合理，无重叠或过度抬高。

## 八、刻意未做 / 待办

1. `SiteHealthChecker` 的 type 4 补查接 `extend`：需端口化，见第三节。
2. 翻页不做「自动连翻」：每页由用户点一次，避免慢站点把等待拉长。
3. 提醒时刻仍取用户设定的小时：TMDB 无时刻字段；若将来接入其它数据源提供精确播出时刻，只需改 `isTmdbAirDateDue` 的窗口起点。
4. 换源搜索的历史记录入口（全局搜索）仍未接 `SearchKeywords` 的装饰词清洗，属另一处同根因收口。
5. 翻页「新增条目」这条分支未在设备上取到实证：本次唯一能搜到结果的站点每页都是同一条，去重后不增长。要覆盖需一个多结果站点（或给 `RebindState` 的合并逻辑补一条单测）。
