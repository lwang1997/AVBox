package com.github.avbox.osc.util

import java.util.Locale

/**
 * 当前界面语言端口。
 *
 * 语言选择本身（枚举、持久化、设置页）在 `:ui` 的 LanguageState，
 * 但 `:core` / `:source` 里的网络层（TmdbApi.searchLanguage 等）只需要一个 Locale，
 * 不应反向依赖 :ui 或 Android 的 Context。平台侧在启动时安装实现，
 * 未安装时退化为系统默认 Locale。
 */
object LocalePort {

    @Volatile
    private var resolver: (() -> Locale)? = null

    fun install(resolver: () -> Locale) {
        this.resolver = resolver
    }

    fun current(): Locale = resolver?.invoke() ?: Locale.getDefault()
}
