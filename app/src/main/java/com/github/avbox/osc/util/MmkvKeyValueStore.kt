package com.github.avbox.osc.util

import android.content.Context

import com.tencent.mmkv.MMKV

/**
 * [KeyValueStore] 的 MMKV 实现 —— Android 端唯一的 KV 后端。
 *
 * 合并前 `KV` 对象内部直接用 MMKV，没有抽象层；T1 把 `KV` 收进 `:core` 后，
 * 这里只负责"字符串进、字符串出"，类型编解码仍由 `KVCodec` 负责，落盘格式不变。
 */
class MmkvKeyValueStore(
    context: Context,
    private val mmapId: String = MMAP_ID,
) : KeyValueStore {

    private val store: MMKV

    init {
        val appContext = context.applicationContext ?: context
        MMKV.initialize(appContext)
        store = MMKV.mmkvWithID(mmapId, MMKV.SINGLE_PROCESS_MODE)
    }

    override fun getRaw(key: String): String? = store.decodeString(key)

    override fun putRaw(key: String, value: String) {
        // 原来 KV.put 依赖 MMKV.encode 的布尔返回值来判定失败并打日志；
        // [com.github.avbox.osc.util.KV] 现在按"抛异常=失败"处理，这里把 false 转成异常即可。
        if (!store.encode(key, value)) {
            throw IllegalStateException("MMKV encode failed: " + key)
        }
    }

    override fun remove(key: String) {
        store.removeValueForKey(key)
    }

    override fun contains(key: String): Boolean = store.containsKey(key)

    override fun allKeys(): List<String> {
        val all = store.allKeys() ?: return emptyList()
        return all.filterNotNull()
    }

    private companion object {
        const val MMAP_ID = "avbox_kv"
    }
}
