package com.github.avbox.osc.ui.player

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.avbox.osc.ui.ComposeTestActivity
import com.github.avbox.osc.R
import com.github.avbox.osc.player.state.PlayerActions
import com.github.avbox.osc.player.state.PlayerUiState
import com.github.avbox.osc.testing.TestApplication
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.max
import kotlin.math.roundToInt

private class NoopPlacementActions : PlayerActions {
    override fun toggleControls() = Unit
    override fun keepControlsAlive() = Unit
    override fun onNextClicked() = Unit
    override fun onPreClicked() = Unit
    override fun onPlayPauseClicked() = Unit
    override fun onScaleClicked() = Unit
    override fun onScaleLongClicked() = Unit
    override fun onSpeedClicked() = Unit
    override fun onSpeedLongClicked() = Unit
    override fun onPlayerClicked() = Unit
    override fun onPlayerLongClicked() = Unit
    override fun onTimeStartClicked() = Unit
    override fun onTimeStartLongClicked() = Unit
    override fun onTimeEndClicked() = Unit
    override fun onTimeEndLongClicked() = Unit
    override fun onTimeResetClicked() = Unit
    override fun onEpisodeClicked() = Unit
    override fun onCastClicked() = Unit
    override fun onSubtitleClicked() = Unit
    override fun onSubtitleLongClicked() = Unit
    override fun onAudioTrackClicked() = Unit
    override fun onVideoTrackClicked() = Unit
    override fun onDanmuSettingClicked() = Unit
    override fun onDanmuSettingLongClicked() = Unit
    override fun onDanmuSearchClicked() = Unit
    override fun onDanmuSearchLongClicked() = Unit
    override fun onRotateClicked() = Unit
    override fun onParamsClicked() = Unit
    override fun onInfoOsdClicked() = Unit
    override fun onBackClicked() = Unit
    override fun onLockClicked() = Unit
    override fun onParseSelected(position: Int) = Unit
    override fun onSeekStarted() = Unit
    override fun onSeekPreview(progress: Int) = Unit
    override fun onSeekFinished(progress: Int) = Unit
    override fun onSeekCancelled() = Unit
    override fun onSeekStep(dir: Int) = Unit
    override fun onSeekRelative(deltaMs: Long) = Unit
    override fun refreshSystemInfo() = Unit
    override fun hideSeekHint() = Unit
    override fun hideSlideHint() = Unit
}

private fun visibleChromeState(): PlayerUiState = PlayerUiState().apply {
    updateTopLeftVisible(true)
    updateTopRightVisible(true)
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = TestApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlayerActionIconsPlacementTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComposeTestActivity>()

    @Test
    @Config(qualifiers = "w840dp-h1280dp-port-xxhdpi")
    fun portraitLargeScreenSpreadsActionIconsAcrossBottomBar() {
        rule.setContent {
            Box(
                Modifier
                    .fillMaxSize()
                    .testTag("root"),
            ) {
                PlayerBottomBar(visibleChromeState(), NoopPlacementActions())
            }
        }
        rule.mainClock.advanceTimeBy(2000)
        rule.waitForIdle()
        val width = rule.onNodeWithTag("root").fetchSemanticsNode().size.width.toFloat()
        val castCenter = rule
            .onNodeWithContentDescription(castLabel(), useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.center.x
        val videoCenter = rule
            .onNodeWithContentDescription(videoLabel(), useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.center.x
        assertTrue(
            "投屏图标必须落在底部图标行左端, 实际 x=$castCenter / 屏宽=$width",
            castCenter < width * 0.35f,
        )
        assertTrue(
            "视频轨图标必须落在底部图标行右端, 实际 x=$videoCenter / 屏宽=$width",
            videoCenter > width * 0.65f,
        )
        /*
         * 底栏动作行（选集 / 参数）与上面的动作图标行是两套标定方式，不能再按「画布等大」验收：
         * 619bd109 把 ↺10/⏸/▶/⏮⏭ 与选集、参数改成按墨迹逐个标定，画布尺寸本来就该不一样，
         * 设计约束是「墨迹高度收敛到 70–76px」（3200px 长边真机基准）。
         * 语义节点只暴露 Image 的画布尺寸，所以这里量的是 画布 × 矢量墨迹占比，再折算到基准屏。
         */
        val rootNode = rule.onNodeWithTag("root").fetchSemanticsNode()
        val longEdgePx = max(rootNode.size.width, rootNode.size.height).toFloat()
        val toDesignReference = DESIGN_LONG_EDGE_PX / longEdgePx
        val episodesInk = inkHeightPx(episodesLabel(), R.drawable.player_ic_menu_episodes, toDesignReference)
        val moreInk = inkHeightPx(moreLabel(), R.drawable.player_ic_params, toDesignReference)
        for ((label, inkPx) in listOf("选集" to episodesInk, "参数" to moreInk)) {
            assertTrue(
                "底栏动作图标墨迹高度应为 ${ACTION_INK_MIN_PX.toInt()}–${ACTION_INK_MAX_PX.toInt()}px" +
                    "（3200px 基准）, $label 实测 ${"%.1f".format(inkPx)}px",
                inkPx >= ACTION_INK_MIN_PX && inkPx <= ACTION_INK_MAX_PX,
            )
        }
    }

    @Test
    @Config(qualifiers = "w840dp-h1280dp-port-xxhdpi")
    fun portraitLargeScreenLeavesTopBarWithoutActionIcons() {
        rule.setContent {
            Box(
                Modifier
                    .fillMaxSize()
                    .testTag("root"),
            ) {
                PlayerTopBar(visibleChromeState(), NoopPlacementActions())
            }
        }
        rule.mainClock.advanceTimeBy(2000)
        rule.waitForIdle()
        rule.onNodeWithContentDescription(castLabel(), useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1280dp-h840dp-land-xxhdpi")
    fun landscapeLargeScreenKeepsActionIconsInTopBar() {
        rule.setContent {
            Box(
                Modifier
                    .fillMaxSize()
                    .testTag("root"),
            ) {
                PlayerTopBar(visibleChromeState(), NoopPlacementActions())
            }
        }
        rule.mainClock.advanceTimeBy(2000)
        rule.waitForIdle()
        rule.onNodeWithContentDescription(castLabel(), useUnmergedTree = true).assertExists()
    }

    private fun castLabel(): String = rule.activity.getString(R.string.common_cast)

    private fun videoLabel(): String = rule.activity.getString(R.string.player_menu_video_track)

    private fun episodesLabel(): String = rule.activity.getString(R.string.detail_episodes)

    private fun moreLabel(): String = rule.activity.getString(R.string.player_menu_more)

    /** 画布局部尺寸 × 矢量墨迹占比 × 折算到 3200px 基准屏的系数。 */
    private fun inkHeightPx(label: String, @DrawableRes iconRes: Int, toDesignReference: Float): Float {
        val canvasPx = rule
            .onNodeWithContentDescription(label, useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.height
        return canvasPx * inkHeightRatio(iconRes) * toDesignReference
    }

    /**
     * 墨迹高度占画布高度的比例。先把矢量图按原始宽高比放大到 [INK_PROBE_PX] 再栅格化：
     * 直接按 24dp 原尺寸画的话，抗锯齿边界会吃掉 1~2px，换算到基准屏就是 4% 的误差。
     */
    private fun inkHeightRatio(@DrawableRes iconRes: Int): Float {
        val drawable = rule.activity.resources.getDrawable(iconRes, rule.activity.theme)
        val intrinsicWidth = drawable.intrinsicWidth.takeIf { it > 0 } ?: 24
        val intrinsicHeight = drawable.intrinsicHeight.takeIf { it > 0 } ?: 24
        val probeScale = INK_PROBE_PX / max(intrinsicWidth, intrinsicHeight).toFloat()
        val width = (intrinsicWidth * probeScale).roundToInt().coerceAtLeast(1)
        val height = (intrinsicHeight * probeScale).roundToInt().coerceAtLeast(1)
        drawable.setBounds(0, 0, width, height)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        drawable.draw(Canvas(bitmap))
        var top = -1
        var bottom = -1
        for (y in 0 until height) {
            var rowHasInk = false
            for (x in 0 until width) {
                if (Color.alpha(bitmap.getPixel(x, y)) > INK_ALPHA_THRESHOLD) {
                    rowHasInk = true
                    break
                }
            }
            if (rowHasInk) {
                if (top < 0) top = y
                bottom = y
            }
        }
        bitmap.recycle()
        check(top >= 0) { "图标 $iconRes 没有画出任何墨迹, 无法测量墨迹高度" }
        return (bottom - top + 1) / height.toFloat()
    }

    private companion object {
        /** 设计基准屏的长边像素：619bd109 的 70–76px 是在 3200px 长边真机截图里量的。 */
        const val DESIGN_LONG_EDGE_PX = 3200f

        const val ACTION_INK_MIN_PX = 70f

        const val ACTION_INK_MAX_PX = 76f

        const val INK_PROBE_PX = 512

        const val INK_ALPHA_THRESHOLD = 32
    }
}
