package com.github.avbox.shared.core

/**
 * `android.text.TextUtils` 的跨平台等价实现。
 *
 * 只覆盖本项目实际用到的成员（isEmpty / isNotEmpty / equals / join / split），
 * 语义逐条对齐 Android 实现，便于把 `import android.text.TextUtils` 机械替换为本类。
 */
object TextUtils {

    @JvmStatic
    fun isEmpty(str: CharSequence?): Boolean = str == null || str.isEmpty()

    @JvmStatic
    fun isNotEmpty(str: CharSequence?): Boolean = !isEmpty(str)

    /**
     * 与 `TextUtils.equals` 一致：null 与空串**不**相等，比较按字符内容。
     */
    @JvmStatic
    fun equals(a: CharSequence?, b: CharSequence?): Boolean {
        if (a === b) return true
        if (a == null || b == null) return false
        val n = a.length
        if (n != b.length) return false
        if (a is String && b is String) return a == b
        for (i in 0 until n) {
            if (a[i] != b[i]) return false
        }
        return true
    }

    /** 与 `TextUtils.join` 一致：null 元素写成 "null"。 */
    @JvmStatic
    fun join(delimiter: CharSequence, tokens: Iterable<*>?): String {
        if (tokens == null) return ""
        val sb = StringBuilder()
        var first = true
        for (token in tokens) {
            if (!first) sb.append(delimiter)
            sb.append(token)
            first = false
        }
        return sb.toString()
    }

    @JvmStatic
    fun join(delimiter: CharSequence, tokens: Array<*>?): String {
        if (tokens == null) return ""
        val sb = StringBuilder()
        for (i in tokens.indices) {
            if (i > 0) sb.append(delimiter)
            sb.append(tokens[i])
        }
        return sb.toString()
    }

    /**
     * 与 `TextUtils.split` 一致：`text.length == 0` 返回空数组，否则 `split(expr, -1)`（**保留尾部空串**）。
     */
    @JvmStatic
    fun split(text: String?, expression: String?): Array<String> {
        if (text == null || text.isEmpty()) return emptyArray()
        if (expression.isNullOrEmpty()) return arrayOf(text)
        return java.util.regex.Pattern.compile(expression).split(text, -1)
    }
}
