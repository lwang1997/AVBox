package com.github.avbox.osc.proxy

import android.content.Context
import com.github.avbox.osc.util.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

/**
 * mihomo 进程生命周期。二进制是 APK 内的 libmihomo.so（nativeLibraryDir），
 * 不能在 App 数据目录里 exec 下载的文件，所以这里只从 nativeLibraryDir 启动。
 */
internal class ProxyEngine(
    context: Context,
    private val store: ProxyStore,
    private val scope: CoroutineScope,
    private val onExit: () -> Unit,
) {

    private val binary = File(context.applicationInfo.nativeLibraryDir, "libmihomo.so")

    @Volatile
    private var process: Process? = null

    @Volatile
    private var stopping = false

    private var logJob: Job? = null

    fun exists(): Boolean = binary.isFile && binary.length() > 0L

    fun isRunning(): Boolean = process?.isAlive == true

    fun start(config: File): Boolean {
        if (!exists()) return false
        killStale()
        stopping = false
        if (!binary.canExecute()) {
            binary.setExecutable(true, false)
        }
        rotateLogIfNeeded()
        return try {
            val builder = ProcessBuilder(
                binary.absolutePath,
                "-d",
                store.root.absolutePath,
                "-f",
                config.absolutePath,
            )
            builder.directory(store.root)
            builder.redirectErrorStream(true)
            val started = builder.start()
            process = started
            store.pidFile.writeText(processId(started).toString())
            logJob = scope.launch(Dispatchers.IO) {
                try {
                    FileOutputStream(store.logFile, true).use { output ->
                        output.bufferedWriter().use { writer ->
                            started.inputStream.bufferedReader().useLines { lines ->
                                for (line in lines) {
                                    writer.appendLine(line)
                                    writer.flush()
                                    AppLog.d("mihomo", line.take(1000))
                                }
                            }
                        }
                    }
                } catch (th: Throwable) {
                    AppLog.e("ProxyEngine", th)
                }
            }
            scope.launch(Dispatchers.IO) {
                val code = try {
                    started.waitFor()
                } catch (_: Throwable) {
                    -1
                }
                if (process === started) {
                    process = null
                    store.pidFile.delete()
                    if (!stopping) {
                        AppLog.d("ProxyEngine", "core exited code=$code")
                        onExit()
                    }
                }
            }
            true
        } catch (th: Throwable) {
            AppLog.e("ProxyEngine", th)
            process = null
            false
        }
    }

    fun stop() {
        stopping = true
        val running = process
        process = null
        if (running != null) {
            try {
                running.destroy()
                if (!running.waitFor(3, TimeUnit.SECONDS)) running.destroyForcibly()
            } catch (th: Throwable) {
                AppLog.e("ProxyEngine", th)
            }
        }
        logJob?.cancel()
        logJob = null
        store.pidFile.delete()
        stopping = false
    }

    private fun processId(process: Process): Int {
        return try {
            val method = Process::class.java.getMethod("pid")
            (method.invoke(process) as Long).toInt()
        } catch (_: Throwable) {
            -1
        }
    }

    private fun killStale() {
        // /proc 扫描比 pid 文件可靠：Android 的 java.lang.Process 没有公开 pid()。
        val marker = store.root.absolutePath
        val self = android.os.Process.myPid()
        try {
            File("/proc").listFiles()?.forEach { dir ->
                val pid = dir.name.toIntOrNull() ?: return@forEach
                if (pid == self || pid <= 0) return@forEach
                try {
                    val cmdline = File(dir, "cmdline").readText()
                    if (cmdline.contains("libmihomo.so") && cmdline.contains(marker)) {
                        android.os.Process.killProcess(pid)
                    }
                } catch (_: Throwable) {
                    // 无权读取/进程已退出
                }
            }
        } catch (th: Throwable) {
            AppLog.e("ProxyEngine", th)
        }
        store.pidFile.delete()
    }

    private fun rotateLogIfNeeded() {
        try {
            if (!store.logFile.isFile || store.logFile.length() < 2 * 1024 * 1024) return
            val previous = File(store.logFile.parentFile, "core.log.1")
            previous.delete()
            store.logFile.renameTo(previous)
        } catch (th: Throwable) {
            AppLog.e("ProxyEngine", th)
        }
    }
}
