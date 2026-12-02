# 追剧提醒闭环 as-built（2026-11-30）

- 目标：把「追更记录」从纯展示（存了更新日/时间，只用于排序和文案）补成真正会响的提醒，并支持逐条开关。
- 现状问题：`VodFollow.updateDays/updateHour` 在此之前只有两个消费方 —— 列表排序与「周一 21:00 更新」文案，全仓没有任何调度或通知代码。
- 状态：已实现，构建与单测通过（详见 §七）。

## 一、整体链路

```text
App.onCreate → FollowReminderWorker.ensureScheduled
     ↓（WorkManager 周期 15 分钟，KEEP）
FollowReminderWorker.doWork
     ↓ 读 Room 全部追剧 + 当前时间
FollowReminderRules.isDue（纯逻辑：开关 / 星期 / 到点窗口）
     ↓ 过滤当天已通知过的条目（KV 按 owner 记日期）
FollowReminderNotifier.notifyAll（通知渠道 + 分组 + 直达详情）
```

## 二、判定规则

| 条件 | 判据 |
|---|---|
| 条目开关 | `VodFollow.reminderEnabled` 为 true |
| 星期 | `updateDays` 解码后包含今天（周一 = 0，与 `FollowDays` 同口径） |
| 时间窗口 | `now` 落在 `[updateHour, updateHour + 6 小时)`，用分钟数比较，跨小时不跨天 |
| 去重 | 同一条目同一天只通知一次（KV `follow_reminder_at_<ownerMd5>` 存 `yyyy-MM-dd`） |
| 无更新日 | `updateDays` 为空 → 不提醒（沿用「未设置更新日」语义） |

窗口取 6 小时而不是整点命中，是为了容忍 WorkManager 在 Doze / 省电策略下的延迟：
21:00 的提醒即使被推迟到 23:40 仍然会送达，次日不再补发。

判定放在 `follow/FollowReminderRules.kt`（纯函数，无 Android 依赖），单测覆盖边界。

## 三、调度

| 项 | 选择 | 理由 |
|---|---|---|
| 载体 | `androidx.work` 周期任务，最小间隔 15 分钟 | 进程内定时器（如 `FollowTmdbRefresh`）在进程被杀后失效，无法保证「到点响」 |
| 周期 | 15 分钟 | WorkManager 下限；提醒精度需求是小时级，足够 |
| 首次延迟 | 1 分钟 | 避免与启动期初始化抢资源 |
| 策略 | `enqueueUniquePeriodicWork(KEEP)` | 每次启动重复调用幂等，不重置已有排期 |
| 不选 AlarmManager | — | 需自行处理 `BOOT_COMPLETED` 重排、Doze 白名单与 Android 12+ 精确闹钟授权，代价高于收益 |

新增依赖：`androidx.work:work-runtime-ktx:2.12.0`（`gradle/libs.versions.toml` 的 `androidxWork`）。

## 四、通知

- 渠道 `follow_reminder_channel`（IMPORTANCE_DEFAULT），名称与描述走四语资源。
- 每条追剧一条通知，`setGroup("follow_reminder_group")` 由系统折叠；两条以上时额外发一条 group summary（「今天 N 部追剧更新」）。
- 文案分三档：
  - 有更新集数与观看进度：`已更新至第 N 集 · 你看到第 M 集`
  - 只有更新集数：`已更新至第 N 集`
  - 都没有：`今天 HH:00 更新`
- 更新集数取 `FollowTmdbInfo.displayUpdateEpisode` 与站点集数缓存（`FollowSiteInfo`）的较大值；观看进度读 `HistoryRepository`，无痕模式下不读。
- 点击直达详情：走 `avbox://detail?id=..&sourceKey=..&title=..&picture=..` 深链，见 §六。
- `areNotificationsEnabled()` 为 false 时不发送、**也不写去重标记**，等用户开启权限后仍能在窗口内收到。

## 五、逐条开关

| 位置 | 交互 |
|---|---|
| 追剧卡片更多菜单 | 第 4 项，文案随状态切换「开启提醒 / 关闭提醒」；关闭后撤销该条已发出的通知 |
| 卡片日程行 | 关闭时在时间文案后追加「 · 提醒已关闭」 |
| 详情页「追更记录」面板 | 更新时间下方新增开关（`follow_reminder_switch_title/desc`），与更新日、时间一起保存 |

权限提示：打开开关时若通知权限未授予，Toast 提示去系统设置开启（`PermissionHelper.requestNotificationIfNeeded` 仍在 `MainActivity` 启动时申请一次）。

## 六、与分层约束的关系（重要，勿回退）

通知点击**不能**写成 `Intent(context, DetailActivity::class.java)`：`follow` 包若 import `ui`，而 `ui.page.FollowingViewModel` 又 import `follow`（撤销通知），就会新增 `ui ⇄ follow` 包级循环；`base.App → follow → ui` 还会让第一条不变量（base 不得依赖 ui）以间接方式失效。

因此：

1. `DetailActivity` 增加 `avbox://detail` 的 intent-filter（`exported="false"`，PendingIntent 以本应用身份启动）；
2. `DetailViewModel.parseTarget()` 优先读 `intent.data`（host = `detail`）的 query，再回退到 extras，首次进入与 `onNewIntent` 共用同一入口；
3. 通知器用 `Intent(ACTION_VIEW, uri)` + `setPackage`，summary 用 `getLaunchIntentForPackage`，`follow` 包对 `ui` 零 import。

依赖方向因此是单向的：`ui → follow → data/util`。

## 七、数据与同步

| 层 | 改动 |
|---|---|
| `VodFollow` | 新增 `reminderEnabled`（默认 true）、`updatedAt` |
| Room | `AppDataBase` 版本 4 → 5，`MIGRATION_4_5` 两条 `ALTER TABLE ... ADD COLUMN` |
| `AppDataManager` | 注册 `MIGRATION_4_5`；**`DB_FILE_VERSION` 保持 4 不变** —— 它参与数据库文件名（`tvbox.v4.db`），跟着升会换文件、等于清空用户数据 |
| `FollowRepository` | 新增 `setReminderEnabled`；`upsertWithTmdbInfo` 增加可空 `reminderEnabled`（null = 保持原值），并刷新 `updatedAt` |
| 同步 | `SyncModels.FollowEntry` 增加 `reminderEnabled`/`updatedAt`（带默认值，旧快照兼容）；`SyncMerger` 的追剧 LWW 改用 `max(addedTime, updatedAt)`，否则「只改了开关」的记录会被远端的旧条目覆盖 |

`FollowRepository` 的接口方法**不要带默认参数**：`DataLayerSuspendContractTest` 会把 Kotlin 生成的 `$default` 合成方法判成「非 suspend 的 DB 方法」而失败。

## 八、验证

| 项 | 结果 |
|---|---|
| `:app:compileDebugKotlin` | BUILD SUCCESSFUL |
| `:app:assembleDebug` | BUILD SUCCESSFUL（`AVBox_debug.apk` 约 54 MB，见下方环境说明） |
| `:app:testDebugUnitTest` | BUILD SUCCESSFUL；1640 用例 / 0 失败 / 3 跳过（新增 `FollowReminderRulesTest` 11 条） |
| Room schema | `app/schemas/.../5.json` 已生成，`vodFollow` 含 `reminderEnabled`、`updatedAt` |
| `ui_layer_gate.py` | PASS：19 文件 / 32 处（与基线持平） |
| `null_assert_gate.py` | PASS：0 处裸 `!!` |
| `i18n_gate.py` | PASS：ui 层 0 处中文字面量 |
| `udf_gate.py` | PASS：UDF 硬禁令 0 处 |
| `pkg_cycles.py` | PASS：无新增包环（`ui → follow → data/util` 单向） |

本机 `:pyramid:installDebugPythonRequirements` 被环境的安全删除策略拦截（pip 覆盖安装时 `trash-failed` / 批量删除待确认），
因此本轮构建以 `-x :pyramid:installDebugPythonRequirements` 完成：Kotlin 编译、资源与 manifest 合并、打包链路均已验证，
但产出的 APK 内 Python 依赖可能不完整，**不能直接作为可交付包**；需要在安全删除策略放行的环境重跑一次完整 `assembleDebug`。

### 真机走查（23127PN0CC / Android，MIUI）

| 项 | 结果 |
|---|---|
| 数据库迁移 | `pragma user_version` = 5，`vodFollow` 保留原数据并新增 `reminderEnabled`、`updatedAt` |
| Worker 注册 | `dumpsys jobscheduler` 可见 `androidx.work.systemjobscheduler:u0a348/N @…SystemJobService` |
| 到点送达 | 周期任务自然触发（00:36、00:51 两轮），通知标题/正文正确：`仙逆 / 已更新至第 169 集 · 你看到第 1 集` |
| 逐条开关过滤 | 同一天四条追剧中仅开启者为 `1` 时只发 1 条；关闭的三条零通知 |
| 通知点击 | 点击后 `topResumedActivity = .ui.DetailActivity`，页面剧名为「仙逆」、更新至第 169 集，深链参数正确传达到详情页 |
| 菜单文案切换 | 关闭态显示「开启提醒」，开启态显示「关闭提醒」 |
| 开关落库 | 切换后 `reminderEnabled` 与 `updatedAt` 均更新；详情页面板不点保存不落库（符合预期） |
| 关闭态日程文案 | 「每周二 · 提醒已关闭」+「00:00 更新」正常渲染 |

踩坑备忘（真机复现用）：

1. MIUI 上 `cmd jobscheduler run` 必须带命名空间：`cmd jobscheduler run -n androidx.work.systemjobscheduler -f <pkg> <id>`；不带 `-n` 报 `Could not find job`。job id 从 `dumpsys jobscheduler` 里 `androidx.work.systemjobscheduler:u0a348/<id>:` 取。
2. 但**强制运行对周期任务无效**：WorkManager 会打印 `Delaying execution … because it is being executed before schedule` 并重新排期。要验到点送达只能等自然触发（`Minimum latency` 即下次到期时间）。
3. 应用冷启动时会按全量追剧数据重建 `vodFollow`（`upsert` 去重 → 新 id 覆盖旧 id），因此「改库再冷启动」会被覆盖；正确的做法是**应用运行中**替换 db 文件，或直接走 UI。
4. 通知被点击后会自动消失（`autoCancel`），所以「关闭开关是否撤销已发通知」要在通知仍在时验证。

## 九、刻意未做

1. 全局总开关（只做逐条，避免再加一层设置项）。
2. ~~有新集才提醒的「静默追平」策略：当前只要到点就提醒，宁可多一条也不漏；若要做，判据是 `updatedEpisode > 0 && watched >= updatedEpisode` 时跳过。~~ →
   **2026-12-03 已作为可选项实现**（默认关闭，判据同前），见 `follow-and-health-enhance-20261203.md` §四。
3. 通知内直接展开集数列表 / 多条合并成一条可点条目。
4. ~~提醒时间与 TMDB 实际播出时刻对齐（当前完全按用户设定的小时）。~~ →
   **2026-12-03 已实现日期级对齐**（TMDB 只有 `air_date`，无时刻；小时仍取用户设定），见同一文档 §四。
