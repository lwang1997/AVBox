package com.github.avbox.shared.core

import java.util.Base64 as JBase64

/**
 * `android.util.Base64` 的跨平台等价实现。
 *
 * 标志位取值与 Android 一致（调用方大量使用 `DEFAULT or URL_SAFE or NO_WRAP`），语义也对齐：
 * - 未指定 `NO_WRAP` 时按 76 列插入 `\n`（`CRLF` 时用 `\r\n`），输出不超过 76 字符则不插；
 * - 解码忽略字母表之外的字符（换行/空格等），并对缺失 `=` 补齐容错；
 * - `URL_SAFE` 使用 `-_` 字母表。
 */
object Base64 {

    const val DEFAULT = 0
    const val NO_PADDING = 1
    const val NO_WRAP = 2
    const val CRLF = 4
    const val URL_SAFE = 8
    const val NO_CLOSE = 16

    private const val LINE_LENGTH = 76

    @JvmStatic
    fun encodeToString(input: ByteArray, flags: Int): String =
        String(encode(input, flags), Charsets.ISO_8859_1)

    @JvmStatic
    fun encode(input: ByteArray, flags: Int): ByteArray {
        var enc = if (flags and URL_SAFE != 0) JBase64.getUrlEncoder() else JBase64.getEncoder()
        if (flags and NO_PADDING != 0) enc = enc.withoutPadding()
        val plain = enc.encode(input)
        if (flags and NO_WRAP != 0 || plain.size <= LINE_LENGTH) return plain
        val sep = if (flags and CRLF != 0) "\r\n" else "\n"
        val sb = StringBuilder(plain.size + plain.size / LINE_LENGTH * sep.length)
        var i = 0
        while (i < plain.size) {
            if (i > 0) sb.append(sep)
            sb.append(String(plain, i, minOf(LINE_LENGTH, plain.size - i), Charsets.ISO_8859_1))
            i += LINE_LENGTH
        }
        return sb.toString().toByteArray(Charsets.ISO_8859_1)
    }

    @JvmStatic
    fun decode(str: String, flags: Int): ByteArray =
        decode(str.toByteArray(Charsets.ISO_8859_1), flags)

    @JvmStatic
    fun decode(input: ByteArray, flags: Int): ByteArray {
        val cleaned = stripNonAlphabet(input)
        val decoder = if (flags and URL_SAFE != 0) JBase64.getUrlDecoder() else JBase64.getMimeDecoder()
        return try {
            decoder.decode(cleaned)
        } catch (e: IllegalArgumentException) {
            // 容忍缺失的 '='（Android 的实现会自行补齐）
            val padded = padBase64(cleaned)
            if (padded === cleaned) throw e
            decoder.decode(padded)
        }
    }

    /** 去掉换行/空格/制表等字母表之外的字符（Android 解码器同样跳过）。 */
    private fun stripNonAlphabet(input: ByteArray): ByteArray {
        var needsStrip = false
        for (b in input) {
            if (!isBase64Char(b)) {
                needsStrip = true
                break
            }
        }
        if (!needsStrip) return input
        var len = 0
        val out = ByteArray(input.size)
        for (b in input) {
            if (isBase64Char(b)) out[len++] = b
        }
        return out.copyOf(len)
    }

    private fun isBase64Char(b: Byte): Boolean {
        val c = b.toInt() and 0xFF
        return (c >= 'A'.code && c <= 'Z'.code) ||
            (c >= 'a'.code && c <= 'z'.code) ||
            (c >= '0'.code && c <= '9'.code) ||
            c == '+'.code || c == '/'.code || c == '-'.code || c == '_'.code || c == '='.code
    }

    private fun padBase64(input: ByteArray): ByteArray {
        val rem = input.size % 4
        if (rem == 0) return input
        val pad = 4 - rem
        return input.copyOf(input.size + pad).also { out ->
            for (i in 0 until pad) out[input.size + i] = '='.code.toByte()
        }
    }
}
