package com.github.avbox.osc.follow

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri

import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

import com.github.avbox.osc.R
import com.github.avbox.osc.data.VodFollow
import com.github.avbox.osc.util.AppLog

object FollowReminderNotifier {

    private const val CHANNEL_ID = "follow_reminder_channel"
    private const val GROUP_KEY = "follow_reminder_group"
    private const val NOTIFICATION_ID_BASE = 0x0F00
    private const val SUMMARY_ID = 0xFFFF
    private const val URI_SCHEME = "avbox"
    private const val URI_HOST_DETAIL = "detail"

    data class Item(
        val follow: VodFollow,
        val updatedEpisode: Int,
        val watchedEpisode: Int,
    )

    fun notifyAll(context: Context, items: List<Item>): Boolean {
        if (items.isEmpty()) return false
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return false
        return runCatching {
            ensureChannel(context)
            items.forEach { item ->
                manager.notify(NOTIFICATION_ID_BASE + item.follow.id, buildItem(context, item))
            }
            if (items.size > 1) {
                manager.notify(SUMMARY_ID, buildSummary(context, items.size))
            }
            true
        }.onFailure { AppLog.e("FollowReminder", it) }.getOrDefault(false)
    }

    fun cancel(context: Context, followId: Int) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID_BASE + followId)
        }.onFailure { AppLog.e("FollowReminder", it) }
    }

    private fun buildItem(context: Context, item: Item): Notification {
        val name = item.follow.name.orEmpty().ifBlank { context.getString(R.string.follow_reminder_channel_name) }
        val text = when {
            item.updatedEpisode > 0 && item.watchedEpisode > 0 ->
                context.getString(R.string.follow_reminder_notify_progress, item.updatedEpisode, item.watchedEpisode)

            item.updatedEpisode > 0 ->
                context.getString(R.string.follow_reminder_notify_episode, item.updatedEpisode)

            else -> context.getString(
                R.string.follow_reminder_notify_text,
                hourText(item.follow.updateHour),
            )
        }
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tab_following)
            .setContentTitle(name)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setGroup(GROUP_KEY)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setContentIntent(detailIntent(context, item.follow))
            .build()
    }

    private fun buildSummary(context: Context, count: Int): Notification =
        NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tab_following)
            .setContentTitle(context.getString(R.string.follow_reminder_summary, count))
            .setGroup(GROUP_KEY)
            .setGroupSummary(true)
            .setAutoCancel(true)
            .setShowWhen(false)
            .setContentIntent(openAppIntent(context))
            .build()

    private fun detailIntent(context: Context, follow: VodFollow): PendingIntent {
        val uri = Uri.Builder()
            .scheme(URI_SCHEME)
            .authority(URI_HOST_DETAIL)
            .appendQueryParameter("id", follow.vodId.orEmpty())
            .appendQueryParameter("sourceKey", follow.sourceKey.orEmpty())
            .appendQueryParameter("title", follow.name.orEmpty())
            .appendQueryParameter("picture", follow.pic.orEmpty())
            .build()
        val intent = Intent(Intent.ACTION_VIEW, uri)
            .setPackage(context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(
            context,
            NOTIFICATION_ID_BASE + follow.id,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun openAppIntent(context: Context): PendingIntent {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: Intent(Intent.ACTION_MAIN).setPackage(context.packageName)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(
            context,
            SUMMARY_ID,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun hourText(hour: Int): String = hour.toString().padStart(2, '0') + ":00"

    private fun ensureChannel(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.follow_reminder_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = context.getString(R.string.follow_reminder_channel_desc)
        }
        manager.createNotificationChannel(channel)
    }
}
