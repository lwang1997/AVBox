package com.github.avbox.osc.util

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.File
import java.util.Properties

/**
 * KV 的持久化后端。
 *
 * Android 侧由 MMKV 实现；桌面端用 [JsonFileStore]；单测用 [MemoryKeyValueStore]。
 * 只处理「字符串到字符串」，类型编解码由 [com.github.avbox.osc.util.kv.KVCodec] 负责。
 */
interface KeyValueStore {

    fun getRaw(key: String): String?

    fun putRaw(key: String, value: String)

    fun remove(key: String)

    fun contains(key: String): Boolean

    fun allKeys(): List<String>
}

/**
 * JSON 文件实现：整个 KV 存在一个文件里，写入后立即落盘（先写临时文件再改名）。
 *
 * 适合桌面端的配置量级（keys 数量在千级以内）；不适合高频大写入。
 */
class JsonFileStore(
    private val directory: File,
    private val fileName: String = "kv.json",
) : KeyValueStore {

    private val file = File(directory, fileName)
    private val gson = Gson()
    private val data = LinkedHashMap<String, String>()
    private val lock = Any()

    init {
        try {
            if (!directory.exists()) directory.mkdirs()
        } catch (ignored: Throwable) {
        }
        load()
    }

    private fun load() {
        if (!file.isFile) return
        try {
            val type = object : TypeToken<LinkedHashMap<String, String>>() {}.type
            val parsed: LinkedHashMap<String, String>? =
                gson.fromJson(file.readText(Charsets.UTF_8), type)
            if (parsed != null) {
                synchronized(lock) { data.putAll(parsed) }
            }
        } catch (ignored: Throwable) {
        }
    }

    private fun flush() {
        try {
            if (!directory.exists()) directory.mkdirs()
            val tmp = File(directory, "$fileName.tmp")
            tmp.writeText(gson.toJson(data), Charsets.UTF_8)
            if (file.exists() && !file.delete()) return
            tmp.renameTo(file)
        } catch (ignored: Throwable) {
        }
    }

    override fun getRaw(key: String): String? = synchronized(lock) { data[key] }

    override fun putRaw(key: String, value: String) {
        synchronized(lock) {
            data[key] = value
            flush()
        }
    }

    override fun remove(key: String) {
        synchronized(lock) {
            if (data.remove(key) != null) flush()
        }
    }

    override fun contains(key: String): Boolean = synchronized(lock) { data.containsKey(key) }

    override fun allKeys(): List<String> = synchronized(lock) { data.keys.toList() }
}

/**
 * `java.util.Properties` 实现，与上游桌面版的 `~/.avbox/kv.properties` 完全同构
 * （头部注释、key=value、中文按 ISO-8859-1 + \\uXXXX 转义）。
 *
 * 采用它的目的不是"又一个后端"，而是让两端配置可以互相搬迁：
 * 上游桌面版写下的 `api_url`、`desktop_*`、`cache_*` 能被这里直接读出。
 */
class PropertiesFileStore(
    private val directory: File,
    private val fileName: String = "kv.properties",
) : KeyValueStore {

    private val file = File(directory, fileName)
    private val props = Properties()
    private val lock = Any()

    init {
        try {
            if (!directory.exists()) directory.mkdirs()
        } catch (ignored: Throwable) {
        }
        load()
    }

    private fun load() {
        if (!file.isFile) return
        try {
            file.inputStream().use { props.load(it) }
        } catch (ignored: Throwable) {
        }
    }

    private fun flush() {
        try {
            if (!directory.exists()) directory.mkdirs()
            val tmp = File(directory, "$fileName.tmp")
            // 用标准 Properties.store：上游的 kv.properties 就是它写出来的
            // （value 内的 ':' 会转义成 '\:'，头部带时间戳注释）
            tmp.outputStream().use { out -> props.store(out, HEADER) }
            if (file.exists() && !file.delete()) return
            tmp.renameTo(file)
        } catch (ignored: Throwable) {
        }
    }

    override fun getRaw(key: String): String? = synchronized(lock) { props.getProperty(key) }

    override fun putRaw(key: String, value: String) {
        synchronized(lock) {
            props.setProperty(key, value)
            flush()
        }
    }

    override fun remove(key: String) {
        synchronized(lock) {
            if (props.remove(key) != null) flush()
        }
    }

    override fun contains(key: String): Boolean = synchronized(lock) { props.containsKey(key) }

    override fun allKeys(): List<String> = synchronized(lock) { props.stringPropertyNames().toList() }

    private companion object {
        const val HEADER = "AVBox desktop kv"
    }
}

/** 进程内实现，供单测与「无落盘需求」的临时场景使用。 */
class MemoryKeyValueStore : KeyValueStore {

    private val data = LinkedHashMap<String, String>()

    override fun getRaw(key: String): String? = synchronized(data) { data[key] }

    override fun putRaw(key: String, value: String) {
        synchronized(data) { data[key] = value }
    }

    override fun remove(key: String) {
        synchronized(data) { data.remove(key) }
    }

    override fun contains(key: String): Boolean = synchronized(data) { data.containsKey(key) }

    override fun allKeys(): List<String> = synchronized(data) { data.keys.toList() }
}
