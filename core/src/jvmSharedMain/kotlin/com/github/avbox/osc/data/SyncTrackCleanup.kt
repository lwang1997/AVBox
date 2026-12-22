package com.github.avbox.osc.data

import com.github.avbox.osc.util.KV

/**
 * 同步墓碑对「轨道记忆」（`track_mem_*`）的本地清理。
 *
 * 轨道记忆没有独立时间戳，判断口径与 [EpisodeTotals] 一致：
 * 对应影片的历史记录已被删除、且本地已没有存活的同内容历史记录时，才清掉它。
 * 删除后重新观看产生的新历史记录会保留新写入的轨道记忆。
 */
object SyncTrackCleanup {

    private const val TRACK_PREFIX = "track_mem_"

    fun prune(
        tombstones: Map<String, Long>,
        now: Long,
        historyContentKeys: Set<String>,
    ) {
        val deleted = SyncTombstones.deletedRecords(tombstones, SyncTombstones.KIND_HISTORY, now)
        val clearAt = SyncTombstones.clearTime(tombstones, SyncTombstones.KIND_HISTORY, now)
        if (deleted.isEmpty() && clearAt == null) return
        val contentTombs = deleted.mapTo(HashSet(deleted.size)) {
            it.sourceKey + "@" + it.vodId
        }
        for (key in KV.keys(TRACK_PREFIX)) {
            // track_mem_<sourceKey>@<vodId>_<audio|video|text>
            val contentKey = key.removePrefix(TRACK_PREFIX).substringBeforeLast('_')
            if (contentKey in historyContentKeys) continue
            if (contentKey in contentTombs || clearAt != null) KV.delete(key)
        }
    }
}
