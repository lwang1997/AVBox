package com.github.avbox.desktop.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 网盘代理地址识别：jar 返回的是 `http://127.0.0.1:-1/proxy?do=pan&site=quark&…`，
 * 这种地址必须交给 [DesktopPanResolver] 换成直链，不能当播放地址用（端口是 -1）。
 */
class DesktopPanResolverTest {

    private val quarkProxy =
        "http://127.0.0.1:-1/proxy?do=pan&type=2&site=quark" +
            "&shareId=286bd0d2996f&fileId=721dc9eeee8c&fileToken=7db2a8f6929a"

    @Test
    fun detectsPanProxyUrl() {
        assertTrue(DesktopPanResolver.isProxyUrl(quarkProxy))
        assertTrue(DesktopPanResolver.isProxyUrl(quarkProxy.replace("-1", "9978")))
    }

    @Test
    fun ignoresOtherUrls() {
        assertFalse(DesktopPanResolver.isProxyUrl("http://127.0.0.1:9978/file/TVBox/x.txt"))
        assertFalse(DesktopPanResolver.isProxyUrl("http://127.0.0.1:-1/proxy?do=danmu&site=wangpan"))
        assertFalse(DesktopPanResolver.isProxyUrl("https://cdn.example.com/a.mp4"))
        assertFalse(DesktopPanResolver.isProxyUrl(""))
    }

    @Test(expected = IllegalStateException::class)
    fun resolveFailsWithoutLoader() {
        DesktopPanResolver.resolve(quarkProxy, null)
    }
}
