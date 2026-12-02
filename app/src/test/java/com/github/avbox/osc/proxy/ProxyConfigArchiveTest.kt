package com.github.avbox.osc.proxy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 代理配置的打包/还原语义：只搬 state.json + profiles/providers，
 * 运行态文件不参与；还原是整体替换且不吃目录穿越路径。
 */
class ProxyConfigArchiveTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun root(): File = temp.newFolder("proxy")

    @Test
    fun read_keepsStateAndProfiles_skipsRuntime() {
        val root = root()
        File(root, "profiles").mkdirs()
        File(root, "providers").mkdirs()
        File(root, "rules").mkdirs()
        File(root, "logs").mkdirs()
        File(root, "state.json").writeText("""{"enabled":true}""")
        File(root, "profiles/a.yaml").writeText("proxies: []")
        File(root, "providers/b.yaml").writeText("proxies: []")
        File(root, "profiles/note.txt").writeText("not a profile")
        File(root, "config.yaml").writeText("mixed-port: 7890")
        File(root, "core.pid").writeText("1234")

        val files = ProxyConfigArchive.read(root)

        assertEquals(
            setOf("state.json", "profiles/a.yaml", "providers/b.yaml"),
            files.keys,
        )
    }

    @Test
    fun write_replacesProfiles_andDropsStaleFiles() {
        val root = root()
        File(root, "profiles").mkdirs()
        File(root, "profiles/stale.yaml").writeText("old")

        val written = ProxyConfigArchive.write(
            root,
            mapOf(
                "profiles/new.yaml" to "fresh",
                "state.json" to """{"enabled":true}""",
            ),
        )

        assertEquals(2, written)
        assertFalse(File(root, "profiles/stale.yaml").exists())
        assertEquals("fresh", File(root, "profiles/new.yaml").readText())
        assertEquals("""{"enabled":true}""", File(root, "state.json").readText())
    }

    @Test
    fun write_ignoresPathsOutsideProxyDir() {
        val root = root()
        val escape = temp.newFolder("outside")

        val written = ProxyConfigArchive.write(
            root,
            mapOf(
                "../outside/evil.yaml" to "x",
                "profiles/../../outside/evil2.yaml" to "x",
                "profiles/ok.yaml" to "ok",
            ),
        )

        assertEquals(1, written)
        assertFalse(File(escape, "evil.yaml").exists())
        assertFalse(File(escape, "evil2.yaml").exists())
        assertEquals("ok", File(root, "profiles/ok.yaml").readText())
    }

    @Test
    fun write_stateOnly_keepsLocalProfiles() {
        val root = root()
        File(root, "profiles").mkdirs()
        File(root, "profiles/keep.yaml").writeText("mine")

        val written = ProxyConfigArchive.write(
            root,
            mapOf("state.json" to """{"enabled":false}"""),
        )

        assertEquals(1, written)
        assertTrue(File(root, "profiles/keep.yaml").exists())
    }

    @Test
    fun write_emptyInput_isNoOp() {
        val root = root()
        File(root, "profiles").mkdirs()
        File(root, "profiles/keep.yaml").writeText("mine")

        assertEquals(0, ProxyConfigArchive.write(root, emptyMap()))
        assertTrue(File(root, "profiles/keep.yaml").exists())
    }
}
