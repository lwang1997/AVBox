package com.github.avbox.osc.server

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast

import com.github.avbox.osc.R
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.LocalAddress

import java.io.IOException

class ControlManager private constructor() {
    @Volatile
    private var httpServer: RemoteServer? = null

    /** 端口被占后自动换端口只提示一次，避免每次启动都打扰用户。 */
    private var fallbackNotified = false

    fun getAddress(local: Boolean): String {
        if (httpServer?.isStarting() != true) {
            startServer()
        }
        val server = httpServer ?: return ""
        if (!server.isStarting()) return ""
        return if (local) server.loadAddress() else server.serverAddress()
    }

    fun startServer() {
        if (httpServer?.isStarting() == true) {
            return
        }
        val context = requireNotNull(hostContext) { "control manager context not initialized" }
        do {
            val tried = RemoteServer.serverPort
            val server = RemoteServer(tried, context)
            httpServer = server
            try {
                server.start()
                if (tried > RemoteServer.DEFAULT_PORT) notifyPortFallback(tried)
                onProxyPortReady?.invoke(RemoteServer.serverPort)
                break
            } catch (ex: IOException) {
                RemoteServer.serverPort++
                AppLog.w(TAG, "port $tried busy (${ex.message}), fallback to ${RemoteServer.serverPort}")
                server.stop()
            }
        } while (RemoteServer.serverPort < 9999)
        if (httpServer?.isStarting() != true) {
            AppLog.e(TAG, "no free port in ${RemoteServer.DEFAULT_PORT}..9998, local server down")
        }
    }

    /**
     * 端口被别的应用占了才提示；换端口对播放是透明的，只有 jar 里写死 9978 的
     * 弹幕兜底、跨应用局域网发现这类改不掉的路径会受影响，所以要让用户知道原因。
     */
    private fun notifyPortFallback(to: Int) {
        if (fallbackNotified) return
        fallbackNotified = true
        val context = hostContext ?: return
        val message = context.getString(R.string.control_port_fallback, to)
        Handler(Looper.getMainLooper()).post {
            try {
                Toast.makeText(context.applicationContext, message, Toast.LENGTH_LONG).show()
            } catch (th: Throwable) {
                AppLog.w(TAG, "port fallback toast failed: $th")
            }
        }
    }

    fun startedPort(): Int {
        return if (httpServer?.isStarting() == true) RemoteServer.serverPort else 0
    }

    fun stopServer() {
        httpServer?.let {
            if (it.isStarting()) it.stop()
        }
        httpServer = null
    }

    companion object {
        private const val TAG = "ControlManager"

        @Volatile
        private var instance: ControlManager? = null

        @JvmField
        var hostContext: Context? = null

        @Volatile
        var onProxyPortReady: ((Int) -> Unit)? = null

        @JvmStatic
        fun get(): ControlManager {
            if (instance == null) {
                synchronized(ControlManager::class.java) {
                    if (instance == null) {
                        instance = ControlManager()
                    }
                }
            }
            return requireNotNull(instance) { "control manager instance missing" }
        }

        @JvmStatic
        fun init(context: Context) {
            hostContext = context
            LocalAddress.provider = { get().getAddress(true) }
        }
    }
}
