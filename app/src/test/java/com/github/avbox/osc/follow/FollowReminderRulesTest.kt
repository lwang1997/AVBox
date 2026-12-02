package com.github.avbox.osc.follow

import com.github.avbox.osc.bean.FollowTmdbInfo
import com.github.avbox.osc.data.VodFollow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

import java.time.LocalDateTime

class FollowReminderRulesTest {

    private fun follow(days: String = "0", hour: Int = 21, enabled: Boolean = true) = VodFollow().apply {
        cid = "cid"
        sourceKey = "site"
        vodId = "vod"
        updateDays = days
        updateHour = hour
        reminderEnabled = enabled
    }

    private val monday21 = LocalDateTime.of(2026, 11, 30, 21, 0)

    @Test
    fun isDue_matchingDayAndHour_returnsTrue() {
        assertTrue(FollowReminderRules.isDue(follow(), monday21))
    }

    @Test
    fun isDue_disabledEntry_returnsFalse() {
        assertFalse(FollowReminderRules.isDue(follow(enabled = false), monday21))
    }

    @Test
    fun isDue_otherDay_returnsFalse() {
        assertFalse(FollowReminderRules.isDue(follow(days = "1"), monday21))
    }

    @Test
    fun isDue_beforeDueHour_returnsFalse() {
        assertFalse(FollowReminderRules.isDue(follow(hour = 22), monday21))
    }

    @Test
    fun isDue_insideWindow_returnsTrue() {
        assertTrue(FollowReminderRules.isDue(follow(hour = 16), monday21))
    }

    @Test
    fun isDue_windowExhausted_returnsFalse() {
        assertFalse(FollowReminderRules.isDue(follow(hour = 15), monday21))
    }

    @Test
    fun isDue_noUpdateDays_returnsFalse() {
        assertFalse(FollowReminderRules.isDue(follow(days = ""), monday21))
    }

    @Test
    fun isDue_hourOutOfRange_isClamped() {
        assertTrue(FollowReminderRules.isDue(follow(hour = 99), LocalDateTime.of(2026, 11, 30, 23, 30)))
        assertFalse(FollowReminderRules.isDue(follow(hour = 99), LocalDateTime.of(2026, 11, 30, 22, 0)))
    }

    @Test
    fun dateStamp_isIsoDate() {
        assertEquals("2026-11-30", FollowReminderRules.dateStamp(monday21))
    }

    @Test
    fun updatedEpisode_prefersLargerSource() {
        assertEquals(12, FollowReminderRules.updatedEpisode(12, 8))
        assertEquals(9, FollowReminderRules.updatedEpisode(0, 9))
        assertEquals(0, FollowReminderRules.updatedEpisode(-1, -1))
    }

    @Test
    fun ownerKey_joinsCidAndSource() {
        assertEquals("cid|site|vod", FollowReminderRules.ownerKey(follow()))
    }

    private fun tmdb(days: String = "0", airDate: String? = null, nextAirDate: String? = null) =
        follow(days = days).apply {
            tmdbInfo = FollowTmdbInfo.encode(
                FollowTmdbInfo(lastAirDate = airDate.orEmpty(), nextAirDate = nextAirDate.orEmpty()),
            )
        }

    @Test
    fun skipCaughtUp_watchedEqualsUpdated_returnsFalse() {
        val policy = FollowReminderRules.Policy(skipCaughtUp = true)
        assertFalse(FollowReminderRules.isDue(follow(), monday21, 12, 12, policy))
    }

    @Test
    fun skipCaughtUp_watchedBeyondUpdated_returnsFalse() {
        val policy = FollowReminderRules.Policy(skipCaughtUp = true)
        assertFalse(FollowReminderRules.isDue(follow(), monday21, 12, 13, policy))
    }

    @Test
    fun skipCaughtUp_unknownUpdated_stillReminds() {
        val policy = FollowReminderRules.Policy(skipCaughtUp = true)
        assertTrue(FollowReminderRules.isDue(follow(), monday21, 0, 12, policy))
    }

    @Test
    fun skipCaughtUp_disabled_keepsReminding() {
        val policy = FollowReminderRules.Policy(skipCaughtUp = false)
        assertTrue(FollowReminderRules.isDue(follow(), monday21, 12, 12, policy))
    }

    @Test
    fun alignTmdb_lastAirDateToday_returnsTrue() {
        val policy = FollowReminderRules.Policy(alignToTmdbAirDate = true)
        assertTrue(FollowReminderRules.isDue(tmdb(days = "3", airDate = "2026-11-30"), monday21, policy = policy))
    }

    @Test
    fun alignTmdb_nextAirDateToday_returnsTrue() {
        val policy = FollowReminderRules.Policy(alignToTmdbAirDate = true)
        assertTrue(FollowReminderRules.isDue(tmdb(days = "3", nextAirDate = "2026-11-30"), monday21, policy = policy))
    }

    @Test
    fun alignTmdb_airDateTooOld_returnsFalse() {
        val policy = FollowReminderRules.Policy(alignToTmdbAirDate = true)
        assertFalse(
            FollowReminderRules.isDue(
                tmdb(days = "0", airDate = "2026-11-27", nextAirDate = "2026-12-07"),
                monday21,
                policy = policy,
            ),
        )
    }

    @Test
    fun alignTmdb_noAirDate_fallsBackToWeekday() {
        val policy = FollowReminderRules.Policy(alignToTmdbAirDate = true)
        assertTrue(FollowReminderRules.isDue(follow(days = "0"), monday21, policy = policy))
    }

    @Test
    fun alignTmdb_airDateOutsideWindow_returnsFalse() {
        val policy = FollowReminderRules.Policy(alignToTmdbAirDate = true)
        assertFalse(
            FollowReminderRules.isDue(
                tmdb(days = "0", airDate = "2026-11-30"),
                LocalDateTime.of(2026, 11, 30, 12, 0),
                policy = policy,
            ),
        )
    }
}
