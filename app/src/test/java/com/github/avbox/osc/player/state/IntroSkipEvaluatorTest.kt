package com.github.avbox.osc.player.state

import com.github.avbox.osc.api.IntroSegment
import com.github.avbox.osc.api.IntroTimestamps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IntroSkipEvaluatorTest {

    private val data = IntroTimestamps(
        intro = listOf(IntroSegment(0, 90_000)),
        credits = listOf(IntroSegment(1_300_000, 1_400_000)),
    )

    @Test
    fun introTriggersOnce() {
        val evaluator = IntroSkipEvaluator()
        evaluator.resetForEpisode("ep1", 0, 0)
        evaluator.setTimestamps("ep1", data)
        val first = evaluator.onPosition(10_000, 1_450_000)
        assertEquals(IntroSkipEvaluator.Kind.INTRO, first?.kind)
        assertEquals(90_000L, first?.targetMs)
        assertNull(evaluator.onPosition(20_000, 1_450_000))
    }

    @Test
    fun cancelPreventsRetrigger() {
        val evaluator = IntroSkipEvaluator()
        evaluator.resetForEpisode("ep1", 0, 0)
        evaluator.setTimestamps("ep1", data)
        evaluator.onPosition(5_000, 1_450_000)
        evaluator.cancel(IntroSkipEvaluator.Kind.INTRO)
        assertNull(evaluator.onPosition(6_000, 1_450_000))
    }

    @Test
    fun manualStartSuppressesIntro() {
        val evaluator = IntroSkipEvaluator()
        evaluator.resetForEpisode("ep1", stSeconds = 30, etSeconds = 0)
        evaluator.setTimestamps("ep1", data)
        assertNull(evaluator.onPosition(40_000, 1_450_000))
    }

    @Test
    fun manualEndSuppressesCredits() {
        val evaluator = IntroSkipEvaluator()
        evaluator.resetForEpisode("ep1", stSeconds = 0, etSeconds = 60)
        evaluator.setTimestamps("ep1", data)
        assertNull(evaluator.onPosition(1_320_000, 1_450_000))
    }

    @Test
    fun creditsOpenEndedPausesInsteadOfJumping() {
        val evaluator = IntroSkipEvaluator()
        evaluator.resetForEpisode("ep1", 0, 0)
        evaluator.setTimestamps(
            "ep1",
            IntroTimestamps(intro = emptyList(), credits = listOf(IntroSegment(1_300_000, -1))),
        )
        val decision = evaluator.onPosition(1_320_000, 1_450_000)
        assertEquals(IntroSkipEvaluator.Kind.CREDITS, decision?.kind)
        assertEquals(-1L, decision?.targetMs)
        assertEquals(false, decision?.allowNextEpisode)
    }

    @Test
    fun staleTokenIsIgnored() {
        val evaluator = IntroSkipEvaluator()
        evaluator.resetForEpisode("ep2", 0, 0)
        evaluator.setTimestamps("ep1", data)
        assertNull(evaluator.onPosition(10_000, 1_450_000))
    }

    @Test
    fun resetClearsTriggeredState() {
        val evaluator = IntroSkipEvaluator()
        evaluator.resetForEpisode("ep1", 0, 0)
        evaluator.setTimestamps("ep1", data)
        assertTrue(evaluator.onPosition(10_000, 1_450_000) != null)
        evaluator.resetForEpisode("ep1", 0, 0)
        evaluator.setTimestamps("ep1", data)
        assertTrue(evaluator.onPosition(10_000, 1_450_000) != null)
    }
}
