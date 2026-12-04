package com.github.avbox.osc.sourcedata.debug

import java.util.Locale

/**
 * 源体检/调试报告的脱敏工具（纯 JVM，无 Android 依赖）。
 *
 * 原先是 app 侧 SourceDebugger 的 companion 私有实现；因为体检模型下沉到 :source，
 * 这里抽成独立对象，SourceDebugger 与 SourceHealthModels 共用同一口径。
 */
object SourceRedactor {

    /** 与 SpiderDebug.SENSITIVE 同口径（大小写不敏感子串）。 */
    private val SENSITIVE = arrayOf(
        "token", "cookie", "authorization", "headers", "password",
        "secret", "oauth", "x-client-id", "x-device-id", "sign=",
    )

    private val KV_PATTERN = Regex(
        "(?i)(\"(?:token|cookie|authorization|headers|password|secret|oauth|x-client-id|x-device-id|sign)\"\\s*:\\s*)" +
            "(\"(?:[^\"\\\\]|\\\\.)*\"|[^,}\\s]+)",
    )
    private val EQ_PATTERN = Regex(
        "(?i)\\b(token|cookie|authorization|password|secret|oauth|x-client-id|x-device-id|sign)=([^&\\s\"']+)",
    )
    private val BEARER_PATTERN = Regex("(?i)(Bearer\\s+)[A-Za-z0-9._~+/=-]+")

    /** 导出/展示前二次脱敏：key=value 与 JSON 字段值统一打码，纯敏感行整行打码。 */
    @JvmStatic
    fun redact(text: String): String {
        var out = KV_PATTERN.replace(text) { m ->
            val original = m.groupValues[2]
            m.groupValues[1] + if (original.startsWith("\"")) "\"***\"" else "***"
        }
        out = EQ_PATTERN.replace(out) { m -> m.groupValues[1] + "=***" }
        out = BEARER_PATTERN.replace(out) { m -> m.groupValues[1] + "***" }
        return out.lines().joinToString("\n") { line ->
            val lower = line.lowercase(Locale.ROOT)
            if (SENSITIVE.any { lower.contains(it) } && !lower.contains("***")) {
                "*** 已隐藏敏感行 ***"
            } else {
                line
            }
        }
    }
}
