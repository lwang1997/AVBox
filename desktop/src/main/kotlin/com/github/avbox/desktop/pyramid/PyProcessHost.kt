package com.github.avbox.desktop.pyramid

import com.github.avbox.osc.util.AppLog
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.PrintWriter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * 桌面端 CPython 子进程宿主：`python adapter.py <插件目录>`，
 * stdin/stdout 走行 JSON 协议（与上游桌面版同思路）。
 *
 * 请求：`{"id":1,"method":"homeContent","args":[true]}`
 * 响应：`{"id":1,"result":{...}}` / `{"id":1,"error":"..."}` / `{"event":"log","message":"..."}`
 *
 * 启动失败（无 python / 脚本缺失）时 `isAlive()` 为 false，调用方走降级路径。
 */
class PyProcessHost(
    private val pythonPath: String,
    private val adapterPath: String,
    private val pluginDir: String,
) {

    private var process: Process? = null
    private var writer: PrintWriter? = null
    private val pending = ConcurrentHashMap<Long, PendingCall>()
    private val nextId = AtomicLong(1)
    private val sendMutex = Mutex()
    private var readerThread: Thread? = null

    private class PendingCall {
        @Volatile
        var result: String? = null

        @Volatile
        var error: String? = null
    }

    val isAlive: Boolean
        get() = process?.isAlive == true

    fun start(): Boolean {
        if (isAlive) return true
        val adapter = File(adapterPath)
        if (!adapter.exists()) {
            AppLog.e("py adapter missing: " + adapterPath)
            return false
        }
        return try {
            val proc = ProcessBuilder(pythonPath, adapter.absolutePath, pluginDir)
                .redirectErrorStream(false)
                .start()
            process = proc
            writer = PrintWriter(proc.outputStream, true)
            thread(name = "py-host-reader", isDaemon = true) { readLoop(proc) }
            AppLog.i("py host started plugin=" + pluginDir)
            true
        } catch (t: Throwable) {
            AppLog.e("py host start failed: " + t.message)
            false
        }
    }

    /**
     * 调用远端方法并阻塞等待结果（返回原始 JSON 字符串，由调用方解析）。
     * 失败返回 null（超时/进程退出/远端报错）。
     */
    fun call(method: String, vararg args: Any?, timeoutMs: Long = 30_000): String? {
        val proc = process ?: return null
        if (!proc.isAlive) return null
        val id = nextId.getAndIncrement()
        val entry = PendingCall()
        pending[id] = entry
        val payload = buildString {
            append("{\"id\":").append(id)
            append(",\"method\":\"").append(escape(method))
            append("\",\"args\":[")
            args.forEachIndexed { index, arg ->
                if (index > 0) append(',')
                append(arg?.let { jsonValue(it) } ?: "null")
            }
            append("]}")
        }
        return try {
            kotlinx.coroutines.runBlocking {
                sendMutex.withLock { writer?.println(payload) }
            }
            val deadline = System.currentTimeMillis() + timeoutMs
            while (entry.result == null && entry.error == null) {
                if (System.currentTimeMillis() > deadline) {
                    AppLog.e("py call timeout: " + method)
                    return null
                }
                if (!proc.isAlive) return null
                Thread.sleep(20)
            }
            entry.error?.let {
                AppLog.e("py call error: " + method + " -> " + it)
                null
            } ?: entry.result
        } finally {
            pending.remove(id)
        }
    }

    fun stop() {
        process?.destroy()
        process = null
        writer = null
        pending.clear()
    }

    // ------------------------------------------------------------------

    private fun readLoop(proc: Process) {
        try {
            val reader = BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8))
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) continue
                handleLine(line)
            }
        } catch (_: Throwable) {
            // 进程退出
        }
        AppLog.i("py host exited")
        pending.values.forEach { it.error = "process exited" }
    }

    private fun handleLine(line: String) {
        val json = runCatching { com.google.gson.JsonParser.parseString(line).asJsonObject }.getOrNull() ?: return
        val event = json.get("event")?.takeIf { it.isJsonPrimitive }?.asString
        if (event != null) {
            AppLog.i("py: " + (json.get("message")?.asString ?: line))
            return
        }
        val id = json.get("id")?.takeIf { it.isJsonPrimitive }?.asLong ?: return
        val entry = pending[id] ?: return
        val error = json.get("error")?.takeIf { it.isJsonPrimitive }?.asString
        if (error != null) {
            entry.error = error
        } else {
            entry.result = json.get("result")?.toString()
        }
    }

    private fun jsonValue(value: Any): String = when (value) {
        is String -> "\"" + escape(value) + "\""
        is Number, is Boolean -> value.toString()
        else -> "\"" + escape(value.toString()) + "\""
    }

    private fun escape(raw: String): String =
        raw.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r")
}
