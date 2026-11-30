package com.github.avbox.osc.follow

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
}
