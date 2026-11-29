package com.github.avbox.osc.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaBadgesTest {

    @Test
    fun detectsResolutionHdrAndAudio() {
        assertEquals(
            listOf("4K", "HDR", "DV", "ATMOS"),
            MediaBadges.detect("4K HDR DV ATMOS"),
        )
    }

    @Test
    fun hdr10PlusWinsOverPlainHdr() {
        assertEquals(listOf("4K", "HDR10+", "WEB-DL"), MediaBadges.detect("2160P HDR10+ WEB-DL"))
    }

    @Test
    fun dvdDoesNotMatchDolbyVision() {
        assertEquals(listOf("1080P"), MediaBadges.detect("DVD 1080P"))
        assertTrue("DVD 不能被当成 DV", MediaBadges.detect("DVD").isEmpty())
    }

    @Test
    fun restored4KIsNotResolution() {
        assertTrue(MediaBadges.detect("4K修复版").isEmpty())
        assertEquals(listOf("1080P"), MediaBadges.detect("4K修复 1080P"))
    }

    @Test
    fun noBadgeForPlainTitle() {
        assertEquals(emptyList<String>(), MediaBadges.detect("斗罗大陆 第二季"))
    }

    @Test
    fun capsAtFiveBadges() {
        val badges = MediaBadges.detect("2160P HDR10+ DV ATMOS REMUX")
        assertEquals(5, badges.size)
        assertEquals(listOf("4K", "HDR10+", "DV", "ATMOS", "REMUX"), badges)
    }

    @Test
    fun sourceAndCodecTokens() {
        assertEquals(listOf("1080P", "TRUEHD", "BDRip"), MediaBadges.detect("1080P TRUEHD BDRip"))
        assertEquals(listOf("DTS:X"), MediaBadges.detect("DTS:X"))
        assertEquals(listOf("WEB-DL"), MediaBadges.detect("WEB-DL"))
    }
}
