package com.github.avbox.osc.player.usecase

import com.github.avbox.osc.server.ControlManager
import com.github.avbox.osc.server.RemoteServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * 网页嗅探拿到的 m3u8 是否要再包一层 BOM 代理：
 * 判断必须与端口无关 —— 9978 被占后本地服务会漂到 9979+，
 * 旧实现按写死的 9978 判断，会把已代理的地址再包一次。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class WebParseUseCaseLocalProxyTest {

    private val useCase = WebParseUseCase()

    @Before
    fun setUp() {
        ControlManager.hostContext = RuntimeEnvironment.getApplication()
        RemoteServer.serverPort = RemoteServer.DEFAULT_PORT
        ControlManager.get().startServer()
    }

    @After
    fun tearDown() {
        ControlManager.get().stopServer()
        ControlManager.hostContext = null
        RemoteServer.serverPort = RemoteServer.DEFAULT_PORT
    }

    @Test
    fun localProxyAtDefaultPort_isNotWrappedAgain() {
        val url = "http://127.0.0.1:${RemoteServer.DEFAULT_PORT}/proxy?go=live&type=m3u8&url=x"
        assertEquals(url, useCase.getWebPlayUrlIfNeeded(url))
    }

    @Test
    fun localProxyAtDriftedPort_isNotWrappedAgain() {
        // 端口因被占漂移到 9979 时，旧逻辑会误判成外网地址再包一层。
        val url = "http://127.0.0.1:${RemoteServer.DEFAULT_PORT + 1}/proxy?go=live&type=m3u8&url=x"
        assertEquals(url, useCase.getWebPlayUrlIfNeeded(url))
    }

    @Test
    fun localhostVariants_areNotWrappedAgain() {
        val url = "http://localhost:9979/a.m3u8"
        assertEquals(url, useCase.getWebPlayUrlIfNeeded(url))
    }

    @Test
    fun remoteM3u8_isWrappedWithActualLocalPort() {
        val out = useCase.getWebPlayUrlIfNeeded("http://cdn.example.com/a.m3u8")
        val expectedPrefix = "http://127.0.0.1:${RemoteServer.DEFAULT_PORT}/proxy?go=bom&url="
        assertTrue("应以实际本地端口开头: $out", out!!.startsWith(expectedPrefix))
        assertTrue(out.contains("http%3A%2F%2Fcdn.example.com%2Fa.m3u8"))
    }

    @Test
    fun nonM3u8Url_isLeftAlone() {
        val url = "http://cdn.example.com/a.mp4"
        assertEquals(url, useCase.getWebPlayUrlIfNeeded(url))
    }

    @Test
    fun nullUrl_staysNull() {
        assertNull(useCase.getWebPlayUrlIfNeeded(null))
    }
}
