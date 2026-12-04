package com.github.avbox.osc.sourcedata.debug

import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys
import com.google.gson.Gson

/** 体检结果缓存：跨进程复用上次结果，进页面即可看到上次的结论。 */
object SourceHealthCache {

    private val gson = Gson()

    data class Snapshot(
        val finishedAt: Long = 0L,
        val elapsedMs: Long = 0L,
        val rows: List<HealthProbeResult> = emptyList(),
    )

    fun load(): Snapshot = decode(KV.get(KVKeys.SOURCE_HEALTH_SNAPSHOT, ""))

    fun save(snapshot: Snapshot) {
        try {
            KV.put(KVKeys.SOURCE_HEALTH_SNAPSHOT, encode(snapshot))
        } catch (t: Throwable) {
            AppLog.e("echo--health-cache-write: ${t.message}")
        }
    }

    /** 纯序列化，便于 JVM 单测锁口径。 */
    fun encode(snapshot: Snapshot): String = gson.toJson(snapshot.copy(rows = snapshot.rows.take(MAX_ROWS)))

    fun decode(raw: String?): Snapshot {
        if (raw.isNullOrBlank()) return Snapshot()
        return try {
            val decoded = gson.fromJson(raw, Snapshot::class.java) ?: return Snapshot()
            Snapshot(
                finishedAt = decoded.finishedAt,
                elapsedMs = decoded.elapsedMs,
                rows = decoded.rows ?: emptyList(),
            )
        } catch (t: Throwable) {
            AppLog.e("echo--health-cache-decode: ${t.message}")
            Snapshot()
        }
    }

    fun clear() {
        KV.delete(KVKeys.SOURCE_HEALTH_SNAPSHOT)
    }

    private const val MAX_ROWS = 500
}
