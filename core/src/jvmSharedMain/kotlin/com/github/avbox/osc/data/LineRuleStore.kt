package com.github.avbox.osc.data

import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

/**
 * 单条线路的展示规则。
 *
 * 身份一律用源返回的 flag；[displayName] 只影响展示，调源仍传原始 flag。
 */
data class LineRule(
    val displayName: String? = null,
    val hidden: Boolean = false,
    val order: Int = 0,
    val isDefault: Boolean = false,
)

object LineRuleStore {

    private val gson = Gson()

    private val type = object : TypeToken<Map<String, Map<String, LineRule>>>() {}.type

    fun rulesFor(sourceKey: String?): Map<String, LineRule> {
        if (sourceKey.isNullOrEmpty()) return emptyMap()
        return read()[sourceKey].orEmpty()
    }

    fun save(sourceKey: String?, rules: Map<String, LineRule>) {
        if (sourceKey.isNullOrEmpty()) return
        val all = read().toMutableMap()
        if (rules.isEmpty()) all.remove(sourceKey) else all[sourceKey] = rules
        write(all)
    }

    fun clear(sourceKey: String?) {
        if (sourceKey.isNullOrEmpty()) return
        val all = read().toMutableMap()
        if (all.remove(sourceKey) != null) write(all)
    }

    private fun read(): Map<String, Map<String, LineRule>> = runCatching {
        val json = KV.get(KVKeys.LINE_RULES, "")
        if (json.isEmpty()) emptyMap() else gson.fromJson<Map<String, Map<String, LineRule>>>(json, type)
    }.getOrDefault(emptyMap())

    private fun write(all: Map<String, Map<String, LineRule>>) {
        KV.put(KVKeys.LINE_RULES, gson.toJson(all, type))
    }
}

object LineRules {

    /** 过滤隐藏线路，按 order 稳定排序（同 order 保留源顺序）。 */
    fun orderedFlags(
        flags: List<String>,
        rules: Map<String, LineRule>,
        includeHidden: Boolean = false,
    ): List<String> = flags.withIndex()
        .filter { includeHidden || rules[it.value]?.hidden != true }
        .sortedWith(compareBy({ rules[it.value]?.order ?: Int.MAX_VALUE }, { it.index }))
        .map { it.value }

    /** 优先历史线路，其次默认线路，最后第一条可见线路。 */
    fun resolveSelection(
        flags: List<String>,
        rules: Map<String, LineRule>,
        preferred: String?,
    ): String? {
        val visible = orderedFlags(flags, rules)
        if (visible.isEmpty()) return null
        if (preferred != null && preferred in visible) return preferred
        return visible.firstOrNull { rules[it]?.isDefault == true } ?: visible.first()
    }

    /** 展示名：自定义名优先，否则退回原始 flag。 */
    fun displayName(flag: String, rules: Map<String, LineRule>): String =
        rules[flag]?.displayName?.takeIf { it.isNotBlank() } ?: flag
}
