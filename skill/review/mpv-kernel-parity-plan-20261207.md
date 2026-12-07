# mpv 内核接入计划（目标：对齐 EXO 全部可对等功能）

> 计划日期：2026-12-07　状态：**P1–P7 已实施（2026-12-08）**，as-built 规范见 `skill/avbox-mpv-kernel-spec.md`
> ⚠️ **落地时有变更**：不再有独立 KV `player_kernel` 与独立设置项「内核实现」。libmpv 直接并入既有 `PlayerCatalog`（`MPV = 9`，与 `MEDIA3 = 2` / `TVBOX = 13` 同表），设置页「播放内核」与播放页「更多 → 播放器」两个原有列表自动各多一项；判据读本次生效的 `playerCfg.pl`。见 spec §14。下文保留计划原文，涉及上述两处均以 spec 为准。
> 前置调研：`FongMi/mpv-android` 可行性评估（本文件 §1）
> 相关规范：`AGENTS.md`（架构不变量 / 交付前必跑）、`skill/avbox-playback-service-spec.md`

---

## 0. 目标与口径

**目标**：为 Android 端增加第二个播放内核 libmpv，让用户在设置里可切换，且**功能面与当前 EXO 内核逐项对齐**。

**「对齐」的定义**（避免自欺）：

| 等级 | 含义 | 验收方式 |
| --- | --- | --- |
| A 完全对等 | 行为一致，用户无感 | 同一 URL 双内核录屏对比 |
| B 等价实现 | 底层机制不同，功能可达且体验相当 | 同一操作序列逐项打勾 |
| C 降级可用 | 能力缩水但明确报出、有替代路径 | 对照表里标注，UI 有提示 |
| D 不支持 | 硬约束，需回退 EXO | 自动回退 + 日志 |

**不在本次范围**：桌面端（已用 libmpv/JNA，见既有实现）、iOS、播放器 UI 重做。

---

## 1. 素材现实（先解决"没有库"这件事）

### 1.1 结论

- `FongMi/mpv-android` **不是库**：README 原文 "mpv-android is **not** a library/module (AAR) you can import into your app"。
- `FongMi/mpv-android` **没有任何 release**：`api.github.com/repos/FongMi/mpv-android/releases` 返回空数组。
- JitPack 对 `com.github.FongMi/mpv-android` 全部 tag 返回 `Error`（fongmi / master / 各 commit 皆然）→ **不存在可用的 Maven 依赖**。
- 自编不可行于本机：`buildscripts/README.md` 明确 "Windows (or WSL) will **not** work"，仅 Linux/macOS；FongMi CI 只出 `armeabi-v7a` + `arm64-v8a`，且依赖 `FongMi/mpv`、`FongMi/FFmpeg` 两个 fork，只支持 `workflow_dispatch`（拿 artifact 要登录）。

### 1.2 采用的素材来源

| 素材 | 来源 | 说明 |
| --- | --- | --- |
| `libmpv.so` + `libplayer.so`（arm64-v8a） | `mpv-android/mpv-android` release `2026-09-17`，`app-default-arm64-v8a-release.apk`（34.3 MB） | **实测该包不是单个 libmpv**：解包 `lib/arm64-v8a/` 共 10 个 so —— `libmpv.so`(7.9M) + `libavcodec/libavformat/libavutil/libavfilter/libavdevice` + `libswresample/libswscale` + `libplayer.so`(22K) + `libc++_shared.so`(1.4M)，**未压缩 31 MB**，全部必须进包 |
| `MPVLib.kt` / `BaseMPVView.kt` | `mpv-android/mpv-android` master `app/src/main/java/is/xyz/mpv/` | 自包含，不依赖 `MPVActivity` / preferences |

**硬约束（会踩的坑）**

1. **JNI 符号强配对**：`MPVLib.kt` 的 `external fun` 与 `libplayer.so` 导出的 `Java_is_xyz_mpv_MPVLib_*` 一一对应。**禁止**把官方 so 配 FongMi 版 `MPVLib.kt`（后者多了 `enqueueCommand` / `getBitmapSubtitleFrame` / `setAudioPcmCapture`），反之亦然 → 运行期 `UnsatisfiedLinkError`。
   → P1 必须做符号校验：`grep -ao "Java_is_xyz_mpv_MPVLib_[A-Za-z0-9_]*" libplayer.so | sort -u` 与 Kotlin 侧 external 清单逐条对齐。
2. **包名不能改**：`is.xyz.mpv.MPVLib` 的包名/类名/方法名是 JNI 符号的一部分，vendored 代码必须保留原包名（与 `master.flame.danmaku` 同理，属于外部包）。
3. **ABI**：当前 `app/build.gradle.kts` 只打 `arm64-v8a`，与之吻合；模拟器（x86_64）需另取 `app-default-x86_64-release.apk` 并加 abiFilter，**默认不做**。
4. **体积**：10 个 so 未压缩合计 31 MB；实测 debug APK 由约 71 MB → **102 MB**（`useLegacyPackaging=true` 下 so 不压缩进 APK）。release 预计 82–84 MB；`splits.abi` 当前关闭，若要控制下载体积需后续开 ABI split。
5. **授权**：libmpv 为 LGPL-2.1+（官方构建未开 `--enable-gpl`）。需随包附 `LICENSE.mpv` 与第三方声明；若后续换用开启 GPL 的构建，则整个 APK 须 GPL，属发布决策，不在本次默认路径。
6. **minify**：release 开 `isMinifyEnabled = true`，`MPVLib` 全靠 JNI 反射调用 → 必须 `-keep class is.xyz.mpv.** { *; }`，否则 release 崩、debug 正常。

---

## 2. 现状取证：EXO 能力清单

`ExoPlayer.kt`（407 行）实现 `KernelPlayer` 契约，并通过额外 ~40 个方法暴露 Media3 能力；UI 层有 **14 处 `as? ExoPlayer` 强转**（`InfoOsdText` 6 处、`PlaybackRetryDelegate` 2 处、`PlayerActionsDelegate` 1 处、`PlayerKernelView.exoPlayer` 等）。这是 parity 的真实边界。

| # | 能力 | EXO 实现位置 | mpv 方案 | 对等 |
| --- | --- | --- | --- | --- |
| 1 | 起播 URL + 自定义 Header | `PlayerEngine.setDataSource` → `MediaSources` + `OkHttpDataSource` | `loadfile` + `--http-header-fields`（逗号分隔、忽略大小写去重） | B |
| 2 | 起播位置 | `setStartPosition` / `prepare` | `--start=<sec>` 或 `seek` 后 `set pause no` | B |
| 3 | 播放/暂停/停止 | `playWhenReady` / `stop` | `set pause yes/no`、`stop` | A |
| 4 | Seek | `seekTo` + ISO RAP 重建 | `seek <sec> absolute exact` | B |
| 5 | 变速 | `PlaybackParameters` | `speed` | A |
| 6 | 音量（左右声道） | `setVolume(l, r)` | `volume`（mpv 无独立 L/R，用 `af=pan` 可补） | B/C |
| 7 | 循环 | `repeatMode` | `loop-file=inf` | A |
| 8 | duration / position | `Timeline` | `duration` / `time-pos` 属性观察 | A |
| 9 | 缓冲百分比 | `bufferedPercentage` | `demuxer-cache-time / cache-duration` 折算 | B |
| 10 | 缓冲事件 701/702 | `STATE_BUFFERING` 桥接 | `paused-for-cache` 属性观察 | B |
| 11 | 起播就绪/首帧 | `STATE_READY` + `MEDIA_INFO_RENDERING_START` | `MPV_EVENT_FILE_LOADED` + `video-first-frame` 属性 | B |
| 12 | 视频尺寸/旋转 | `VideoSize` + `videoSizeListener` | `dwidth/dheight`、`video-params/rotate`、`MPV_EVENT_VIDEO_RECONFIG` | B |
| 13 | 轨道枚举/切换 | `DefaultTrackSelector` + `TrackInfo` | `track-list`（Node）、`aid/vid/sid` | B |
| 14 | 轨道记忆/恢复/默认字幕 | `EngineTrackSelection` + `setContentKey` | 复用同一 KV 记录，按 `lang/title` 匹配 mpv track id | B |
| 15 | 内嵌字幕延时 | `setInternalSubtitleDelay` | `sub-delay` | A |
| 16 | 字幕 cues 给自定义渲染 | `setOnCuesListener(List<Cue>)` | **拿不到 Cue**：mpv 用 libass 内嵌渲染；自定义 cue 渲染关闭 | D→C |
| 17 | 截图 | `doScreenShot` / `grabThumbnail` | 同名 `grabThumbnail(dim)` 直接可用；View 层 `PixelCopy` 兜底 | A |
| 18 | 渲染模式 Surface/Texture | `PLAY_RENDER` + 两个 RenderView 工厂 | `BaseMPVView : SurfaceView`，**只有 Surface**；Texture 模式需自绘 GL 桥（不做） | C |
| 19 | 画面比例/裁剪/旋转 | Media3 scale + `EffectCanvas` | `video-aspect-override` / `panscan` / `video-rotate` | B |
| 20 | 硬解/软解切换 | `EXO_DECODE` → `CodecPreferences` | `hwdec=mediacodec` / `mediacodec-copy` / `no` | B |
| 21 | 解码器名/软硬/10bit 探测 | `VideoCodecObserver` + `AnalyticsListener` | `video-codec`、`hwdec-current`、`video-params/pixelformat` | B |
| 22 | 音频编码探测/AAC 偏好 | `AudioCodecProbe` / `AudioDecoderLookup` | `audio-codec-name`、`aid` | B |
| 23 | 丢帧/重缓冲/帧率 | `droppedFrames` / `rebufferCount` / `measuredFrameRate` | `frame-drop-count`、`decoder-frame-drop-count`、`estimated-vf-fps` | B |
| 24 | 错误分类与重试 | `RetryPolicy` + `lastError*` 七项 | `MPV_EVENT_END_FILE(reason, error, errorString)` 解析 + HTTP 状态嗅探 | C |
| 25 | 磁盘缓存 | `PlayerCache`(SimpleCache) + 预加载共享 | `--cache-on-disk`（语义不同，与 EXO 缓存**不可共享目录**） | C |
| 26 | 预加载预热 | `prewarmKernel` + `PreloadManagerHolder` | `create()` 后 idle 预热 | B |
| 27 | 直播低延迟 | `PLAYER_IS_LIVE` + `LivePlayerManager` | `--profile=low-latency` + `cache-pause` | B |
| 28 | 画面特效（Anime4K） | `PictureEffects` + GL `Effect` 链 | `--glsl-shaders`（需确认构建带 shader 支持） | C |
| 29 | HDR / Dolby Vision 识别 | `isPictureHdrSource`（Format colorInfo） | `video-params/primaries|gamma|sig-peak` | B |
| 30 | 隧道模式 | `PLAY_TUNNEL` | mpv 无等价能力 | D |
| 31 | ISO/蓝光导航（UDF/BDAV/M2TS/播放列表/RAP seek） | `player/engine/iso/*` 30+ 文件 | mpv 需 libbluray，官方构建未开 | D→回退 |
| 32 | HLS 降级重试 / M3U8 净化 / BDAV 重试 | `PlayerEngine.retriedAsHls/LowerVariant/Bdav` | HLS 由 ffmpeg demuxer 处理；净化后的 URL 仍走本地代理 | C |
| 33 | 弹幕时钟 | `PlayerKernelView` 的 Choreographer 追赶，读 `currentPosition/isPlaying` | 契约 `PlaybackClock` 已中性化，无需改动 | A |
| 34 | 画中画 | `PictureInPictureHelper`（依赖 Activity + View） | SurfaceView 形态在 PiP 下可用 | B |
| 35 | 后台/锁屏/音频焦点/音乐 Session | `PlaybackService` + `MusicSessionDelegate` + `PlayerAudioFocus` | mpv AO 走 AudioTrack，焦点仍由宿主控制 | B |
| 36 | 进度保存/恢复/上报 | `PlaybackProgressTracker` | 复用，只依赖 position/duration | A |

**结论**：36 项里 A/B 级 26 项、C 级 8 项、D 级 2 项（隧道、ISO 蓝光导航）。D 级项采用「能力探测 + 自动回退 EXO」，不假装对等。

---

## 3. 架构改动

### 3.1 新增文件

```
app/src/main/java/is/xyz/mpv/            # vendored，禁止改包名（JNI 符号）
├── MPVLib.kt                            # 官方 master 版本，external 清单 = so 符号
└── BaseMPVView.kt                       # 只保留渲染/生命周期，不含手势与 prefs

app/src/main/jniLibs/arm64-v8a/
├── libmpv.so                            # ~30 MB
└── libplayer.so                         # JNI 壳

app/src/main/java/com/github/avbox/osc/player/mpv/
├── AvboxMpvView.kt                      # : BaseMPVView，实现 initOptions/postInitOptions/observeProperties
├── MpvOptions.kt                        # 选项常量表（网络/缓冲/字幕/hwdec/渲染）
├── MpvKernelPlayer.kt                   # : KernelPlayer()，状态机 + 事件/属性桥接
├── MpvRenderView.kt                     # : PlayerRenderView，包 AvboxMpvView
└── MpvCapabilities.kt                   # 内核能力探测（isoNeeded / textureRender 等）
```

### 3.2 修改点（尽量小）

| 文件 | 改动 |
| --- | --- |
| `:core KVKeys` | ~~新增 `PLAYER_KERNEL`~~ → 复用既有 `PLAY_TYPE`（`MpvKernel.PLAY_TYPE = 9`） |
| `BasePlayerView.createPlayer()` | 按 `KV` 返回 `MpvKernelPlayer` 或 `ExoPlayer`；mpv 不可用（so 加载失败）时静默回落 |
| `BasePlayerView.renderViewFactory()` | mpv 内核时返回 `MpvRenderViewFactory` |
| `PlayerKernelView` | `exoPlayer` 取值处保持 `as? ExoPlayer`（空安全）；新增 `mpvKernel` 访问器 |
| `player/controller/InfoOsdText` 等 14 处 `as? ExoPlayer` | P5 统一改为 `KernelCapabilities` 判据，避免 UI 依赖 Media3 类型 |
| `app/proguard-rules.pro` | `-keep class is.xyz.mpv.** { *; }`、`-keepclassmembers class is.xyz.mpv.** { *; }` |
| 设置页 | 新增「播放内核」项（Exo / mpv），切换后 `requireKernelRebuild()` 重建 |

### 3.3 状态机复用

`PlaybackStateMachine`（`:core`）+ `deriveKernelPlayState` 已是中性实现，`MpvKernelPlayer` 只需把 mpv 的 `pause` / `idle-active` / `eof-reached` 折算成 `KernelPlayback` + `playWhenReady`，无需新写状态机。

---

## 4. 分期任务

### P1 骨架（已实施 2026-12-07）— 目标：能起播

- [x] 取 so、符号校验、落 `jniLibs`：`libplayer.so` 导出 17 个 `Java_is_xyz_mpv_MPVLib_*`，与 vendored `MPVLib.kt` 的 17 个 `external fun` **一一对应，无缺无多**
- [x] vendored `MPVLib.kt`（官方 master，原样）+ `BaseMPVView.kt`（唯一改动：`attrs` 允许 null）
- [x] `MpvOptions` / `AvboxMpvView` / `MpvKernelPlayer` / `MpvRenderView` / `MpvKernel`（选择器+回落）
- [x] ~~KV 开关 `player_kernel` + 独立设置项「内核实现」~~ → 并入 `PlayerCatalog` 条目 `MPV = 9`，`createPlayer`/`buildRenderFactory`/`setRenderViewFactory` 走同一判据 `usesMpvKernel()`
- [x] proguard `-keep class is.xyz.mpv.**`
- **验收**：`:app:compileDebugKotlin` 一次通过；`:app:assembleDebug` BUILD SUCCESSFUL；APK 内 `lib/arm64-v8a/` 含 10 个 so；debug APK 102 MB
- **真机验证（MI 9 / cd57e506，重签 debug 包覆盖安装，保留用户数据）**：
  | 项 | 结果 |
  | --- | --- |
  | so 加载 | `mpvAvailable=true`，`PlayerCatalog.exists(9)=true`，设置页「播放内核」下拉出现 `libmpv` |
  | 起播 | 1290×720 片源出画面，`event: file-loaded / video-reconfig / playback-restart` 齐全 |
  | 暂停/恢复 | 正常，控制条图标与时间同步 |
  | Seek | 双击快进触发 `event: seek` + `playback-restart`，画面跳转正确 |
  | 弹幕 | 正常叠加（2223 条加载、时钟启动） |
  | 内嵌字幕 | libass 渲染正常（"太平洋某处"） |
  | 信息 | 分辨率 720P、网速 77–260KB/s 均有值 |
  | 进度 | 退出后写入历史（33%），恢复位置 89.8s 生效 |

### P1 实施中发现并已修复的坑（都会在后续阶段复现，写进规范）

1. **libmpv 内置 CA 不认站点证书链**：`curl:error TLS certificate verification failed` → 所有 https 源直接 `end-file`。
   → 新增 `MpvCaBundle`：把 `/system/etc/security/cacerts` + `/apex/com.android.conscrypt/cacerts` 的 PEM 合并成 `files/mpv/system-cacerts.pem`，`--tls-ca-file` 指过去（129 张证书）。**这是 mpv 内核能否落地的前置条件**。
2. **禁止设全局 `user-agent`**：站点 header 里已带 UA，叠加后重复发头 → 源直接 403（实测 mgzy 源）。只走 `http-header-fields`。
3. **切换内核不生效**：启动时 `KERNEL_PREWARM` 预热出的旧内核仍存活，起播沿用它 → 切了 mpv 还在跑 Exo。
   → `KernelConfigApplier.applyConfig()`：每次起播前注入 `playerCfg.pl`，比对变化则 `requireKernelRebuild()`，起播时 release + 重建渲染工厂 + initPlayer + addDisplay。
4. **SurfaceView 残留**：mpv 视图停播后不会退场，退出播放页会浮一块带最后一帧的黑板在详情页上。
   → `AvboxMpvView.hideSurface/showSurface`，在 `detachVideoSurface` / `release` / `clearVideoFrame` / `coverVideoFrame` 调用；起播时 `showSurface`。
5. **待修（记入 P2）**：暂停态 seek 后 UI 时间不刷新（帧已跳、`time-pos` 未回灌到进度显示）；进度条点击的命中区偏小，双击快进正常。

### P2 播放控制 parity（#1–#12）— 已实施 2026-12-08

- [x] 起播位置：`start=<sec>` + `pause=yes` 再 `loadfile`（避免起播瞬间漏帧）
- [x] `seek`：绝对 seek + **乐观更新 `positionMs`**（修 P1 遗留"暂停态 seek 后 UI 时间不刷新"）
- [x] pause / stop / reset / 循环 / 变速（`speed`）/ 音量（`volume`，双声道同值）
- [x] `duration` / `positionMs` 双向（`time-pos` / `duration` 属性）
- [x] 缓冲折算：`demuxer-cache-time / duration` → `bufferedPercentage`（不用 `cache-buffering-state`，那是百分比不是时间）
- [x] 701/702 走控制层既有逻辑，内核无关
- [x] 首帧信号：`FILE_LOADED` **或** `time-pos > 0` 先到者触发 `MEDIA_INFO_RENDERING_START`
- [x] 尺寸与旋转：`dwidth/dheight` → `onVideoSizeChanged`；`video-rotate`
- [x] 进度条命中区 30dp → 42dp（修 P1 遗留 2）
- **真机**：横屏播放页 `1280x720 · 720P`、`02:15 / 06:19`、`56KB/s`、暂停态 seek 后时间条即时刷新

### P3 轨道与字幕（#13–#16）— 已实施 2026-12-08

- [x] `track-list` 全字段解析（`type/lang/title/codec/default/selected/forced/external`）；`type` 常量对齐 `C.TRACK_TYPE_*`（1/2/3）
- [x] `aid` / `vid` / `sid` 切换，`selectTrack()` 统一入口
- [x] 轨道记忆恢复：延迟到 `FILE_LOADED`（`restoreTracksPending`），尊重 `SUBTITLE_OFF`
- [x] 默认字幕：`loadDefaultSubtitleTrack()` / `ensureSubtitleTrackSelected()`
- [x] `sub-delay`（毫秒 → 秒）、双字幕（`secondary-sid` + `secondary-sub-visibility`）
- [x] 外部字幕 `sub-add <path> [select|auto]`
- [x] 内嵌字幕改 libass：`cueRenderSupported=false`，播放页字幕分支全部中性化
- **未实测**：多音轨/多字幕片源的真实切轨（当前源无多轨），代码路径与日志就绪

### P4 网络、缓存与错误（#24–#26、#32）— 已实施 2026-12-08

- [x] header 注入：`http-header-fields`（忽略大小写去重，**不设全局 UA**）
- [x] 代理 URL / HLS / RTMP 直给 mpv（`lavf` 侧支持）；`parse=1` / `playUrl` 二级 / `proxy://` 明确报不支持
- [x] `cache-on-disk` + `demuxer-cache-dir`（`cache/mpv-cache`，与 EXO `SimpleCache` 隔离），运行期可切
- [x] 缓冲水位：点播 150MiB/20s，直播 48MiB/3s
- [x] `tcpSpeed` 取 `cache-speed`（OSD 与 EXO 吞吐取 max）
- [x] 错误分类：`HTTP error NNN` / TLS / decode 关键字 → `KernelError` + `KernelErrorSource`
- [x] 重试与换源全部复用 `PlaybackRetryDelegate`（软解回退、换线、换源零复制）
- **已知差异**：HLS 分片连续失败时 mpv 自己 `skipping` 继续，表现为画面停顿数秒而非报错（EXO 会走重试）。实测源：`hls: Failed to open segment 122 ... failed too many times, skipping`

### P5 画面、特效与信息面板（#17–#23、#28–#30）— 已实施 2026-12-08

- [x] 截图：`MPVLib.grabThumbnail(0)`（不受系统 Surface 截图限制）
- [x] 比例/裁剪：`video-aspect-override` + `panscan`（§6.4 映射表）
- [x] `hwdec` 切软/硬（运行期属性）；解码器名、像素格式、帧率、丢帧、码率进 `KernelMediaInfo`
- [x] HDR 探测：`video-params/primaries|gamma|sig-peak` → `isPictureHdrSource()`
- [x] Anime4K → `glsl-shaders`（assets 解包 `files/anime4k`，回读判定生效；**播放中切档位**由 `pumpPictureSync()` 消费 `Anime4kStatus.takeChainSync()` 热更新）
- [x] 画面预设（亮度/对比/饱和/gamma/hue）→ mpv 同名属性
- [x] 信息面板：`InfoOsdText` 全量改读 `KernelMediaInfo`，内核名显示 `libmpv` / `ExoPlayer (Media3)`
- [x] 14 处 `as? ExoPlayer` 判据全部中性化（播放页/字幕/重试/控制器/音乐会话）
- **真机**：`echo-anime4k mpv chain ... applied=true`（此前 `size 0x0 not hit` 已修）；全屏几何 `margin(210/210/0/0)` 居中
- **未实测**：4K HDR 片源 tone mapping（无片源）

### P6 播放页集成（#27、#33–#36）— 已实施 2026-12-08

- [x] 弹幕时钟：直接读内核 `positionMs`，无需额外对齐（时钟源唯一）
- [x] PiP：**系统只缩图层、缓冲区保持全屏**（`dumpsys SurfaceFlinger` 取证）→ `pipMode` 锁全屏尺寸，窗口内画面填满；进出不断流
- [x] 后台/锁屏：`surfaceDestroyed` 只摘视频（`vo=null`），音频/时钟继续；回前台 `surfaceCreated` 自动恢复
- [x] 通知栏控制：走 `MediaSessionCompat` + `PlaybackEngine`，内核无关（mpv 侧只实现 play/pause/seek）
- [x] 音频焦点：`PlayerAudioFocus` 复用
- [x] 直播低延迟：直播档位缓冲水位（48MiB/3s）
- [x] 预加载：`supportsParallelPreload=false`（`MPVLib` 进程单例），`PlayContainer` 据此降级
- [x] 进度保存恢复：`PlaybackProgressSampler` 复用，真机实测 244s 续播
- [x] **播放页内切换内核**（2026-12-08 补）：参数面板「播放器」里并列 `Media3` / `libmpv`，原地重建内核后从当前位置续播；走 `view.replay(false)+start()` 而非 `replayCurrentAddress()`，出画 6.5s（exo）/12s（mpv），对比重新解析地址的 73s。规范见 spec §14
- **未实测**：后台 30 分钟浸泡（需长时间守机）、直播页切换内核

### P7 收尾 — 已实施 2026-12-08

- [x] ISO/蓝光：`MpvKernel.requiresExoKernel(url)` 探测（`data:` / `.iso/.m2ts/.mts/.bdmv/.vob` / `bluray`）→ 回落 EXO，且渲染工厂与内核**同一判据**（否则黑屏）
- [x] 门禁全跑：`ui_layer_gate` 10/11（基线 19/32）、`udf_gate` 0、`i18n_gate` 0、`null_assert_gate` 0
- [x] 体积：debug APK 101.6 MiB（含 10 个 so，未压缩约 31 MB）
- [x] 文档：`skill/avbox-mpv-kernel-spec.md`（选项表 / 映射表 / 表面几何 / 14 条坑 / 升级流程）
- **未实测**：ISO/蓝光真实片源回落（无片源，仅代码路径 + 选择器日志就绪）

---

## 5. 明确不对等项（写进产品文案，不做隐性降级）

| 项 | 原因 | 处理 |
| --- | --- | --- |
| 隧道模式（tunneling） | mpv 无隧道直通路径 | 设置项在 mpv 下灰置并说明 |
| ISO/蓝光导航 | 缺 libbluray；EXO 有整套自定义 extractor | 自动切回 EXO |
| 字幕 cue 级自定义渲染 | mpv 输出文本/ASS 事件，无 Media3 `Cue` 结构 | 用 libass 内嵌；自定义字幕样式能力收敛 |
| Texture 渲染模式 | `BaseMPVView` 为 SurfaceView | 设置项在 mpv 下锁定 Surface |
| Media3 `Format` / `Effect` 类型 | 类型层面不可替代 | 引入中性 `KernelCapabilities` + OSD 字段 |

## 6. 验收命令

```bash
# 构建（本机配方见 BUILD.local.md）
.\gradlew.bat :app:assembleDebug --console=plain
# 单测（仅改动 core/ui 时）
.\gradlew.bat :core:jvmTest :ui:jvmTest --console=plain
# 门禁（.tools/ 下实际存在这四个；playstate 已并入 udf_gate）
python .tools/ui_layer_gate.py && python .tools/udf_gate.py && python .tools/i18n_gate.py && python .tools/null_assert_gate.py
# 产物校验
unzip -l app/build/outputs/apk/debug/AVBox_debug.apk | grep -E "libmpv|libplayer"
# 真机：内核/表面/几何
adb shell grep -E "echo-kernel:mpv|echo-mpv-surface-size|echo-mpv-geom" /sdcard/AVBox/log/avbox.log
```

## 7. 风险

1. **so 与 Kotlin 版本漂移**：官方 master 的 `MPVLib.kt` 可能领先 release so → 以 **so 实际符号**为准，多出的 Kotlin 方法必须删掉（本次以 release 为准做校验）。
2. **单例约束**：`object MPVLib` 全局单实例，`create()` 只能一次 → mpv 下预加载只能串行（`supportsParallelPreload=false`）。
3. **首帧时序**：`force-window` + `vo` 与 Surface 生命周期耦合。**PiP 已有定论**（§P6：系统只缩图层、缓冲区保持全屏，必须锁全屏尺寸 + 不在 PiP 里重建 VO），剩余风险在 Activity 重建/旋转中间态。
4. ~~播放页大量逻辑以 `ExoPlayer` 类型做判据~~ → P5 已全量中性化（`KernelPlayer` / `KernelMediaInfo` / `cueRenderSupported`）。
5. **上游源抖动下的行为差异**：HLS 分片连续失败时 mpv 静默 `skipping`，表现为画面停顿而非报错/换源，用户侧观感与 EXO 不同（已记入 §5 与规范 §7）。
