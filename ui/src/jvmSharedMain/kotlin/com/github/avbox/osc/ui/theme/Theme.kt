package com.github.avbox.osc.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RippleConfiguration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import com.github.avbox.osc.ui.platform.PlatformSystemBarsEffect
import com.github.avbox.osc.ui.platform.platformDynamicColorScheme

@Composable
fun AVBoxTheme(
    config: ThemeConfig = AppThemeState.config,
    manageStatusBarIcons: Boolean = true,
    content: @Composable () -> Unit,
) {
    val darkTheme = when (config.mode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        else -> isSystemInDarkTheme()
    }

    val dynamicScheme = platformDynamicColorScheme(darkTheme)
    val baseScheme = when {
        config.source == ThemeSource.CUSTOM -> remember(config.seedArgb, darkTheme, config.style) {
            AppThemeState.customScheme(config.seedArgb, darkTheme, config.style)
        }

        else -> AppThemeState.resolveScheme(config, darkTheme, dynamicScheme)
    }
    val colorScheme = if (darkTheme && config.pureBlack) baseScheme.toPureBlack() else baseScheme

    if (manageStatusBarIcons) {
        PlatformSystemBarsEffect(isDark = darkTheme)
    }

    CompositionLocalProvider(LocalRippleConfiguration provides rememberRippleConfiguration()) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AVBoxTypography,
            content = content,
        )
    }
}

@Suppress("DEPRECATION")
@Composable
private fun rememberRippleConfiguration(): RippleConfiguration = remember {
    RippleConfiguration(
        rippleAlpha = RippleAlpha(
            hoveredAlpha = 2f * 0.08f,
            focusedAlpha = 2f * 0.10f,
            pressedAlpha = 2f * 0.10f,
            draggedAlpha = 2f * 0.16f,
        ),
    )
}
