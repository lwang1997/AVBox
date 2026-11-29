package com.github.avbox.osc.player.controller

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.github.avbox.osc.R
import com.github.avbox.osc.api.ApiConfig
import com.github.avbox.osc.bean.ParseBean
import com.github.avbox.osc.player.ExoPlayer
import com.github.avbox.osc.player.state.LockVisibility
import com.github.avbox.osc.player.state.PlayerActions
import com.github.avbox.osc.player.state.SelectDialogState
import com.github.avbox.osc.player.thirdparty.PlayerCatalog
import com.github.avbox.osc.util.AppLog
import org.json.JSONException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val SEEK_MAX = 1000

internal class PlayerActionsDelegate(private val host: VideoPlayerController) : PlayerActions {

    private val idleHideMillis = 10000L

    private var keySeekProgress = 0

    private var sleepTimerEndAtMs = 0L

    private val sleepTimerTick = object : Runnable {
        override fun run() {
            val remaining = sleepTimerEndAtMs - SystemClock.elapsedRealtime()
            if (remaining <= 0L) {
                cancelSleepTimer()
                host.videoView?.pause()
                applyShowBottom()
                Toast.makeText(host.context, R.string.player_sleep_timer_done, Toast.LENGTH_SHORT).show()
                return
            }
            host.state.updateSleepTimerRemainingMs(remaining)
            host.uiHandler.postDelayed(this, 1000L)
        }
    }

    private val keySeekCommitRunnable by lazy { Runnable { commitKeySeek() } }

    fun cancelKeySeekCommit() {
        host.uiHandler.removeCallbacks(keySeekCommitRunnable)
    }

    override fun toggleControls() {
        if (!host.state.controlsVisible) showBottom() else hideBottom()
    }

    private fun showBottom() {
        applyShowBottom()
    }

    fun applyShowBottom() {
        host.updateDanmuSearchBtnState()
        host.state.updateControlsVisible(true)
        host.state.updateTopLeftVisible(true)
        host.state.updateTopRightVisible(true)
        host.state.updateNetSpeedTopRightVisible(true)
        host.state.updateSysTimeVisible(true)
        host.state.updateBackVisible(!host.state.isPortrait)
        host.showLockView()
        keepControlsAlive()
    }

    fun hideBottom() {
        host.uiHandler.removeCallbacks(host.idleHideRunnable)
        if (host.state.dragging) onSeekCancelled()
        host.state.updateControlsVisible(false)
        host.state.updateTopLeftVisible(false)
        host.state.updateTopRightVisible(false)
        host.state.updateNetSpeedTopRightVisible(false)
        host.state.updateSysTimeVisible(false)
        host.state.updateBackVisible(false)
        host.uiHandler.removeCallbacks(host.lockHideRunnable)
        if (host.state.lockState != LockVisibility.GONE) {
            host.state.updateLockState(LockVisibility.HIDDEN)
        }
    }

    override fun keepControlsAlive() {
        if (host.state.controlsVisible) {
            host.uiHandler.removeCallbacks(host.idleHideRunnable)
            host.uiHandler.postDelayed(host.idleHideRunnable, idleHideMillis)
        }
    }

    override fun onNextClicked() {
        host.listener?.playNext(false)
        keepControlsAlive()
    }

    override fun onPreClicked() {
        host.listener?.playPre()
        keepControlsAlive()
    }

    override fun onPlayPauseClicked() {
        if (host.state.tipVisible && !host.isInPlaybackState()) return
        host.videoView?.togglePlay()
        keepControlsAlive()
    }

    override fun onScaleClicked() {
        keepControlsAlive()
        host.config.showScaleDialog()
    }

    override fun onScaleLongClicked() {
        keepControlsAlive()
        host.config.applyScale(0)
    }

    override fun onSpeedClicked() {
        keepControlsAlive()
        host.config.showSpeedDialog()
    }

    override fun onSpeedLongClicked() {
        keepControlsAlive()
        host.config.applySpeed(1.0f)
    }

    override fun onPlayerClicked() {
        keepControlsAlive()
        val cfg = host.playerConfig ?: return
        val existPlayerTypes = PlayerCatalog.all()
        if (existPlayerTypes.isEmpty()) return
        val current = cfg.optInt("pl", 2)
        var nextIdx = 0
        for (i in existPlayerTypes.indices) {
            if (current == existPlayerTypes[i]) {
                nextIdx = if (i == existPlayerTypes.size - 1) 0 else i + 1
            }
        }
        host.config.applyPlayer(existPlayerTypes[nextIdx])
        hideBottom()
    }

    override fun onPlayerLongClicked() {
        keepControlsAlive()
        try {
            val cfg = host.playerConfig ?: return
            val playerType = cfg.getInt("pl")
            var defaultPos = 0
            val players = PlayerCatalog.all()
            val names = ArrayList<String>()
            for (p in players.indices) {
                names.add(PlayerCatalog.name(players[p]))
                if (players[p] == playerType) {
                    defaultPos = p
                }
            }
            host.state.openSelectDialog(SelectDialogState(
                tip = host.context.getString(R.string.player_select_player),
                items = names,
                defaultIndex = defaultPos,
                onSelected = { pos ->
                    if (players[pos] != playerType) {
                        host.config.applyPlayer(players[pos])
                        hideBottom()
                    }
                },
            ))
        } catch (e: JSONException) {
            AppLog.e("VideoPlayerController", e)
        }
    }

    override fun onTimeStartClicked() {
        keepControlsAlive()
        host.config.markTimeStart()
    }

    override fun onTimeStartLongClicked() {
        host.config.setTimeMark("st", 0)
    }

    override fun onTimeEndClicked() {
        keepControlsAlive()
        host.config.markTimeEnd()
    }

    override fun onTimeEndLongClicked() {
        host.config.setTimeMark("et", 0)
    }

    override fun onTimeResetClicked() {
        keepControlsAlive()
        host.listener?.updatePlayerCfg {
            it.put("st", 0)
            it.put("et", 0)
        }
    }

    override fun onEpisodeClicked() {
        host.listener?.showEpisodes()
        keepControlsAlive()
    }

    override fun onCastClicked() {
        host.listener?.clickCast()
    }

    override fun onSubtitleClicked() {
        host.listener?.selectSubtitle()
        keepControlsAlive()
    }

    override fun onSubtitleLongClicked() {
        host.listener?.closeSubtitles()
        hideBottom()
        Toast.makeText(host.context, host.context.getString(R.string.player_subtitle_closed), Toast.LENGTH_SHORT).show()
    }

    override fun onAudioTrackClicked() {
        host.listener?.selectAudioTrack()
        keepControlsAlive()
    }

    override fun onVideoTrackClicked() {
        host.listener?.selectVideoTrack()
        keepControlsAlive()
    }

    override fun onDanmuSettingClicked() {
        host.listener?.showDanmuSetting()
    }

    override fun onDanmuSettingLongClicked() {
        val opened = host.listener?.toggleDanmu() ?: false
        hideBottom()
        Toast.makeText(host.context, host.context.getString(if (opened) R.string.player_danmu_opened else R.string.player_danmu_closed), Toast.LENGTH_SHORT).show()
    }

    override fun onDanmuSearchClicked() {
        host.listener?.searchDanmuUi(false)
        hideBottom()
    }

    override fun onDanmuSearchLongClicked() {
        host.listener?.searchDanmuUi(true)
        hideBottom()
    }

    override fun onRotateClicked() {
        if (host.state.locked) return
        val toPortrait =
            host.resources.configuration.orientation != Configuration.ORIENTATION_PORTRAIT
        host.playerActivity()?.requestedOrientation =
            if (toPortrait) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        hideBottom()
    }

    override fun onParamsClicked() {
        keepControlsAlive()
        host.state.openParamsSheet(host.config.buildParamsSheet())
    }

    override fun onInfoOsdClicked() {
        host.state.updateInfoOsdVisible(!host.state.infoOsdVisible)
        val exo = host.videoView?.mediaPlayer as? ExoPlayer
        if (host.state.infoOsdVisible) {
            exo?.setFrameRateTracking(true)
            InfoOsdText.refreshInfoOsd(
                host.context, host.state, host.videoView, host.playerActivity(),
                runCatching { host.videoView?.tcpSpeed ?: 0L }.getOrDefault(0L),
            )
        } else {
            exo?.setFrameRateTracking(false)
        }
        if (host.state.overlayPanelOpen) keepControlsAlive() else hideBottom()
    }

    override fun onBackClicked() {
        (host.playerActivity() as? ComponentActivity)?.onBackPressedDispatcher?.onBackPressed()
    }

    override fun onFullscreenClicked() {
        (host.playerActivity() as? com.github.avbox.osc.player.PageHost)?.onPlayerFullscreenRequest()
        keepControlsAlive()
    }

    override fun onPictureInPictureClicked() {
        (host.playerActivity() as? com.github.avbox.osc.player.PageHost)?.onPictureInPictureRequest()
        keepControlsAlive()
    }

    override fun onLockClicked() {
        val newLocked = !host.state.locked
        host.state.updateLocked(newLocked)
        if (newLocked) hideBottom()
        host.showLockView()
    }

    override fun onSleepTimerClicked() {
        keepControlsAlive()
        val items = mutableListOf(
            host.context.getString(R.string.player_sleep_timer_minutes, 15),
            host.context.getString(R.string.player_sleep_timer_minutes, 30),
            host.context.getString(R.string.player_sleep_timer_minutes, 60),
            host.context.getString(R.string.player_sleep_timer_minutes, 90),
            host.context.getString(R.string.player_sleep_timer_end_of_episode),
            host.context.getString(R.string.player_sleep_timer_off),
        )
        host.state.openSelectDialog(
            SelectDialogState(
                tip = host.context.getString(R.string.player_sleep_timer_title),
                items = items,
                defaultIndex = -1,
                onSelected = { index ->
                    when (index) {
                        0 -> startSleepTimer(15)
                        1 -> startSleepTimer(30)
                        2 -> startSleepTimer(60)
                        3 -> startSleepTimer(90)
                        4 -> startSleepTimerEndOfEpisode()
                        else -> cancelSleepTimer()
                    }
                },
            ),
        )
    }

    private fun startSleepTimer(minutes: Int) {
        cancelSleepTimer()
        sleepTimerEndAtMs = SystemClock.elapsedRealtime() + minutes * 60_000L
        host.state.updateSleepTimerRemainingMs(minutes * 60_000L)
        host.uiHandler.postDelayed(sleepTimerTick, 1000L)
    }

    private fun startSleepTimerEndOfEpisode() {
        cancelSleepTimer()
        host.state.updateSleepTimerEndOfEpisode(true)
        host.state.updateSleepTimerRemainingMs(0L)
    }

    internal fun cancelSleepTimer() {
        sleepTimerEndAtMs = 0L
        host.uiHandler.removeCallbacks(sleepTimerTick)
        host.state.clearSleepTimerState()
    }

    override fun onIntroSkipNow() {
        host.skipIntroNow()
    }

    override fun onIntroSkipCancel() {
        host.cancelIntroPrompt()
    }

    override fun onSpeedBoostLockClicked() {
        if (!host.state.speedBoostLocked) return
        host.setSpeedFromGesture(host.state.speedOld)
        host.state.updateSpeedBoostLocked(false)
        host.state.updateSpeedBoostVisible(false)
    }

    override fun onParseSelected(position: Int) {
        val parseBeanList = ApiConfig.get().parseBeanList
        if (position < 0 || position >= parseBeanList.size) return
        val parseBean: ParseBean = parseBeanList[position]
        ApiConfig.get().setDefaultParse(parseBean)
        host.state.updateParseListVersion(host.state.parseListVersion + 1)
        host.listener?.changeParse(parseBean)
        hideBottom()
    }

    override fun onSeekStarted() {
        if (!host.state.controlsVisible) applyShowBottom()
        if (host.state.dragging) return
        host.state.updateDragging(true)
        host.stopProgress()
        host.uiHandler.removeCallbacks(host.idleHideRunnable)
        keepControlsAlive()
    }

    override fun onSeekPreview(progress: Int) {
        val snapshot = host.progressSnapshot() ?: return
        host.state.updateSeekPreviewPositionMs(seekBarToPosition(progress, snapshot.durationMs))
    }

    override fun onSeekFinished(progress: Int) {
        keepControlsAlive()
        val view = host.videoView
        val snapshot = host.progressSnapshot()
        var seekTarget = -1
        if (view != null && snapshot != null) {
            seekTarget = seekBarToPosition(progress, snapshot.durationMs).toInt()
            view.seekTo(seekTarget.toLong())
            view.saveCurrentProgress()
        }
        if (seekTarget >= 0) host.state.updatePosition(seekTarget)
        host.state.updateDragging(false)
        keySeekProgress = 0
        host.startProgress()
        keepControlsAlive()
    }

    override fun onSeekCancelled() {
        host.state.updateDragging(false)
        keySeekProgress = 0
        host.startProgress()
        keepControlsAlive()
    }

    override fun onSeekStep(dir: Int) {
        val snapshot = host.progressSnapshot() ?: return
        val duration = snapshot.durationMs
        if (duration <= 0) return
        if (!host.state.controlsVisible) applyShowBottom()
        if (!host.state.dragging) {
            host.state.updateDragging(true)
            host.stopProgress()
            host.uiHandler.removeCallbacks(host.idleHideRunnable)
        }
        keySeekProgress = (keySeekProgress + keySeekIncrement(duration) * dir).coerceIn(0, SEEK_MAX)
        host.state.updateSeekPreviewPositionMs(seekBarToPosition(keySeekProgress, duration))
        host.updateSeekUiHint(
            snapshot.positionMs,
            host.state.seekPreviewPositionMs.toInt(),
        )
        host.uiHandler.removeCallbacks(keySeekCommitRunnable)
        host.uiHandler.postDelayed(keySeekCommitRunnable, 400)
    }

    override fun onSeekRelative(deltaMs: Long) {
        val view = host.videoView ?: return
        val snapshot = host.progressSnapshot() ?: return
        val duration = snapshot.durationMs
        if (duration <= 0) return
        if (!host.state.controlsVisible) applyShowBottom()
        val current = snapshot.positionMs
        val target = (current + deltaMs).coerceIn(0L, duration.toLong())
        host.state.updateDragging(false)
        keySeekProgress = 0
        view.seekTo(target)
        host.state.updatePosition(target.toInt())
        host.state.updateSeekPreviewPositionMs(target)
        host.updateSeekUiHint(current, target.toInt())
        view.saveCurrentProgress()
        keepControlsAlive()
    }

    private fun commitKeySeek() {
        if (!host.state.dragging) return
        onSeekFinished(keySeekProgress)
    }

    private fun seekBarToPosition(progress: Int, duration: Int): Long {
        if (duration <= 0) return 0L
        return duration.toLong() * progress / SEEK_MAX
    }

    private fun keySeekIncrement(duration: Int): Int {
        val increment: Long = when {
            duration > 3 * 60 * 60 * 1000 -> 5 * 60 * 1000L
            duration > 30 * 60 * 1000 -> 60 * 1000L
            duration > 15 * 60 * 1000 -> 30 * 1000L
            duration > 10 * 60 * 1000 -> 15 * 1000L
            else -> 10 * 1000L
        }
        return maxOf(1, (increment * SEEK_MAX / duration).toInt())
    }

    override fun refreshSystemInfo() {
        val view = host.videoView ?: return
        host.state.updateSysTime(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date()))
        InfoOsdText.readBattery(host.context, host.state)
        val speed = runCatching { view.tcpSpeed }.getOrDefault(0L)
        host.state.updateNetSpeedTopRight(PlayerTextFormat.displaySpeed(speed, true))
        host.state.updateNetSpeedCenter(PlayerTextFormat.displaySpeed(speed, false))
        val size = runCatching { view.videoSize }.getOrDefault(intArrayOf(0, 0))
        host.state.updateVideoSize(host.videoSizeGate.textFor(size[0], size[1]))
        host.state.updateVideoQuality(host.videoSizeGate.qualityFor(size[0], size[1]))
        if (host.state.infoOsdVisible) InfoOsdText.refreshInfoOsd(host.context, host.state, host.videoView, host.playerActivity(), speed)
    }

    override fun hideSeekHint() {
        host.state.updateSeekHintVisible(false)
    }

    override fun hideSlideHint() {
        host.state.updateSlideHintVisible(false)
    }
}
