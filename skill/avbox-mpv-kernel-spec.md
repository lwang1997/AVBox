# AVBox mpv 内核 Spec（as-built：双内核契约、选项表、映射表、坑）

> 项目：AVBox（TVBox OSC fork；仓库根 = 本文件所在目录的上一级）
> 配套：先读 `SKILL.md`（通用规范 + 文档地图）与 `avbox-playback-service-spec.md`（播放服务化 / 内核契约 `KernelPlayer`）。
> 状态：**as-built 规范（2026-12-08）**。P1–P7 已落地（P1 骨架 2026-12-07，P2–P7 2026-12-08），真机（MI 9 / `cd57e506`）验证。
> 触发背景：`review/mpv-kernel-parity-plan-20261207.md`（36 项 EXO 能力对照 + 分期）。本文是落地后的**说明书 + 踩坑记录**，不是待执行方案。
> ⚠️ **改 `player/mpv/**`、`is/xyz/mpv/**`、`KernelPlayer` 契约、渲染工厂/表面尺寸逻辑前必读**，尤其 §6（表面几何）与 §10（坑）。

## 0. 一句话

libmpv 作为**第二内核**接在既有 `KernelPlayer` 契约下：宿主（`BasePlayerView` / `PlayerKernelView` / 播放页）对内核换代透明，`ExoPlayer` 与 `MpvKernelPlayer` 二选一。**选择复用既有的 `play_type`**（`PlayerCatalog` 条目 `MPV = 9`），因此设置页「播放内核」与播放页「更多 → 播放器」这两个**原有**入口天然就能选到它，KV `play_type` 持久化，**不新增任何设置分组**；视频/直播/音乐共用一套控制层与状态机。

## 1. 素材与 JNI 契约（不可协商）

| 项 | 内容 |
| --- | --- |
| 来源 | `mpv-android/mpv-android` release `2026-09-17` 的 `app-default-arm64-v8a-release.apk` 解包 |
| so | 10 个落 `app/src/main/jniLibs/arm64-v8a/`：`libmpv / libavcodec / libavformat / libavutil / libavfilter / libavdevice / libswresample / libswscale / libplayer / libc++_shared`（未压缩约 31 MB） |
| Kotlin 壳 | `app/src/main/java/is/xyz/mpv/MPVLib.kt`（官方 master 原样）、`BaseMPVView.kt`（**唯一改动：`attrs` 允许 null**，便于直接 new） |
| 包名 | **`is.xyz.mpv` 不可改**：`libplayer.so` 导出 17 个 `Java_is_xyz_mpv_MPVLib_*`，与 `MPVLib.kt` 的 17 个 `external fun` 一一对应 |
| 校验 | `nm -D --defined-only libplayer.so \| grep Java_is_xyz` 必须恰好 17 条且与 Kotlin 侧同名；**多出的 Kotlin 方法会 `UnsatisfiedLinkError`** |
| 混淆 | `app/proguard-rules.pro`：`-keep class is.xyz.mpv.** { *; }` + `-keepclasseswithmembernames class is.xyz.mpv.** { native <methods>; }` |
| 单例 | `object MPVLib` 进程级，`create()` 只能一次；因此 **mpv 下不支持并行预加载**（`supportsParallelPreload = false`） |

**没有 AAR / 没有 JitPack**：只能 vendored 代码 + so，升级 mpv 时按 §11 顺序重做符号校验。

## 2. 分层与文件

| 文件 | 职责 |
| --- | --- |
| `player/mpv/MpvKernel.kt` | 选择器：`PLAY_TYPE = 9`、`isSelected(playType)` / `isAvailable()` / `shouldUseMpv(url, playType)` / `requiresExoKernel(url)` / `create()` |
| `player/mpv/MpvKernelPlayer.kt` | 内核实现：`KernelPlayer` 全接口 + 扩展能力面，属性/事件 → 状态机，错误分类 |
| `player/mpv/AvboxMpvView.kt` | `BaseMPVView` 子类：选项装配入口、属性观察、日志转发、`hideSurface/showSurface`、**表面尺寸契约（§6）**、`pipMode` |
| `player/mpv/MpvRenderView.kt` | `PlayerRenderView` 接缝：把渲染视图塞进 `playerFrame`，缩放模式 → `video-aspect-override` + `panscan`，截图走 `MPVLib.grabThumbnail` |
| `player/mpv/MpvOptions.kt` | 选项表（§3） |
| `player/mpv/MpvCaBundle.kt` | 系统 CA 合并包 → `files/mpv/system-cacerts.pem`（落地前置条件，见 §10 坑 1） |
| `player/mpv/MpvAnime4k.kt` | Anime4K → `glsl-shaders`（assets 解压到 `files/anime4k`） |
| `player/core/KernelMediaInfo.kt` | **内核无关**媒体信息快照，UI/OSD 只读它，不再读 Media3 `Format` |
| `player/core/KernelError.kt` | `KernelError.KIND_*` / `TRACK_*` + `KernelErrorSource`（错误分类契约） |

渲染工厂与内核**同一判据**：`BasePlayerView.usesMpvKernel()` = `MpvKernel.shouldUseMpv(playUrl, kernelPlayType)`，`buildRenderFactory()` / `setRenderViewFactory()` / `initPlayer()` / `createPlayer()` 全部走它。两者错配 = 黑屏（见 §10 坑 5）。

## 3. 选项表

### 3.1 init 前（`MpvOptions.applyInit`，只有第一次 attach 生效）

| 选项 | 值 | 说明 |
| --- | --- | --- |
| `config` | `no` | 不读用户 mpv.conf（`BaseMPVView.initialize` 先设 `yes`，这里覆盖） |
| `vo` / `gpu-context` / `gpu-api` | `gpu` / `android` / `opengl` | Android 唯一直通组合 |
| `gpu-sw` | `no` | 强制 GPU 渲染路径 |
| `hwdec` | `mediacodec`（软解 `no`） | 零拷贝；失败降级 `mediacodec-copy` |
| `hwdec-codecs` | `h264,hevc,vp8,vp9,av1,mpeg2video,mpeg4` | |
| `keep-open` | `yes` | 播完保留最后一帧（与 EXO `COMPLETED` 表现一致） |
| `cache` | `yes` | |
| `demuxer-max-bytes` / `max-back` / `readahead-secs` | 点播 `150MiB / 50MiB / 20`；直播 `48MiB / 16MiB / 3` | 直播低延迟基线 |
| `network-timeout` | `15` | |
| `sub-auto` | `no` | 只认显式 `sub-add`（避免同目录字幕乱入） |
| `sub-bold/ border-size / shadow-offset / margin-y` | `no / 2.4 / 0 / 24` | 与既有 OSD 观感对齐 |
| `secondary-sub-visibility` | `yes` | 双字幕 |
| `input-default-bindings` / `input-vo-keyboard` / `osc` / `osd-level` | `no / no / no / 0` | 全部交互由 Compose 控制层做 |
| `msg-level` | `all=warn` | 错误分类靠它（§7） |
| `terminal` / `ytdl` | `no` | Android 无终端；禁 yt-dlp 外部依赖 |
| `screenshot-sw` | `yes` | |
| `audio-pitch-correction` | `yes` | 倍速不变调 |
| `video-sync` / `interpolation` / `deband` | `audio / no / no` | 与 EXO 直出对齐 |
| `tls-verify` / `tls-ca-file` | `yes` / `files/mpv/system-cacerts.pem` | **不设就全线 TLS 失败** |

**不在 init 定死的**：`cache-on-disk`（随「边下边存」运行期切，目录 `cache/mpv-cache` 与 EXO `SimpleCache` 隔离）。

### 3.2 init 后（`applyPostInit`）

`force-window=no`（`surfaceCreated` 才置 `yes`）、`idle=once`。

### 3.3 运行期属性

| 用途 | 属性 |
| --- | --- |
| 播放控制 | `pause` / `speed` / `volume` / `loop-file` / `start`（起播位置） |
| 轨道 | `aid` / `vid` / `sid` / `secondary-sid` |
| 字幕 | `sub-delay` / `sub-visibility` / `sub-ass-override` |
| 画面 | `video-aspect-override` / `panscan` / `video-rotate` / `video-zoom` / `brightness` / `contrast` / `saturation` / `gamma` / `hue` |
| 画质 | `glsl-shaders`（Anime4K）、`deband` |
| 网络 | `http-header-fields`（header 注入）、`demuxer-cache-dir` + `cache-on-disk` |
| 表面 | `android-surface-size`（见 §6，**写权限只在两处**） |

## 4. 属性 → 状态映射

| mpv 属性 | 映射到 | 备注 |
| --- | --- | --- |
| `time-pos` | `positionMs` | 顺手在 `> 0` 且未起播时补 `notifyRenderingStart()` |
| `duration` | `durationMs` | 直播为 0/NaN → 不覆盖 |
| `eof-reached` | `COMPLETED` | 配合 `keep-open` |
| `paused-for-cache` | `BUFFERING` / `onInfo(BUFFERING_*)` | `rebufferCount++` |
| `demuxer-cache-time` / `duration` | `bufferedPercentage` | 不能用 `cache-buffering-state`（它是 0–100 的百分比，非时间） |
| `cache-speed` | `tcpSpeed` | 与 EXO 吞吐取 max（OSD 显示） |
| `dwidth` / `dheight` | `videoWidth/Height` + `onVideoSizeChanged` | **首个非零值触发画面增强应用**（§9） |
| `video-params/pixelformat` / `primaries` / `sig-peak` | `KernelMediaInfo`（HDR/10bit 判定） | |
| `video-codec` / `video-format` / `hwdec-current` | 解码器名 / `videoDecodeKind` | 信息面板 |
| `estimated-vf-fps` / `frame-drop-count` | 帧率 / 丢帧 | |
| `track-list/*` | `TrackInfo` | 见 §8 |
| `vo-configured` | 渲染是否就绪（调试） | |
| `seeking` / `core-idle` | 内部判定 | |

## 5. 事件映射

| 事件 | 处理 |
| --- | --- |
| `MPV_EVENT_FILE_LOADED` | `stateMachine.onPrepared()` + `onPrepared()`；刷新 `track-list`；应用画面预设；恢复轨道记忆；补 header；补 `sub-delay`；首帧信号 |
| `MPV_EVENT_VIDEO_RECONFIG` | 重读 `dwidth/dheight`（换集/换清晰度） |
| `MPV_EVENT_END_FILE` | 按 `reason` + 错误分类给 `COMPLETED` 或 `ERROR`（§7） |
| `MPV_EVENT_PROPERTY_CHANGE` | 分派到 §4 的映射 |
| LogObserver（`warn`+） | 收集 `HTTP error NNN` / TLS / decode 关键字，喂 `KernelErrorSource` |

## 6. 表面尺寸与画面几何（**最易错的一段**）

### 6.1 契约

- **`android-surface-size` 只能由 `surfaceChanged` 写**（`BaseMPVView` 原生行为），另一处例外是 `AvboxMpvView.syncSurfaceSize()`，仅用于「surface 已存在但回调不会再触发」的补同步（`start()` / `showSurface()`）。
- **不要在 `onSizeChanged` 里写**：那一刻布局刚算完、Surface 缓冲区还没 resize。实测按视图尺寸提前写入会让 mpv 用错位视口渲染 → 画面缩在角落 / 整块黑。写过一次，已回退（见 §10 坑 6）。
- 尺寸收敛判据不是 `surfaceChanged` 的入参，而是 **mpv 自己的 `osd-dimensions`**：`osd-dimensions/w|h` = VO 认为的窗口，`margin(l/r/t/b)` = 视频区四边留黑。三者与截图对得上才算对。

### 6.2 画中画（PiP）：**系统只缩图层，不重分配缓冲区**（定论）

`dumpsys SurfaceFlinger` 实测（MI 9 / Android 10，PiP 窗口 482×271）：

```
BufferStateLayer (SurfaceView[...DetailActivity](BLAST))
  pos=(558,1503)  size=(2340,1080)  tr=[0.21,0.00][0.00,0.25]
  activeBuffer=[2340x1080, RGBx_8888]
```

即 **Surface 缓冲区仍是全屏 2340×1080**，由合成器按 `tr` 缩放贴到 482×271 的 PiP 窗口。推论：

1. PiP 下若把 `surfaceChanged` 报的 482×271 写给 `android-surface-size`，mpv 会用 482×271 的视口在 2340×1080 缓冲区里渲染 → 再被合成器缩 0.21 → 画面缩成 **99×57 的左下角小块**（482×0.21 ≈ 99，实测 99×66）。这就是"小窗里画面缩成一角"的真因。
2. 正确做法：**PiP 期间锁住全屏尺寸**，让 mpv 照常整屏渲染、由合成器缩小。实现 = `AvboxMpvView.pipMode`（由 `DetailActivity` / `LivePlayActivity` 的 `onPictureInPictureModeChanged` → `PlayerKernelView.setPipMode()` 显式告知），`surfaceChanged` / `syncSurfaceSize` 在该标志下直接返回。
3. **不要**在 PiP 里重建 VO（`vo=null` → `vo=gpu`）来"逼重绘"：会丢掉当前帧，小窗要等下一个关键帧才恢复（表现为数秒黑屏）。表面重建后 mpv 自己会补帧。
4. 不要依赖 `Activity.isInPictureInPictureMode` 探测（Context 链可能落到不在 PiP 的宿主 Activity，实测恒 false），一律走显式标志。

### 6.3 正常路径的几何基线（1080×2340 设备，横屏 2340×1080，16:9 片源）

`osd=2340x1080 margin(l=210 r=210 t=0 b=0)` —— 左右各 210 = (2340 − 1080×16/9)/2。截图非黑区应为 `x∈[210, 2130)`。

### 6.4 缩放模式映射（与 EXO `SCREEN_SCALE_*` 对齐）

| 模式 | mpv |
| --- | --- |
| 默认 / 原始比例 | `video-aspect-override=-1`，`panscan=0` |
| 16:9 / 4:3 | `video-aspect-override=1.7778 / 1.3333` |
| 铺满 | `video-aspect-override=viewW/viewH`（需视图已完成布局，故在 `onLayoutChange` 里补一次） |
| 居中裁剪 | `panscan=1` |

## 7. 错误分类与重试

- `classifyError(line, reason)`：正则抓 `HTTP error (\d{3})` → `KernelError.KIND_NETWORK` + `lastErrorHttpStatus`；TLS 关键字 → NETWORK；`vd:`/`video` + decode 关键字 → `KIND_DECODE` + `TRACK_VIDEO`（触发软解回退）。其它 → `KIND_UNKNOWN`。
- `KernelErrorSource` 的 8 个默认实现字段供 `PlaybackRetryDelegate` 的三个 error 探针使用（`softwareDecodeCandidateName()` / `hardDecodeCandidateName()` / `selectedVideoMimeType()`）。**重试阶梯、换线、换源、软硬解回退全部复用 EXO 那套逻辑，mpv 侧零复制**。
- `MPV_EVENT_END_FILE` 的 `reason`：`EOF` → COMPLETED；`ERROR` + 分类 → ERROR。
- HLS 分片失败（`Failed to open segment N` / `failed too many times, skipping`）**不产生 ERROR**：mpv 自己跳过继续。实测上游源抖动时表现为**画面停顿数秒**而非报错，这是 mpv 与 EXO 的行为差异，属 §5「不对等」范围。

## 8. 轨道与字幕

- `getTrackInfo()` 解析 `track-list/count` 与 `track-list/N/{type,id,lang,title,codec,default,selected,forced,external}`；**`type` 常量必须与 `TrackInfoBean.type` 一致**：`1=audio / 2=video / 3=sub`（即 `C.TRACK_TYPE_*`），写错会让轨道面板分类全乱。
- `formatKey` 直接存 `TrackMemory` 的指纹（语言+标题+编码），供轨道记忆复用。
- `restoreTracks()`：**不能在起播前调**（此刻 `track-list` 还不存在）→ 置 `restoreTracksPending`，延迟到 `FILE_LOADED`；尊重 `TrackMemory.SUBTITLE_OFF`（不选任何 sid）。
- 外部字幕：`sub-add <path> [select|auto]`；**`sub-delay` 单位是秒**（UI 侧毫秒要 /1000）。
- 内嵌字幕走 libass，**不走 Media3 的 `Cue` 渲染**：`cueRenderSupported = false`，播放页的字幕渲染分支据此分叉（`PlayContainerSubtitles` 已全部改为中性判据）。

## 9. 画面增强（Anime4K）与时序

- 两路互斥：EXO 走 `Anime4kEffect`（Media3 GL 链，需要 `EffectCanvas` / `notifyVideoOutputResolution`）；mpv 走 `MpvAnime4k` → `glsl-shaders`，GPU 里做，**不参与** `EffectCanvas`。
- 链序与桌面 `Anime4kRuntime` 一致：`Clamp_Highlights → Restore → Deblur → Upscale`；assets `Anime4K/` 首次启用解压到 `files/anime4k`。
- 生效判定：写 `glsl-shaders` 后**回读**该属性，非空才算吃下去（低版本构建可能没编 `USER_SHADERS`）。
- **应用时机**：不能在 `FILE_LOADED` 应用 —— 那一刻 `dwidth/dheight` 常为 `0×0`，`Anime4kAutoPolicy.isHit(0,0)` 直接判不命中（日志 `mpv skip: size 0x0 not hit`）。改为：`onVideoSize()` 拿到首个非零尺寸后应用一次（`pictureTuningApplied` 门闩，换集复位）。
- 画面预设（亮度/对比度/饱和度/gamma/hue）不依赖尺寸，`FILE_LOADED` 即可应用。
- **播放中改档位/模式/去模糊要热更新**：EXO 侧由 `Anime4kChainProgram` 每帧读 `Anime4kStatus.takeChainSync()` 重建链；mpv 没有 Effect 链，必须由 `MpvKernelPlayer.pumpPictureSync()`（在 `onMpvProperty` 入口消费同一信号）重新 `glsl-shaders`，否则要等换集才生效。

## 10. 坑清单（按踩坑顺序，改代码前逐条对照）

1. **libmpv 内置 CA 不认国内证书链** → 所有 https 源 `end-file`（`curl:error TLS certificate verification failed`）。必须 `MpvCaBundle` 合并系统 CA 并 `--tls-ca-file`（**能否落地的前置条件**）。
2. **禁止设全局 `user-agent`**：站点 header 自带 UA，叠加会重复发头 → 403。只走 `http-header-fields`，且合并忽略大小写去重。
3. **切换内核不生效**：上次的内核实例仍存活 → `KernelConfigApplier.applyConfig()` 比对 `pl` 变化后 `requireKernelRebuild()`，起播时重建（含渲染工厂）。
4. **SurfaceView 不会自己退场**：停播后浮一块"带最后一帧的黑板" → `hideSurface/showSurface`；`surfaceDestroyed` 会把 `vo` 置 null，`showSurface` 必须把 `vo` 拉回 `gpu` + `force-window=yes`。
5. **渲染工厂与内核必须同判据**：ISO/蓝光等回落场景若仍建 mpv 视图 → 黑屏。`playUrl` 字段必须早于 `renderFactory` 初始化。
6. **别在 `onSizeChanged` 写 `android-surface-size`**（§6.1）。
7. **PiP 锁全屏尺寸**（§6.2）。
8. **`restoreTracks` 要等 `FILE_LOADED`**（§8）。
9. **Anime4K 要等尺寸**（§9）。
10. **暂停态 seek 要乐观更新**：`seekTo()` 先写 `positionMs = target`，否则暂停时 `time-pos` 不动，UI 时间条不刷新（P1 遗留，P2 修）。
11. **进度条命中区**：EXO 与 mpv 共用 `PlayerBottomBar`，触摸高度 30dp 太小 → 42dp（P1 遗留，P2 修）。
12. **`video-aspect-override=-1` 已废弃**：mpv 会打 warn，但仍等价"不覆盖"，不要被日志误导。
13. **`supportsParallelPreload=false`**：`MPVLib` 进程单例，预加载在 mpv 下自动降级为串行（`PlayContainer` 用 `supportsParallelPreload` 决定是否提前喂快照）。
14. **UDF 门禁禁 `override var`**：解码器观察者必须走 `setVideoCodecObserver()` + 只读 `codecObserver`，不能声明 `override var videoCodecObserver`。

## 11. 升级 mpv（换 so）流程

1. 取新 release 的 `app-default-arm64-v8a-release.apk` → 解包 `lib/arm64-v8a/*.so` → 覆盖 `jniLibs`（**10 个必须齐**，少一个启动即 `dlopen` 失败）。
2. `nm -D --defined-only libplayer.so | grep Java_is_xyz_mpv_MPVLib_` 数出 17 条 → 与 `MPVLib.kt` 的 `external fun` 名字逐个比对：**多删少补**。
3. `MPVLib.kt` / `BaseMPVView.kt` 从官方 master 取，但**保留 `BaseMPVView` 的 `attrs` 可空改动**。
4. 跑 `:app:assembleDebug` → 装机 → 起播 → 看 `echo-kernel:mpv-first-frame` 与 `echo-mpv-geom[first-frame]`。

## 12. 排查命令（真机）

```bash
# 内核是否切到 mpv、表面尺寸变化、几何基线
grep -E "echo-kernel:mpv|echo-mpv-surface-size|echo-mpv-geom|echo-mpv-pip-mode" /sdcard/AVBox/log/avbox.log
# 小窗/PiP 真值（缓冲区尺寸 vs 图层缩放）
adb shell dumpsys SurfaceFlinger | grep -A 12 "BufferStateLayer (SurfaceView\[com.github.avbox.osc"
# 截图量黑边（16:9 片源应为左右各 210px）
python .temp/probe/measure_bars.py <shot.png>
```

`osd-dimensions` 探针（`MpvKernelPlayer.logGeometry`）在「首帧 / 尺寸变化 / 布局变化」各打一次，字段含义见 §6.1。

## 13. 验收基线

| 项 | 结果（2026-12-08，MI 9 / cd57e506） |
| --- | --- |
| `:app:assembleDebug` | BUILD SUCCESSFUL，debug APK 101.6 MiB（含 10 个 so） |
| 门禁 | `ui_layer_gate` 10 文件/11 处（基线 19/32）、`udf_gate` 0、`i18n_gate` 0、`null_assert_gate` 0 |
| 全屏几何 | `osd=2340x1080 margin(210/210/0/0)`，截图非黑区 `x∈[210,2127]` 居中 |
| PiP | 窗口 482×271 内画面填满（缓冲区 2340×1080 + 图层 0.21 缩放），进出不断流 |
| 起播 | `file-loaded → first-frame`，弹幕 2225 条，进度 244s 续播 |
| Anime4K | `echo-anime4k mpv chain: tier=Standard mode=Anime deblur=true files=4 applied=true` |


## 14. 选择与运行期切换内核（并入既有两个列表）

libmpv 是 `PlayerCatalog` 里的一个条目：`MPV = 9`，与 `MEDIA3 = 2`、`TVBOX = 13` 同表。**没有任何独立分组**，两个原有入口自动各多一项：

| 入口 | 生效时机 | 实现 |
| --- | --- | --- |
| 设置 → 播放设置 → 播放内核 | **下一次起播** | `PlaySettingsActivity` 传 `kernelTypes = PlayerCatalog.all()` → `PlaybackSettingsState.playType`（写 `KVKeys.PLAY_TYPE`） |
| 播放页 → 更多/参数 → 播放器 | **立刻**，当前这集原地重建后从当前位置续播 | `PlayerConfigDelegate.applyPlayer()`（写 `playerCfg.pl`） |

`PlayerCatalog.exists(MPV) = MpvKernel.isAvailable()`：so 缺失（非 arm64 / 打包被裁）时条目根本不出现，而不是「选了必然回落」。

### 14.1 id 必须 < 10（硬约束）

`PlaybackStarter` 把 `pl >= 10` 判成「外置播放器」，直接 `ExternalPlayerLauncher.launch(...)` 交给外部应用（`when` 里只认 13，别的 id 必然返回 false）；`PlayContainer.alignInstanceConfigOnTakeover` 与 `PlaybackRetryDelegate.tryDecodeFallback` 也用 `>= 10` 表示「本进程不播」。所以 libmpv 必须落在 **3..9**（0/1 是历史值，`App.initParams` 会重置成 2）。取 **9**：离 10 最远，同时避开 2（Media3）与 13（远程 TVBox）。

`App.initParams` 白名单必须同步放行，否则重启 App 就被重置成 2：
`playType > 2 && playType != 13 && playType != MpvKernel.PLAY_TYPE` → `KV.put(PLAY_TYPE, 2)`。

### 14.2 判据读「本次生效的 pl」，不能只读 KV

`playerCfg.pl` 创建时由 `KVKeys.PLAY_TYPE` 播种，之后可被单集覆盖（播放页切换写的就是它）。只读 KV 会导致「在播放页选了 libmpv，实际仍走 Media3」。

```
KernelConfigApplier.applyConfig(view, playerCfg)        // 每次起播前必调（PlaybackStarter）
  → view.setKernelPlayType(playerCfg.optInt("pl", KV.PLAY_TYPE))
  → BasePlayerView.usesMpvKernel() = MpvKernel.shouldUseMpv(playUrl, kernelPlayType)
  → buildRenderFactory() 与 createPlayer() 共用这一个判据
```

`setKernelPlayType()` 返回「相比上次是否变了」，`applyConfig` 据此在 `mediaPlayer != null` 时 `requireKernelRebuild()`，所以「设置页改了 → 下一次起播」这条路径也拿得到正确内核与视图。

**渲染工厂要单独存 `requestedRenderFactory`**：`initPlayer()` 会再算一次 `buildRenderFactory()`，若直接读全局 `play_render` 就把单片配置 `pr` 冲掉；若沿用旧工厂又会「内核换了视图没换」（mpv ↔ EXO 黑屏）。裁决顺序：`usesMpvKernel()` → `MpvRenderViewFactory`；否则 `requestedRenderFactory`（由 `pr` 注入）；都没有才读全局 `play_render`。

### 14.3 原地重建，不重新解析地址（定论）

`applyPlayer()` 的实际路径：

```
updatePlayerCfg(suppressAutoSwitch = true) { it.put("pl", target) }   // 落库 playerCfg
if (target 或 current 属于内置内核) view.requireKernelRebuild()
listener.replay(false) → replayCurrentAddress() → goPlayUrl(同一地址)
```

- `replayCurrentAddress()` 用的是 `scheduler.webPlayUrl()`（**已解析**的地址），不会重走解析链；`requireKernelRebuild()` 让 `KernelReusePolicy` 判成重建 → `releaseKernel()` → `createPlayer()`。
- 渲染工厂在 `PlaybackStarter.applyPlayerConfigToView()`（起播前必调）里重算，因此重建后视图类型跟着换。
- **不要**为切内核新增「重新解析地址」路径：地址没变，多一次解析只多一次网络往返；早期那版实测会撞上 `switchLinePlay` 20 秒起播超时（73 s vs 6.5~12 s）。

### 14.4 内核一换，这三样东西必然失效，必须重挂

- **EXO 字幕 cue 监听**（`setOnCuesListener`）：新内核没有监听器 → 字幕不显示。重建走的是正常起播流程，`PlayContainer.initSubtitleView()` 会再跑一次，顺带恢复轨道记忆与外部字幕；判定处一律用 `cueRenderSupported` / 非空判据，不要再写 `is ExoPlayer`。
- **磁盘缓存开关**：`PlayerKernelView.initPlayer()` 里已 `applyDiskCacheFlag()`，重建自动重发，勿在别处重复。
- **渲染工厂**：见 §14.2，必须与内核同一判据。

### 14.5 UI 侧的既有约束

- 选项文案走 `PlayerCatalog.name(id)`：`R.string.player_exo` / `player_mpv` / `player_nearby_tvbox`（产品名不翻译）。
- 面板/设置页的列表顺序由 `PlayerCatalog.all()` 决定；播放页 `sheetPlayerOrder()` 把 Media3 固定排第一。
- 片源被 URL 判据锁死 EXO（ISO/蓝光/`data:`）时，`shouldUseMpv()` 直接返回 false，**静默回落**并在 `echo-kernel:mpv-skip-exo-only` 记一行日志；这条回落不弹提示，因为「选了 mpv 却播 ISO」本来就是不可用组合。

### 14.6 真机验证（2026-12-08，MI 9 / cd57e506）

| 项 | 结果 |
| --- | --- |
| 设置 → 播放设置 → 播放内核 | 下拉同时列出 `libmpv` 与 `Media3`（无新增分组）；选中后「解码方式」自动置灰 |
| 播放页 → 更多 → 播放器 | 同一行并列 `Media3` / `libmpv`，选中态与 KV 一致 |
| mpv → Media3 | `echo-kernel-switch: 9 -> 2`，`releaseKernel` → 新建 ExoPlayer + SurfaceView，从切换点续播（01:33），弹幕正常重挂 |
| Media3 → mpv | `echo-kernel-switch: 2 -> 9` → `mpv-first-frame`，位置 103 s 续播，OSD 显示 `1920 X 1080 · 1080P` |
| 换源可播性 | 同一 HLS 源在 mpv 上曾首拉 >20 s（`switchLinePlay timeout state: PREPARING`），而 EXO 秒开；属 CDN 冷启/TLS 链问题，非切换逻辑，二次起播即正常 |
