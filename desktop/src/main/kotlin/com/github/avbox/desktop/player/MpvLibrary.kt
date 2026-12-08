package com.github.avbox.desktop.player

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.StringArray
import com.sun.jna.ptr.DoubleByReference
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.LongByReference
import com.sun.jna.ptr.PointerByReference
import java.io.File

/**
 * libmpv client API 的 JNA 绑定（对齐上游 DesktopMpv）。
 *
 * 与旧 [MpvKernelPlayer] 的关键差异：不通过 `--wid` 嵌入 HWND，而是用
 * mpv 的 software render API（API type = "sw"）直接渲染到 JNA 内存 buffer，
 * 再由 [MpvFrameSink] 写进 Skia 位图交给 Compose 显示——完全避开
 * 「Compose 渲染层遮蔽 AWT 原生窗口」造成的白屏问题。
 */
interface MpvLibrary : Library {

    fun mpv_create(): Pointer?
    fun mpv_initialize(handle: Pointer): Int
    fun mpv_terminate_destroy(handle: Pointer)
    fun mpv_set_option_string(handle: Pointer, name: String, data: String): Int
    fun mpv_set_property_string(handle: Pointer, name: String, data: String): Int
    fun mpv_get_property(handle: Pointer, name: String, format: Int, data: Pointer): Int
    fun mpv_get_property_string(handle: Pointer, name: String): Pointer?
    fun mpv_command(handle: Pointer, args: Pointer): Int
    fun mpv_wait_event(handle: Pointer, timeout: Double): Pointer?
    fun mpv_wakeup(handle: Pointer)
    fun mpv_free(data: Pointer)
    fun mpv_request_log_messages(handle: Pointer, level: String): Int

    // software render context API
    fun mpv_render_context_create(res: PointerByReference, handle: Pointer, params: Pointer): Int
    fun mpv_render_context_render(ctx: Pointer, params: Pointer): Int
    fun mpv_render_context_update(ctx: Pointer): Long
    fun mpv_render_context_free(ctx: Pointer)
    fun mpv_render_context_set_update_callback(
        ctx: Pointer,
        callback: MpvRenderUpdateCallback?,
        callbackCtx: Pointer?,
    )

    fun interface MpvRenderUpdateCallback : com.sun.jna.Callback {
        fun invoke(ctx: Pointer?)
    }

    /** `mpv_opengl_init_params.get_proc_address` 回调（渲染线程上被 mpv 调用）。 */
    fun interface GlProcAddressCallback : com.sun.jna.Callback {
        fun getProcAddress(ctx: Pointer?, name: String?): Pointer?
    }

    companion object {
        // mpv_format
        const val FORMAT_FLAG = 3
        const val FORMAT_INT64 = 4
        const val FORMAT_DOUBLE = 5

        // mpv_event_id
        const val EVENT_SHUTDOWN = 1
        const val EVENT_LOG_MESSAGE = 2
        const val EVENT_START_FILE = 6
        const val EVENT_END_FILE = 7
        const val EVENT_FILE_LOADED = 8
        const val EVENT_SEEK = 20
        const val EVENT_PLAYBACK_RESTART = 21

        // mpv_event_end_file.reason
        const val END_FILE_REASON_EOF = 0
        const val END_FILE_REASON_ERROR = 4

        // mpv_render_param.type
        const val RENDER_PARAM_API_TYPE = 1
        const val RENDER_PARAM_OPENGL_INIT_PARAMS = 2
        const val RENDER_PARAM_OPENGL_FBO = 3
        const val RENDER_PARAM_FLIP_Y = 4
        const val RENDER_PARAM_SW_SIZE = 17
        const val RENDER_PARAM_SW_FORMAT = 18
        const val RENDER_PARAM_SW_STRIDE = 19
        const val RENDER_PARAM_SW_POINTER = 20

        // mpv_render_update_flag
        const val RENDER_UPDATE_FRAME = 1L

        const val SW_FORMAT = "rgb0"
        const val BYTES_PER_PIXEL = 4
        const val MAX_RENDER_WIDTH = 1920
        const val MAX_RENDER_HEIGHT = 1080

        const val LIBRARY_FILE_NAME = "libmpv-2.dll"

        private const val EVENT_ID_OFFSET = 0L
        private const val EVENT_ERROR_OFFSET = 4L
        private const val EVENT_DATA_OFFSET = 16L

        private var loaded: MpvLibrary? = null

        /** 显式注入 dll 路径（selftest --mpv-dir 等场景优先使用）。 */
        @Volatile
        var explicitLibraryPath: String? = null

        private fun libraryFile(): File? {
            val candidates = mutableListOf<File>()
            explicitLibraryPath?.takeIf { it.isNotBlank() }?.let { candidates += File(it) }
            val explicit = System.getenv("AVBOX_MPV")
            if (!explicit.isNullOrBlank()) {
                val raw = File(explicit)
                candidates += if (raw.isDirectory) File(raw, LIBRARY_FILE_NAME) else raw
            }
            candidates += File("runtime/mpv/" + LIBRARY_FILE_NAME)
            candidates += File("desktop/runtime/mpv/" + LIBRARY_FILE_NAME)
            java.lang.System.getProperty("java.home")?.takeIf { it.isNotBlank() }
                ?.let { home ->
                    File(home).parentFile?.let { parent ->
                        candidates += File(parent, "runtime/mpv/" + LIBRARY_FILE_NAME)
                        candidates += File(parent, "app/runtime/mpv/" + LIBRARY_FILE_NAME)
                    }
                }
            return candidates.firstOrNull { it.isFile }
        }

        /** 按候选链加载 libmpv；缺失/失败返回 null（调用方安全降级）。 */
        fun load(): MpvLibrary? {
            loaded?.let { return it }
            synchronized(this) {
                loaded?.let { return it }
                val file = libraryFile()
                val lib = runCatching {
                    if (file != null) {
                        Native.load(file.absolutePath, MpvLibrary::class.java)
                    } else {
                        // 打包产物里 dll 与 exe 同目录（LoadLibrary 会搜索），直接按名加载
                        Native.load("libmpv-2", MpvLibrary::class.java)
                    }
                }.getOrNull()
                loaded = lib
                return lib
            }
        }

        fun eventId(event: Pointer): Int = event.getInt(EVENT_ID_OFFSET)
        fun eventError(event: Pointer): Int = event.getInt(EVENT_ERROR_OFFSET)
        fun eventEndFileReason(event: Pointer): Int =
            event.getPointer(EVENT_DATA_OFFSET)?.getInt(0L) ?: -1

        fun eventLogMessage(event: Pointer): Triple<String, String, String>? {
            val data = event.getPointer(EVENT_DATA_OFFSET) ?: return null
            val prefix = data.getPointer(0L)?.getString(0L, "UTF-8") ?: return null
            val level = data.getPointer(8L)?.getString(0L, "UTF-8") ?: ""
            val text = data.getPointer(16L)?.getString(0L, "UTF-8") ?: ""
            return Triple(prefix, level, text)
        }

        /** mpv_command 的 char** 数组（UTF-8）。 */
        fun args(vararg values: String): StringArray = StringArray(values, "UTF-8")

        /** mpv_render_param 数组：int type + 4 pad + pointer，以 0/null 结尾。 */
        fun paramBlock(entries: List<Pair<Int, Pointer>>): Memory {
            val memory = Memory(16L * (entries.size + 1))
            entries.forEachIndexed { index, (type, value) ->
                val base = 16L * index
                memory.setInt(base, type)
                memory.setPointer(base + 8L, value)
            }
            val tail = 16L * entries.size
            memory.setInt(tail, 0)
            memory.setPointer(tail + 8L, null)
            return memory
        }

        fun utf8(text: String): Memory {
            val bytes = text.toByteArray(Charsets.UTF_8)
            val memory = Memory((bytes.size + 1).toLong())
            memory.write(0L, bytes, 0, bytes.size)
            memory.setByte(bytes.size.toLong(), 0)
            return memory
        }

        /** mpv_render_context_create 的入参：API_TYPE = "sw"。 */
        fun renderParams(): Memory = paramBlock(listOf(RENDER_PARAM_API_TYPE to utf8("sw")))

        /** `mpv_opengl_init_params`：get_proc_address 函数指针 + 透传 ctx。 */
        fun glInitParams(procAddress: Pointer): Memory = Memory(16L).apply {
            setPointer(0L, procAddress)
            setPointer(8L, null)
        }

        /** mpv_render_context_create 的入参：API_TYPE = "opengl"。 */
        fun renderParamsOpenGl(initParams: Memory): Memory = paramBlock(
            listOf(
                RENDER_PARAM_API_TYPE to utf8("opengl"),
                RENDER_PARAM_OPENGL_INIT_PARAMS to initParams,
            ),
        )

        // ---------- 便捷属性读取 ----------

        fun flag(lib: MpvLibrary, handle: Pointer, name: String): Boolean {
            val ref = IntByReference()
            val ok = lib.mpv_get_property(handle, name, FORMAT_FLAG, ref.pointer) == 0
            return ok && ref.value != 0
        }

        fun int64(lib: MpvLibrary, handle: Pointer, name: String): Long? {
            val ref = LongByReference()
            return if (lib.mpv_get_property(handle, name, FORMAT_INT64, ref.pointer) == 0) ref.value else null
        }

        fun double(lib: MpvLibrary, handle: Pointer, name: String): Double? {
            val ref = DoubleByReference()
            return if (lib.mpv_get_property(handle, name, FORMAT_DOUBLE, ref.pointer) == 0) ref.value else null
        }

        fun string(lib: MpvLibrary, handle: Pointer, name: String): String? {
            val ptr = lib.mpv_get_property_string(handle, name) ?: return null
            return try {
                ptr.getString(0L, "UTF-8")
            } finally {
                lib.mpv_free(ptr)
            }
        }
    }
}
