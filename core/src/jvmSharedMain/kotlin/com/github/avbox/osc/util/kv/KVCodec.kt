package com.github.avbox.osc.util.kv

import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.KeyValueStore
import com.github.avbox.osc.util.kvcodec.KVDecoder
import com.github.avbox.osc.util.kvcodec.KVLog

/**
 * 纯 JVM 版 KV 编解码门面。
 *
 * 与 `:app` 侧共用 [KVDecoder] + [KVKeySpec]，因此类型推断、数字收敛、集合反序列化
 * 的行为与 Android 端一致。差异只在「落盘形态」：
 *
 * - Android（MMKV）把非字符串值写成 `\u0001json:{...}`，带内部前缀；
 * - 上游桌面版（kv.properties）直接写 `{...}`，没有前缀。
 *
 * 这里统一按**无前缀**写入（[encode] 去掉前缀），读取时按需补回（[normalize]），
 * 于是同一份 `kv.properties` 在两端都能读。
 */
object KVCodec {

    private const val JSON_PREFIX = "\u0001json:"
    private val NUMBER_LIKE = Regex("""^-?\d+(\.\d+)?([eE][-+]?\d+)?$""")

    private val SPEC = KVKeySpec()
    private val DECODER = KVDecoder()

    init {
        KVLog.setSink(AppLog::e)
        DECODER.setRegistry(SPEC)
        AppLog.i("echo-kv type-registry keys=" + KVKeySpec.registeredCount())
    }

    @JvmStatic
    fun encode(value: Any): String {
        val raw = DECODER.encode(value)
        return if (raw.startsWith(JSON_PREFIX)) raw.substring(JSON_PREFIX.length) else raw
    }

    @JvmStatic
    fun <T> decode(key: String, store: KeyValueStore, defaultValue: T?): T? {
        if (!store.contains(key)) return defaultValue
        val raw = store.getRaw(key)
        if (raw == null) return defaultValue
        val decoder = if (defaultValue == null) DECODER.quiet() else DECODER
        val parsed = decoder.decode(key, normalize(key, decoder, raw, defaultValue), defaultValue)
        return parsed ?: defaultValue
    }

    /**
     * 把「无前缀的落盘值」还原成 decoder 认识的形态。
     *
     * 字符串值保持原样；容器/数字/布尔补回 `\u0001json:` 前缀。
     * 判断顺序很关键：先看调用方期望的类型，再看 key 注册表，最后才猜形状。
     */
    private fun normalize(key: String, decoder: KVDecoder, raw: String, defaultValue: Any?): String {
        if (raw.startsWith(JSON_PREFIX)) return raw
        if (defaultValue is String) return raw
        if (defaultValue == null && decoder.resolveType(key, null) == String::class.java) return raw

        val head = raw.firstOrNull { !it.isWhitespace() }
        if (head == '{' || head == '[') return JSON_PREFIX + raw
        if (raw == "true" || raw == "false") return JSON_PREFIX + raw
        if (NUMBER_LIKE.matches(raw)) return JSON_PREFIX + raw
        return raw
    }
}
