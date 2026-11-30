package com.github.avbox.osc.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceBodyCheckTest {

    @Test
    fun jsonClasses_detectsTypeIdAndName() {
        assertTrue(SourceBodyCheck.hasJsonClasses("""{"class":[{"type_id":"1","type_name":"电影"}]}"""))
    }

    @Test
    fun jsonClasses_rejectsEmptyOrIncompleteEntries() {
        assertFalse(SourceBodyCheck.hasJsonClasses("""{"class":[]}"""))
        assertFalse(SourceBodyCheck.hasJsonClasses("""{"class":[{"type_id":"1"}]}"""))
        assertFalse(SourceBodyCheck.hasJsonClasses("""{"class":[{"name":"电影"}]}"""))
        assertFalse(SourceBodyCheck.hasJsonClasses("""{"list":[]}"""))
    }

    @Test
    fun jsonClasses_rejectsGarbageAndBlank() {
        assertFalse(SourceBodyCheck.hasJsonClasses(null))
        assertFalse(SourceBodyCheck.hasJsonClasses(""))
        assertFalse(SourceBodyCheck.hasJsonClasses("<html>502</html>"))
    }

    @Test
    fun videoResults_jsonList() {
        assertTrue(SourceBodyCheck.hasVideoResults("""{"list":[{"vod_id":"1","vod_name":"x"}]}"""))
        assertFalse(SourceBodyCheck.hasVideoResults("""{"list":[]}"""))
        assertFalse(SourceBodyCheck.hasVideoResults("""{"class":[]}"""))
    }

    @Test
    fun videoResults_nestedDataList() {
        assertTrue(SourceBodyCheck.hasVideoResults("""{"data":{"list":[{"vod_id":"1"}]}}"""))
    }

    @Test
    fun videoResults_xmlAndGarbage() {
        assertTrue(SourceBodyCheck.hasVideoResults("<rss><list><video><name>x</name></video></list></rss>"))
        assertFalse(SourceBodyCheck.hasVideoResults("<rss><list></list></rss>"))
        assertFalse(SourceBodyCheck.hasVideoResults(""))
        assertFalse(SourceBodyCheck.hasVideoResults(null))
    }

    @Test
    fun xmlClasses_detectsTyChild() {
        assertTrue(SourceBodyCheck.hasXmlClasses("""<rss><class><ty id="1">电影</ty><ty id="2">剧集</ty></class></rss>"""))
        assertTrue(SourceBodyCheck.hasXmlClasses("""<rss><class><TY id="1">电影</TY></class></rss>"""))
    }

    @Test
    fun xmlClasses_rejectsEmptyClassAndVideoOnlyBody() {
        assertFalse(SourceBodyCheck.hasXmlClasses("""<rss><class></class></rss>"""))
        assertFalse(SourceBodyCheck.hasXmlClasses("""<rss><list><video><name>x</name></video></list></rss>"""))
        assertFalse(SourceBodyCheck.hasXmlClasses(""))
        assertFalse(SourceBodyCheck.hasXmlClasses(null))
    }
}
