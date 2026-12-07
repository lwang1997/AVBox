package com.github.avbox.osc.player.mpv

import android.content.Context
import com.github.avbox.osc.util.AppLog
import java.io.File

/**
 * 系统 CA 合并包。
 *
 * libmpv 的 curl 后端用的是编译期内置 CA，遇到国内 CDN 的证书链会直接
 * `TLS certificate verification failed` → 源打不开（Exo/OkHttp 走系统 CA 所以正常）。
 * 这里把系统 CA 目录里的 PEM 拼成单文件，通过 `--tls-ca-file` 喂给 libmpv。
 *
 * 只生成一次，落在 filesDir（掉电重启不重做）。
 */
internal object MpvCaBundle {

    private const val FILE_NAME = "system-cacerts.pem"

    private val SOURCE_DIRS = listOf(
        "/system/etc/security/cacerts",
        "/apex/com.android.conscrypt/cacerts",
    )

    fun ensure(context: Context): String? {
        val target = File(File(context.filesDir, "mpv"), FILE_NAME)
        if (target.exists() && target.length() > 0L) return target.absolutePath
        return runCatching { build(context, target) }
            .onFailure { AppLog.e("echo-mpv-ca-fail ${it.javaClass.simpleName}:${it.message}") }
            .getOrNull()
    }

    private fun build(context: Context, target: File): String? {
        val sb = StringBuilder()
        var count = 0
        for (dir in SOURCE_DIRS) {
            val files = File(dir).listFiles() ?: continue
            for (file in files) {
                if (!file.isFile) continue
                val text = runCatching { file.readText() }.getOrNull() ?: continue
                if (!text.contains("BEGIN CERTIFICATE")) continue
                sb.append(text.trimEnd()).append('\n')
                count++
            }
        }
        if (count == 0) {
            AppLog.e("echo-mpv-ca-empty")
            return null
        }
        target.parentFile?.mkdirs()
        target.writeText(sb.toString())
        AppLog.i("echo-mpv-ca-built certs=$count path=${target.absolutePath}")
        return target.absolutePath
    }
}
