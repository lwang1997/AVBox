package com.github.avbox.osc.sync

import com.github.avbox.osc.data.FollowWatched
import com.github.avbox.osc.data.SyncTombstones

/**
 * 合并策略：按业务键做 Last-Write-Wins（时间戳大者胜），叠加删除墓碑。
 * 纯逻辑、无副作用，便于单测。
 *
 * 删除墓碑除了删掉历史 / 收藏 / 追剧条目，也负责把由历史记录派生的
 * 进度、百分比、集数、追剧打卡、轨道记忆一并清掉，避免“记录删了但进度还在”。
 * 各开关关闭时，对应类别不参与合并，也不会被其他类别的墓碑连带清理。
 */
object SyncMerger {

    fun merge(
        local: SyncData,
        remote: SyncData,
        now: Long,
        syncHistory: Boolean = true,
        syncCollect: Boolean = true,
        syncFollow: Boolean = true,
        syncProgress: Boolean = true,
    ): SyncData {
        val historyMerged = mergeByKey(
            local.history, remote.history,
            key = { businessKey(it.cid, it.sourceKey, it.vodId) },
            merge = { a, b -> if (a.updateTime >= b.updateTime) a else b },
        )
        val collectMerged = mergeByKey(
            local.collect, remote.collect,
            key = { businessKey(it.cid, it.sourceKey, it.vodId) },
            merge = { a, b -> if (a.updateTime >= b.updateTime) a else b },
        )
        val followMerged = mergeByKey(
            local.follow, remote.follow,
            key = { businessKey(it.cid, it.sourceKey, it.vodId) },
            merge = { a, b -> if (followStamp(a) >= followStamp(b)) a else b },
        )
        val progressMerged = mergeProgress(local.progress, remote.progress)

        val tombs = HashMap<String, Long>()
        listOf(local.tombstones, remote.tombstones).forEach { map ->
            map.forEach { (k, v) -> if (v > (tombs[k] ?: 0L)) tombs[k] = v }
        }

        // 单条墓碑 + 清空墓碑（清空也按记录时间判断，清空之后新增的记录保留）
        val history = if (!syncHistory) {
            emptyList()
        } else {
            historyMerged.filterNot {
                SyncTombstones.isDeleted(
                    tombs, SyncTombstones.historyKey(it.cid, it.sourceKey, it.vodId), it.updateTime, now,
                ) || SyncTombstones.isCleared(
                    tombs, SyncTombstones.KIND_HISTORY, it.cid, it.updateTime, now,
                )
            }
        }
        val collect = if (!syncCollect) {
            emptyList()
        } else {
            collectMerged.filterNot {
                SyncTombstones.isDeleted(
                    tombs, SyncTombstones.collectKey(it.cid, it.sourceKey, it.vodId), it.updateTime, now,
                ) || SyncTombstones.isCleared(
                    tombs, SyncTombstones.KIND_COLLECT, it.cid, it.updateTime, now,
                )
            }
        }
        val follow = if (!syncFollow) {
            emptyList()
        } else {
            followMerged.filterNot {
                SyncTombstones.isDeleted(
                    tombs, SyncTombstones.followKey(it.cid, it.sourceKey, it.vodId), it.addedTime, now,
                ) || SyncTombstones.isCleared(
                    tombs, SyncTombstones.KIND_FOLLOW, it.cid, it.addedTime, now,
                )
            }
        }

        val historyOwners = history.mapTo(HashSet()) { it.sourceKey.orEmpty() + "|" + it.vodId.orEmpty() }
        val historyContentKeys = history.mapTo(HashSet()) { it.sourceKey.orEmpty() + "@" + it.vodId.orEmpty() }
        val followOwners = follow.mapTo(HashSet()) { it.sourceKey.orEmpty() + "|" + it.vodId.orEmpty() }

        val historyOwnerTombs = if (syncHistory) {
            SyncTombstones.deletedOwners(tombs, SyncTombstones.KIND_HISTORY, now)
        } else {
            emptyMap()
        }
        val historyClearAt = if (syncHistory) {
            SyncTombstones.clearTime(tombs, SyncTombstones.KIND_HISTORY, now)
        } else {
            null
        }
        val historyContentTombs = if (syncHistory) {
            SyncTombstones.deletedRecords(tombs, SyncTombstones.KIND_HISTORY, now)
                .mapTo(HashSet()) { it.sourceKey + "@" + it.vodId }
        } else {
            emptySet()
        }
        val followOwnerTombs = if (syncFollow) {
            SyncTombstones.deletedOwners(tombs, SyncTombstones.KIND_FOLLOW, now)
        } else {
            emptyMap()
        }
        val followClearAt = if (syncFollow) {
            SyncTombstones.clearTime(tombs, SyncTombstones.KIND_FOLLOW, now)
        } else {
            null
        }

        val progressTombs = SyncTombstones.deletedProgress(tombs, now)
        val progress = if (!syncProgress) {
            emptyList()
        } else {
            progressMerged.filterNot { it ->
                val pTomb = progressTombs[it.ep] ?: 0L
                val hTomb = maxOf(historyOwnerTombs[it.owner] ?: 0L, historyClearAt ?: 0L)
                (pTomb > 0L && pTomb >= it.at) || (hTomb > 0L && hTomb >= it.at)
            }
        }

        // KV 附加数据：先按 key 做时间戳合并，再按墓碑删掉被删除记录留下的条目
        val percentMerged = mergeKVMap(local.percent, remote.percent) { rawTime(it) }
        val percent = if (!syncProgress) {
            emptyMap()
        } else {
            percentMerged.filterKeys { owner ->
                val at = rawTime(percentMerged[owner].orEmpty())
                val tomb = maxOf(historyOwnerTombs[owner] ?: 0L, historyClearAt ?: 0L)
                !(tomb > 0L && tomb >= at)
            }
        }
        val totals = if (!syncProgress) {
            emptyMap()
        } else {
            mergeKVMap(local.totals, remote.totals) { 0L }.filterKeys { owner ->
                !(owner !in historyOwners && (historyOwnerTombs.containsKey(owner) || historyClearAt != null))
            }
        }
        val watched = if (!syncFollow) {
            emptyMap()
        } else {
            mergeKVMap(local.watched, remote.watched) { it.toLongOrNull() ?: 0L }.filterKeys { rawKey ->
                val owner = FollowWatched.ownerFromKey(rawKey)
                !(owner !in followOwners && (followOwnerTombs.containsKey(owner) || followClearAt != null))
            }
        }
        val tracks = if (!syncProgress) {
            emptyMap()
        } else {
            mergeKVMap(local.tracks, remote.tracks) { 0L }.filterKeys { key ->
                val contentKey = key.removePrefix("track_mem_").substringBeforeLast('_')
                !(contentKey !in historyContentKeys &&
                    (contentKey in historyContentTombs || historyClearAt != null))
            }
        }

        return SyncData(
            history = history,
            collect = collect,
            follow = follow,
            progress = progress,
            percent = percent,
            totals = totals,
            watched = watched,
            tracks = tracks,
            tombstones = tombs,
        )
    }

    private fun businessKey(cid: String?, sourceKey: String?, vodId: String?): String =
        listOf(cid.orEmpty(), sourceKey.orEmpty(), vodId.orEmpty()).joinToString("\u0001")

    private fun followStamp(entry: FollowEntry): Long = maxOf(entry.addedTime, entry.updatedAt)

    private fun <T> mergeByKey(
        local: List<T>,
        remote: List<T>,
        key: (T) -> String,
        merge: (T, T) -> T,
    ): List<T> {
        val best = LinkedHashMap<String, T>()
        local.forEach { best[key(it)] = it }
        remote.forEach { item ->
            val k = key(item)
            val cur = best[k]
            best[k] = if (cur == null) item else merge(cur, item)
        }
        return best.values.toList()
    }

    private fun mergeProgress(local: List<ProgressEntry>, remote: List<ProgressEntry>): List<ProgressEntry> {
        val best = LinkedHashMap<String, ProgressEntry>()
        local.forEach { best[it.ep] = it }
        remote.forEach { item ->
            val cur = best[item.ep]
            if (cur == null || item.at >= cur.at) best[item.ep] = item
        }
        // 同一 owner 的 eps 聚合时间取最大值，避免索引 at 回退
        val ownerAt = HashMap<String, Long>()
        best.values.forEach { ownerAt[it.owner] = maxOf(ownerAt[it.owner] ?: 0L, it.at) }
        return best.values.map { it.copy(at = ownerAt[it.owner] ?: it.at) }
    }

    private fun mergeKVMap(
        local: Map<String, String>,
        remote: Map<String, String>,
        timeOf: (String) -> Long,
    ): Map<String, String> {
        val out = LinkedHashMap(local)
        remote.forEach { (k, v) ->
            val cur = out[k]
            if (cur == null || timeOf(v) >= timeOf(cur)) out[k] = v
        }
        return out
    }

    /** 从 playback_progress 编码串里解析 t（保存时间） */
    private fun rawTime(raw: String): Long {
        val json = if (raw.startsWith("\u0001json:")) raw.substring("\u0001json:".length) else raw
        return try {
            val obj = com.google.gson.JsonParser.parseString(json).asJsonObject
            obj.get("t")?.asLong ?: 0L
        } catch (e: Throwable) {
            0L
        }
    }
}
