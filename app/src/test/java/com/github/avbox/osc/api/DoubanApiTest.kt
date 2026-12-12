package com.github.avbox.osc.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DoubanApiTest {

    @Test
    fun parseInterests_toleratesJsonNullUserAndRating() {
        // 豆瓣部分评论的 user/rating 字段是 JSON null；直接 getAsJsonObject 会抛 CCE（实测线上踩过）。
        val body = """
            {"start":0,"count":20,"total":2,"interests":[
              {"comment":"好看","create_time":"2026-12-09 18:46:12","vote_count":5,
               "user":null,"rating":null},
              {"comment":"一般","create_time":"2026-12-08 10:00:00","vote_count":0,
               "user":{"name":"甲","avatar":"https://img/x.jpg"},
               "rating":{"star_count":4.5,"value":4.5}}
            ]}
        """.trimIndent()

        val comments = DoubanApi.parseInterests(body)

        assertEquals(2, comments.size)
        assertEquals("好看", comments[0].content)
        assertEquals("", comments[0].author)
        assertEquals(0, comments[0].starCount)
        assertEquals("一般", comments[1].content)
        assertEquals("甲", comments[1].author)
        // 半星四舍五入
        assertEquals(5, comments[1].starCount)
    }

    @Test
    fun parseInterests_skipsBlankContentAndBadBody() {
        val blank = """{"interests":[{"comment":"   ","user":{"name":"x"}}]}"""
        assertTrue(DoubanApi.parseInterests(blank).isEmpty())
        assertTrue(DoubanApi.parseInterests("not json at all").isEmpty())
        assertTrue(DoubanApi.parseInterests("""{"interests":null}""").isEmpty())
    }

    @Test
    fun parseSubject_toleratesNullRatingAndExtractsFallbackFields() {
        // rating 为 null（未开分条目）时评分为 null，但 genres/actors/intro 仍要取出。
        val noRating = """
            {"rating":null,"genres":["古装","爱情"],
             "actors":[{"name":"虞书欣"},{"name":"张云龙"}],
             "intro":"一部剧的简介"}
        """.trimIndent()
        val subject = DoubanApi.parseSubject(noRating)
        requireNotNull(subject)
        assertEquals(null, subject.score)
        assertEquals(listOf("古装", "爱情"), subject.genres)
        assertEquals(listOf("虞书欣", "张云龙"), subject.actors)
        assertEquals("一部剧的简介", subject.intro)

        val rated = DoubanApi.parseSubject("""{"rating":{"value":9.7,"max":10},"genres":["剧情"]}""")
        requireNotNull(rated)
        assertEquals("9.7", rated.score)

        // value=0（未开分）不展示评分
        assertEquals(null, DoubanApi.parseSubject("""{"rating":{"value":0}}""")?.score)
        // 空对象视为无效（风控页等），返回 null 让调用方重拉
        assertEquals(null, DoubanApi.parseSubject("""{"rating":null}"""))
        assertEquals(null, DoubanApi.parseSubject("not json at all"))
    }

    @Test
    fun parseSubject_capsActorsAndIntroLength() {
        val actors = (1..30).joinToString(",") { """{"name":"演员$it"}""" }
        val body = """{"actors":[$actors],"intro":"${"长".repeat(2000)}"}"""
        val subject = DoubanApi.parseSubject(body)
        requireNotNull(subject)
        assertEquals(12, subject.actors.size)
        assertEquals(1000, subject.intro.length)
    }

    @Test
    fun pickSubjectId_prefersExactTitleWithMatchingYear() {
        val body = """
            [{"title":"三体","year":"2023","id":"111","type":"movie"},
             {"title":"三体","year":"2030","id":"222","type":"movie"},
             {"title":"三体问题","year":"2023","id":"333","type":"movie"}]
        """.trimIndent()
        assertEquals("111", DoubanApi.pickSubjectId(body, "三体", 2023))
        assertEquals("222", DoubanApi.pickSubjectId(body, "三体", 2030))
        // 年份对不上时回退到标题全等的第一条
        assertEquals("111", DoubanApi.pickSubjectId(body, "三体", 1999))
    }

    @Test
    fun pickSubjectId_containsMatchCatchesSeasonVariants() {
        // 源站「庆余年 第二季」清季号后搜「庆余年」，豆瓣条目叫「庆余年2」——
        // 不全等但互含，靠包含匹配兜住（此前实现缺失，导致这类全漏）。
        val body = """
            [{"title":"庆余年","year":"2019","id":"old"},
             {"title":"庆余年2","year":"2024","id":"new"}]
        """.trimIndent()
        assertEquals("new", DoubanApi.pickSubjectId(body, "庆余年", 2024))
        // 年份相同但不全等 > 全等但年份不同
        assertEquals("new", DoubanApi.pickSubjectId(body, "庆余年", 2024))
        // 无年份信息时全等优先
        assertEquals("old", DoubanApi.pickSubjectId(body, "庆余年", 0))
    }

    @Test
    fun isSuggestUnavailable_distinguishesRateLimitFromNoMatch() {
        // 空数组 = 对热门片也回空，疑似风控 → true（不落 7 天负缓存）
        assertTrue(DoubanApi.isSuggestUnavailable("[]"))
        assertTrue(DoubanApi.isSuggestUnavailable("  []  "))
        // 非 JSON（风控页/HTML）→ true
        assertTrue(DoubanApi.isSuggestUnavailable("<html>blocked</html>"))
        assertTrue(DoubanApi.isSuggestUnavailable(""))
        // 有条目 = 豆瓣确实收到了请求 → false（无匹配才落负缓存）
        assertFalse(DoubanApi.isSuggestUnavailable("""[{"title":"三体","id":"1"}]"""))
    }

    @Test
    fun isSearchUnavailable_distinguishesRateLimitFromNoMatch() {
        // 有条目 → 可用（false）
        assertFalse(DoubanApi.isSearchUnavailable("""{"banned":"","items":[{"layout":"subject"}]}"""))
        // items 为空 = 对必然存在的条目也回空 → 疑似风控（true）
        assertTrue(DoubanApi.isSearchUnavailable("""{"banned":"","items":[]}"""))
        // banned 标记 / 缺 items / 非 JSON → true
        assertTrue(DoubanApi.isSearchUnavailable("""{"banned":"blocked","items":[{"layout":"subject"}]}"""))
        assertTrue(DoubanApi.isSearchUnavailable("""{"banned":""}"""))
        assertTrue(DoubanApi.isSearchUnavailable("<html>403</html>"))
    }

    @Test
    fun pickSubjectIdFromSearch_extractsSubjectAndFiltersDiscussions() {
        // 兜底通道真实结构：layout=subject 才是条目；讨论帖没有 subject id 要滤掉。
        val body = """
            {"banned":"","count":3,"items":[
              {"layout":"content","target":{"title":"狂飙大结局讨论","uri":"douban://douban.com/"}},
              {"layout":"subject","target":{"id":"35465232","title":"狂飙","year":"2023","uri":"douban://douban.com/tv/35465232"}},
              {"layout":"subject","target":{"id":"111","title":"狂飙赛车","year":"2010"}}
            ]}
        """.trimIndent()
        // 同年份优先 + 全等优先
        assertEquals("35465232", DoubanApi.pickSubjectIdFromSearch(body, "狂飙", 2023))
        // 年份不符时回退到全等项
        assertEquals("111", DoubanApi.pickSubjectIdFromSearch(body, "狂飙赛车", 0))
        // 无匹配
        assertEquals(null, DoubanApi.pickSubjectIdFromSearch(body, "肖申克的救赎", 1994))
        // 非法响应
        assertEquals(null, DoubanApi.pickSubjectIdFromSearch("<html>", "狂飙", 2023))
    }
}
