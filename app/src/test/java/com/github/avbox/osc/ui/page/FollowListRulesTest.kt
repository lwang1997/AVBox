package com.github.avbox.osc.ui.page

import com.github.avbox.osc.bean.FollowTmdbInfo
import com.github.avbox.osc.bean.VodInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FollowListRulesTest {

    @Test
    fun dayCounts_skipUnscheduledShows() {
        val items = listOf(
            entry(recordId = 1, days = "0,2"),
            entry(recordId = 2, days = "2"),
            entry(recordId = 3, days = ""),
        )
        assertEquals(mapOf(0 to 1, 2 to 2), FollowListRules.dayCounts(items))
    }

    @Test
    fun dayCounts_dropOnlyWatchedDays() {
        val singleDay = listOf(
            entry(recordId = 1, days = "0,2", watchedDays = setOf(2)),
            entry(recordId = 2, days = "2"),
        )
        assertEquals(mapOf(0 to 1, 2 to 1), FollowListRules.dayCounts(singleDay))

        val wholeShow = listOf(
            entry(recordId = 1, days = "0,2", watchedDays = setOf(0, 2)),
            entry(recordId = 2, days = "2"),
        )
        assertEquals(mapOf(2 to 1), FollowListRules.dayCounts(wholeShow))
    }

    @Test
    fun isWatchedFollowsSelectedView() {
        val partiallyWatched = entry(recordId = 1, days = "0,2", watchedDays = setOf(2))
        assertTrue(FollowListRules.isWatched(partiallyWatched, 2))
        assertFalse(FollowListRules.isWatched(partiallyWatched, 0))
        assertFalse(FollowListRules.isWatched(partiallyWatched, 5))
        assertFalse(FollowListRules.isWatched(partiallyWatched, null))

        val fullyWatched = partiallyWatched.copy(watchedDays = setOf(0, 2))
        assertTrue(FollowListRules.isWatched(fullyWatched, null))
        assertTrue(FollowListRules.isWatched(fullyWatched, 0))
        assertTrue(FollowListRules.isWatched(fullyWatched, 2))

        val unscheduled = entry(recordId = 2, days = "", watchedDays = emptySet())
        assertFalse(FollowListRules.isWatched(unscheduled, null))
        assertFalse(FollowListRules.isWatched(unscheduled, 3))
    }

    @Test
    fun weekView_keepsUnscheduledAndSortsByAddedTime() {
        val items = listOf(
            entry(recordId = 1, days = "0", addedTime = 100L),
            entry(recordId = 2, days = "", addedTime = 300L),
            entry(recordId = 3, days = "3", hour = 8, addedTime = 200L),
        )
        assertEquals(listOf(2, 3, 1), FollowListRules.visible(items, null).map { it.follow.id })
    }

    @Test
    fun dayView_filtersByDayAndSortsByHour() {
        val items = listOf(
            entry(recordId = 1, days = "2", addedTime = 100L),
            entry(recordId = 2, days = "2", hour = 9, addedTime = 300L),
            entry(recordId = 3, days = "2", hour = 9, addedTime = 500L),
            entry(recordId = 4, days = "5", hour = 8, addedTime = 400L),
        )
        assertEquals(listOf(3, 2, 1), FollowListRules.visible(items, 2).map { it.follow.id })
        assertEquals(listOf(4), FollowListRules.visible(items, 5).map { it.follow.id })
    }

    @Test
    fun unscheduledShows_neverMatchASingleDay() {
        val items = listOf(entry(recordId = 1, days = "", addedTime = 100L))
        assertEquals(1, FollowListRules.visible(items, null).size)
        assertEquals(0, FollowListRules.visible(items, 3).size)
    }

    @Test
    fun autoWatched_lightsUpAllDaysWhenCaughtUp() {
        val days = setOf(0, 2)
        // 站点集数 10、本地看到第 10 集 → 全部更新日记为已看
        assertEquals(
            days,
            FollowListRules.autoWatchedDays(days, VodInfo(playIndex = 9), null, 10, null),
        )
        // TMDB 绝对集数同口径
        assertEquals(
            days,
            FollowListRules.autoWatchedDays(
                days,
                VodInfo(playIndex = 29),
                FollowTmdbInfo(lastAbsoluteEpisode = 30),
                null,
                null,
            ),
        )
    }

    @Test
    fun autoWatched_staysEmptyWhenBehindOrUnknown() {
        val days = setOf(0, 2)
        // 落后一集
        assertEquals(
            emptySet<Int>(),
            FollowListRules.autoWatchedDays(days, VodInfo(playIndex = 8), null, 10, null),
        )
        // 没有历史（含无痕模式）
        assertEquals(
            emptySet<Int>(),
            FollowListRules.autoWatchedDays(days, null, null, 10, null),
        )
        // 拿不到任何最新集数
        assertEquals(
            emptySet<Int>(),
            FollowListRules.autoWatchedDays(days, VodInfo(playIndex = 99), null, null, null),
        )
        // 没有更新日程
        assertEquals(
            emptySet<Int>(),
            FollowListRules.autoWatchedDays(emptySet(), VodInfo(playIndex = 99), null, 10, null),
        )
    }

    @Test
    fun withAutoWatched_manualWinsAndSkipSuppressesAuto() {
        // owner = EpisodeTotals.key(null, null) = "|"
        val siteTotals = mapOf("|" to 10)
        val base = entry(recordId = 1, days = "0,2", watchedDays = setOf(0))
            .copy(history = VodInfo(playIndex = 9))

        // 自动追平 → 手动 {0} 并上自动 {0,2}
        val merged = FollowListRules.withAutoWatched(listOf(base), emptyMap(), siteTotals)
        assertEquals(setOf(0, 2), merged.single().watchedDays)

        // 手动「还没看」压掉第 2 天的自动已看
        val suppressed = base.copy(skipDays = setOf(2))
        val afterSkip = FollowListRules.withAutoWatched(listOf(suppressed), emptyMap(), siteTotals)
        assertEquals(setOf(0), afterSkip.single().watchedDays)

        // 未追平 → 原样返回，手动标记不动
        val behind = base.copy(history = VodInfo(playIndex = 5))
        val unchanged = FollowListRules.withAutoWatched(listOf(behind), emptyMap(), siteTotals)
        assertEquals(setOf(0), unchanged.single().watchedDays)
    }

    private fun follow(recordId: Int, days: String, hour: Int): FollowRowModel = FollowRowModel(
        id = recordId,
        updateDays = days,
        updateHour = hour,
    )

    private fun entry(
        recordId: Int,
        days: String,
        hour: Int = 21,
        addedTime: Long = 0L,
        watchedDays: Set<Int> = emptySet(),
    ): FollowListEntry =
        FollowListEntry(
            follow = follow(recordId, days, hour).copy(addedTime = addedTime),
            history = null,
            watchedDays = watchedDays,
        )
}
