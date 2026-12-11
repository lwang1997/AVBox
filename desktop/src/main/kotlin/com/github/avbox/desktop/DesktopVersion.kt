package com.github.avbox.desktop

/**
 * 桌面端版本号。
 *
 * 三个来源，按优先级：
 * 1. `jpackage.app-version` 系统属性 —— 打包产物 AVBox.cfg 里由 jpackage 写入，装完就是包版本；
 * 2. classpath 的 `avbox-version.properties` —— 构建时由 `gradle.properties` 的
 *    `desktopVersion` 展开，`gradlew :desktop:run` 这类未打包场景走这里；
 * 3. 兜底常量（理论上到不了）。
 *
 * 版本号只在 `gradle.properties` 维护一份，更新器与「关于」页都读这个值。
 */
object DesktopVersion {
    private const val FALLBACK = "1.4.6"

    val current: String by lazy {
        System.getProperty("jpackage.app-version")
            ?.takeIf { it.isNotBlank() }
            ?: fromResource()
            ?: FALLBACK
    }

    private fun fromResource(): String? = runCatching {
        DesktopVersion::class.java.getResourceAsStream("/avbox-version.properties")
            ?.use { stream ->
                java.util.Properties().apply { load(stream) }.getProperty("version")
            }
            ?.trim()
            ?.takeIf { it.isNotBlank() && !it.contains("\${") }
    }.getOrNull()
}
