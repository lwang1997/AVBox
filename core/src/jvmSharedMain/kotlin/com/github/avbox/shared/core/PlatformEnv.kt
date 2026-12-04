package com.github.avbox.shared.core

import java.io.File
import java.io.InputStream

/**
 * 应用级环境（目录、版本信息、assets）的跨平台门面，替代散落的
 * `App.getInstance()` / `AppContextHolder.context()`。
 *
 * 平台侧在启动最早阶段 `install(...)`：
 * - Android：目录来自 `Context`，版本来自 `PackageManager`，assets 来自 `AssetManager`
 * - Desktop：`~/.avbox` 下的 files / cache，assets 为 null（调用方需容忍）
 *
 * 与上游 `com.github.avbox.shared.core.PlatformEnv` 同名同职责。
 */
object PlatformEnv {

    /** 只读内置资源（Android 的 `AssetManager`）。桌面端为 null。 */
    interface Assets {
        fun list(dir: String): Array<String>?
        fun open(name: String): InputStream?
    }

    interface Backend {
        val filesDir: File
        val cacheDir: File
        val externalFilesDir: File?
        val externalCacheDir: File?
        /** 外部存储根（Android 为 `Environment.getExternalStorageDirectory()`）。 */
        val externalRoot: File?
        val versionName: String
        val assets: Assets?

        /**
         * 最小屏幕宽度（dp），对应 Android 的 `Configuration.smallestScreenWidthDp`。
         *
         * 只用于"首屏默认布局选横排还是竖排"这类判断，因此允许为 0（未知 → 走横排）。
         * 桌面端按窗口宽度换算后实现。
         */
        val smallestWidthDp: Int get() = 0
    }

    @Volatile
    private var backend: Backend? = null

    fun install(b: Backend) {
        backend = b
    }

    fun isInstalled(): Boolean = backend != null

    /** 未安装实现时返回 null，调用方需自行兜底（纯解析类不依赖目录）。 */
    fun maybeBackend(): Backend? = backend

    val filesDir: File
        get() = requireBackend().filesDir

    val cacheDir: File
        get() = requireBackend().cacheDir

    val externalFilesDir: File?
        get() = backend?.externalFilesDir

    val externalCacheDir: File?
        get() = backend?.externalCacheDir

    val externalRoot: File?
        get() = backend?.externalRoot

    val assets: Assets?
        get() = backend?.assets

    val versionName: String
        get() = backend?.versionName ?: ""

    /** 最小屏宽（dp）；未安装实现时为 0。 */
    val smallestWidthDp: Int
        get() = backend?.smallestWidthDp ?: 0

    private fun requireBackend(): Backend =
        backend ?: throw IllegalStateException("PlatformEnv 未初始化，请在启动阶段安装 Backend")

    /** 确保目录存在并返回（不存在则 mkdirs）。 */
    fun ensureDir(dir: File): File {
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    /** 便捷方法：确保子目录存在并返回。 */
    fun subDir(parent: File, vararg names: String): File {
        var dir = parent
        for (n in names) dir = File(dir, n)
        return ensureDir(dir)
    }
}
