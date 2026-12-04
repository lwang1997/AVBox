package com.github.avbox.osc.player.core

import android.view.Surface
import android.view.SurfaceHolder

/**
 * Android 播放内核：平台无关部分（起播位置、事件、状态、轨道）在 [KernelPlayerBase]，
 * 这里只保留「渲染表面」相关的 Android 契约。桌面 libmpv 直接继承 KernelPlayerBase，
 * 不依赖本类、也不依赖 android.view.*。
 */
abstract class KernelPlayer : KernelPlayerBase() {

    abstract fun setSurface(surface: Surface?)

    abstract fun setDisplay(holder: SurfaceHolder?)

    open fun clearDisplay() {
        setSurface(null)
    }

    abstract fun detachVideoSurface()
}
