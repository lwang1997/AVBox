package com.github.avbox.desktop.player

import com.github.avbox.osc.util.AppLog
import org.lwjgl.glfw.GLFW
import org.lwjgl.opengl.GL
import org.lwjgl.opengl.GL11

/**
 * mpv GPU 渲染用的隐藏 GL 上下文（GLFW + OpenGL 3.3 core）。
 *
 * GLFW 的初始化与窗口创建在主线程完成（mpv-render 线程只做渲染），
 * 随后把上下文交给渲染线程独占：同一时刻只允许一个线程 current。
 * 目前只对 Windows 启用——desktop 构建只携带 Windows 原生库。
 */
internal class GlRenderContext private constructor(private val window: Long) {

    /** 在渲染线程接管上下文；返回 false 表示驱动不支持 GL 3.3。 */
    fun bind(): Boolean {
        GLFW.glfwMakeContextCurrent(window)
        return try {
            GL.createCapabilities().OpenGL33
        } catch (t: Throwable) {
            AppLog.e(TAG, "GL.createCapabilities failed", t)
            false
        }
    }

    fun unbind() {
        GLFW.glfwMakeContextCurrent(0L)
    }

    fun destroy() {
        runCatching { GLFW.glfwDestroyWindow(window) }
        runCatching { GLFW.glfwTerminate() }
    }

    companion object {
        private const val TAG = "MpvGl"

        /** 主线程创建隐藏窗口并让上下文 current；失败返回 null（调用方回退软件渲染）。 */
        fun create(): GlRenderContext? {
            if (!System.getProperty("os.name").orEmpty().lowercase().contains("windows")) {
                AppLog.i("MpvGl: GPU render only enabled on Windows, fallback to software")
                return null
            }
            val initialized = try {
                GLFW.glfwInit()
            } catch (t: Throwable) {
                AppLog.e(TAG, "glfwInit threw", t)
                false
            }
            if (!initialized) {
                AppLog.w(TAG, "glfwInit failed, fallback to software")
                return null
            }
            GLFW.glfwDefaultWindowHints()
            GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE)
            GLFW.glfwWindowHint(GLFW.GLFW_CLIENT_API, GLFW.GLFW_OPENGL_API)
            GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MAJOR, 3)
            GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MINOR, 3)
            GLFW.glfwWindowHint(GLFW.GLFW_OPENGL_PROFILE, GLFW.GLFW_OPENGL_CORE_PROFILE)
            val window = GLFW.glfwCreateWindow(64, 64, "avbox-gl", 0L, 0L)
            if (window == 0L) {
                AppLog.w(TAG, "glfwCreateWindow failed, fallback to software")
                runCatching { GLFW.glfwTerminate() }
                return null
            }
            GLFW.glfwMakeContextCurrent(window)
            val caps = try {
                GL.createCapabilities()
            } catch (t: Throwable) {
                AppLog.e(TAG, "GL.createCapabilities failed during init", t)
                null
            }
            if (caps == null || !caps.OpenGL33) {
                AppLog.w(TAG, "OpenGL 3.3 unavailable, fallback to software")
                runCatching { GLFW.glfwMakeContextCurrent(0L) }
                runCatching { GLFW.glfwDestroyWindow(window) }
                runCatching { GLFW.glfwTerminate() }
                return null
            }
            AppLog.i("MpvGl: GL context ready: " + GL11.glGetString(GL11.GL_VERSION))
            return GlRenderContext(window)
        }
    }
}
