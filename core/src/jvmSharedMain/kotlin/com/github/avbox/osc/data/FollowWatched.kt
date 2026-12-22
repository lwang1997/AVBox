package com.github.avbox.osc.data

import com.github.avbox.osc.util.KV
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.LocalDate

/**
 * 追剧「已看 / 还没看」手动标记：MMKV 键 [KEY]，按 (片, 星期格) 记录、按周有效。
 *
 * 同一张表存两态：普通键 = 手动「已经看了」；带 [SKIP_PREFIX] 前缀的键 = 手动「还没看」
 * （本周内抑制自动已看）。自动部分不落库、不参与同步，见 ui 层 FollowListRules.withAutoWatched。
 */
object FollowWatched {

    private const val KEY = "follow_watched"

    /** 手动「还没看」键前缀；与已看同一张表，复用既有的同步与按周修剪。 */
    private const val SKIP_PREFIX = "#follow_skip#"

    private val stateFlow: MutableStateFlow<Map<String, Set<Int>>> by lazy {
        MutableStateFlow(watchedDays(read(), weekStart()))
    }

    val state: StateFlow<Map<String, Set<Int>>> get() = stateFlow

    private val skipFlow: MutableStateFlow<Map<String, Set<Int>>> by lazy {
        MutableStateFlow(skipDays(read(), weekStart()))
    }

    /** 手动「还没看」标记（owner 结构同 [state]）：本周内该格不参与自动已看。 */
    val skipState: StateFlow<Map<String, Set<Int>>> get() = skipFlow

    private fun refreshState() {
        val map = read()
        stateFlow.value = watchedDays(map, weekStart())
        skipFlow.value = skipDays(map, weekStart())
    }

    fun ownerOf(sourceKey: String?, vodId: String?): String =
        sourceKey.orEmpty() + "|" + vodId.orEmpty()

    fun weekStart(): Long {
        val today = LocalDate.now()
        return today.minusDays((today.dayOfWeek.value - 1).toLong()).toEpochDay()
    }

    fun mark(owner: String, days: Set<Int>, week: Long) {
        if (days.isEmpty()) return
        val value = week.toString()
        val map = read()
        days.forEach { map[dayKey(owner, it)] = value }
        prune(map, week)
        KV.put(KEY, map)
        refreshState()
    }

    fun clear(owner: String, days: Set<Int>, week: Long) {
        if (days.isEmpty()) return
        val map = read()
        var removed = false
        days.forEach { if (map.remove(dayKey(owner, it)) != null) removed = true }
        val pruned = prune(map, week)
        if (removed || pruned) KV.put(KEY, map)
        refreshState()
    }

    /** 手动标记「还没看」：本周内该格不参与自动已看（调用方先 [clear] 掉已看，两态不并存）。 */
    fun markSkip(owner: String, days: Set<Int>, week: Long) {
        if (days.isEmpty()) return
        val value = week.toString()
        val map = read()
        days.forEach { map[skipKey(owner, it)] = value }
        prune(map, week)
        KV.put(KEY, map)
        refreshState()
    }

    /** 撤销「还没看」（点「已经看了」时调用）。 */
    fun clearSkip(owner: String, days: Set<Int>, week: Long) {
        if (days.isEmpty()) return
        val map = read()
        var removed = false
        days.forEach { if (map.remove(skipKey(owner, it)) != null) removed = true }
        val pruned = prune(map, week)
        if (removed || pruned) KV.put(KEY, map)
        refreshState()
    }

    /** 更换绑定站点后，把本周已看 / 还没看标记迁移到新条目。 */
    fun migrate(oldOwner: String, newOwner: String) {
        if (oldOwner == newOwner) return
        val week = weekStart()
        val days = stateFlow.value[oldOwner].orEmpty()
        if (days.isNotEmpty()) {
            mark(newOwner, days, week)
            clear(oldOwner, days, week)
        }
        migrateSkip(oldOwner, newOwner, week)
    }

    /** 从 watch 表键（可能带「还没看」前缀）还原 owner。 */
    fun ownerFromKey(rawKey: String): String {
        val key = if (rawKey.startsWith(SKIP_PREFIX)) rawKey.removePrefix(SKIP_PREFIX) else rawKey
        return key.substringBeforeLast('|')
    }

    /**
     * 应用同步墓碑：被删除的追剧条目不再保留它的「已看 / 还没看」标记。
     * 追剧条目重新添加后 owner 会回到 [followOwners] 里，新标记得以保留。
     */
    fun pruneDeleted(tombstones: Map<String, Long>, now: Long, followOwners: Set<String>) {
        val ownerTombs = SyncTombstones.deletedOwners(tombstones, SyncTombstones.KIND_FOLLOW, now)
        val clearAt = SyncTombstones.clearTime(tombstones, SyncTombstones.KIND_FOLLOW, now)
        if (ownerTombs.isEmpty() && clearAt == null) return
        val map = read()
        val removed = map.entries.removeAll { (rawKey, _) ->
            val owner = ownerFromKey(rawKey)
            owner !in followOwners && (ownerTombs.containsKey(owner) || clearAt != null)
        }
        if (removed) {
            KV.put(KEY, map)
            refreshState()
        }
    }

    private fun migrateSkip(oldOwner: String, newOwner: String, week: Long) {
        val map = read()
        val oldPrefix = SKIP_PREFIX + oldOwner + "|"
        val moved = map.keys.filter { it.startsWith(oldPrefix) }
        if (moved.isEmpty()) return
        val value = week.toString()
        moved.forEach { key ->
            map.remove(key)
            map[SKIP_PREFIX + newOwner + "|" + key.substringAfterLast('|')] = value
        }
        prune(map, week)
        KV.put(KEY, map)
        refreshState()
    }

    // T1：:app 的单测（FollowWatchedTest）跨模块调用 → public
    fun watchedDays(map: Map<String, String>, week: Long): Map<String, Set<Int>> {
        val value = week.toString()
        val result = HashMap<String, MutableSet<Int>>()
        map.forEach { (key, storedWeek) ->
            if (storedWeek != value) return@forEach
            if (key.startsWith(SKIP_PREFIX)) return@forEach
            val index = key.substringAfterLast('|').toIntOrNull() ?: return@forEach
            result.getOrPut(key.substringBeforeLast('|')) { HashSet() }.add(index)
        }
        return result
    }

    /** 本周手动「还没看」标记（键带 [SKIP_PREFIX]，owner 结构与已看一致）。 */
    fun skipDays(map: Map<String, String>, week: Long): Map<String, Set<Int>> {
        val value = week.toString()
        val result = HashMap<String, MutableSet<Int>>()
        map.forEach { (rawKey, storedWeek) ->
            if (storedWeek != value) return@forEach
            if (!rawKey.startsWith(SKIP_PREFIX)) return@forEach
            val key = rawKey.removePrefix(SKIP_PREFIX)
            val index = key.substringAfterLast('|').toIntOrNull() ?: return@forEach
            result.getOrPut(key.substringBeforeLast('|')) { HashSet() }.add(index)
        }
        return result
    }

    fun prune(map: MutableMap<String, String>, week: Long): Boolean {
        val value = week.toString()
        return map.entries.removeAll { it.value != value }
    }

    private fun dayKey(owner: String, day: Int): String = owner + "|" + day

    private fun skipKey(owner: String, day: Int): String = SKIP_PREFIX + dayKey(owner, day)

    private fun read(): HashMap<String, String> = KV.get(KEY, HashMap<String, String>())
}
