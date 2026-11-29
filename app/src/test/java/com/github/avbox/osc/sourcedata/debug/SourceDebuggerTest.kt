package com.github.avbox.osc.sourcedata.debug

import com.github.avbox.osc.bean.SourceBean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceDebuggerTest {

    private fun bean(api: String, ext: String = "", jar: String = ""): SourceBean = SourceBean().apply {
        key = "test"
        name = "test"
        this.api = api
        this.ext = ext
        this.jar = jar
    }

    // ---------- 引擎判定（对齐 SpiderLoader.getCSP 分支） ----------

    @Test
    fun describeEngine_jsBySuffix() {
        assertEquals("JS", SourceDebugger.describeEngine(bean("http://h/rule.js")))
    }

    @Test
    fun describeEngine_jsByQuery() {
        assertEquals("JS", SourceDebugger.describeEngine(bean("http://h/rule.js?ver=1")))
    }

    @Test
    fun describeEngine_python() {
        assertEquals("Python", SourceDebugger.describeEngine(bean("http://h/hongguo.py")))
    }

    @Test
    fun describeEngine_cspJar() {
        assertEquals("Jar / csp_", SourceDebugger.describeEngine(bean("csp_Xxx", jar = "http://h/spider.jar")))
    }

    @Test
    fun describeEngine_plainJarAndApi() {
        assertEquals("Jar", SourceDebugger.describeEngine(bean("com.github.catvod.spider.Xxx")))
        assertEquals("API / Jar", SourceDebugger.describeEngine(bean("http://h/api.php/vod")))
    }

    @Test
    fun describeEngine_drpyFromExt() {
        assertEquals(
            "JS / drpy2",
            SourceDebugger.describeEngine(bean("http://h/drpy2.min.js?x=1", ext = "drpy2")),
        )
    }

    // ---------- 参数解析 ----------

    @Test
    fun parseIds_splitsCommaChineseCommaNewlineAndSpaces() {
        assertEquals(
            listOf("1", "2", "3", "4"),
            SourceDebugger.parseIds(" 1, 2，3\n4 ;"),
        )
    }

    @Test
    fun parseVipFlags_empty() {
        assertTrue(SourceDebugger.parseVipFlags("  ").isEmpty())
        assertEquals(listOf("vip", "svip"), SourceDebugger.parseVipFlags("vip,svip"))
    }

    @Test
    fun parseExtend_jsonObjectToHashMap() {
        val map = SourceDebugger.parseExtend("""{"a":"1","b":2,"c":{"k":true},"d":null}""")
        assertTrue(map != null)
        assertEquals("1", map!!["a"])
        assertEquals("2", map["b"])
        assertTrue(map["c"]!!.contains("\"k\"") && map["c"]!!.contains("true"))
        assertFalse(map.containsKey("d"))
    }

    @Test
    fun parseExtend_invalidAndBlank() {
        assertNull(SourceDebugger.parseExtend(null))
        assertNull(SourceDebugger.parseExtend("   "))
        assertNull(SourceDebugger.parseExtend("[1,2]"))
        assertNull(SourceDebugger.parseExtend("{bad json"))
        assertNull(SourceDebugger.parseExtend("{}"))
    }

    // ---------- 配置展示 / drpy2 query 保护 ----------

    @Test
    fun describeConfig_withoutConfigUrlKeepsRaw() {
        val b = bean("http://h/rule.js", ext = "http://h/js/采集之王.js?params=../json/采集静态.json")
        b.timeout = 5
        val info = SourceDebugger.describeConfig(b)
        assertEquals(b.api, info.fixedApi)
        assertEquals(b.ext, info.fixedExt)
        assertEquals(5, info.timeoutSeconds)
        assertTrue(info.drpyQueryProtected)
    }

    @Test
    fun isDrpyQueryProtected_requiresJsQuery() {
        assertTrue(SourceDebugger.isDrpyQueryProtected("http://h/js/rule.js?p=../json/a.json"))
        assertFalse(SourceDebugger.isDrpyQueryProtected("http://h/js/rule.js"))
        assertFalse(SourceDebugger.isDrpyQueryProtected("http://h/json/a.json?p=../x"))
    }

    // ---------- 结果摘要 ----------

    @Test
    fun summarizeRaw_jsonList() {
        val raw = """{"list":[{"vod_name":"甲"},{"vod_name":"乙"}]}"""
        assertEquals("影片 2 条：甲、乙", SourceDebugger.summarizeRaw(DebugAction.SEARCH, raw))
    }

    @Test
    fun summarizeRaw_xmlFallback() {
        val raw = "<rss><list><video>甲</video><video>乙</video></list></rss>"
        assertEquals("XML 影片 2 条", SourceDebugger.summarizeRaw(DebugAction.HOME, raw))
    }

    @Test
    fun summarizeRaw_emptyAndPlay() {
        assertEquals("空返回", SourceDebugger.summarizeRaw(DebugAction.PLAY, null))
        assertEquals("空返回", SourceDebugger.summarizeRaw(DebugAction.PLAY, "  "))
        val play = """{"url":"http://h/1.m3u8","playUrl":"p","flag":"线路","parse":0,"jx":1}"""
        val text = SourceDebugger.summarizeRaw(DebugAction.PLAY, play)
        assertTrue(text.contains("http://h/1.m3u8"))
        assertTrue(text.contains("flag=线路"))
    }

    // ---------- 敏感信息过滤 ----------

    @Test
    fun redact_masksJsonCredentials() {
        val raw = """{"token":"abc123","cookie":"session=xyz","name":"甲"}"""
        val out = SourceDebugger.redact(raw)
        assertTrue(out.contains("\"token\":\"***\""))
        assertTrue(out.contains("\"cookie\":\"***\""))
        assertTrue(out.contains("\"name\":\"甲\""))
        assertFalse(out.contains("abc123"))
        assertFalse(out.contains("session=xyz"))
    }

    @Test
    fun redact_masksQueryTokenAndBearer() {
        val out = SourceDebugger.redact("GET /api?token=abc123&page=1 Authorization: Bearer abc.def")
        assertTrue(out.contains("token=***"))
        assertTrue(out.contains("Bearer ***"))
        assertFalse(out.contains("abc123"))
        assertFalse(out.contains("abc.def"))
    }

    @Test
    fun redact_keepsOrdinaryText() {
        assertEquals("影片 2 条：甲、乙", SourceDebugger.redact("影片 2 条：甲、乙"))
    }

    // ---------- 临时源 key / 报告 ----------

    @Test
    fun tempKey_isStableAndPrefixed() {
        val a = SourceDebugger.tempKey("api", "ext", "jar")
        val b = SourceDebugger.tempKey("api", "ext", "jar")
        assertEquals(a, b)
        assertTrue(a.startsWith("debug_"))
        assertFalse(a == SourceDebugger.tempKey("api2", "ext", "jar"))
    }

    @Test
    fun buildReport_containsFieldsAndRedacts() {
        val b = bean("http://h/rule.js?token=secret123", ext = "e", jar = "j")
        val request = DebugRequest(b, DebugAction.LOAD, 15_000L, actionArg = "a")
        val result = DebugResult(
            ok = true,
            action = DebugAction.LOAD,
            engine = "JS",
            raw = "{\"token\":\"secret123\",\"list\":[]}",
            parsedSummary = "空",
            error = null,
            steps = listOf(DebugStep("LOAD", 12L, "engine=JS")),
            logExcerpt = "I echo--debug: token=secret123",
            finishedAt = 1_700_000_000_000L,
        )
        val report = SourceDebugger.buildReport(request, result)
        assertTrue(report.contains("AVBox 源调试报告"))
        assertTrue(report.contains("LOAD"))
        assertTrue(report.contains("engine=JS"))
        assertTrue(report.contains("[原始返回]"))
        assertTrue(report.contains("[解析摘要]"))
        assertTrue(report.contains("[日志摘录]"))
        assertFalse(report.contains("secret123"))
    }

    // ---------- 临时源类型 / 本地文件 api ----------

    @Test
    fun normalizeTempKind_aliases() {
        assertEquals("JS", SourceDebugger.normalizeTempKind(null))
        assertEquals("JS", SourceDebugger.normalizeTempKind(" js "))
        assertEquals("PY", SourceDebugger.normalizeTempKind("Python"))
        assertEquals("PY", SourceDebugger.normalizeTempKind("py3"))
        assertEquals("JAR", SourceDebugger.normalizeTempKind("csp"))
        assertEquals("JAR", SourceDebugger.normalizeTempKind("JAR"))
    }

    @Test
    fun tempFileName_usesKindExtensionAndShortDigest() {
        val js = SourceDebugger.tempFileName("JS", "0123456789abcdef0123456789abcdef")
        assertEquals("debug-js-0123456789ab.js", js)
        assertEquals("debug-py-0123456789ab.py", SourceDebugger.tempFileName("Python", "0123456789abcdef"))
        assertEquals("debug-jar-0123456789ab.jar", SourceDebugger.tempFileName("JAR", "0123456789abcdef"))
    }

    @Test
    fun tempApi_jsUsesClanLocalhostRelativeToStorageRoot() {
        val path = "/storage/emulated/0/Android/data/com.github.avbox.osc/files/debug/temp/debug-js-a.js"
        assertEquals(
            "clan://localhost/Android/data/com.github.avbox.osc/files/debug/temp/debug-js-a.js",
            SourceDebugger.tempApi("JS", path, "/storage/emulated/0"),
        )
    }

    @Test
    fun tempApi_pythonUsesFileScheme() {
        val path = "/storage/emulated/0/Android/data/com.github.avbox.osc/files/debug/temp/debug-py-a.py"
        assertEquals("file://$path", SourceDebugger.tempApi("PY", path, "/storage/emulated/0"))
    }

    @Test
    fun tempApi_jsFallsBackToClanWithAbsolutePathOutsideRoot() {
        assertEquals("clan://localhost/data/local/tmp/rule.js", SourceDebugger.tempApi("JS", "/data/local/tmp/rule.js", "/storage/emulated/0"))
    }

    @Test
    fun tempJarPath_andDefaultName() {
        assertEquals("file:///sdcard/spider.jar", SourceDebugger.tempJarPath(" /sdcard/spider.jar "))
        assertEquals("debug-js", SourceDebugger.tempDefaultName("JS"))
        assertEquals("debug-py", SourceDebugger.tempDefaultName("PY"))
        assertEquals("debug-jar", SourceDebugger.tempDefaultName("JAR"))
    }

    @Test
    fun tempDisplayName_autoGeneratedFromSeed() {
        // 无需手填名称：默认名 + api 短 hash，空 seed 退化为默认名。
        assertEquals("debug-js", SourceDebugger.tempDisplayName("JS", ""))
        val a = SourceDebugger.tempDisplayName("JS", "clan://localhost/a.js")
        val b = SourceDebugger.tempDisplayName("JS", "clan://localhost/b.js")
        assertTrue(a.startsWith("debug-js-"))
        assertEquals(15, a.length) // "debug-js-" (9) + 6 位 hash
        assertNotEquals(a, b)
        assertEquals(a, SourceDebugger.tempDisplayName("JS", "clan://localhost/a.js"))
        assertTrue(SourceDebugger.tempDisplayName("Python", "file:///x.py").startsWith("debug-py-"))
    }
}
