package com.github.avbox.osc.util

/**
 * 字幕相关的用户设置（KV 持久化），与 UI 无关，供 `:source` 的字幕引擎与 UI 共用。
 *
 * 原 `util/SubtitleHelper` 里除"按屏幕尺寸算字号"以外的成员都收敛到这里；
 * 字号计算依赖 `Activity` 与 `ScreenUtils`，仍留在 `:app` 的 `SubtitleHelper`。
 */
object SubtitleSettings {

    @JvmStatic
    var timeDelay: Int
        get() = KV.get(KVKeys.SUBTITLE_TIME_DELAY, 0)
        set(value) {
            KV.put(KVKeys.SUBTITLE_TIME_DELAY, value)
        }

    @JvmStatic
    var exoSubtitleScale: Int
        get() = KV.get(KVKeys.SUBTITLE_EXO_SCALE, 100)
        set(value) {
            KV.put(KVKeys.SUBTITLE_EXO_SCALE, value)
        }

    @JvmStatic
    var exoSubtitlePosition: Float
        get() = KV.get(KVKeys.SUBTITLE_EXO_POSITION, 0.0f)
        set(value) {
            KV.put(KVKeys.SUBTITLE_EXO_POSITION, value)
        }

    @JvmStatic
    fun reset() {
        KV.delete(KVKeys.SUBTITLE_TEXT_SIZE)
        KV.delete(KVKeys.SUBTITLE_TIME_DELAY)
        KV.delete(KVKeys.SUBTITLE_TEXT_STYLE)
        KV.delete(KVKeys.SUBTITLE_EXO_SCALE)
        KV.delete(KVKeys.SUBTITLE_EXO_POSITION)
    }
}
