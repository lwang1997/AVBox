package com.github.avbox.osc.player.mpv

import `is`.xyz.mpv.MPVLib

/**
 * libmpv 初始选项表。
 *
 * 约定：所有选项在 [MPVLib.init] 之前通过 `setOptionString` 下发；
 * 运行期可改的（hwdec / speed / volume / pause / loop / aid / vid / sid / sub-delay /
 * glsl-shaders / video-aspect-override / brightness 等）走属性。
 *
 * 不能运行时改的（vo / gpu-context / cache-on-disk / tls-ca-file / 各类 cache 上限）
 * 必须在这里定好；`object MPVLib` 是进程级单例，只有第一次 attach 时会执行一次。
 */
internal object MpvOptions {

    const val VO = "gpu"

    const val GPU_CONTEXT = "android"

    const val GPU_API = "opengl"

    /** 硬解：mediacodec 为零拷贝；部分机型 Surface 直通失败时由内核降级到 mediacodec-copy。 */
    const val HWDEC = "mediacodec"

    const val HWDEC_COPY = "mediacodec-copy"

    const val HWDEC_OFF = "no"

    /** 缓存目录（`cache-on-disk` 用）；与 EXO 的 SimpleCache 目录**不可共用**。 */
    var cacheDirPath: String = ""

    fun applyInit(softDecode: Boolean, tlsCaFile: String?, live: Boolean, httpProxy: String? = null) {
        set("config", "no")
        set("vo", VO)
        set("gpu-context", GPU_CONTEXT)
        set("gpu-api", GPU_API)
        // 让 mpv 自己的解码队列与渲染队列不要过度堆积，减少暂停态 seek 的延迟
        set("gpu-sw", "no")
        set("hwdec", if (softDecode) HWDEC_OFF else HWDEC)
        set("hwdec-codecs", "h264,hevc,vp8,vp9,av1,mpeg2video,mpeg4")
        set("keep-open", "yes")
        set("audio-client-name", "AVBox")
        // 不要再设全局 user-agent：站点 header 里通常已带 UA，和全局 UA 叠加会重复发头 → 服务器 400/403。
        // 内嵌 mihomo 走本地混合端口：EXO 侧由 OkHttp 的 ProxySelector 接管，mpv 必须自己声明，
        // 否则「开了代理但 mpv 直连失败」的源在 mpv 内核下必现 403/超时。
        if (!httpProxy.isNullOrBlank()) set("http-proxy", httpProxy)
        set("cache", "yes")
        set("demuxer-max-bytes", if (live) "48MiB" else "150MiB")
        set("demuxer-max-back-bytes", if (live) "16MiB" else "50MiB")
        set("demuxer-readahead-secs", if (live) "3" else "20")
        set("network-timeout", "15")
        // HLS 变体选择：ffmpeg 默认从低码率爬起，低清变体拉流卡住时会黑屏干等切换
        // （实测 960 变体续播点卡 15s）。点播起播直接选最高码率变体，直接进目标清晰度；
        // 直播保持默认（低起点爬档对弱网更稳）。
        if (!live) set("hls-bitrate", "max")
        // RTSP 摄像/直播源：ffmpeg 默认走 UDP，移动网络丢包即断流，钉成 TCP
        set("rtsp-transport", "tcp")
        set("sub-auto", "no")
        set("sub-visibility", "yes")
        set("sub-bold", "no")
        set("sub-border-size", "2.4")
        set("sub-shadow-offset", "0")
        set("sub-margin-y", "24")
        set("secondary-sub-visibility", "yes")
        set("input-default-bindings", "no")
        set("input-vo-keyboard", "no")
        set("osc", "no")
        set("osd-level", "0")
        set("msg-level", "all=warn")
        set("terminal", "no")
        set("ytdl", "no")
        set("screenshot-sw", "yes")
        // 音频：保持 audiotrack，交给宿主控制焦点；倍速不变调
        set("audio-pitch-correction", "yes")
        set("audio-exclusive", "no")
        // 帧率：不插帧（手机端成本高，Exo 也是直出）
        set("video-sync", "audio")
        set("interpolation", "no")
        set("deband", "no")
        // HDR：gpu vo 需要自己把 PQ/HLG 映射到 SDR 屏幕。默认的 auto 会随 gpu 能力漂移，
        // 显式钉成 bt.2390（业界标准曲线）+ 峰值检算，观感与 mediacodec 直通更接近，避免发灰。
        set("tone-mapping", "bt.2390")
        set("hdr-compute-peak", "yes")
        // seek 精度与 EXO 对齐：EXO 默认精确 seek，mpv 的 default 会在长 GOP 片源上退化成关键帧。
        set("hr-seek", "yes")
        // libmpv 自带 CA 包不认国内 CDN 的证书链（curl:error TLS certificate verification failed），
        // 必须喂给它一份系统 CA 合并包，否则所有 https 源直接 end-file。
        if (!tlsCaFile.isNullOrBlank()) {
            set("tls-verify", "yes")
            set("tls-ca-file", tlsCaFile)
        }
        // 磁盘缓存不在这里定死：它随「边下边存」开关在运行期切换（setUseDiskCache），
        // 且目录与 EXO 的 SimpleCache 必须隔离，否则两边互相覆盖索引。
    }

    fun applyPostInit() {
        set("force-window", "no")
        // 不能用 once：换集是 stop → 同一个 core 再 loadfile，
        // once 会让 core 在第一条文件结束/被 stop 后退出，表现为换集一直缓冲、无网速。
        set("idle", "yes")
    }

    private fun set(name: String, value: String) {
        MPVLib.setOptionString(name, value)
    }
}
