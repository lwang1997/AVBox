package com.github.avbox.osc.follow

import android.content.Context

import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters

import com.github.avbox.osc.bean.FollowTmdbInfo
import com.github.avbox.osc.data.AppGraph
import com.github.avbox.osc.data.EpisodeTotals
import com.github.avbox.osc.data.FollowSiteInfo
import com.github.avbox.osc.data.VodFollow
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.FollowReminderSettingsState
import com.github.avbox.osc.util.HistoryHelper
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.osc.util.MD5

import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

class FollowReminderWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val follows = runCatching { AppGraph.followRepository.getAllRaw() }
            .onFailure { AppLog.e("FollowReminder", it) }
            .getOrNull()
            .orEmpty()
        if (follows.isEmpty()) return Result.success()

        val now = LocalDateTime.now()
        val today = FollowReminderRules.dateStamp(now)
        val policy = FollowReminderRules.Policy(
            alignToTmdbAirDate = FollowReminderSettingsState.alignToTmdbAirDate,
            skipCaughtUp = FollowReminderSettingsState.skipCaughtUp,
        )
        val candidates = follows.filter { follow ->
            follow.reminderEnabled &&
                KV.get(notifiedKey(follow), "") != today &&
                FollowReminderRules.isDue(follow, now, policy = policy.copy(skipCaughtUp = false))
        }
        if (candidates.isEmpty()) return Result.success()

        val items = candidates.mapNotNull { follow ->
            val updated = updatedEpisode(follow)
            val watched = watchedEpisode(follow)
            if (policy.skipCaughtUp && FollowReminderRules.isCaughtUp(updated, watched)) {
                return@mapNotNull null
            }
            FollowReminderNotifier.Item(
                follow = follow,
                updatedEpisode = updated,
                watchedEpisode = watched,
            )
        }
        if (items.isEmpty()) return Result.success()
        if (!FollowReminderNotifier.notifyAll(applicationContext, items)) return Result.success()
        items.forEach { KV.put(notifiedKey(it.follow), today) }
        return Result.success()
    }

    private fun updatedEpisode(follow: VodFollow): Int {
        val tmdb = FollowTmdbInfo.decode(follow.tmdbInfo)?.displayUpdateEpisode ?: 0
        val siteTotal = FollowSiteInfo.totals()[EpisodeTotals.key(follow.sourceKey, follow.vodId)] ?: 0
        return FollowReminderRules.updatedEpisode(tmdb, siteTotal)
    }

    private suspend fun watchedEpisode(follow: VodFollow): Int {
        if (HistoryHelper.isIncognito()) return 0
        return runCatching {
            AppGraph.historyRepository
                .getVodInfo(follow.sourceKey.orEmpty(), follow.vodId.orEmpty())
                ?.playIndex?.plus(1)
                ?.takeIf { it > 0 } ?: 0
        }.getOrDefault(0)
    }

    private fun notifiedKey(follow: VodFollow): String {
        val owner = FollowReminderRules.ownerKey(follow)
        return KVKeys.FOLLOW_REMINDER_NOTIFIED + (MD5.string2MD5(owner) ?: owner)
    }

    companion object {
        const val UNIQUE_NAME = "follow_reminder"
        private const val INTERVAL_MINUTES = 15L
        private const val INITIAL_DELAY_MINUTES = 1L

        fun ensureScheduled(context: Context) {
            runCatching {
                val request = PeriodicWorkRequestBuilder<FollowReminderWorker>(
                    INTERVAL_MINUTES,
                    TimeUnit.MINUTES,
                ).setInitialDelay(INITIAL_DELAY_MINUTES, TimeUnit.MINUTES)
                    .build()
                WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                    UNIQUE_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    request,
                )
            }.onFailure { AppLog.e("FollowReminder", it) }
        }
    }
}
