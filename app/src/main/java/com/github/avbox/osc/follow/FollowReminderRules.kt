package com.github.avbox.osc.follow

import com.github.avbox.osc.bean.FollowTmdbInfo
import com.github.avbox.osc.data.FollowDays
import com.github.avbox.osc.data.VodFollow

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

object FollowReminderRules {

    const val WINDOW_MINUTES = 6 * 60

    /** TMDB 的 air_date 只有日期；播出当天与次日各给一次机会，避免跨零点的那一集漏掉。 */
    private const val TMDB_AIR_DATE_WINDOW_DAYS = 1L

    data class Policy(
        val alignToTmdbAirDate: Boolean = false,
        val skipCaughtUp: Boolean = false,
    )

    fun ownerKey(follow: VodFollow): String =
        listOf(follow.cid.orEmpty(), follow.sourceKey.orEmpty(), follow.vodId.orEmpty()).joinToString("|")

    fun isDue(
        follow: VodFollow,
        now: LocalDateTime,
        updatedEpisode: Int = 0,
        watchedEpisode: Int = 0,
        policy: Policy = Policy(),
    ): Boolean {
        if (!follow.reminderEnabled) return false
        if (policy.skipCaughtUp && isCaughtUp(updatedEpisode, watchedEpisode)) return false
        if (policy.alignToTmdbAirDate) {
            val tmdbDue = isTmdbAirDateDue(follow, now)
            if (tmdbDue != null) return tmdbDue
        }
        return isWeekdayDue(follow, now)
    }

    fun isCaughtUp(updatedEpisode: Int, watchedEpisode: Int): Boolean =
        updatedEpisode > 0 && watchedEpisode >= updatedEpisode

    fun isWeekdayDue(follow: VodFollow, now: LocalDateTime): Boolean {
        val days = FollowDays.decode(follow.updateDays)
        if (days.isEmpty()) return false
        if (!days.contains(now.dayOfWeek.value - 1)) return false
        return isWithinWindow(follow, now)
    }

    /** null 表示该条目没有可用的 TMDB 日期，调用方退回星期判据。 */
    fun isTmdbAirDateDue(follow: VodFollow, now: LocalDateTime): Boolean? {
        val tmdb = FollowTmdbInfo.decode(follow.tmdbInfo) ?: return null
        val dates = listOf(tmdb.lastAirDate, tmdb.nextAirDate)
            .mapNotNull { parseDate(it) }
        if (dates.isEmpty()) return null
        val today = now.toLocalDate()
        val airing = dates.any { date ->
            ChronoUnit.DAYS.between(date, today) in 0..TMDB_AIR_DATE_WINDOW_DAYS
        }
        if (!airing) return false
        return isWithinWindow(follow, now)
    }

    private fun isWithinWindow(follow: VodFollow, now: LocalDateTime): Boolean {
        val nowMinutes = now.hour * 60 + now.minute
        val dueMinutes = follow.updateHour.coerceIn(0, 23) * 60
        return nowMinutes - dueMinutes in 0 until WINDOW_MINUTES
    }

    private fun parseDate(raw: String?): LocalDate? {
        if (raw.isNullOrBlank()) return null
        return try {
            LocalDate.parse(raw.trim())
        } catch (e: DateTimeParseException) {
            null
        }
    }

    fun dateStamp(now: LocalDateTime): String = now.toLocalDate().toString()

    fun updatedEpisode(tmdbUpdated: Int, siteTotal: Int): Int = maxOf(tmdbUpdated, siteTotal).coerceAtLeast(0)
}
