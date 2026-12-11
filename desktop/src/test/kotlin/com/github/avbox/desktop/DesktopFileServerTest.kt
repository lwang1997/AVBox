package com.github.avbox.desktop

import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 常驻本地服务的 `/file` 路由：源配置里写死的
 * `http://127.0.0.1:9978/file/TVBox/bili_cookie.txt` 全靠它。
 */
class DesktopFileServerTest {

    private var server: DesktopCacheServer? = null

    @AfterTest
    fun tearDown() {
        server?.close()
    }

    @Test
    fun `serves file under root`() {
        val root = Files.createTempDirectory("avbox-cache").toFile()
        val fileRoot = Files.createTempDirectory("avbox-file").toFile()
        File(fileRoot, "TVBox").mkdirs()
        File(fileRoot, "TVBox/bili_cookie.txt").writeText("SESSDATA=abc; bili_jct=def", Charsets.UTF_8)

        val instance = DesktopCacheServer(root, preferredPort = 0, fileRoot = fileRoot)
        server = instance
        val port = instance.start()

        val (code, body) = get("http://127.0.0.1:$port/file/TVBox/bili_cookie.txt")
        assertEquals(200, code)
        assertEquals("SESSDATA=abc; bili_jct=def", body)
    }

    @Test
    fun `missing file is 404 and parent traversal is 403`() {
        val root = Files.createTempDirectory("avbox-cache").toFile()
        val fileRoot = Files.createTempDirectory("avbox-file").toFile()
        File(fileRoot, "keep.txt").writeText("ok", Charsets.UTF_8)
        File(root, "secret.txt").writeText("nope", Charsets.UTF_8)

        val instance = DesktopCacheServer(root, preferredPort = 0, fileRoot = fileRoot)
        server = instance
        val port = instance.start()

        assertEquals(404, get("http://127.0.0.1:$port/file/none.txt").first)
        val traversal = get("http://127.0.0.1:$port/file/../secret.txt")
        assertTrue(traversal.first == 403 || traversal.second.isBlank(), "越权读取未被拦住: " + traversal)
        assertEquals("ok", get("http://127.0.0.1:$port/file/keep.txt").second)
    }

    private fun get(url: String): Pair<Int, String> {
        val conn = URI(url).toURL().openConnection() as HttpURLConnection
        conn.connectTimeout = 5000
        conn.readTimeout = 5000
        conn.instanceFollowRedirects = false
        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.use { it.readBytes().toString(Charsets.UTF_8) }
            .orEmpty()
        conn.disconnect()
        return code to text
    }
}
