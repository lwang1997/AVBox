package com.github.avbox.osc.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchKeywordsTest {

    @Test
    fun rawTitleAlwaysComesFirst() {
        assertEquals("庆余年 第二季", SearchKeywords.candidates("庆余年 第二季").first())
        assertEquals("庆余年2【更新至30集】", SearchKeywords.candidates("庆余年2【更新至30集】").first())
    }

    @Test
    fun seasonSuffixFallsBackToWholeSeries() {
        val candidates = SearchKeywords.candidates("庆余年 第二季")
        assertTrue(candidates.contains("庆余年"))
        assertTrue(candidates.contains("庆余年2"))
    }

    @Test
    fun updateProgressSuffixIsStripped() {
        val candidates = SearchKeywords.candidates("爱情公寓5 更新至36集")
        assertEquals("爱情公寓5 更新至36集", candidates.first())
        assertEquals("爱情公寓5", candidates[1])
        assertTrue(candidates.contains("爱情公寓 第五季"))
    }

    @Test
    fun bracketDecorationIsStripped() {
        val candidates = SearchKeywords.candidates("庆余年2【更新至30集】")
        assertEquals("庆余年2【更新至30集】", candidates.first())
        assertEquals("庆余年2", candidates[1])
    }

    @Test
    fun trailingYearIsStripped() {
        assertEquals(
            listOf("我和我的家乡 (2020)", "我和我的家乡"),
            SearchKeywords.candidates("我和我的家乡 (2020)"),
        )
    }

    @Test
    fun ordinaryTitleIsNotSplit() {
        assertEquals(listOf("名侦探柯南 剧场版"), SearchKeywords.candidates("名侦探柯南 剧场版"))
        assertEquals(listOf("三体"), SearchKeywords.candidates("三体"))
    }

    @Test
    fun candidatesAreDedupedAndCapped() {
        val candidates = SearchKeywords.candidates("庆余年2 更新至30集")
        assertEquals(candidates.size, candidates.toSet().size)
        assertTrue(candidates.size <= 4)
        assertEquals("庆余年2 更新至30集", candidates.first())
        assertEquals("庆余年2", candidates[1])
    }

    @Test
    fun blankTitleHasNoCandidates() {
        assertTrue(SearchKeywords.candidates("   ").isEmpty())
        assertTrue(SearchKeywords.candidates(null).isEmpty())
        assertFalse(SearchKeywords.candidates(" ").isNotEmpty())
    }
}
