package com.github.avbox.osc.util

import java.util.Locale

/**
 * 语言选项。
 *
 * 与上游同名同值；[tag] 为空表示"跟随系统"。
 * 具体如何按 tag 取本地化资源由平台侧决定（Android `createConfigurationContext`，
 * 桌面换 `Res` 的 `LanguageQualifier`），因此枚举本身放共享层。
 */
enum class AppLanguage(val tag: String?) {
    System(null),
    SimplifiedChinese("zh-Hans"),
    English("en"),
    TraditionalTW("zh-Hant-TW"),
    TraditionalHK("zh-Hant-HK"),
}

/**
 * 语言选择的持久化与判定（纯 KV，无平台依赖）。
 *
 * 平台侧只需要在 [onChanged] 上挂"清本地化上下文缓存"这类副作用。
 */
object LanguageState {

    private const val KEY_LANGUAGE = "app_language"

    private val traditionalRegions = setOf("TW", "HK", "MO")

    private val delivered = setOf(
        AppLanguage.System,
        AppLanguage.SimplifiedChinese,
        AppLanguage.English,
        AppLanguage.TraditionalTW,
        AppLanguage.TraditionalHK,
    )

    @Volatile
    private var cached: AppLanguage? = null

    /** 语言变更回调；平台侧在这里失效自己的本地化资源缓存。 */
    var onChanged: () -> Unit = {}

    fun current(): AppLanguage {
        cached?.let { return it }
        return try {
            val stored = KV.get(KEY_LANGUAGE, AppLanguage.System.name)
            byName(stored).takeIf { it in delivered }?.also { cached = it } ?: AppLanguage.System
        } catch (ignored: IllegalStateException) {
            AppLanguage.System
        }
    }

    fun set(lang: AppLanguage) {
        KV.put(KEY_LANGUAGE, lang.name)
        cached = lang.takeIf { it in delivered }
        onChanged()
    }

    fun available(): List<AppLanguage> = AppLanguage.entries.filter { it in delivered }

    fun isTraditional(): Boolean {
        val tag = current().tag
        if (tag != null) return tag.startsWith("zh-Hant")
        val locale = Locale.getDefault()
        return locale.script.equals("Hant", ignoreCase = true) || locale.country in traditionalRegions
    }

    fun resolve(): Locale {
        val tag = current().tag ?: return Locale.getDefault()
        return Locale.forLanguageTag(tag)
    }

    private fun byName(name: String): AppLanguage =
        AppLanguage.entries.firstOrNull { it.name == name } ?: AppLanguage.System
}
