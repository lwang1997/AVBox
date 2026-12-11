package com.github.avbox.osc.ui

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Lazy 列表 key 去重。
 *
 * 站点数据里重复 `vod_id`、全空的剧集名都是常态，直接当 key 会让 Compose 抛
 * 「Key was already used」，表现为整个列表页崩掉。这里钉死去重规则：
 * 按出现顺序追加 `#1` / `#2`，同一份输入每次结果一致（滚动不跳位）。
 */
class LazyItemKeysTest {

    @Test
    fun keepsUniqueKeysAsIs() {
        assertEquals(listOf("a", "b"), listOf("a", "b").uniqueLazyKeys { it })
    }

    @Test
    fun suffixesDuplicatesInOrder() {
        assertEquals(listOf("a", "a#1", "a#2", "b"), listOf("a", "a", "a", "b").uniqueLazyKeys { it })
    }

    @Test
    fun handlesEmptyKeys() {
        assertEquals(listOf("", "#1", "#2"), listOf("", "", "").uniqueLazyKeys { it })
    }

    @Test
    fun doesNotCollideWithNaturalSuffix() {
        // "a#1" 本身就是合法 key，去重后的 "a#1" 不能把它挤掉
        assertEquals(listOf("a", "a#1", "a#1#1"), listOf("a", "a", "a#1").uniqueLazyKeys { it })
    }

    @Test
    fun isStableForSameInput() {
        val items = listOf("x", "y", "x", "y", "x")
        assertEquals(items.uniqueLazyKeys { it }, items.uniqueLazyKeys { it })
    }
}
