package com.github.avbox.osc.ui

/**
 * 为 Lazy 列表生成去重后的 key。
 *
 * Lazy 列表的 key 必须唯一，否则 Compose 会抛 `IllegalArgumentException: Key ... was already used`。
 * 站点返回的数据里出现重复 `vod_id` / 空名字是常态（同源重复条目、剧集名全空等），
 * 所以凡是「按业务字段当 key」的列表都要先过这里：
 *
 * ```
 * val keys = remember(videos) { videos.uniqueLazyKeys { it.id.orEmpty() } }
 * itemsIndexed(videos, key = { i, _ -> keys[i] }) { i, video -> ... }
 * ```
 *
 * 冲突时按出现顺序追加 `#1` / `#2`，保持稳定（同一份输入每次结果一致，滚动不会跳位）。
 */
public fun <T> List<T>.uniqueLazyKeys(keyOf: (T) -> String): List<String> {
    val used = HashSet<String>(size)
    return map { item ->
        val base = keyOf(item)
        var candidate = base
        var n = 0
        while (!used.add(candidate)) {
            n++
            candidate = base + "#" + n
        }
        candidate
    }
}
