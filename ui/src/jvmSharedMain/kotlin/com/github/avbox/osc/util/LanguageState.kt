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

    /**
     * 「跟随系统」档的 locale 来源。平台侧（App.attachBaseContext）安装为
     * Activity 基础 Context 的 `Configuration.locales[0]`——它不随进程默认
     * LocaleList 被第三方（WebView 初始化等）运行中改写而漂移。
     * 未安装时退化为 [Locale.getDefault]（桌面端）。
     */
    @Volatile
    var systemLocaleSource: () -> Locale = { Locale.getDefault() }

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
        val locale = sanitizedSystemLocale()
        return locale.script.equals("Hant", ignoreCase = true) || locale.country in traditionalRegions
    }

    fun resolve(): Locale {
        val tag = current().tag ?: return sanitizedSystemLocale()
        return Locale.forLanguageTag(tag)
    }

    /**
     * 「跟随系统」档的消毒 locale。
     *
     * 进程默认 Locale 可能被第三方（WebView/Chromium 初始化等）在运行中改写（script 丢失或变化），
     * 而 CMP 资源解析对 zh 语言做 script 分层（b+zh+Hant / values-zh / default），
     * script 不确定会导致简体设备漂移到繁体层。这里对 zh 显式推导 script：
     * region ∈ {TW,HK,MO} → Hant，否则 Hans。非 zh 语言原样返回。
     */
    private fun sanitizedSystemLocale(): Locale {
        val locale = systemLocaleSource()
        if (!locale.language.equals("zh", ignoreCase = true)) return locale
        if (locale.script.isNotEmpty()) return locale
        val script = when (locale.country.uppercase(Locale.ROOT)) {
            "TW", "HK", "MO" -> "Hant"
            else -> "Hans"
        }
        val builder = Locale.Builder().setLanguage("zh").setScript(script)
        if (locale.country.isNotEmpty()) builder.setRegion(locale.country)
        return builder.build()
    }

    private fun byName(name: String): AppLanguage =
        AppLanguage.entries.firstOrNull { it.name == name } ?: AppLanguage.System
}
