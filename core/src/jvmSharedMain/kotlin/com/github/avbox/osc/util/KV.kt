package com.github.avbox.osc.util

import com.github.avbox.osc.util.kv.KVCodec

/**
 * 键值门面（纯 JVM 版）。
 *
 * Android 端由 MMKV 支撑，桌面端由 [JsonFileStore] 支撑；两端通过 [install] 注入后端，
 * 业务代码只依赖本对象，因此 `data` / `api` 这类逻辑可以从 `:app` 原样搬进 `:core`。
 *
 * 值与 `:app` 侧走同一套 [KVCodec]/[KVKeySpec]，落盘字符串格式一致。
 */
object KV {

    @Volatile
    private var store: KeyValueStore? = null

    /** 注入存储后端；重复调用会替换（便于测试）。 */
    fun install(store: KeyValueStore) {
        this.store = store
    }

    /**
     * 读计数钩子。Android 侧接 `Probe.countKvCall`（帧级性能统计用），桌面端不装。
     *
     * 原先这段计数写死在 `:app` 的 `KV.getInternal` 里；门面合并到 `:core` 后改用钩子，
     * 避免 `:core` 反向依赖 app 的调试设施。
     */
    @Volatile
    var onGet: (() -> Unit)? = null

    /** 解除绑定，主要用于测试清理。 */
    fun uninstall() {
        this.store = null
    }

    @JvmStatic
    fun <T> put(key: String, value: T?): Boolean {
        val instance = requireStore()
        if (value == null) {
            instance.remove(key)
            return true
        }
        val encoded: String
        try {
            encoded = KVCodec.encode(value)
        } catch (e: Throwable) {
            AppLog.e("echo-kv encode-failed key=" + key + " valueType=" + value.javaClass.name + " " + e.message)
            return false
        }
        return try {
            instance.putRaw(key, encoded)
            true
        } catch (e: Throwable) {
            AppLog.e("echo-kv put-failed key=" + key + " valueType=" + value.javaClass.name)
            false
        }
    }

    @JvmStatic
    fun <T> get(key: String): T? {
        return getInternal(key, null)
    }

    @JvmStatic
    fun <T> get(key: String, defaultValue: T?): T {
        @Suppress("UNCHECKED_CAST")
        return getInternal(key, defaultValue) as T
    }

    private fun <T> getInternal(key: String, defaultValue: T?): T? {
        onGet?.invoke()
        return KVCodec.decode(key, requireStore(), defaultValue)
    }

    @JvmStatic
    fun contains(key: String): Boolean {
        return requireStore().contains(key)
    }

    @JvmStatic
    fun delete(key: String) {
        requireStore().remove(key)
    }

    @JvmStatic
    fun keys(prefix: String): List<String> {
        val matched = ArrayList<String>()
        for (key in requireStore().allKeys()) {
            if (key.startsWith(prefix)) matched.add(key)
        }
        return matched
    }

    /** 读取未经解码的原始字符串，供跨设备同步无损搬运键值。 */
    @JvmStatic
    fun rawGet(key: String): String? = requireStore().getRaw(key)

    /** 写入未经编码的原始字符串，必须与 [rawGet] 成对使用。 */
    @JvmStatic
    fun rawPut(key: String, raw: String) {
        requireStore().putRaw(key, raw)
    }

    private fun requireStore(): KeyValueStore {
        val instance = store
        if (instance == null) throw IllegalStateException("KV 未初始化：请先调用 KV.install(...)")
        return instance
    }
}
