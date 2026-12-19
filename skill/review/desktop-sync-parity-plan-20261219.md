# 桌面端多端同步对齐计划（2026-12-19）

> **执行状态：已全部实施（T1~T7），已提交。** 验收：`:desktop:test` 154 例全过、
> `:desktop:compileKotlin` / `:desktop:packageExe` BUILD SUCCESSFUL、5 项门禁全 PASS、
> 打包产物 `--version` 输出 1.4.9 主类加载正常。

配套背景：`.workbuddy/memory/2026-12-19.md`（差异调研）、`desktop-port-tasks-20261204.md`。
本文只定**可执行动作 + 影响面 + 验收 + 回退**，改完按文末命令验收。

## 一、目标与最终决策

桌面主流程已对齐，缺口集中在同步链路。本次把同步链路对齐到下面这个目标态：

| 内容 | 远端文件 | 跨端范围 |
|---|---|---|
| 历史/收藏/追剧/进度 | `avbox-sync-data.json`（现有） | app ↔ PC 同一份 |
| Cookie（`TVBox/` 目录） | `avbox-cookie-backup.txt`（复用 app 文件名） | app ↔ PC 同一份 |
| 设置偏好（KV 白名单） | `avbox-desktop-sync-settings.json`（**新文件名**） | 仅 PC ↔ PC |

用户已拍板：
1. 设置按钮保留，桌面端实现为 **PC 间同步设置**（与 app 独立，靠新文件名隔离）。
2. **移除 WebDAV 整包备份**（`avbox-desktop-backup.zip` 不再走云端，本地 zip 备份保留在 `DesktopLocalPage`）。

本次再拍板两个悬置点：
3. **代理订阅不进 PC 间同步**（第一版）。理由：app 是 `filesDir/proxy` 文件树，桌面是 `desktop_proxy_sub_*` KV，结构不同；订阅带 token，跨端收益低。扩展点留在 §四 T3。
4. **退出时同步要做**，但只挂在真退出路径（`Main.kt` 的 `quit`）与托盘隐藏路径（`closeApp` 的 hide 分支）。真退出用后台线程 + `join(1.5s)` 短等待，慢网络不卡关窗；托盘隐藏不等待，直接后台跑（管理器内部 `withTimeout` 限 10s）。

## 二、现状差异（改什么）

| # | 差异 | 证据 | 处理 |
|---|---|---|---|
| D1 | 桌面另写 `DesktopCloudSyncPage`，未复用共享页 | `desktop/page/DesktopCloudSyncPage.kt` | T1 删除，改 Host |
| D2 | 无设置同步链路 | `DesktopSyncManager` 只有 upload/download/syncData | T3 新增 |
| D3 | 无 Cookie 同步链路 | 桌面无 `TvBoxCookieArchive` 等价物 | T4 新增 |
| D4 | 云同步页有整包备份按钮 | `DesktopCloudSyncPage` 的 upload/download | T5 移除 |
| D5 | **P0 数据丢失**：关同步项会清空云端 | `DesktopSyncManager.kt:213-225` 对 local 和 remote 都 `filteredForSync()` | T2 修复 |
| D6 | URL 规范化不一致 | `DesktopSyncConfig.effectiveBase()` 无 `/dav`+`/AVBox` 自动补 | T6 对齐 |
| D7 | 无退出时同步 | `Main.kt` 只有启动一次 | T7 新增 |

## 三、任务清单

### T1 — UI 复用共享同步页
- 删 `desktop/src/main/kotlin/com/github/avbox/desktop/page/DesktopCloudSyncPage.kt`。
- 新增 `desktop/.../page/DesktopSyncSettingsHost.kt`（文件名用 Host，避免与 `:ui` 的 `SyncSettingsPageKt` 同名冲突），照 app 的 `SyncSettingsHost.kt` 写：
  - `remember { mutableStateOf(DesktopSyncSettingsState.fromKv()) }`；
  - `SyncSettingsActions` 九个回调全部接桌面实现；
  - 调共享 `SyncSettingsScreen(onNavigateBack, state, actions)`。
- `DesktopSettingsPage.kt:167` 的 `SettingsRoute.CloudSync` 改指向新 Host。
- 桌面状态容器放 `desktop/.../data/DesktopSyncSettingsState.kt`（纯数据 + fromKv，`lastResult` 不进共享 State，用 Toast 展示）。
- **验收**：设置 → 多端同步页可打开，6 个手动按钮、4 个同步项开关、加密密码框齐全；共享页 `stringResource` 走 i18n（不再硬编码中文）。
- **回退**：恢复旧 `DesktopCloudSyncPage`，改回路由。

### T2 — 修 P0 数据丢失（禁用项回填）
- 改 `DesktopSyncManager.syncData()`：远端**不**过 `filteredForSync()`，只有本地过；上传时用未裁剪远端回填被禁用项，照 app `SyncManager.kt:100-110`：
  ```kotlin
  val local = DesktopSyncSnapshot.export(dataDir).filteredForSync()
  val remote = remoteEnvelope?.data                    // 不再 filteredForSync
  val merged = if (remote == null) local else DesktopSyncMerger.merge(local, remote.filteredForSync(), now)
  val upload = merged.copy(
      history = if (DesktopSyncSettings.history) merged.history else (remote?.history ?: emptyList()),
      collect = if (DesktopSyncSettings.collect) merged.collect else (remote?.collect ?: emptyList()),
      follow  = if (DesktopSyncSettings.follow)  merged.follow  else (remote?.follow  ?: emptyList()),
      progress= if (DesktopSyncSettings.progress) merged.progress else (remote?.progress ?: emptyList()),
      percent = if (DesktopSyncSettings.progress) merged.percent else (remote?.percent ?: emptyMap()),
      totals  = if (DesktopSyncSettings.progress) merged.totals  else (remote?.totals  ?: emptyMap()),
      watched = if (DesktopSyncSettings.follow)  merged.watched else (remote?.watched ?: emptyMap()),
      tracks  = if (DesktopSyncSettings.progress) merged.tracks  else (remote?.tracks  ?: emptyMap()),
  )
  ```
- 上传/变更判断用 `upload` 而非 `merged`；`changed` 比较基准改为**未裁剪远端**（`gson.toJson(remote)`），避免"只关开关"误判为无变化。
- 同步修正 `filteredForSync()` 的字段归属：`percent` / `totals` 跟随「播放进度」开关，而不是「观看历史」（与 app `SyncConfig.filterEnabled` 一致）。否则"关历史 + 开进度"时远端仍被裁成空 map，回填不触发，云端进度百分比照样被清。
- 补一条单测到 `desktop/src/test/kotlin/.../DesktopSyncManagerTest.kt`（新增）：local 关闭 history、remote 有历史 → merge+upload 后 remote.history 非空。
- **验收**：关掉"观看历史"开关后点双向同步，云端该项仍在（可用 `--selftest-proxy` 或本地 WebDAV 桩核对）。
- **回退**：恢复 `filteredForSync()` 调用（但同时恢复 bug，不建议）。

### T3 — 设置同步（PC ↔ PC）
- 新增 `desktop/.../data/DesktopSyncSettingsWhitelist.kt`，白名单 14 键：
  - 11 个交集键：`API_URL` `LIVE_API_URL` `SUBSCRIBE_LIST` `LIVE_SUBSCRIBE_LIST` `TMDB_ENABLE` `TMDB_API_KEY` `TMDB_API_BASE` `TMDB_IMAGE_BASE` `TMDB_IMAGE_QUALITY` `TMDB_LOGO_ENABLED` `TMDB_POSTER_STYLE`；
  - 3 个桌面行为偏好：`desktop_close_to_tray` `desktop_auto_check_update` `desktop_detail_play_inline`。
  - `snapshot()` / `apply()` 用 `KV.rawGet/rawPut`，与 app 同范式。
- `DesktopSyncConfig` 新增 `SETTINGS_FILE = "avbox-desktop-sync-settings.json"`。
- `DesktopSyncManager` 新增 `uploadSettings()` / `downloadSettings()`（沿用 `DesktopSyncCrypto` 与 `DesktopWebDavClient`，不新建客户端）。
- 下载设置后调 `UiSettingsState.reload()` + `repo.load(useCache=true)` + `ApiLineSignal.notifyChanged()`，与现有 `syncData()` 成功后刷新一致。
- **明确排除**：`desktop_sync_*`（含 WebDAV 密码/加密密码）、`desktop_window_*`、`desktop_gpu_render`、`desktop_home_source`、`desktop_local_folder`、`desktop_proxy_*`/`desktop_proxy_sub_*`、`desktop_vod_config_*`、`desktop_follow_reminder_at`。
- **验收**：两台 PC 间上传/下载设置，订阅/TMDB 生效；app 端读不到该文件（文件名不同）。
- **回退**：删新文件与两个方法，Host 里两个按钮改为 `PlatformToast.show("当前版本不支持")`。

### T4 — Cookie 同步（app ↔ PC）
- 新增 `desktop/.../data/DesktopTvBoxCookieArchive.kt`：zip 打包 `~/AVBox/TVBox/`（排除 `spider.jar`），`exportZip(): ByteArray?` / `importZip(bytes): Int`，照 app `TvBoxCookieArchive.kt` 的目录约定。
- `DesktopSyncConfig` 新增 `COOKIE_FILE = "avbox-cookie-backup.txt"`（与 app 同名）。
- `DesktopSyncManager` 新增 `uploadCookies()` / `downloadCookies()`，用 `DesktopSyncCrypto.seal/open` 加解密（与 app `SyncCrypto` 同格式，可互解）。
- **验收**：app 上传 Cookie 后桌面端能下载并落到 `~/AVBox/TVBox/`，反之亦然；`spider.jar` 不被覆盖。
- **回退**：删新文件与两个方法。

### T5 — 移除 WebDAV 整包备份
- `DesktopSyncManager` 删 `upload()` / `download()`；`DesktopSyncConfig` 删 `REMOTE_FILE`。
- 本地 zip 备份（`DesktopBackup` + `DesktopLocalPage` + `SettingsHome` 的导出/恢复入口）**保持不动**。
- **验收**：云同步页无整包按钮；设置首页"导出备份/从文件恢复"仍可用。
- **回退**：恢复两个方法与按钮（但共享页无对应按钮，需要放回自定义页）。

### T6 — URL 规范化对齐
- `DesktopSyncConfig.effectiveBase()` 照 app `SyncConfig.normalize()`：裸域名补 `/dav`，末段非 `AVBox` 补 `/AVBox`；`url` getter 剥掉展示用的 `/AVBox` 尾段。
- 删除 `remoteDir` 字段及"远端目录"输入框（复用共享页后无位置）。
- `configured` 判据不变。
- **验收**：两端填同一 WebDAV 地址，落到同一路径、同一份 `avbox-sync-data.json`。
- **回退**：恢复 `effectiveBase()` 与 `remoteDir`。

### T7 — 退出时同步
- `Main.kt` 的 `quit` / `closeApp` 在退出或隐藏到托盘前触发一次 `syncData()`：
  - 新增 `DesktopSyncManager.syncOnExit(dataDir)`：仅当 `autoEnabled && configured` 时执行，`withTimeout(10_000)` 包裹，失败只记日志。
  - `quit` 与 `closeApp` 的真退出分支：同步放后台线程，`join(1_500ms)` 短等待后照常退出 —— 慢网络不再把关窗卡住，常见网络仍能跑完。
  - `closeApp` 的 hide 分支：进程仍活，直接后台协程跑，不等待。
- **验收**：开自动同步，改一条观看记录后关窗口，重开确认云端已更新。
- **回退**：删除两处调用。

## 四、明确的边界（本次不做）

- 代理订阅跨端同步（结构不同，见 §一.3）。
- `SyncSettingsScreen` 共享页本身不改（桌面端按现有契约实现全部回调）。
- 备份文件格式兼容（app 的 `SyncBackup` 与桌面 `DesktopBackup` 各自独立）。
- schema 过高的处理差异（手机覆盖/桌面中止，桌面更安全，暂不动）。
- 追剧打卡 `FollowWatched` / 总集数 `EpisodeTotals` 的同步后刷新（app 侧也不刷新，另案）。

## 五、验收命令

```bash
JAVA_HOME=/c/Users/15937/.jdks/jbr-21.0.8 ./gradlew :desktop:compileKotlin --console=plain --init-script gradle/local-mirrors.init.gradle
JAVA_HOME=/c/Users/15937/.jdks/jbr-21.0.8 ./gradlew :desktop:test --console=plain --init-script gradle/local-mirrors.init.gradle
# 装机后自检
AVBox.exe --selftest-proxy ck
```

i18n 门禁 `python .tools/i18n_gate.py`（共享页改动后 ui 层须 0 处硬编码）。

## 六、风险与回退

- **最高风险**：T2 的回填逻辑写错会反向清空本地数据 → 必须先补单测再改 UI。
- **次高风险**：T1 删除旧页后路由指错 → 编译期可发现。
- 全部改动不提交（红线：未经允许不提交）；逐任务可独立回退，按 §三 各任务的回退项执行。

## 七、执行顺序

T2（先修 bug）→ T1（UI 复用）→ T6（URL）→ T3（设置）→ T4（Cookie）→ T5（移除整包）→ T7（退出同步）→ 统一验收。
