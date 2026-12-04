package com.github.avbox.osc.data

/**
 * 观看进度缓存后端（`WatchProgressStore` 需要的最小集合）。
 *
 * Android 侧由 Room 的 `CacheRepository` 实现（在 `App.onCreate` 注入）；
 * 桌面端没有 Room，默认用 [NoopWatchProgressCachePort]，进度只落在 KV 里。
 *
 * 抽这一层是因为 `WatchProgressStore` 要下沉到 `:core`，而 `CacheRepository`
 * 的实现与 `AppGraph`（Room DAO）绑在一起，不能跟着搬。
 */
interface WatchProgressCachePort {

    suspend fun get(key: String?): Any?

    suspend fun save(key: String, body: Any?)

    suspend fun delete(key: String?, body: Any?)

    suspend fun clearAllProgress(): List<String>
}

/** 无缓存后端：读恒为空、写丢弃。桌面端默认使用。 */
object NoopWatchProgressCachePort : WatchProgressCachePort {

    override suspend fun get(key: String?): Any? = null

    override suspend fun save(key: String, body: Any?) = Unit

    override suspend fun delete(key: String?, body: Any?) = Unit

    override suspend fun clearAllProgress(): List<String> = emptyList()
}

/** 进程级注入点（与 `SubtitleCachePort` 同一套路）。 */
object WatchProgressCache {

    @Volatile
    var port: WatchProgressCachePort = NoopWatchProgressCachePort
}
