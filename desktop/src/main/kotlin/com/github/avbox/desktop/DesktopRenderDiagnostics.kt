package com.github.avbox.desktop

import com.github.avbox.osc.util.AppLog
import java.awt.Component
import java.awt.Container
import java.awt.Window
import org.jetbrains.skiko.SkiaLayer
import org.jetbrains.skiko.SkikoProperties

/**
 * 首帧渲染参数的一次性快照。
 *
 * Compose Desktop 的实际渲染后端由 skiko 按系统能力协商，未必等于请求值：
 * 请求 D3D 却回落到软件渲染、vsync 不可用、window alpha 不是 255、多帧缓冲，
 * 都会表现为「窗口能出但播放画面黑 / 撕裂 / 一帧延迟」，而日志里一个字都没有。
 * 这里只在窗口建立后打一次（不重复刷屏），用来先把环境事实钉住。
 */
internal object DesktopRenderDiagnostics {

    private const val TAG = "DesktopRender"

    private var logged = false

    fun logOnce(window: Window) {
        if (logged) return
        logged = true
        runCatching {
            val layer = findLayer(window)
            AppLog.i(
                "echo-desktop-render: actual=" + (layer?.renderApi?.name ?: "unknown") +
                    " requested=" + SkikoProperties.renderApi.name +
                    " vsync=" + SkikoProperties.vsyncEnabled +
                    " windowAlpha=" + (window.background?.alpha ?: 255) +
                    " frameBuffering=" + SkikoProperties.frameBuffering.name,
            )
        }.onFailure { AppLog.e(TAG, it) }
    }

    private fun findLayer(root: Component): SkiaLayer? {
        if (root is SkiaLayer) return root
        val container = root as? Container ?: return null
        for (child in container.components) findLayer(child)?.let { return it }
        return null
    }
}
