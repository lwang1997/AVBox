package com.github.avbox.osc.util.update

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 远端镜像清单的校验口径：只下发 https 前缀，绝不接受任意下载地址。
 */
class UpdateMirrorsTest {

    @Test
    fun sanitize_keepsOnlyHttpsPrefixes() {
        val list = UpdateMirrors.sanitize(
            """
            {"mirrors":[
              "https://cdn.gh-proxy.com/",
              "http://insecure.example.com/",
              "https://no-trailing-slash.example.com",
              "ftp://ftp.example.com/",
              "https://cdn.gh-proxy.com/"
            ]}
            """.trimIndent(),
        )
        assertEquals(listOf("https://cdn.gh-proxy.com/"), list)
    }

    @Test
    fun sanitize_returnsNullWhenNothingUsable() {
        assertNull(UpdateMirrors.sanitize(null))
        assertNull(UpdateMirrors.sanitize(""))
        assertNull(UpdateMirrors.sanitize("not json"))
        assertNull(UpdateMirrors.sanitize("""{"mirrors":[]}"""))
    }

    @Test
    fun sanitize_capsMirrorCount() {
        val body = buildString {
            append("{\"mirrors\":[")
            for (i in 1..20) {
                if (i > 1) append(',')
                append("\"https://m").append(i).append(".example.com/\"")
            }
            append("]}")
        }
        val result = UpdateMirrors.sanitize(body)
        assertEquals(8, result?.size, body)
    }

    @Test
    fun join_keepsDirectUrlForEmptyPrefix() {
        val url = "https://github.com/lwang1997/AVBox/releases/download/v1/a.exe"
        assertEquals(url, UpdateMirrors.join("", url))
        assertEquals("https://cdn.gh-proxy.com/$url", UpdateMirrors.join("https://cdn.gh-proxy.com/", url))
    }
}
