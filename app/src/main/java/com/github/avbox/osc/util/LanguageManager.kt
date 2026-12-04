package com.github.avbox.osc.util

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/**
 * Android 侧的语言资源包装。
 *
 * 语言选择本身（枚举、持久化、判定）已下沉到 `:ui` 的 [LanguageState]；
 * 这里只保留需要 `Context` 的部分：按语言创建包装过的 `Context`。
 */
object LanguageManager {

    @Volatile
    private var localizedCache: Context? = null

    init {
        // 语言在共享层被改写时（设置页直接改 LanguageState），这里的缓存必须失效。
        LanguageState.onChanged = { localizedCache = null }
    }

    fun current(): AppLanguage = LanguageState.current()

    fun isTraditional(): Boolean = LanguageState.isTraditional()

    fun set(lang: AppLanguage) {
        LanguageState.set(lang)
        localizedCache = null
    }

    fun available(): List<AppLanguage> = LanguageState.available()

    fun resolve(): Locale = LanguageState.resolve()

    fun localized(base: Context): Context {
        localizedCache?.let { return it }
        return wrap(base).also { localizedCache = it }
    }

    fun wrap(base: Context): Context {
        val tag = current().tag ?: return base
        val config = Configuration(base.resources.configuration)
        config.setLocale(Locale.forLanguageTag(tag))
        return base.createConfigurationContext(config)
    }
}
