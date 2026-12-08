package com.github.avbox.osc.player.mpv

import android.content.Context
import com.github.avbox.osc.player.core.KernelPlayer
import com.github.avbox.osc.player.core.KernelPlayType
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys
import java.util.Locale
import `is`.xyz.mpv.MPVLib

/**
 * libmpv 内核选择器。
 *
 * 选择结果不再存放在独立的「内核实现」开关里，而是复用原有的 `play_type`：
 * 它本来就是「用哪个播放器实现」的 id（2 = 内置 Media3，13 = 远程 TVBox），
 * libmpv 只是内置实现里的另一种，因此占一个 [PLAY_TYPE]。
 * 这样设置页的「播放内核」和播放页「更多 → 播放器」两个既有入口都能直接选到它，
 * 不需要任何额外的分组。
 *
 * 注意 libmpv 是**进程级单例**（[MPVLib] 一生只能 create 一次），
 * 因此本选择器不保证两个实例并存；需要第二实例时必须改 JNI 壳。
 */
object MpvKernel {

    /**
     * libmpv 在 `play_type` 里的 id。
     *
     * **必须小于 10**：`PlaybackStarter` 把 `pl >= 10` 当成「外置播放器」入口
     * （`ExternalPlayerLauncher.launch`），`PlayContainer` / `PlaybackRetryDelegate`
     * 也都用 `>= 10` 判断「交给外部应用、本进程不播」。把 libmpv 放在 10 以上
     * 会被当成外置应用直接调起（launch 里没有 12 的分支 → 必失败）。
     *
     * 3..9 是上游空闲区（0/1 是历史值，会被 `App.initParams` 重置为 2），取 9 离 10 最远，
     * 同时避开 2（Media3）与 13（远程 TVBox）。
     *
     * 数值本体在 [KernelPlayType.MPV]：`App` 判白名单时需要它，但装配根不能 import 本包
     * （否则包图会多出 `base → player.mpv` 这条边，把两条既有包环焊成一个）。
     */
    const val PLAY_TYPE = KernelPlayType.MPV

    /** 蓝光/DVD 镜像与 MPEG-TS 蓝光流：EXO 有整套自定义 extractor，mpv 需 libbluray（官方构建未开）。 */
    private val EXO_ONLY_SUFFIXES = listOf(".iso", ".m2ts", ".mts", ".bdmv", ".vob")

    private var availability: Boolean? = null

    /** 全局默认的播放器实现 id（设置页「播放内核」写的那个）。 */
    fun globalPlayType(): Int = runCatching { KV.get(KVKeys.PLAY_TYPE, 2) }.getOrDefault(2)

    /**
     * 用户是否选中了 libmpv。
     *
     * [playType] 传本次播放**实际生效**的 id（`playerCfg.pl`），播放入口可能被单集覆盖；
     * 传负数表示未知，回落到全局 `play_type`。
     */
    fun isSelected(playType: Int = -1): Boolean = effective(playType) == PLAY_TYPE

    fun isAvailable(): Boolean {
        availability?.let { return it }
        val ok = runCatching {
            // 触发 object 初始化 = System.loadLibrary("mpv") / ("player")
            MPVLib.hashCode()
            true
        }.getOrElse { error ->
            AppLog.e("echo-kernel:mpv-unavailable ${error.javaClass.simpleName}:${error.message}")
            false
        }
        availability = ok
        return ok
    }

    /**
     * 该片源是否必须走 EXO。
     *
     * 判据只看 URL 后缀与协议：ISO/蓝光目录（官方构建未开 libbluray）、
     * 以及 Data URI（EXO 侧 zip 内嵌 dash 场景）。
     *
     * RTSP 不在这里拦：mpv 通过 ffmpeg 的 rtsp demuxer 可直接播，[MpvOptions] 里已把它
     * 固定成 TCP 传输（UDP 在移动网络下丢包就断）。早期注释写过「RTSP 回落 EXO」，
     * 但代码从未实现，已删除以免误导。
     */
    fun requiresExoKernel(url: String?): Boolean {
        val value = url?.trim().orEmpty()
        if (value.isEmpty()) return false
        if (value.startsWith("data:", ignoreCase = true)) return true
        val path = value.substringBefore('?').substringBefore('#').lowercase(Locale.US)
        return EXO_ONLY_SUFFIXES.any { path.endsWith(it) } || path.contains("bluray")
    }

    /** 最终是否用 mpv：已选中 + so 可用 + 片源没有硬限制。 */
    fun shouldUseMpv(url: String?, playType: Int = -1): Boolean {
        if (!isSelected(playType)) return false
        if (!isAvailable()) return false
        if (requiresExoKernel(url)) {
            AppLog.i("echo-kernel:mpv-skip-exo-only url=$url")
            return false
        }
        return true
    }

    fun create(context: Context): KernelPlayer? {
        if (!isSelected()) return null
        if (!isAvailable()) {
            AppLog.e("echo-kernel:mpv-missing-fallback-exo")
            return null
        }
        AppLog.i("echo-kernel:mpv")
        return MpvKernelPlayer(context)
    }

    private fun effective(playType: Int): Int = if (playType >= 0) playType else globalPlayType()
}
