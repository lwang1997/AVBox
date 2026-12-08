package com.github.avbox.desktop.player

import com.github.avbox.osc.util.AppLog
import com.sun.jna.CallbackReference
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference
import org.lwjgl.glfw.GLFW
import kotlin.concurrent.thread

/**
 * mpv 渲染宿主（对齐上游 DesktopMpvRenderHost）：
 * 后台线程轮询 `mpv_render_context_update`，有帧（RENDER_UPDATE_FRAME）就
 * `mpv_render_context_render` 进 target，readPixels 后 publish 给 [sink]。
 *
 * 优先尝试 GPU（OpenGL render API + 隐藏 GLFW 上下文 + 离屏 FBO，Anime4K 依赖它），
 * 上下文/渲染上下文创建失败时自动回退到软件渲染（rgb0 JNA 内存），两条路径共用同一套
 * 帧发布逻辑。
 */
class MpvRenderHost(
    private val api: MpvLibrary,
    private val handle: Pointer,
    private val sink: MpvFrameSink,
    private val preferGpu: Boolean = true,
) {

    private var context: Pointer? = null
    private var renderThread: Thread? = null

    /** GPU 模式的隐藏 GL 上下文；软件模式为 null。 */
    private var gl: GlRenderContext? = null

    /** 必须强引用：mpv 保存了回调函数指针，JNA trampoline 不能被回收。 */
    private var procAddressRef: MpvLibrary.GlProcAddressCallback? = null

    @Volatile
    private var running: Boolean = false

    /** 已执行过一次 close；跳过释放的分支也不能被二次 close 再释放。 */
    @Volatile
    private var closed: Boolean = false

    @Volatile
    private var failureLogged: Boolean = false

    /** 渲染线程遇到不可恢复错误（绑定失败/渲染异常）后置位，供 UI 降级提示。 */
    @Volatile
    var fatalError: Boolean = false
        private set

    /** 致命错误回调：在渲染线程执行，调用方需自行切到 UI 线程更新状态。 */
    @Volatile
    var onFatal: (() -> Unit)? = null

    /** 当前是否走 GPU 渲染（mpv 用户着色器依赖它）。 */
    val isGpu: Boolean get() = gl != null

    fun start(): Boolean {
        if (preferGpu && startGpu()) return true
        return startSoftware()
    }

    /** 返回 true 表示已创建 GL 渲染上下文并启动渲染线程。失败时自行清理并让调用方回退。 */
    private fun startGpu(): Boolean {
        val glContext = try {
            GlRenderContext.create()
        } catch (t: Throwable) {
            AppLog.e(TAG, "GPU context create threw", t)
            null
        } ?: return false

        val callback = MpvLibrary.GlProcAddressCallback { _, name ->
            val address = if (name.isNullOrEmpty()) 0L else GLFW.glfwGetProcAddress(name)
            if (address == 0L) null else Pointer(address)
        }
        val procAddress = CallbackReference.getFunctionPointer(callback)

        val out = PointerByReference()
        val initParams = MpvLibrary.glInitParams(procAddress)
        val code = try {
            api.mpv_render_context_create(
                out,
                handle,
                MpvLibrary.renderParamsOpenGl(initParams),
            )
        } catch (t: Throwable) {
            AppLog.e(TAG, "mpv_render_context_create(opengl) threw", t)
            -1
        }
        val ctx = out.value
        if (code != 0 || ctx == null) {
            AppLog.w(TAG, "opengl render context failed: code=$code, fallback to software")
            glContext.unbind()
            glContext.destroy()
            return false
        }

        // 主线程交出上下文，渲染线程接管。
        glContext.unbind()
        context = ctx
        gl = glContext
        procAddressRef = callback
        sink.targetFactory = { width, height -> MpvGlTarget(width, height) }
        running = true
        renderThread = thread(name = "mpv-render", isDaemon = true) {
            val bound = glContext.bind()
            try {
                if (!bound) {
                    AppLog.e(TAG, "render thread cannot bind GL context")
                    reportFatal()
                    return@thread
                }
                renderLoop(ctx)
            } finally {
                if (bound) glContext.unbind()
            }
        }
        AppLog.i("MpvRender: render mode=gpu(OpenGL)")
        return true
    }

    private fun startSoftware(): Boolean {
        val out = PointerByReference()
        val params = MpvLibrary.renderParams()
        val code = api.mpv_render_context_create(out, handle, params)
        if (code != 0) {
            AppLog.e(TAG, "mpv_render_context_create(sw) failed: $code")
            return false
        }
        val ctx = out.value ?: return false
        context = ctx
        sink.targetFactory = { width, height -> MpvSwTarget(width, height) }
        running = true
        renderThread = thread(name = "mpv-render", isDaemon = true) {
            renderLoop(ctx)
        }
        AppLog.i("MpvRender: render mode=software")
        return true
    }

    fun close() {
        if (closed) return
        closed = true
        running = false
        val thread = renderThread
        renderThread = null
        if (thread != null && thread.isAlive) {
            thread.join(1500L)
            if (thread.isAlive) {
                // 线程仍卡在 render/readPixels 时释放 render context 会 use-after-free，
                // 这里宁可放弃本次释放（由进程退出回收），也不要闪退。
                AppLog.e(TAG, "render thread still alive after 1.5s, skip render context free")
                return
            }
        }
        val glContext = gl
        if (glContext != null) {
            // GL 资源（mpv 上下文、FBO/target）必须在上下文 current 时释放。
            val bound = try {
                glContext.bind()
            } catch (t: Throwable) {
                AppLog.e(TAG, "close: bind GL context failed", t)
                false
            }
            sink.reset()
            context?.let { ctx -> runCatching { api.mpv_render_context_free(ctx) } }
            if (bound) glContext.unbind()
            glContext.destroy()
            gl = null
            procAddressRef = null
        } else {
            context?.let { ctx -> runCatching { api.mpv_render_context_free(ctx) } }
            sink.reset()
        }
        context = null
    }

    private fun renderLoop(ctx: Pointer) {
        while (running) {
            val flags = try {
                api.mpv_render_context_update(ctx)
            } catch (t: Throwable) {
                AppLog.e(TAG, "mpv_render_context_update failed", t)
                reportFatal()
                return
            }
            if (flags and MpvLibrary.RENDER_UPDATE_FRAME == 0L) {
                sleepQuietly(IDLE_SLEEP_MS)
                continue
            }
            val target = try {
                sink.currentTarget()
            } catch (t: Throwable) {
                AppLog.e(TAG, "render target create failed", t)
                reportFatal()
                return
            } ?: run {
                sleepQuietly(IDLE_SLEEP_MS)
                null
            } ?: continue
            val code = try {
                api.mpv_render_context_render(ctx, target.params)
            } catch (t: Throwable) {
                AppLog.e(TAG, "mpv_render_context_render threw", t)
                reportFatal()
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

    private fun reportFatal() {
        fatalError = true
        running = false
        onFatal?.invoke()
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
