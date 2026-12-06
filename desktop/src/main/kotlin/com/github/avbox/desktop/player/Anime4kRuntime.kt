package com.github.avbox.desktop.player

import com.github.avbox.osc.player.effect.anime4k.ANIME4K_CLAMP_HIGHLIGHTS
import com.github.avbox.osc.player.effect.anime4k.ANIME4K_DEBLUR_DOG
import com.github.avbox.osc.player.effect.anime4k.Anime4kMode
import com.github.avbox.osc.player.effect.anime4k.Anime4kSettings
import com.github.avbox.osc.player.effect.anime4k.Anime4kStatus
import com.github.avbox.osc.player.effect.anime4k.Anime4kTier
import com.github.avbox.osc.util.AppLog
import java.io.File

/**
 * 桌面端 Anime4K：把与手机端共用的 mpv user shader 交给 `glsl-shaders`。
 *
 * 着色器在构建期从 `app/src/main/assets/Anime4K` 拷进 desktop resources，
 * 运行时首次启用时解压到 `~/.avbox/anime4k`，再用绝对路径列表喂给 mpv。
 * 链序与上游 Anime4K mpv 用法一致：Clamp_Highlights → Restore → Deblur → Upscale。
 *
 * 只有 GPU 渲染（OpenGL render API）才支持用户着色器；软件渲染下自动关闭。
 */
object Anime4kRuntime {

    private const val TAG = "Anime4kDesktop"

    /** 链里可能用到的全部着色器（覆盖所有档位/模式，避免运行时缺文件）。 */
    private val REQUIRED: List<String> by lazy {
        val names = LinkedHashSet<String>()
        names += ANIME4K_CLAMP_HIGHLIGHTS
        names += ANIME4K_DEBLUR_DOG
        Anime4kMode.entries.forEach { mode ->
            Anime4kTier.entries.forEach { tier -> names += tier.assetsFor(mode) }
        }
        names.toList()
    }

    @Volatile
    private var assetDir: File? = null

    /** 按当前设置启用/关闭着色器链；[active] 由播放页按会话开关与自动策略决定。 */
    fun apply(player: DesktopMpvPlayer, active: Boolean) {
        if (!player.gpuRenderActive) {
            player.setGlslShaders("")
            Anime4kStatus.onChainResolved(tierActive = false, autoActive = false)
            return
        }
        if (!active) {
            player.setGlslShaders("")
            Anime4kStatus.onChainResolved(tierActive = false, autoActive = false)
            return
        }
        val tier = Anime4kTier.current()
        val mode = Anime4kMode.current()
        val deblur = Anime4kSettings.effectiveDeblur(mode)
        val names = buildList {
            add(ANIME4K_CLAMP_HIGHLIGHTS)
            tier.restore(mode)?.let(::add)
            if (deblur) add(ANIME4K_DEBLUR_DOG)
            tier.upscale(mode)?.let(::add)
        }
        val dir = ensureAssets()
        if (dir == null) {
            player.setGlslShaders("")
            Anime4kStatus.onBuildFailed()
            Anime4kStatus.onChainResolved(tierActive = false, autoActive = false)
            return
        }
        val missing = names.filterNot { File(dir, it).isFile }
        if (missing.isNotEmpty()) {
            AppLog.e(TAG, "missing shader assets: " + missing.joinToString())
            player.setGlslShaders("")
            Anime4kStatus.onBuildFailed()
            Anime4kStatus.onChainResolved(tierActive = false, autoActive = false)
            return
        }
        val paths = names.joinToString(File.pathSeparator) { File(dir, it).absolutePath }
        player.setGlslShaders(paths)
        Anime4kStatus.onBuildSucceeded()
        Anime4kStatus.onChainResolved(
            tierActive = true,
            autoActive = !Anime4kStatus.sessionForced,
        )
        AppLog.i(
            "echo-anime4k desktop chain: tier=${tier.name} mode=${mode.name}" +
                " deblur=$deblur files=${names.size}",
        )
    }

    /** 解压着色器到数据目录；失败返回 null（调用方按不可用处理）。 */
    private fun ensureAssets(): File? {
        assetDir?.let { return it }
        synchronized(this) {
            assetDir?.let { return it }
            val target = File(File(System.getProperty("user.home"), ".avbox"), "anime4k")
            if (!target.isDirectory && !target.mkdirs()) {
                AppLog.e(TAG, "cannot create shader dir: " + target.absolutePath)
                return null
            }
            REQUIRED.forEach { name ->
                val file = File(target, name)
                if (file.isFile && file.length() > 0) return@forEach
                val input = Anime4kRuntime::class.java.getResourceAsStream("/Anime4K/$name")
                if (input == null) {
                    AppLog.e(TAG, "shader resource missing: /Anime4K/$name")
                    return null
                }
                input.use { stream ->
                    file.outputStream().use { out -> stream.copyTo(out) }
                }
            }
            assetDir = target
            AppLog.i(TAG + ": shader assets ready: " + target.absolutePath + " files=" + REQUIRED.size)
            return target
        }
    }
}
