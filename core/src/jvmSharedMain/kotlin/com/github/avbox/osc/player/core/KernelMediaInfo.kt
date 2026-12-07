package com.github.avbox.osc.player.core

/**
 * 内核无关的媒体信息快照。
 *
 * 播放页的信息面板原先直接读 Media3 的 `Format`，一旦内核换成别的实现就拿不到数据。
 * 这里把面板真正用到的字段提成一张中性表，由各内核自己填：
 * ExoPlayer 从选中轨道折算，libmpv 从 `video-params` 与 `track-list` 折算。
 *
 * 全部字段都有默认值，新增字段不会破坏既有实现。
 * 短名（[videoCodec]/[audioCodec]）由内核自己决定要不要翻译，面板只负责显示。
 */
class KernelMediaInfo(
    /** 视频编码短名（如 `H.264` / `HEVC`）；空串表示未知，面板会回落到 [videoMimeType] 推导。 */
    val videoCodec: String = "",
    /** 视频显示宽（像素）。0 表示未知。 */
    val width: Int = 0,
    /** 视频显示高（像素）。0 表示未知。 */
    val height: Int = 0,
    /** 容器声明的帧率；0 表示未声明，此时面板回落到实测帧率。 */
    val frameRate: Float = 0f,
    /** 视频平均码率（bps）。0 表示未知。 */
    val videoBitrate: Long = 0L,
    /** 视频附加信息（像素格式 / 色域等），面板原样显示。 */
    val videoExtra: String = "",
    /** 视频采样 MIME（如 `video/avc`）。 */
    val videoMimeType: String? = null,
    /** 容器给的编解码器串（如 `avc1.640028`）。 */
    val videoCodecs: String? = null,
    /** 实际选中的视频解码器名字；空串表示未知。 */
    val decoderName: String = "",
    /** 该解码器属于硬解还是软解。 */
    val decodeKind: PlayerDecodeKind = PlayerDecodeKind.UNKNOWN,
    /** 像素格式（如 `yuv420p10`），可为空。 */
    val pixelFormat: String = "",
    /** 片源是否为 HDR。 */
    val hdr: Boolean = false,
    /** 音频编码短名（如 `AAC`）。 */
    val audioCodec: String = "",
    /** 音频采样 MIME。 */
    val audioMimeType: String? = null,
    /** 容器给的音频编解码器串。 */
    val audioCodecs: String? = null,
    /** 实际选中的音频解码器名字。 */
    val audioDecoderName: String = "",
    /** 音频解码器属于硬解还是软解。 */
    val audioDecodeKind: PlayerDecodeKind = PlayerDecodeKind.UNKNOWN,
    /** 声道数。0 表示未知。 */
    val audioChannels: Int = 0,
    /** 采样率（Hz）。0 表示未知。 */
    val sampleRate: Int = 0,
    /** 音频码率（bps）。0 表示未知。 */
    val audioBitrate: Long = 0L,
    /** 音频渲染器名字（如 `audiotrack`）；null 表示未知。 */
    val audioRenderer: String? = null,
    /** 是否走隧道模式（仅少数硬解路径支持）。 */
    val tunneling: Boolean = false,
    /** 累计丢帧数。 */
    val droppedFrames: Long = 0L,
    /** 累计卡顿（重新缓冲）次数。 */
    val rebufferCount: Int = 0,
    /** 实测帧率；0 表示尚未采样。 */
    val measuredFrameRate: Float = 0f,
    /** 是否存在视频轨。 */
    val hasVideo: Boolean = false,
    /** 是否存在音频轨。 */
    val hasAudio: Boolean = false,
    /** 该内核是否支持自定义字幕 cue 渲染；false 时字幕由内核自己画。 */
    val cueRenderSupported: Boolean = true,
    /** 内核实现名，显示在信息面板页脚（如 `Media3` / `libmpv`）。 */
    val kernelName: String = "",
) {

    /** 视频尺寸是否已知。 */
    val hasVideoSize: Boolean get() = width > 0 && height > 0
}
