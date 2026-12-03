package com.github.avbox.shared.core

import java.io.File

/**
 * `android.net.Uri` 的跨平台等价实现（只覆盖本项目用到的成员）。
 *
 * Android 的 `Uri` 是**宽松解析**的（不校验 RFC，允许空格、相对路径、`data:` 等），
 * 因此这里手写拆分而不用 `java.net.URI`（后者对非法输入直接抛异常）。
 *
 * 支持的成员：`parse` / `decode` / `encode` / `fromFile`、`scheme` / `authority` / `host` /
 * `path` / `query` / `fragment` / `lastPathSegment` / `getQueryParameter` / `buildUpon`。
 */
class Uri private constructor(private val raw: String) {

    val scheme: String?
        get() {
            val colon = raw.indexOf(':')
            if (colon <= 0) return null
            // 冒号出现在 / ? # 之后说明这是路径里的冒号，不是 scheme
            for (i in 0 until colon) {
                val c = raw[i]
                if (c == '/' || c == '?' || c == '#') return null
            }
            return raw.substring(0, colon)
        }

    private val authorityRange: IntRange?
        get() {
            val schemeLen = scheme?.length?.plus(1) ?: 0
            if (raw.length < schemeLen + 2) return null
            if (raw[schemeLen] != '/' || raw[schemeLen + 1] != '/') return null
            var end = raw.length
            for (i in schemeLen + 2 until raw.length) {
                val c = raw[i]
                if (c == '/' || c == '?' || c == '#') {
                    end = i
                    break
                }
            }
            return (schemeLen + 2) until end
        }

    val authority: String?
        get() = authorityRange?.let { raw.substring(it.first, it.last + 1) }

    /** 主机部分，已剥离 `user@` 与 `:port`。 */
    val host: String?
        get() {
            var a = authority ?: return null
            val at = a.lastIndexOf('@')
            if (at >= 0) a = a.substring(at + 1)
            // IPv6 字面量
            if (a.startsWith("[")) {
                val close = a.indexOf(']')
                return if (close > 0) a.substring(1, close) else a
            }
            val colon = a.lastIndexOf(':')
            return if (colon >= 0) a.substring(0, colon) else a
        }

    /** `user[:password]@` 部分（不含 `@`），与 Android 一致返回解码后的值。 */
    val userInfo: String?
        get() {
            val a = authority ?: return null
            val at = a.lastIndexOf('@')
            return if (at >= 0) decode(a.substring(0, at)) else null
        }

    val port: Int
        get() {
            val a = authority ?: return -1
            if (a.startsWith("[")) {
                val close = a.indexOf(']')
                if (close < 0 || close + 1 >= a.length || a[close + 1] != ':') return -1
                return a.substring(close + 2).toIntOrNull() ?: -1
            }
            val colon = a.lastIndexOf(':')
            if (colon < 0) return -1
            return a.substring(colon + 1).toIntOrNull() ?: -1
        }

    private val pathStart: Int
        get() = authorityRange?.let { it.last + 1 } ?: (scheme?.length?.plus(1) ?: 0)

    val path: String
        get() {
            val start = pathStart
            if (start > raw.length) return ""
            var end = raw.length
            for (i in start until raw.length) {
                val c = raw[i]
                if (c == '?' || c == '#') {
                    end = i
                    break
                }
            }
            return raw.substring(start, end)
        }

    /** 未解码的原始 path（与 Android `encodedPath` 一致）。 */
    val encodedPath: String
        get() = path

    val query: String?
        get() {
            val q = raw.indexOf('?')
            if (q < 0) return null
            val h = raw.indexOf('#', q)
            return if (h < 0) raw.substring(q + 1) else raw.substring(q + 1, h)
        }

    val fragment: String?
        get() {
            val h = raw.indexOf('#')
            return if (h < 0) null else raw.substring(h + 1)
        }

    val lastPathSegment: String?
        get() {
            val p = path
            if (p.isEmpty() || p == "/") return null
            val trimmed = p.trimEnd('/')
            val idx = trimmed.lastIndexOf('/')
            return decode(if (idx >= 0) trimmed.substring(idx + 1) else trimmed)
        }

    /**
     * 与 Android 一致：键不存在返回 `null`；存在但无 `=` 返回 `""`。
     * 同名参数取**第一个**。
     */
    fun getQueryParameter(key: String): String? {
        val q = query ?: return null
        for (pair in q.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            val k = if (eq < 0) pair else pair.substring(0, eq)
            if (decodeQueryComponent(k) != key) continue
            return if (eq < 0) "" else decodeQueryComponent(pair.substring(eq + 1))
        }
        return null
    }

    fun getQueryParameterNames(): Set<String> {
        val q = query ?: return emptySet()
        val out = LinkedHashSet<String>()
        for (pair in q.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            out.add(decodeQueryComponent(if (eq < 0) pair else pair.substring(0, eq)))
        }
        return out
    }

    fun buildUpon(): Builder = Builder(this)

    override fun toString(): String = raw

    override fun equals(other: Any?): Boolean = other is Uri && other.raw == raw

    override fun hashCode(): Int = raw.hashCode()

    class Builder internal constructor(base: Uri?) {
        private var scheme: String? = base?.scheme
        private var authority: String? = base?.authority
        private var path: String = base?.path ?: ""
        private var query: String? = base?.query
        private var fragment: String? = base?.fragment

        fun scheme(s: String?): Builder = apply { scheme = s }
        fun authority(a: String?): Builder = apply { authority = a }
        fun encodedAuthority(a: String?): Builder = apply { authority = a }
        fun path(p: String?): Builder = apply { path = p ?: "" }
        fun encodedPath(p: String?): Builder = apply { path = p ?: "" }
        fun query(q: String?): Builder = apply { query = q }
        fun encodedQuery(q: String?): Builder = apply { query = q }
        fun fragment(f: String?): Builder = apply { fragment = f }

        fun appendQueryParameter(key: String, value: String?): Builder = apply {
            val encodedKey = encode(key)
            val encodedValue = encode(value ?: "")
            val pair = "$encodedKey=$encodedValue"
            query = if (query.isNullOrEmpty()) pair else "$query&$pair"
        }

        fun build(): Uri {
            val sb = StringBuilder()
            scheme?.let { sb.append(it).append(':') }
            authority?.let { sb.append("//").append(it) }
            sb.append(path)
            query?.let { sb.append('?').append(it) }
            fragment?.let { sb.append('#').append(it) }
            return Uri(sb.toString())
        }
    }

    companion object {
        private val EMPTY = Uri("")

        @JvmStatic
        fun parse(uriString: String?): Uri = if (uriString == null) EMPTY else Uri(uriString)

        @JvmStatic
        fun fromFile(file: File): Uri = Uri("file://" + encodePath(file.absolutePath))

        @JvmStatic
        fun fromParts(scheme: String?, ssp: String?, fragment: String?): Uri {
            val sb = StringBuilder()
            scheme?.let { sb.append(it).append(':') }
            ssp?.let { sb.append(it) }
            fragment?.let { sb.append('#').append(it) }
            return Uri(sb.toString())
        }

        @JvmStatic
        fun withAppendedPath(baseUri: Uri, pathSegment: String): Uri =
            Uri(baseUri.toString().trimEnd('/') + "/" + encodePath(pathSegment))

        /** 与 `Uri.encode` 一致：保留字母数字与 `_-!.~'()*`，其余按 UTF-8 百分号编码。 */
        @JvmStatic
        fun encode(s: String?): String = s?.let { encode(it, null) } ?: ""

        @JvmStatic
        fun encode(s: String?, allow: String?): String {
            if (s == null) return ""
            val sb = StringBuilder(s.length)
            for (ch in s) {
                if (isAllowed(ch, allow)) {
                    sb.append(ch)
                } else {
                    val bytes = ch.toString().toByteArray(Charsets.UTF_8)
                    for (b in bytes) {
                        sb.append('%')
                        sb.append(HEX[(b.toInt() shr 4) and 0xF])
                        sb.append(HEX[b.toInt() and 0xF])
                    }
                }
            }
            return sb.toString()
        }

        /** path 编码：额外保留 `/`。 */
        private fun encodePath(s: String): String {
            val sb = StringBuilder(s.length)
            for (ch in s) {
                if (ch == '/' || isAllowed(ch, null)) sb.append(ch)
                else {
                    for (b in ch.toString().toByteArray(Charsets.UTF_8)) {
                        sb.append('%').append(HEX[(b.toInt() shr 4) and 0xF]).append(HEX[b.toInt() and 0xF])
                    }
                }
            }
            return sb.toString()
        }

        /**
         * 与 `Uri.decode` 一致：只解 `%XX`，**不**把 `+` 当空格（那是 `URLDecoder` 的行为）。
         * 查询参数场景另有 `decodeQueryComponent`（Android 内部 `convertPlus=true`）。
         */
        @JvmStatic
        fun decode(s: String?): String = decode(s, convertPlus = false)

        @JvmStatic
        fun decodeQueryComponent(s: String?): String = decode(s, convertPlus = true)

        private fun decode(s: String?, convertPlus: Boolean): String {
            if (s == null) return ""
            if (s.indexOf('%') < 0 && (!convertPlus || s.indexOf('+') < 0)) return s
            val out = java.io.ByteArrayOutputStream(s.length)
            var i = 0
            while (i < s.length) {
                val c = s[i]
                when {
                    c == '%' && i + 2 < s.length -> {
                        val hi = Character.digit(s[i + 1], 16)
                        val lo = Character.digit(s[i + 2], 16)
                        if (hi < 0 || lo < 0) {
                            throw IllegalArgumentException("Invalid % sequence at $i: ${s.substring(i)}")
                        }
                        out.write((hi shl 4) + lo)
                        i += 3
                    }
                    c == '+' && convertPlus -> {
                        out.write(' '.code)
                        i++
                    }
                    else -> {
                        val start = i
                        // 连续的非转义字符一次性写入，避免逐字符拆 UTF-8
                        while (i < s.length && s[i] != '%' && !(convertPlus && s[i] == '+')) i++
                        out.write(s.substring(start, i).toByteArray(Charsets.UTF_8))
                    }
                }
            }
            return String(out.toByteArray(), Charsets.UTF_8)
        }

        private val HEX = "0123456789ABCDEF".toCharArray()

        private fun isAllowed(ch: Char, allow: String?): Boolean {
            if (allow != null && allow.indexOf(ch) >= 0) return true
            return (ch in 'A'..'Z') || (ch in 'a'..'z') || (ch in '0'..'9') ||
                ch == '_' || ch == '-' || ch == '!' || ch == '.' || ch == '~' ||
                ch == '\'' || ch == '(' || ch == ')' || ch == '*'
        }
    }
}
