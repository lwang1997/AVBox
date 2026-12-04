package com.github.avbox.desktop.player

import com.github.avbox.osc.util.AppLog
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference
import kotlin.concurrent.thread

/**
 * mpv 软件渲染宿主（对齐上游 DesktopMpvRenderHost）：
 * 后台线程轮询 `mpv_render_context_update`，有帧（RENDER_UPDATE_FRAME）就
 * `mpv_render_context_render` 进 sw buffer，readPixels 后 publish 给 [sink]。
 */
class MpvRenderHost(
    private val api: MpvLibrary,
    private val handle: Pointer,
    private val sink: MpvFrameSink,
) {

    private var context: Pointer? = null
    private var renderThread: Thread? = null

    @Volatile
    private var running: Boolean = false

    @Volatile
    private var failureLogged: Boolean = false

    fun start(): Boolean {
        val out = PointerByReference()
        val params = MpvLibrary.renderParams()
        val code = api.mpv_render_context_create(out, handle, params)
        if (code != 0) {
            AppLog.e(TAG, "mpv_render_context_create failed: $code")
            return false
        }
        val ctx = out.value ?: return false
        context = ctx
        running = true
        renderThread = thread(name = "mpv-render", isDaemon = true) { renderLoop(ctx) }
        return true
    }

    fun close() {
        running = false
        renderThread?.join(1500L)
        renderThread = null
        context?.let { ctx -> runCatching { api.mpv_render_context_free(ctx) } }
        context = null
        sink.reset()
    }

    private fun renderLoop(ctx: Pointer) {
        while (running) {
            val flags = try {
                api.mpv_render_context_update(ctx)
            } catch (t: Throwable) {
                AppLog.e(TAG, "mpv_render_context_update failed", t)
                return
            }
            if (flags and MpvLibrary.RENDER_UPDATE_FRAME == 0L) {
                sleepQuietly(IDLE_SLEEP_MS)
                continue
            }
            val target = sink.currentTarget() ?: run {
                sleepQuietly(IDLE_SLEEP_MS)
                null
            } ?: continue
            val code = try {
                api.mpv_render_context_render(ctx, target.params)
            } catch (t: Throwable) {
                AppLog.e(TAG, "mpv_render_context_render threw", t)
                return
            }
            if (code != 0) {
                if (!failureLogged) {
                    failureLogged = true
                    AppLog.e(TAG, "mpv_render_context_render failed: $code")
                }
                sleepQuietly(IDLE_SLEEP_MS)
                continue
            }
            val buffer = sink.acquireBuffer() ?: run {
                sleepQuietly(BACKLOG_SLEEP_MS)
                null
            } ?: continue
            target.readPixels(buffer)
            sink.publish(buffer)
        }
    }

    private fun sleepQuietly(millis: Long) {
        try {
            Thread.sleep(millis)
        } catch (t: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    companion object {
        private const val TAG = "MpvRender"
        private const val IDLE_SLEEP_MS = 3L
        private const val BACKLOG_SLEEP_MS = 2L
    }
}
