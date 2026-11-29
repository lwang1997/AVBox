package com.github.avbox.osc.player.controller

import android.app.Activity
import android.content.Context
import android.media.AudioManager
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.github.avbox.osc.R
import com.github.avbox.osc.player.BasePlayerView
import com.github.avbox.osc.player.gesture.VERBOSE_GESTURE_LOG
import com.github.avbox.osc.player.gesture.VideoGestureActions
import com.github.avbox.osc.player.gesture.VideoGestureSession
import com.github.avbox.osc.player.gesture.isInBottomGestureBand
import com.github.avbox.osc.player.core.PlayState
import com.github.avbox.osc.player.state.PlaybackSettingsState
import com.github.avbox.osc.util.GestureHelper
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.AppLog

internal class VideoGestureActionsImpl(private val host: VideoPlayerController) : VideoGestureActions {

    private enum class HintKind { NONE, SEEK, SLIDE }

    private fun showSeekHintOnly() {
        if (host.state.slideHintVisible) host.actions.hideSlideHint()
        shownHint = HintKind.SEEK
    }

    private fun showSlideHintOnly() {
        if (host.state.seekHintVisible) host.actions.hideSeekHint()
        shownHint = HintKind.SLIDE
    }

    private val slideFullWidthMs = 120000f

    private val verticalRangePerScreen = 1f

    private val topBandFraction = 0.15f

    private val bottomBandFallbackDp = 24f

    private var seekTargetMs = -1

    private var brightnessBase: Float? = null

    private var volumeBase: Int? = null

    private var lastAppliedBrightness = Float.NaN
    private var lastAppliedVolume = Int.MIN_VALUE

    private var cachedStreamMax = 0

    private var shownHint: HintKind = HintKind.NONE

    /** 长按倍速的可选档位，横向每滑动 [longPressStepWidthPx] 进/退一档。 */
    private val boostSteps = floatArrayOf(1.25f, 1.5f, 2.0f, 2.5f, 3.0f)

    private var longPressBoostIndex = boostSteps.lastIndex

    private val longPressStepWidthPx: Float
        get() = 40f * host.context.resources.displayMetrics.density

    private fun nearestBoostIndex(speed: Float): Int {
        var best = 0
        var bestDiff = Float.MAX_VALUE
        boostSteps.forEachIndexed { index, value ->
            val diff = kotlin.math.abs(value - speed)
            if (diff < bestDiff) {
                bestDiff = diff
                best = index
            }
        }
        return best
    }

    private fun applySpeedBoost(speed: Float) {
        host.setSpeedFromGesture(speed)
        host.state.updateSpeedBoostValue(speed)
        host.state.updateSpeedBoostVisible(true)
    }

    private val audioManager: AudioManager? by lazy {
        host.context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }

    private val systemEffects = SystemEffectDispatcher({ host.playerActivity() }, { audioManager })

    override fun inPlayback(): Boolean = host.isInPlaybackState()

    private fun bottomGestureBandPx(activity: Activity?): Float {
        val density = activity?.resources?.displayMetrics?.density ?: 3f
        val fallback = bottomBandFallbackDp * density
        val decor = activity?.window?.decorView ?: return fallback
        val insets = ViewCompat.getRootWindowInsets(decor) ?: return fallback
        val system = insets.getInsets(WindowInsetsCompat.Type.systemGestures()).bottom
        return maxOf(system.toFloat(), fallback)
    }

    fun beginSession(width: Int, height: Int, screenWidth: Int, downY: Float): VideoGestureSession {
        seekTargetMs = -1
        val activity = host.playerActivity()
        brightnessBase = activity?.window?.attributes?.screenBrightness?.let {
            if (it < 0f) 0.5f else it
        }
        volumeBase = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC)
        cachedStreamMax = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 0
        lastAppliedBrightness = Float.NaN
        lastAppliedVolume = Int.MIN_VALUE
        val view = host.playerView
        val paused = host.state.playState == PlayState.PAUSED
        return VideoGestureSession(
            inPlayback = host.isInPlaybackState(),
            canChangePosition = host.gestureCanChangePosition(),
            enableInNormal = host.gestureEnableInNormal(),
            fullScreen = host.state.playerState == BasePlayerView.PLAYER_FULL_SCREEN,
            locked = host.isLocked,
            previewMode = host.state.previewMode,
            paused = paused,
            gestureEnabled = host.gestureEnabled(),
            verticalSlidingDisabled = GestureHelper.isControlDisabled(),
            width = width,
            height = height,
            screenWidth = screenWidth,
            edge = isInBottomGestureBand(downY, height, bottomGestureBandPx(activity)),
            fromTopBand = downY < height * topBandFraction,
        )
    }

    override fun onSingleTap() {
        if (host.isLocked) {
            host.showLockView()
            return
        }
        host.actions.toggleControls()
    }

    override fun onDoubleTapAt(xFraction: Float) {
        if (host.isLocked) return
        if (!host.isInPlaybackState()) return
        if (!PlaybackSettingsState.config.doubleTapSeek) {
            host.togglePlayFromGesture()
            return
        }
        when {
            xFraction <= 0.25f -> seekBy(-DOUBLE_TAP_SEEK_MS)
            xFraction >= 0.75f -> seekBy(DOUBLE_TAP_SEEK_MS)
            else -> host.togglePlayFromGesture()
        }
    }

    private fun seekBy(deltaMs: Int) {
        val snapshot = host.progressSnapshot() ?: return
        if (snapshot.durationMs <= 0) return
        val current = snapshot.positionMs
        var target = current + deltaMs
        if (target < 0) target = 0
        if (target > snapshot.durationMs) target = snapshot.durationMs
        if (target == current) return
        showSeekHintOnly()
        host.updateSeekUiHint(current, target)
        host.seekToFromGesture(target.toLong())
        host.saveProgressFromView()
    }

    override fun onLongPressStart() {
        if (host.isLocked) return
        host.state.updateSpeedOld(host.currentSpeed())
        host.state.updateSpeedBoostLocked(false)
        val configured = KV.get(KVKeys.LONG_PRESS_SPEED, KVKeys.LONG_PRESS_SPEED_DEFAULT).toFloat()
        if (PlaybackSettingsState.config.longPressSpeedAdjust) {
            longPressBoostIndex = nearestBoostIndex(configured)
            applySpeedBoost(boostSteps[longPressBoostIndex])
        } else {
            applySpeedBoost(configured)
        }
    }

    override fun onLongPressSpeedMove(totalDeltaX: Float) {
        if (!PlaybackSettingsState.config.longPressSpeedAdjust) return
        if (host.state.speedBoostLocked) return
        val step = longPressStepWidthPx
        if (step <= 0f) return
        val index = (longPressBoostIndex + (totalDeltaX / step).toInt())
            .coerceIn(0, boostSteps.lastIndex)
        if (index == longPressBoostIndex) return
        longPressBoostIndex = index
        applySpeedBoost(boostSteps[index])
    }

    override fun onLongPressSpeedLock() {
        host.state.updateSpeedBoostLocked(true)
    }

    override fun onLongPressEnd(locked: Boolean) {
        if (locked) {
            host.state.updateSpeedBoostLocked(true)
            return
        }
        if (host.state.speedBoostLocked) return
        host.setSpeedFromGesture(host.state.speedOld)
        host.state.updateSpeedBoostVisible(false)
    }

    override fun onSeekPreview(totalDeltaX: Float) {
        if (host.isLocked) return
        val width = host.width
        if (width <= 0) return
        val snapshot = host.progressSnapshot()
        if (snapshot == null) {
            seekTargetMs = -1
            return
        }
        val duration = snapshot.durationMs
        val current = snapshot.positionMs
        var target = (totalDeltaX / width * slideFullWidthMs + current).toInt()
        if (target > duration) target = duration
        if (target < 0) target = 0
        showSeekHintOnly()
        host.updateSeekUiHint(current, target)
        seekTargetMs = target
    }

    override fun onSeekCommit() {
        val target = seekTargetMs
        seekTargetMs = -1
        if (target < 0) return
        if (host.progressSnapshot() == null) return
        host.seekToFromGesture(target.toLong())
        host.saveProgressFromView()
    }

    override fun onSeekCancel() {
        seekTargetMs = -1
    }

    override fun onBrightnessSlide(totalDeltaY: Float) {
        if (host.isLocked) return
        if (host.playerActivity() == null) return
        val height = host.height
        if (height <= 0) return
        val base = brightnessBase ?: return
        val delta = -totalDeltaY / (height * verticalRangePerScreen)
        var target = base + delta
        if (target < 0f) target = 0f
        if (target > 1f) target = 1f
        if (target != lastAppliedBrightness) {
            systemEffects.dispatch(SystemEffect.Brightness(target))
            lastAppliedBrightness = target
        }
        if (VERBOSE_GESTURE_LOG) {
            AppLog.i(
                "echo-slide: kind=brightness dy=" + totalDeltaY + " h=" + height +
                    " base=" + base + " target=" + target,
            )
        }
        showSlideHintOnly()
        host.showSlideHint(host.context.getString(R.string.player_gesture_percent, (target * 100).toInt()), brightness = true)
    }

    override fun onVolumeSlide(totalDeltaY: Float) {
        if (host.isLocked) return
        if (audioManager == null) return
        val height = host.height
        if (height <= 0) return
        val streamMax = cachedStreamMax
        if (streamMax <= 0) return
        val base = volumeBase ?: return
        val delta = -totalDeltaY / (height * verticalRangePerScreen) * streamMax
        var index = base + delta
        if (index > streamMax) index = streamMax.toFloat()
        if (index < 0f) index = 0f
        val applied = index.toInt()
        if (applied != lastAppliedVolume) {
            systemEffects.dispatch(SystemEffect.Volume(applied))
            lastAppliedVolume = applied
        }
        if (VERBOSE_GESTURE_LOG) {
            AppLog.i(
                "echo-slide: kind=volume dy=" + totalDeltaY + " h=" + height +
                    " base=" + base + " max=" + streamMax + " target=" + index,
            )
        }
        showSlideHintOnly()
        host.showSlideHint(host.context.getString(R.string.player_gesture_percent, (index / streamMax * 100).toInt()), brightness = false)
    }
}

private const val DOUBLE_TAP_SEEK_MS = 10_000
