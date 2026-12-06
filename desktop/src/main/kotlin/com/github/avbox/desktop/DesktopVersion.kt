package com.github.avbox.desktop

/**
 * 桌面端版本号。
 *
 * jpackage 会把 `--app-version` 写进 AVBox.cfg 的 `-Djpackage.app-version=...`，
 * 打包产物直接读系统属性即可与 gradle 的 `desktopVersion` 保持一致；
 * `gradlew :desktop:run` 等未打包场景回退到当前默认值。
 */
object DesktopVersion {
    val current: String =
        System.getProperty("jpackage.app-version")?.takeIf { it.isNotBlank() } ?: "1.4.5"
}
