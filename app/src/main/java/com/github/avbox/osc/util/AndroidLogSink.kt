package com.github.avbox.osc.util

import android.os.Environment
import android.util.Log

import com.github.avbox.osc.BuildConfig

import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * [AppLog] 的 Android 后端。
 *
 * T1 把 `AppLog` 收进 `:core` 后，原来写死的 `android.util.Log` / 外部存储路径 /
 * KV 开关都挪到这里，行为与合并前的 `:app` 版本逐条对齐：
 *
 * - logcat：`e` 始终输出，`i` / `d` 只在 debug 构建输出（由 `:core` 侧的 `debugBuild` 判定）；
 * - 应用内日志文件：`sink.logDirectory()` 给出目录，`:core` 负责切分与轮转；
 * - preload 调试日志：debug 构建下，只把白名单前缀的 `echo-*` 消息写进 `filesDir/preload_debug.log`。
 *
 * 必须在任何日志调用之前安装（见 `App.attachBaseContext`）。
 */
class AndroidLogSink : LogSink {

    override val debugBuild: Boolean = BuildConfig.DEBUG

    override fun write(level: Char, tag: String, message: String) {
        when (level) {
            'E' -> Log.e(tag, message)
            'W' -> Log.w(tag, message)
            'D' -> Log.d(tag, message)
            else -> Log.i(tag, message)
        }
        fileLog(level, message)
    }

    override fun printThrowable(throwable: Throwable) {
        throwable.printStackTrace()
    }

    // ------------------------------------------------------------------
    // 开关持久化：沿用原来的两个 KV 键，升级后用户设置不丢
    // ------------------------------------------------------------------
    override fun readLogEnabled(): Boolean? {
        return try {
            KV.get(KVKeys.LOG_ENABLED, BuildConfig.DEBUG)
        } catch (t: Throwable) {
            null
        }
    }

    override fun writeLogEnabled(enabled: Boolean) {
        KV.put(KVKeys.LOG_ENABLED, enabled)
    }

    override fun readFileLogEnabled(): Boolean? {
        return try {
            KV.get(KVKeys.LOG_TO_FILE, true)
        } catch (t: Throwable) {
            null
        }
    }

    override fun writeFileLogEnabled(enabled: Boolean) {
        KV.put(KVKeys.LOG_TO_FILE, enabled)
    }

    /**
     * 日志目录：优先存储根目录 `AVBox/log`（文件管理器直达），
     * 没有"所有文件访问"权限时退回应用外部目录 `getExternalFilesDir(null)/log`。
     */
    override fun logDirectory(): File? {
        try {
            val dir = File(Environment.getExternalStorageDirectory(), USER_LOG_DIR)
            if (!dir.exists()) dir.mkdirs()
            if (dir.isDirectory && dir.canWrite()) return dir
        } catch (ignored: Throwable) {
        }
        val context = try {
            AppContextHolder.context()
        } catch (t: Throwable) {
            null
        } ?: return null
        return try {
            val dir = File(context.getExternalFilesDir(null), "log")
            if (!dir.exists()) dir.mkdirs()
            if (dir.isDirectory && dir.canWrite()) dir else null
        } catch (ignored: Throwable) {
            null
        }
    }

    // ------------------------------------------------------------------
    // preload 调试日志（debug 构建、白名单前缀）
    // 注意：`:core` 的 d(tag, msg) 交给后端的是 "tag: msg"，所以白名单匹配对 d 级日志
    // 会带上 tag 前缀，与合并前"只匹配 msg"略有差别；i/e 级完全一致。
    // ------------------------------------------------------------------
    private val fileLogEnabled = BuildConfig.DEBUG

    private val fileLogPrefixes = arrayOf(
        "echo-preload", "echo-setDataSource", "echo-play-cache", "echo-kv", "echo-progress",
        "echo-bar-draw", "echo-exo", "echo-music", "echo-lyric", "echo-sub", "echo-danmu",
        "echo-p2", "echo-p3", "echo-p4", "echo-p5", "clearCache", "echo--jar", "echo-local-src",
        "echo-setTrack", "echo-autoRetry", "echo-player", "echo-switch", "echo-goPlayUrl",
        "echo-history", "echo-iso", "echo-render", "echo-surface", "echo-output-size",
        "echo-picture", "echo-anime4k", "echo--list", "echo--getList", "echo--parse",
        "echo--getSort", "echo--sort", "echo-detail", "echo-thunder", "echo-proxy",
        "echo-home-backdrop", "echo-cast", "echo-resolvePlayUrl", "echo-playM3u8", "echo-tmdb",
        "echo-live", "echo-load", "echo-zero-start", "echo-storage", "echo-config-refresh",
        "echo-boot", "echo-pycf", "echo-cfweb"
    )

    private var fileLogExecutor: ExecutorService? = null

    private fun fileLog(level: Char, message: String) {
        if (!fileLogEnabled || message.isEmpty()) return
        var match = false
        for (prefix in fileLogPrefixes) {
            if (message.startsWith(prefix)) {
                match = true
                break
            }
        }
        if (!match) return
        val line = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date()) +
            " " + level + " " + message
        synchronized(AndroidLogSink::class.java) {
            if (fileLogExecutor == null) {
                fileLogExecutor = Executors.newSingleThreadExecutor { runnable ->
                    Thread(runnable, "applog-preload").apply { isDaemon = true }
                }
            }
        }
        try {
            fileLogExecutor?.execute {
                try {
                    val dir = AppContextHolder.context()?.filesDir ?: return@execute
                    val file = File(dir, FILE_LOG_NAME)
                    if (AppLog.shouldRotateLog(file.length())) {
                        val backup = File(dir, FILE_LOG_NAME + FILE_LOG_BACKUP)
                        if (backup.exists()) backup.delete()
                        file.renameTo(backup)
                    }
                    FileWriter(file, true).use { writer -> writer.write(line + "\n") }
                } catch (ignored: Throwable) {
                }
            }
        } catch (ignored: Throwable) {
        }
    }

    private companion object {
        const val USER_LOG_DIR = "AVBox/log"
        const val FILE_LOG_NAME = "preload_debug.log"
        const val FILE_LOG_BACKUP = ".1"
    }
}
