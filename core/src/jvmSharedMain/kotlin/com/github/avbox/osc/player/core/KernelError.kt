package com.github.avbox.osc.player.core

/**
 * 内核无关的错误分类。
 *
 * 重试阶梯（`PlaybackRetryDelegate`）与「换软解 / 换硬解 / 换源」判定原先只认 Media3 的
 * `PlaybackException`，换成别的内核后整条链失效。这里把判据抽成中性常量，
 * 各内核负责把自己的错误映射到这几种。
 */
object KernelError {

    /** 未知错误：不做任何推断，按普通失败处理。 */
    const val KIND_UNKNOWN = 0

    /** 网络层失败（DNS、连接超时、读超时、5xx）。 */
    const val KIND_NETWORK = 1

    /** 解码层失败（解码器初始化失败、编码不支持、码流损坏）。 */
    const val KIND_DECODE = 2

    /** 错误所在轨道未知。 */
    const val TRACK_UNKNOWN = 0

    /** 出错的是音频轨。 */
    const val TRACK_AUDIO = 1

    /** 出错的是视频轨。 */
    const val TRACK_VIDEO = 2
}

/**
 * 内核错误自省面：让重试逻辑不必知道内核类型。
 *
 * 全部带默认实现——不支持错误自省的内核（或尚未出错时）保持「未知」即可。
 */
interface KernelErrorSource {

    /** 最近一次错误的类别，取值见 [KernelError]。 */
    fun lastErrorKind(): Int = KernelError.KIND_UNKNOWN

    /** 最近一次错误所在的轨道，取值见 [KernelError]。 */
    fun lastErrorTrackKind(): Int = 0

    /** 最近一次错误的格式标识（Media3 的 `Format.id`，或等价物）。 */
    fun lastErrorFormatId(): String? = null

    /** 最近一次错误的编解码器名（如 `c2.qti.avc.decoder`）。 */
    fun lastErrorCodeName(): String? = null

    /** 最近一次错误携带的 HTTP 状态码；0 表示没有。 */
    fun lastErrorHttpStatus(): Int = 0

    /** 该错误是否因为超出解码器能力（分辨率/码率/profile 超标）。 */
    fun lastErrorExceedsDecodeCapability(): Boolean = false

    /** 该错误是否与 10bit 编码有关。 */
    fun lastErrorTenBitFormat(): Boolean = false
}
