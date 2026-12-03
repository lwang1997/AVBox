package com.github.avbox.osc.util

import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 平台日志后端。
 *
 * `:app`（Android）把它接到 `android.util.Log` 与外部存储；`:desktop` 用默认的控制台实现。
 * 替换 [AppLog.sink] 即可改变输出与持久化行为，业务代码不感知平台差异。
 */
interface LogSink {

    /** 是否 debug 构建。release 下只保留错误级输出。 */
    val debugBuild: Boolean

    fun write(level: Char, tag: String, message: String)

    fun printThrowable(throwable: Throwable) {}

    /** 返回 null 表示「平台没有持久化开关」，由 [debugBuild] 兜底。 */
    fun readLogEnabled(): Boolean? = null

    fun writeLogEnabled(enabled: Boolean) {}

    fun readFileLogEnabled(): Boolean? = null

    fun writeFileLogEnabled(enabled: Boolean) {}

    /** 日志目录；null 表示当前平台没有可写目录，只保留内存缓冲。 */
    fun logDirectory(): File? = null
}

/** 默认后端：写标准输出（错误级别走 stderr）。 */
class ConsoleLogSink(override val debugBuild: Boolean = true) : LogSink {

    override fun write(level: Char, tag: String, message: String) {
        val stream = if (level == 'E') System.err else System.out
        stream.println(level.toString() + "/" + tag + ": " + message)
        stream.flush()
    }

    override fun printThrowable(throwable: Throwable) {
        throwable.printStackTrace()
    }
}

object AppLog {
    private const val TAG = "TVBox-runtime"
    private const val MAX_LOG_LENGTH = 3000

    /** 应用内日志查看器的环形缓冲（级别过滤在采集端，KV LOG_LEVEL：0=Debug 1=Error 2=None）。 */
    class LogLine(val time: Long, val level: Char, val text: String)

    private const val RING_MAX = 1500
    private val ring = ArrayDeque<LogLine>()

    /** 平台后端。业务代码可在启动时替换（例如桌面端换成文件 + 控制台）。 */
    @Volatile
    var sink: LogSink = ConsoleLogSink()

    private fun captureEnabled(level: Char): Boolean {
        if (!isLogEnabled()) return false
        return try {
            when (KV.get(KVKeys.LOG_LEVEL, 0)) {
                1 -> level == 'E'
                2 -> false
                else -> true
            }
        } catch (t: Throwable) {
            // 读不到用户偏好（例如 KV 未安装）：debug 构建全记，release 只留错误。
            sink.debugBuild || level == 'E'
        }
    }

    // ------------------------------------------------------------------
    // 日志总开关：默认跟随构建类型（debug 开、release 关）。
    // ------------------------------------------------------------------
    @Volatile
    private var logEnabledOverride: Boolean? = null

    @JvmStatic
    fun isLogEnabled(): Boolean {
        logEnabledOverride?.let { return it }
        return try {
            sink.readLogEnabled() ?: sink.debugBuild
        } catch (t: Throwable) {
            sink.debugBuild
        }
    }

    @JvmStatic
    fun setLogEnabled(enabled: Boolean) {
        logEnabledOverride = enabled
        try {
            sink.writeLogEnabled(enabled)
        } catch (ignored: Throwable) {
        }
        if (!enabled) {
            synchronized(ring) { ring.clear() }
            executeFileTask { closeUserFile() }
        } else if (isFileLogEnabled()) {
            executeFileTask { ensureUserFile() }
        }
    }

    private fun capture(level: Char, msg: String?) {
        if (msg == null) return
        if (!captureEnabled(level)) return
        val line = LogLine(System.currentTimeMillis(), level, msg)
        synchronized(ring) {
            if (ring.size >= RING_MAX) ring.removeFirst()
            ring.addLast(line)
        }
        writeUserFile(line)
    }

    @JvmStatic
    fun snapshot(): List<LogLine> = synchronized(ring) { ring.toList() }

    @JvmStatic
    fun exportText(): String {
        val fmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
        val sb = StringBuilder()
        for (line in snapshot()) {
            sb.append(fmt.format(Date(line.time))).append(' ')
                .append(line.level).append(' ').append(line.text).append('\n')
        }
        return sb.toString()
    }

    // ------------------------------------------------------------------
    // 用户可见的日志文件：目录由 sink 提供（Android=存储根/外部目录，桌面=数据目录）。
    // ------------------------------------------------------------------
    private const val USER_LOG_NAME = "avbox.log"
    private const val USER_LOG_BACKUP = "avbox.old.log"

    /** 桌面端与 Android 端共用的单文件上限。 */
    const val USER_LOG_MAX_BYTES = 4L * 1024 * 1024

    /** Android 专用 preload 调试日志的上限；保留常量以对齐两端 API。 */
    const val FILE_LOG_MAX_BYTES = 8L * 1024 * 1024

    @Volatile
    private var userFileEnabled: Boolean? = null

    @Volatile
    private var userFileFlushAt: Long = 0L

    private val userFileExecutor: ExecutorService =
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "applog-file").apply { isDaemon = true }
        }

    private var userFileWriter: BufferedWriter? = null
    private var userFileTarget: File? = null
    private val userLineFormat = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    private val userHeaderFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    @JvmStatic
    fun isFileLogEnabled(): Boolean {
        val cached = userFileEnabled
        if (cached != null) return cached
        val value = try {
            sink.readFileLogEnabled() ?: true
        } catch (th: Throwable) {
            true
        }
        userFileEnabled = value
        return value
    }

    @JvmStatic
    fun setFileLogEnabled(enabled: Boolean) {
        userFileEnabled = enabled
        try {
            sink.writeFileLogEnabled(enabled)
        } catch (ignored: Throwable) {
        }
        executeFileTask {
            if (enabled) ensureUserFile() else closeUserFile()
        }
    }

    /** 当前日志文件路径；没有任何可写目录时返回空串。 */
    @JvmStatic
    fun fileLogPath(): String {
        val dir = resolveUserLogDir() ?: return ""
        return File(dir, USER_LOG_NAME).absolutePath
    }

    /** 清空应用内日志与已保存的日志文件。 */
    @JvmStatic
    fun clearAll() {
        synchronized(ring) { ring.clear() }
        executeFileTask {
            closeUserFile()
            val dir = resolveUserLogDir() ?: return@executeFileTask
            File(dir, USER_LOG_NAME).delete()
            File(dir, USER_LOG_BACKUP).delete()
        }
    }

    // T1：:app 的单测（AppLogRotationTest）跨模块校验这两个阈值 → public
    fun shouldRotateUserLog(sizeBytes: Long): Boolean = sizeBytes >= USER_LOG_MAX_BYTES

    fun shouldRotateLog(sizeBytes: Long): Boolean = sizeBytes >= FILE_LOG_MAX_BYTES

    private fun executeFileTask(task: () -> Unit) {
        try {
            userFileExecutor.execute { try { task() } catch (ignored: Throwable) {} }
        } catch (ignored: Throwable) {
        }
    }

    private fun writeUserFile(line: LogLine) {
        if (!isFileLogEnabled()) return
        executeFileTask {
            val writer = ensureUserFile() ?: return@executeFileTask
            writer.write(userLineFormat.format(Date(line.time)))
            writer.write(" ")
            writer.write(line.level.toString())
            writer.write(" ")
            writer.write(line.text)
            writer.newLine()
            val now = System.currentTimeMillis()
            if (line.level == 'E' || now - userFileFlushAt >= 1000L) {
                writer.flush()
                userFileFlushAt = now
            }
        }
    }

    private fun ensureUserFile(): BufferedWriter? {
        val dir = resolveUserLogDir() ?: return null
        val file = File(dir, USER_LOG_NAME)
        val current = userFileWriter
        if (current != null && userFileTarget?.absolutePath == file.absolutePath) return current
        closeUserFile()
        return try {
            if (file.exists() && shouldRotateUserLog(file.length())) {
                val backup = File(dir, USER_LOG_BACKUP)
                backup.delete()
                file.renameTo(backup)
            }
            val writer = BufferedWriter(FileWriter(file, true))
            writer.write("==== " + userHeaderFormat.format(Date()) + " ====\n")
            writer.flush()
            userFileWriter = writer
            userFileTarget = file
            writer
        } catch (ignored: Throwable) {
            null
        }
    }

    private fun closeUserFile() {
        try {
            userFileWriter?.flush()
        } catch (ignored: Throwable) {
        }
        try {
            userFileWriter?.close()
        } catch (ignored: Throwable) {
        }
        userFileWriter = null
        userFileTarget = null
        userFileFlushAt = 0L
    }

    private fun resolveUserLogDir(): File? {
        val dir = try {
            sink.logDirectory()
        } catch (ignored: Throwable) {
            null
        } ?: return null
        return try {
            if (!dir.exists()) dir.mkdirs()
            if (dir.isDirectory && dir.canWrite()) dir else null
        } catch (ignored: Throwable) {
            null
        }
    }

    @JvmStatic
    fun e(msg: String?) {
        capture('E', msg)
        sink.write('E', TAG, "" + msg)
    }

    @JvmStatic
    fun i(msg: String?) {
        capture('I', msg)
        if (!sink.debugBuild) return
        sink.write('I', TAG, "" + msg)
    }

    @JvmStatic
    fun debugI(msg: String?) {
        if (!sink.debugBuild) return
        i(msg)
    }

    @JvmStatic
    fun d(tag: String?, msg: String?) {
        capture('D', if (tag == null) msg else "$tag: $msg")
        if (!sink.debugBuild) return
        sink.write('D', TAG, tag.toString() + ": " + msg)
    }

    /** 对应 `android.util.Log.e(tag, msg)` 的纯文本重载。 */
    @JvmStatic
    fun e(tag: String?, msg: String?) {
        e(tag, msg, null)
    }

    /** 对应 `android.util.Log.w(tag, msg)`。 */
    @JvmStatic
    fun w(tag: String?, msg: String?) {
        capture('W', if (tag == null) msg else "$tag: $msg")
        if (!sink.debugBuild) return
        sink.write('W', TAG, tag.toString() + ": " + msg)
    }

    @JvmStatic
    fun e(tag: String?, msg: String?, tr: Throwable?) {
        capture('E', if (tr == null) "$tag: $msg" else "$tag: $msg | $tr")
        sink.write('E', TAG, tag.toString() + ": " + msg)
        if (tr != null && isLogEnabled()) sink.printThrowable(tr)
    }

    @JvmStatic
    fun e(tag: String?, tr: Throwable?) {
        e(tag, tr?.toString() ?: "null", tr)
    }

    @JvmStatic
    fun longI(prefix: String?, msg: String?) {
        capture('I', (prefix ?: "") + msg)
        if (!sink.debugBuild) return
        longLog('I', prefix, msg)
    }

    @JvmStatic
    fun longE(prefix: String?, msg: String?) {
        capture('E', (prefix ?: "") + msg)
        longLog('E', prefix, msg)
    }

    private fun longLog(level: Char, prefix: String?, msg: String?) {
        val text = msg ?: "null"
        val title = prefix ?: ""
        val length = text.length
        if (length <= MAX_LOG_LENGTH) {
            sink.write(level, TAG, title + text)
            return
        }
        val count = (length + MAX_LOG_LENGTH - 1) / MAX_LOG_LENGTH
        for (i in 0 until count) {
            val start = i * MAX_LOG_LENGTH
            val end = Math.min(start + MAX_LOG_LENGTH, length)
            sink.write(level, TAG, title + "[" + (i + 1) + "/" + count + "] " + text.substring(start, end))
        }
    }
}
