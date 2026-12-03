package com.github.avbox.osc.util

import android.app.Activity

/**
 * 字幕 UI 侧的辅助入口。
 *
 * 与 UI 无关的设置项已移到 `:core` 的 [SubtitleSettings]（`:source` 的字幕引擎也要用），
 * 这里保留"按屏幕尺寸算字号"这类依赖 `Activity` 的能力，并转发其余成员，调用点无需改动。
 */
object SubtitleHelper {

    @JvmStatic
    fun subtitleTextAutoSize(activity: Activity?): Int {
        val screenSqrt = ScreenUtils.getSqrt(activity ?: return 16)
        var subtitleTextSize = 16
        if (screenSqrt > 7.0 && screenSqrt <= 13.0) {
            subtitleTextSize = 24
        } else if (screenSqrt > 13.0 && screenSqrt <= 50.0) {
            subtitleTextSize = 36
        } else if (screenSqrt > 50.0) {
            subtitleTextSize = 46
        }
        return subtitleTextSize
    }

    @JvmStatic
    fun getTextSize(activity: Activity?): Int {
        val autoSize = subtitleTextAutoSize(activity)
        val subtitleConfigSize = KV.get(KVKeys.SUBTITLE_TEXT_SIZE, autoSize)
        return subtitleConfigSize
    }

    @JvmStatic
    fun setTextSize(size: Int) {
        KV.put(KVKeys.SUBTITLE_TEXT_SIZE, size)
    }

    @JvmStatic
    var timeDelay: Int
        get() = SubtitleSettings.timeDelay
        set(value) {
            SubtitleSettings.timeDelay = value
        }

    @JvmStatic
    var exoSubtitleScale: Int
        get() = SubtitleSettings.exoSubtitleScale
        set(value) {
            SubtitleSettings.exoSubtitleScale = value
        }

    @JvmStatic
    var exoSubtitlePosition: Float
        get() = SubtitleSettings.exoSubtitlePosition
        set(value) {
            SubtitleSettings.exoSubtitlePosition = value
        }

    @JvmStatic
    fun reset() {
        SubtitleSettings.reset()
    }
}
