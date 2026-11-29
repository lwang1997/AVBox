package com.github.avbox.osc.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchVariantsTest {

    @Test
    fun arabicSequelGeneratesSecondSeason() {
        assertEquals(
            listOf("斗罗大陆 第二季", "斗罗大陆2 第二季"),
            SearchVariants.variants("斗罗大陆2"),
        )
    }

    @Test
    fun chineseSeasonFallsBackToArabic() {
        assertEquals(
            listOf("斗罗大陆2", "斗罗大陆 2"),
            SearchVariants.variants("斗罗大陆 第二季"),
        )
    }

    @Test
    fun yearIsNotSequel() {
        assertTrue(SearchVariants.variants("2012").isEmpty())
    }

    @Test
    fun trailingDigitOnChineseTitle() {
        assertEquals(listOf("三体 第二季", "三体2 第二季"), SearchVariants.variants("三体2"))
    }

    @Test
    fun episodeNumberIsNotSequel() {
        assertTrue(SearchVariants.variants("第2集").isEmpty())
    }

    @Test
    fun digitNotAtEndIsNotSequel() {
        assertTrue(SearchVariants.variants("名侦探柯南 2 剧场版").isEmpty())
    }

    @Test
    fun romanNumeralSequel() {
        assertEquals(listOf("名侦探柯南2", "名侦探柯南 第二季"), SearchVariants.variants("名侦探柯南 II"))
    }

    @Test
    fun alreadySequelTitleDoesNotStackDigits() {
        assertTrue(SearchVariants.variants("斗罗大陆2 第二季").isEmpty())
    }
}
