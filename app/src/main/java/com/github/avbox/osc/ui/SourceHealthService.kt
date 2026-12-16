package com.github.avbox.osc.ui

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.github.avbox.osc.R
import com.github.avbox.osc.ui.page.SourceHealthUiState
import com.github.avbox.osc.ui.page.SourceHealthViewModel
import com.github.avbox.osc.util.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 源诊断批量体检的前台服务：体检期间把进程提在前台重要级，并持有部分唤醒锁。
 *
 * 没有它时，息屏会让 CPU 挂起、切后台约 10 秒后进程被系统的缓存冻结器冻住
 * （Android 11+ 的 cached app freezer），体检线程随之停走；有它则体检可以
 * 息屏 / 后台继续，跑完（或被取消）后服务自行退出。
 */
class SourceHealthService : Service() {

    companion object {
        private const val CHANNEL_ID = "source_health_channel"
        private const val NOTIFICATION_ID = 0x0E1
        private const val ACTION_CANCEL = "source_health.cancel"

        /** 体检进度每几秒刷新一次，刷新即续期；30 分钟只是兜底，防异常场景泄漏。 */
        private const val WAKE_LOCK_TIMEOUT_MS = 30 * 60 * 1000L

        fun start(context: Context) {
            val intent = Intent(context, SourceHealthService::class.java)
            runCatching { context.startForegroundService(intent) }
                .onFailure { AppLog.e("SourceHealthService start failed: ${it.message}") }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, SourceHealthService::class.java)) }
        }

        private fun ensureChannel(context: Context) {
            val manager = context.getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.health_title),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = context.getString(R.string.health_intro)
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var foregroundStarted = false
    private var observing = false

    override fun onCreate() {
        super.onCreate()
        ensureChannel(this)
        acquireWakeLock()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // startForegroundService 之后必须尽快进前台，通知起不来也不能拖垮进程
        if (!foregroundStarted) {
            foregroundStarted = true
            try {
                startForeground(NOTIFICATION_ID, buildNotification(SourceHealthViewModel.shared.state.value))
            } catch (th: Throwable) {
                AppLog.e("SourceHealthService", th)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        if (intent?.action == ACTION_CANCEL) {
            // 通知栏的「取消」：与页面上的取消同一入口
            SourceHealthViewModel.shared.cancel()
        }
        if (!observing) {
            observing = true
            scope.launch {
                SourceHealthViewModel.shared.state.collect { state ->
                    ensureWakeLock()
                    if (!state.running) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    } else {
                        updateNotification(state)
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        scope.cancel()
        releaseWakeLock()
        foregroundStarted = false
        super.onDestroy()
    }

    private fun updateNotification(state: SourceHealthUiState) {
        runCatching {
            val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(NOTIFICATION_ID, buildNotification(state))
        }.onFailure { AppLog.e("SourceHealthService notify failed: ${it.message}") }
    }

    private fun buildNotification(state: SourceHealthUiState): Notification {
        val text = if (state.paused) {
            getString(R.string.health_paused_playing)
        } else {
            val name = state.currentName.ifBlank { getString(R.string.health_title) }
            getString(R.string.health_running, name, state.done, state.total)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_settings_source_health)
            .setContentTitle(getString(R.string.health_title))
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setShowWhen(false)
            .setContentIntent(openIntent())
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.health_cancel),
                cancelIntent(),
            )
            .build()
    }

    private fun openIntent(): PendingIntent = PendingIntent.getActivity(
        this,
        0,
        Intent(this, SourceToolsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun cancelIntent(): PendingIntent = PendingIntent.getService(
        this,
        1,
        Intent(this, SourceHealthService::class.java).setAction(ACTION_CANCEL),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun acquireWakeLock() {
        if (wakeLock != null) return
        try {
            val power = getSystemService(POWER_SERVICE) as PowerManager
            wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "avbox:source-health").apply {
                setReferenceCounted(false)
                acquire(WAKE_LOCK_TIMEOUT_MS)
            }
        } catch (th: Throwable) {
            AppLog.e("SourceHealthService", th)
        }
    }

    private fun ensureWakeLock() {
        val lock = wakeLock ?: return
        if (lock.isHeld) return
        runCatching { lock.acquire(WAKE_LOCK_TIMEOUT_MS) }
    }

    private fun releaseWakeLock() {
        runCatching {
            wakeLock?.let { if (it.isHeld) it.release() }
        }
        wakeLock = null
    }
}
