package com.github.avbox.desktop.data

import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.data.EpisodeTotals
import com.github.avbox.osc.data.FollowDays
import com.github.avbox.osc.data.FollowSiteInfo
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.HistoryHelper
import com.github.avbox.osc.util.KV
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalTime

/**
 * 桌面端追剧更新提醒：启动后按「更新日 + 更新时刻」回站点核对集数，
 * 新集数大于本地快照时返回更新列表，由界面层弹托盘通知。
 *
 * 只做启动时检查（桌面没有常驻后台服务）；全局 6 小时内最多跑一次。
 */
object DesktopFollowReminder {

    data class Update(val title: String, val from: Int, val to: Int)

    private const val KEY_LAST_RUN = "desktop_follow_reminder_at"
    private const val RUN_INTERVAL_MS = 6 * 60 * 60 * 1000L
    private const val ITEM_INTERVAL_MS = 6 * 60 * 60 * 1000L
    private const val GAP_MS = 700L
    private const val MAX_CHECKS = 12

    suspend fun checkOnLaunch(
        client: DesktopSourceClient,
        repo: DesktopConfigRepository,
    ): List<Update> = withContext(Dispatchers.IO) {
        runCatching { check(client, repo) }.getOrElse {
            AppLog.e("echo-desktop follow reminder failed: " + it.message)
            emptyList()
        }
    }

    private suspend fun check(
        client: DesktopSourceClient,
        repo: DesktopConfigRepository,
    ): List<Update> {
        val now = System.currentTimeMillis()
        if (now - KV.get(KEY_LAST_RUN, 0L) < RUN_INTERVAL_MS) return emptyList()
        if (HistoryHelper.isIncognito()) return emptyList()
        if (!repo.loaded) repo.load(useCache = true)

        val follows = DesktopGraph.followRepository.getAllRaw().filter { it.reminderEnabled }
        if (follows.isEmpty()) {
            KV.put(KEY_LAST_RUN, now)
            return emptyList()
        }
        val today = FollowDays.todayIndex()
        val hour = LocalTime.now().hour
        val totals = EpisodeTotals.snapshot()
        val siteTotals = FollowSiteInfo.totals()
        val updates = ArrayList<Update>()
        var checked = 0
        for (follow in follows) {
            if (checked >= MAX_CHECKS) break
            // 空更新日按「每天」处理；设置了更新日则只在当天提醒
            val days = FollowDays.decode(follow.updateDays)
            if (days.isNotEmpty() && today !in days) continue
            if (hour < follow.updateHour) continue
            val sourceKey = follow.sourceKey ?: continue
            val vodId = follow.vodId ?: continue
            val owner = EpisodeTotals.key(sourceKey, vodId)
            if (System.currentTimeMillis() - FollowSiteInfo.checkedAt(owner) < ITEM_INTERVAL_MS) continue
            val source = repo.find(sourceKey) ?: continue
            val outcome = client.detail(source, vodId)
            FollowSiteInfo.markChecked(owner, System.currentTimeMillis())
            checked++
            if (outcome is DesktopSourceClient.Outcome.Ok) {
                val video = outcome.value
                if (video != null) {
                    val vod = VodInfo.fromVideo(video)
                    val total = vod.seriesMap.orEmpty().values
                        .mapNotNull { EpisodeTotals.episodeCount(it.map { series -> series.name }) }
                        .maxOrNull()
                    if (total != null) {
                        val previous = totals[owner] ?: siteTotals[owner] ?: 0
                        FollowSiteInfo.putTotal(owner, total)
                        EpisodeTotals.put(sourceKey, vodId, total)
                        if (previous > 1 && total > previous) {
                            updates.add(Update(follow.name ?: vod.name.orEmpty(), previous, total))
                        }
                    }
                }
            }
            delay(GAP_MS)
        }
        KV.put(KEY_LAST_RUN, System.currentTimeMillis())
        if (updates.isNotEmpty()) {
            AppLog.i("echo-desktop follow reminder updates=" + updates.size)
        }
        return updates
    }
}
