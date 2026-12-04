package com.github.avbox.osc.ui.page

import androidx.compose.runtime.Immutable
import com.github.avbox.osc.util.TmdbImageQuality
import com.github.avbox.ui.resources.*
import org.jetbrains.compose.resources.StringResource

// T5b：TMDB 配置页的 state / actions / 枚举从 ConfigManageViewModel 里拆出来，
// 让它只依赖 Compose 与 :core 的资源类型，随页面一起进 :ui 供桌面端复用。

enum class TmdbPosterStyle {
    Fixed, Random, Roll;

    fun labelRes(): StringResource = when (this) {
        Fixed -> Res.string.tmdb_poster_style_fixed
        Random -> Res.string.tmdb_poster_style_random
        Roll -> Res.string.tmdb_poster_style_roll
    }

    companion object {
        fun of(value: Int): TmdbPosterStyle = entries.getOrElse(value) { Fixed }
    }
}

fun TmdbImageQuality.labelRes(): StringResource = when (this) {
    TmdbImageQuality.Standard -> Res.string.tmdb_image_quality_standard
    TmdbImageQuality.DataSaver -> Res.string.tmdb_image_quality_data_saver
    TmdbImageQuality.High -> Res.string.tmdb_image_quality_high
}

@Immutable
data class ConfigTmdbState(
    val enabled: Boolean,
    val posterStyle: TmdbPosterStyle,
    val logoEnabled: Boolean,
    val imageQuality: TmdbImageQuality,
    val apiKey: String,
    val apiBase: String,
    val imageBase: String,
    val apiBaseError: Boolean = false,
    val imageBaseError: Boolean = false,
)

@Immutable
data class ConfigTmdbActions(
    val setEnabled: (Boolean) -> Unit,
    val setPosterStyle: (TmdbPosterStyle) -> Unit,
    val setLogoEnabled: (Boolean) -> Unit,
    val setImageQuality: (TmdbImageQuality) -> Unit,
    val setApiKey: (String) -> Unit,
    val setApiBase: (String) -> Unit,
    val setImageBase: (String) -> Unit,
    val commitApiBase: () -> Unit,
    val commitImageBase: () -> Unit,
    val testApi: () -> Unit,
    val testImage: () -> Unit,
)

enum class TmdbTest { None, Api, Image }
