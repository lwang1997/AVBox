package com.github.avbox.osc.ui.page

/**
 * 播放设置页里"只有平台侧知道"的东西。
 *
 * - 可选内核：Android 有内置 Media3 与 NearbyTVBox（装没装有差别），桌面是 libmpv
 * - 外部下载器（IDM+）是否安装：Android 特有
 * - 内核预热偏好的副作用：Android 要顺带通知 `PlaybackService`，桌面什么都不用做
 *
 * 其余设置项（解码、Anime4K、预加载、下载参数）都只读写 KV，属共享层。
 */
class PlaySettingsPlatform(
    val kernelTypes: List<Int> = listOf(DEFAULT_KERNEL),
    val kernelName: (Int) -> String = { "" },
    val externalDownloaderInstalled: Boolean = false,
    val onKernelPrewarmChanged: (Boolean) -> Unit = {},
    /**
     * Android/Media3 专属设置项：
     * 内核、渲染方式、缩放、Exo 解码、预热、隧道、AAC、触摸手势、预加载/缓存、下载方式。
     * 桌面端（libmpv）传 false，页面直接隐藏这些无效项。
     */
    val mobileOnlyOptions: Boolean = true,
) {
    companion object {
        /** Media3 / libmpv 这条主内核的 id（与上游 `playType` 一致）。 */
        const val DEFAULT_KERNEL = 2

        /**
         * libmpv 内置内核 id（app 侧 `KernelPlayType.MPV` 的同源镜像；
         * `:ui` 不能反向依赖 app，这里落常量）。
         */
        const val MPV_KERNEL = 9

        /**
         * 解码方式 / Anime4K 这组设置对 Media3 与 libmpv 都生效
         * （mpv 软解读同一个 EXO_DECODE KV，Anime4K 走 glsl-shaders 共用同一套
         * Anime4kSettings）；只有 TVBox 外置播放器不适用。
         */
        fun decodeOptionsEnabled(playType: Int): Boolean =
            playType == DEFAULT_KERNEL || playType == MPV_KERNEL
    }
}

/**
 * 画面缩放档位。
 *
 * 数值与 `BasePlayerView.SCREEN_SCALE_*` 逐一对齐（0..5），
 * 共享层只用来做下拉选项与持久化，不参与任何 View 逻辑。
 */
object PlayerScreenScale {
    const val DEFAULT = 0
    const val RATIO_16_9 = 1
    const val RATIO_4_3 = 2
    const val MATCH_PARENT = 3
    const val ORIGINAL = 4
    const val CENTER_CROP = 5

    val all: List<Int> = listOf(DEFAULT, RATIO_16_9, RATIO_4_3, MATCH_PARENT, ORIGINAL, CENTER_CROP)
}
