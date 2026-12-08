package com.github.avbox.osc.player.mpv

import android.content.Context
import com.github.avbox.osc.player.effect.anime4k.ANIME4K_CLAMP_HIGHLIGHTS
import com.github.avbox.osc.player.effect.anime4k.ANIME4K_DEBLUR_DOG
import com.github.avbox.osc.player.effect.anime4k.Anime4kAutoPolicy
import com.github.avbox.osc.player.effect.anime4k.Anime4kMode
import com.github.avbox.osc.player.effect.anime4k.Anime4kSettings
import com.github.avbox.osc.player.effect.anime4k.Anime4kStatus
import com.github.avbox.osc.player.effect.anime4k.Anime4kTier
import com.github.avbox.osc.util.AppLog
import java.io.File

/**
 * Android 端 Anime4K：把与手机端共用的 mpv user shader 交给 `glsl-shaders`。
 *
 * 移植自桌面 `desktop/player/Anime4kRuntime.kt`（同一套 assets，同一套链序）：
 * Clamp_Highlights → Restore → Deblur → Upscale。首次启用时把 assets/Anime4K 解压到
 * `files/anime4k`，再用绝对路径列表喂给 mpv。
 *
 * 与 Media3 的 `Anime4kEffect` 是**两条互斥路径**：mpv 内核走这里，
 * 效果链在 GPU 里做，`EffectCanvas` / `notifyVideoOutputResolution` 全部不参与。
 */
internal object MpvAnime4k {

    private const val TAG = "Anime4kMpv"

    private const val ASSET_DIR = "Anime4K"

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

    /**
     * 按当前设置启用/关闭着色器链。
     *
     * @param active 本次播放是否允许增强（面板「本次播放」开关 + 自动策略的产物）
     * @param width/height 视频像素尺寸，用于自动命中判定
     * @return 链是否真的生效
     */
    fun apply(view: AvboxMpvView, active: Boolean, width: Int, height: Int): Boolean {
        if (!active) {
            view.setProperty("glsl-shaders", "")
            Anime4kStatus.onChainResolved(tierActive = false, autoActive = false)
            return false
        }
        val tier = Anime4kTier.current()
        val mode = Anime4kMode.current()
        val manual = Anime4kSettings.manualActive()
        val auto = Anime4kSettings.autoEnabled()
        if (!Anime4kAutoPolicy.isHit(width, height, manual, auto, Anime4kSettings.autoMaxWidth())) {
            view.setProperty("glsl-shaders", "")
            Anime4kStatus.onChainResolved(tierActive = false, autoActive = false)
            AppLog.i(
                "echo-anime4k mpv skip: size ${width}x$height not hit" +
                    " manual=$manual auto=$auto cap=${Anime4kSettings.autoMaxWidth()}",
            )
            return false
        }
        val deblur = Anime4kSettings.effectiveDeblur(mode)
        val names = buildList {
            add(ANIME4K_CLAMP_HIGHLIGHTS)
            tier.restore(mode)?.let(::add)
            if (deblur) add(ANIME4K_DEBLUR_DOG)
            tier.upscale(mode)?.let(::add)
        }
        val dir = ensureAssets(view.context)
        if (dir == null) {
            view.setProperty("glsl-shaders", "")
            Anime4kStatus.onBuildFailed()
            Anime4kStatus.onChainResolved(tierActive = false, autoActive = false)
            return false
        }
        val missing = names.filterNot { File(dir, it).isFile }
        if (missing.isNotEmpty()) {
            AppLog.e(TAG, "missing shader assets: " + missing.joinToString())
            view.setProperty("glsl-shaders", "")
            Anime4kStatus.onBuildFailed()
            Anime4kStatus.onChainResolved(tierActive = false, autoActive = false)
            return false
        }
        val paths = names.joinToString(File.pathSeparator) { File(dir, it).absolutePath }
        view.setProperty("glsl-shaders", paths)
        // 用回读判定是否真的吃下去（低版本构建可能没编 USER_SHADERS）
        val applied = view.getString("glsl-shaders").orEmpty().isNotBlank()
        Anime4kStatus.onChainResolved(tierActive = applied, autoActive = applied && !manual)
        if (!applied) Anime4kStatus.onBuildFailed()
        AppLog.i(
            "echo-anime4k mpv chain: tier=${tier.name} mode=${mode.name} deblur=$deblur" +
                " files=${names.size} applied=$applied" +
                " manual=$manual auto=$auto cap=${Anime4kSettings.autoMaxWidth()}" +
                " size=${width}x$height",
        )
        return applied
    }

    fun clear(view: AvboxMpvView) {
        view.setProperty("glsl-shaders", "")
    }

    /** 解压着色器到数据目录；失败返回 null（调用方按不可用处理）。 */
    private fun ensureAssets(context: Context): File? {
        assetDir?.let { return it }
        synchronized(this) {
            assetDir?.let { return it }
            val target = File(context.filesDir, "anime4k")
            if (!target.isDirectory && !target.mkdirs()) {
                AppLog.e(TAG, "cannot create shader dir: " + target.absolutePath)
                return null
            }
            val assets = context.assets
            REQUIRED.forEach { name ->
                val file = File(target, name)
                if (file.isFile && file.length() > 0) return@forEach
                val input = runCatching { assets.open("$ASSET_DIR/$name") }.getOrNull()
                if (input == null) {
                    AppLog.e(TAG, "shader asset missing: $ASSET_DIR/$name")
                    return null
                }
                input.use { stream ->
                    file.outputStream().use { out -> stream.copyTo(out) }
                }
            }
            assetDir = target
            AppLog.i("$TAG: shader assets ready: " + target.absolutePath + " files=" + REQUIRED.size)
            return target
        }
    }
}
