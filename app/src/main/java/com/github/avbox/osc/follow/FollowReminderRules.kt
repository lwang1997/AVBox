package com.github.avbox.osc.follow

import com.github.avbox.osc.data.FollowDays
import com.github.avbox.osc.data.VodFollow

import java.time.LocalDateTime

object FollowReminderRules {

    const val WINDOW_MINUTES = 6 * 60

    fun ownerKey(follow: VodFollow): String =
        listOf(follow.cid.orEmpty(), follow.sourceKey.orEmpty(), follow.vodId.orEmpty()).joinToString("|")

    fun isDue(follow: VodFollow, now: LocalDateTime): Boolean {
        if (!follow.reminderEnabled) return false
        val days = FollowDays.decode(follow.updateDays)
        if (days.isEmpty()) return false
        if (!days.contains(now.dayOfWeek.value - 1)) return false
        val nowMinutes = now.hour * 60 + now.minute
        val dueMinutes = follow.updateHour.coerceIn(0, 23) * 60
        return nowMinutes - dueMinutes in 0 until WINDOW_MINUTES
    }

    fun dateStamp(now: LocalDateTime): String = now.toLocalDate().toString()

    fun updatedEpisode(tmdbUpdated: Int, siteTotal: Int): Int = maxOf(tmdbUpdated, siteTotal).coerceAtLeast(0)
}
