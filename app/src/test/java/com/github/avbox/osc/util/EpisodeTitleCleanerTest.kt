package com.github.avbox.osc.util

import org.junit.Assert.assertEquals
import org.junit.Test

class EpisodeTitleCleanerTest {

    @Test
    fun removesPromoBracketAndQualityAndExtension() {
        assertEquals("01", EpisodeTitleCleaner.clean("【扫码关注】01 4K.mp4"))
    }

    @Test
    fun removesLeadingBracketAndQuality() {
        assertEquals("第03集", EpisodeTitleCleaner.clean("[HD] 第03集 1080P"))
    }

    @Test
    fun keepsValidEpisodeMarkers() {
        assertEquals("S01E02", EpisodeTitleCleaner.clean("S01E02"))
        assertEquals("第05集", EpisodeTitleCleaner.clean("第05集"))
    }

    @Test
    fun keepsNormalTitle() {
        assertEquals("重启人生", EpisodeTitleCleaner.clean("重启人生"))
    }

    @Test
    fun blankReturnsEmpty() {
        assertEquals("", EpisodeTitleCleaner.clean(null))
        assertEquals("", EpisodeTitleCleaner.clean("   "))
    }
}
