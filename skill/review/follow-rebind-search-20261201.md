# 追剧「更换播放站点」搜索修复 as-built（2026-12-01）

- 症状：追剧条目换站点时，很多站点明明收录了同一部剧，搜出来却是「没有找到相关结果」。
- 结论：不是站点或搜索解析的问题，是**搜索词只原样试了一次**。同一部剧在不同站点叫法不同，
  而追剧条目里存的这个名字还可能带着上一家站点的装饰后缀（「更新至30集」「国语版」）。
- 状态：已实现，编译与单测通过（§四）；**未做真机走查**。

## 一、根因（按影响排序）

| # | 问题 | 后果 |
|---|---|---|
| 1 | `chooseRebindSite` 只用 `follow.name` 原样搜一次，**没有全局搜索那套 `SearchVariants` 回退** | 「庆余年 第二季」在把该剧收录成「庆余年2」的站点上永远搜不到 |
| 2 | `FollowRepository.rebind` 把新站点搜索命中项的 `video.name` 写回 `VodFollow.name` | 命中项常带「更新至30集」这类后缀，**一次换源就把名字写脏**，下次换源再搜其它站点大概率搜不到（正反馈恶化） |
| 3 | 片名的括号/尾部装饰（`【更新至30集】`、`(2020)`、`1080P`）原样进搜索 | 站点索引里没有这些词，等于用错关键词 |
| 4 | 弹层里那个输入框只过滤**站点名**，`onSearch = {}`，搜索词不可改 | 用户看到「没有结果」时没有任何自救手段 |
| 5 | 整轮只有 20s 总超时，且一次搜索失败即判空 | 站点略慢就整轮报空 |

## 二、改造

### 1. 关键词候选（`util/SearchKeywords.kt`，纯函数）

按命中率排序、去重、上限 4 条，**原片名恒为第一条**：

1. 原片名
2. `SearchVariants.variants(原片名)`（续作编号：`斗罗大陆2` ↔ `斗罗大陆 第二季`）
3. 摘掉装饰词后的片名（括号内含 `更新/完结/国语/粤语/高清/HD/4K/1080/720/版` 的整段、
   尾部的 `更新至N集`/`全N集`/`已完结`/`第N集`/画质词、尾部年份 `(2024)`/`2024年`）
4. `SearchVariants.variants(摘装饰后的片名)`
5. 去掉结尾「第 N 季」的片名（兜底：至少把整部剧搜出来交给用户挑）

装饰词只从括号和结尾摘，不碰中间 —— 「名侦探柯南 剧场版」这类真片名不会被拆。
摘空了就退回原片名。

### 2. 逐词回退（`FollowingViewModel`）

- `chooseRebindSite` → `beginRebindSearch`；新增 `searchRebind(keyword)` 供用户改词重搜。
- 每个候选词一次搜索：**单次 8s**（`REBIND_ATTEMPT_TIMEOUT_MS`），**整轮 24s**
  （`REBIND_SEARCH_TIMEOUT_MS`）封顶；空回包立刻换下一个词，超时也换（别死等）。
- 代次隔离：每次尝试一个 token（`<token>#<候选序号>`），`AbsXml.searchToken` 不匹配即丢，
  切换站点/改词/关弹层时 `rebindToken++` 让在途结果全部作废。
- 每次尝试前 `cancelSearch()`：上一条可能还卡在超时里，避免同一 spider 实例上并发两个搜索。
- `RebindState` 新增 `keyword`（用户可改，默认追剧名）与 `matchedKeyword`（实际搜出结果的词），
  `rebindWaiter` 由 `CompletableDeferred<Unit>` 改为携带结果列表，空结果可以走下一轮候选。

### 3. 界面（`FollowingPage` 的 `RebindSheet`）

- 选中站点后新增关键词输入框（`SearchField`，带「搜索」按钮），默认填追剧名，
  搜不到时用户自己精简片名即可在原地重搜，不用再退回站点列表。
- 命中词与输入不同时显示「用「%1$s」搜到」，让用户知道是哪套叫法生效。
- 空态文案改为「换个站点或精简片名再试」。

## 三、边界与取舍

- **原片名永远先试**，所以不会因为清洗规则误伤而让本来能搜到的片子反而搜不到（最坏只是多一次请求）。
- 候选词上限 4：再多请求收益递减，且会让「站点不可用」时的等待变长。
- ~~**没有加翻页**：站点搜索命中在第二页的情况仍搜不到。要加就得再引入 `page`/`hasMore` 状态与
  「加载更多」入口，本次按 YAGNI 不做。~~ → **2026-12-03 已实现**（`page`/`hasMore`/`loadingMore`，
  最多 3 页，type 0/1/4 补 `pg`），见 `follow-and-health-enhance-20261203.md` §二。
- 站点自身搜索失效（搜索接口挂了但详情/列表正常）不属于本修复能覆盖的范围。
- 全局搜索（`SearchViewModel`）仍用「原名 + 续作变体」，**没接这套装饰词清洗**：
  从历史记录「搜索其他站点」带进去的名字同样可能带后缀。属于同一根因的另一处待收口，
  本次按「只改追剧换站点」的范围不动。

## 四、验证

| 项 | 结果 |
|---|---|
| `:app:compileDebugKotlin` | BUILD SUCCESSFUL |
| `:app:assembleDebug` | BUILD SUCCESSFUL |
| `SearchKeywordsTest`（新增 8 条：原名优先/去季/去更新集数/去括号/去年份/不误伤/去重上限/空名） | 8 用例 0 失败 |
| `ui_layer_gate` / `null_assert_gate` / `udf_gate` / `i18n_gate` | 全部 PASS |
| 真机走查 | **未做**（本次只做逻辑修复与编译/单测验证） |

三语文案：`following_rebind_empty`（改）、`following_rebind_keyword_hint`、
`following_rebind_matched_keyword`、`following_rebind_search_action`（新增，zh/en/zh-Hant 齐）。
