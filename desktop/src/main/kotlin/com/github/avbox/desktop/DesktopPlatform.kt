package com.github.avbox.desktop

import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.LogSink
import com.github.avbox.shared.core.PlatformEnv
import java.awt.GraphicsEnvironment
import java.io.File

/**
 * 桌面端平台安装：目录（`~/.avbox`）、日志、版本。
 * 与 Android 的 `AndroidPlatformEnv.install` 同职责；在 `main()` 最早阶段调用。
 */
object DesktopPlatform {

    fun install(dataDir: File, versionName: String) {
        dataDir.mkdirs()
        val filesDir = File(dataDir, "files").apply { mkdirs() }
        val cacheDir = File(dataDir, "cache").apply { mkdirs() }
        PlatformEnv.install(object : PlatformEnv.Backend {
            override val filesDir: File = filesDir
            override val cacheDir: File = cacheDir
            override val externalFilesDir: File? = null
            override val externalCacheDir: File? = null
            override val externalRoot: File? = null
            override val versionName: String = versionName
            override val assets: PlatformEnv.Assets? = null
            override val smallestWidthDp: Int get() = primaryScreenWidthDp()
        })
        AppLog.sink = DesktopLogSink(dataDir)
        AppLog.i("desktop platform installed dataDir=" + dataDir.absolutePath)
    }

    /** 主屏宽（按 96dpi 假设换算 dp；仅用于首屏横竖排判断）。 */
    fun primaryScreenWidthDp(): Int = runCatching {
        val ge = GraphicsEnvironment.getLocalGraphicsEnvironment()
        val screen = ge.defaultScreenDevice?.displayMode ?: return 1280
        screen.width
    }.getOrDefault(1280)
}

/** 桌面端日志后端：控制台输出 + 数据目录下的 avbox.log。 */
class DesktopLogSink(private val dataDir: File) : LogSink {

    override val debugBuild: Boolean = true

    override fun write(level: Char, tag: String, message: String) {
        val stream = if (level == 'E') System.err else System.out
        stream.println(level.toString() + "/" + tag + ": " + message)
        stream.flush()
    }

    override fun printThrowable(throwable: Throwable) {
        throwable.printStackTrace()
    }

    override fun logDirectory(): File = File(dataDir, "log")

    // 「保存日志到文件」开关与手机端一样落进 KV，重启后保持
    override fun readFileLogEnabled(): Boolean = KV.get(KEY_FILE_LOG, true)

    override fun writeFileLogEnabled(enabled: Boolean) {
        KV.put(KEY_FILE_LOG, enabled)
    }

    private companion object {
        const val KEY_FILE_LOG = "desktop_log_file"
    }
}

/**
 * 窗口几何持久化：键名与上游桌面版一致（`desktop_window_*`），写在 `kv.properties`。
 * 启动时恢复，退出时回写。
 */
object DesktopWindowStateStore {
    const val KEY_X = "desktop_window_x"
    const val KEY_Y = "desktop_window_y"
    const val KEY_WIDTH = "desktop_window_width"
    const val KEY_HEIGHT = "desktop_window_height"
    const val KEY_MAXIMIZED = "desktop_window_maximized"

    const val DEFAULT_WIDTH = 1000
    const val DEFAULT_HEIGHT = 760

    fun load(): WindowGeometry = WindowGeometry(
        x = KV.get(KEY_X, Int.MIN_VALUE),
        y = KV.get(KEY_Y, Int.MIN_VALUE),
        width = KV.get(KEY_WIDTH, DEFAULT_WIDTH).coerceIn(640, 4096),
        height = KV.get(KEY_HEIGHT, DEFAULT_HEIGHT).coerceIn(480, 4096),
        maximized = KV.get(KEY_MAXIMIZED, false),
    )

    fun save(geometry: WindowGeometry) {
        KV.put(KEY_X, geometry.x)
        KV.put(KEY_Y, geometry.y)
        KV.put(KEY_WIDTH, geometry.width)
        KV.put(KEY_HEIGHT, geometry.height)
        KV.put(KEY_MAXIMIZED, geometry.maximized)
    }
}

data class WindowGeometry(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val maximized: Boolean,
) {
    /** x/y 未知（首次启动）时让系统自行摆放。 */
    val hasPosition: Boolean get() = x != Int.MIN_VALUE && y != Int.MIN_VALUE
}
