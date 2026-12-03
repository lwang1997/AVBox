package com.github.avbox.osc.data

/**
 * 字幕缓存落库的跨平台端口。
 *
 * Android 侧由 `AppGraph.cacheRepository`（Room）实现，桌面侧可落文件或空实现；
 * 共享的字幕引擎只调用本端口，不依赖具体存储。
 */
object SubtitleCachePort {

    /** 参数为 (cacheKey, 字幕文件路径)。实现方自行决定在哪个线程执行。 */
    @Volatile
    @JvmStatic
    var saver: ((key: String, path: String) -> Unit)? = null

    @JvmStatic
    fun save(key: String, path: String) {
        saver?.invoke(key, path)
    }
}
