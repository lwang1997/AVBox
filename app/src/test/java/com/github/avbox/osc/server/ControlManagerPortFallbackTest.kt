package com.github.avbox.osc.server

import android.os.Looper
import android.widget.Toast
import com.github.catvod.Proxy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import java.net.BindException
import java.net.ServerSocket

/**
 * 本地服务端口（默认 9978）被别的应用占用时的行为：
 * 自动换到下一个端口、把实际端口同步给 jar/直播线路、只提示一次。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ControlManagerPortFallbackTest {

    private val blockers = mutableListOf<ServerSocket>()

    @Before
    fun setUp() {
        ControlManager.hostContext = RuntimeEnvironment.getApplication()
        // 复刻 AppBootstrap 的接线：端口就绪后同步给 com.github.catvod.Proxy。
        ControlManager.onProxyPortReady = { Proxy.set(it) }
        RemoteServer.serverPort = RemoteServer.DEFAULT_PORT
        Proxy.set(RemoteServer.DEFAULT_PORT)
        resetFallbackNotified()
        ShadowToast.reset()
    }

    @After
    fun tearDown() {
        ControlManager.get().stopServer()
        ControlManager.onProxyPortReady = null
        ControlManager.hostContext = null
        RemoteServer.serverPort = RemoteServer.DEFAULT_PORT
        Proxy.set(RemoteServer.DEFAULT_PORT)
        blockers.forEach { runCatching { it.close() } }
        blockers.clear()
        ShadowToast.reset()
    }

    @Test
    fun portFree_keepsDefaultPortAndShowsNoToast() {
        ControlManager.get().startServer()

        assertEquals(RemoteServer.DEFAULT_PORT, ControlManager.get().startedPort())
        assertEquals("http://127.0.0.1:${RemoteServer.DEFAULT_PORT}/", ControlManager.get().getAddress(true))
        idleMainLooper()
        assertNull(ShadowToast.getLatestToast())
    }

    @Test
    fun portTaken_fallsBackToNextPortAndSyncsProxy() {
        occupy(RemoteServer.DEFAULT_PORT)
        ControlManager.get().startServer()

        val expected = RemoteServer.DEFAULT_PORT + 1
        assertEquals(expected, ControlManager.get().startedPort())
        assertEquals("http://127.0.0.1:$expected/", ControlManager.get().getAddress(true))
        // ApiConfig 的直播线路用的就是这个地址，端口必须跟着实际值走。
        assertEquals(expected, Proxy.getPort())
        assertEquals("http://127.0.0.1:$expected/proxy", Proxy.getUrl(true))
    }

    @Test
    fun portTaken_toastsWithActualPort() {
        occupy(RemoteServer.DEFAULT_PORT)
        ControlManager.get().startServer()
        idleMainLooper()

        val toast = ShadowToast.getLatestToast()
        assertNotNull(toast)
        assertEquals(Toast.LENGTH_LONG, toast!!.duration)
        val text = ShadowToast.getTextOfLatestToast().toString()
        assertTrue("toast 应含新端口: $text", text.contains((RemoteServer.DEFAULT_PORT + 1).toString()))
    }

    @Test
    fun portTaken_notifiesOnlyOncePerProcess() {
        occupy(RemoteServer.DEFAULT_PORT)
        ControlManager.get().startServer()
        idleMainLooper()
        val firstText = ShadowToast.getTextOfLatestToast().toString()
        assertTrue(firstText.contains((RemoteServer.DEFAULT_PORT + 1).toString()))

        // 再换一次端口：不重复打扰。
        ControlManager.get().stopServer()
        occupy(RemoteServer.DEFAULT_PORT + 1)
        RemoteServer.serverPort = RemoteServer.DEFAULT_PORT + 1
        ControlManager.get().startServer()
        idleMainLooper()

        assertEquals(RemoteServer.DEFAULT_PORT + 2, ControlManager.get().startedPort())
        assertEquals("第二次换端口不应再弹提示", firstText, ShadowToast.getTextOfLatestToast().toString())
    }

    @Test
    fun allCandidatePortsTaken_startsNothingInsteadOfCrashing() {
        for (port in RemoteServer.DEFAULT_PORT until 9999) occupy(port)

        ControlManager.get().startServer()

        assertEquals(0, ControlManager.get().startedPort())
        idleMainLooper()
        assertNull(ShadowToast.getLatestToast())
    }

    private fun occupy(port: Int) {
        try {
            blockers.add(ServerSocket(port))
        } catch (ignored: BindException) {
            // 该端口已被别的进程常驻（本机 ZeroTier 就占着 9993）：同样是「不可用」，够用了
        }
    }

    private fun idleMainLooper() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** [ControlManager] 是单例，一次性提示的标记要靠反射复位，测试之间才互不影响。 */
    private fun resetFallbackNotified() {
        val field = ControlManager::class.java.getDeclaredField("fallbackNotified")
        field.isAccessible = true
        field.setBoolean(ControlManager.get(), false)
    }
}
