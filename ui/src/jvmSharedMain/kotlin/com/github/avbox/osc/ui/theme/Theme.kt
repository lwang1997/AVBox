package com.github.avbox.osc.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RippleConfiguration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocal
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import com.github.avbox.osc.ui.platform.PlatformSystemBarsEffect
import com.github.avbox.osc.ui.platform.platformDynamicColorScheme
import com.github.avbox.osc.util.LanguageState
import java.lang.reflect.Proxy

/**
 * 应用级资源环境：locale 由 [LanguageState]（KV + 消毒逻辑）决定，
 * 不读运行中可能被第三方（WebView/Chromium 初始化等）改写的进程默认 LocaleList。
 *
 * CMP 1.13 的 ComposeEnvironment / LocalComposeEnvironment 是 internal API，
 * 只能反射注入；resource items 不带 theme/density 限定符，这两维取静态值即可。
 * 见 avbox-i18n-spec.md 关键坑 15/16。
 */
@Suppress("UNCHECKED_CAST")
private fun pinnedComposeEnvironment(): Pair<CompositionLocal<*>, Any> {
    val kt = Class.forName("org.jetbrains.compose.resources.ResourceEnvironmentKt")
    val localField = kt.declaredFields.first { it.name == "LocalComposeEnvironment" }
    localField.isAccessible = true
    val local = localField.get(null) as CompositionLocal<Any?>

    val envClass = Class.forName("org.jetbrains.compose.resources.ResourceEnvironment")
    val iface = Class.forName("org.jetbrains.compose.resources.ComposeEnvironment")
    val theme = Class.forName("org.jetbrains.compose.resources.ThemeQualifier")
        .declaredFields.first { it.name == "LIGHT" }.get(null)
    val density = Class.forName("org.jetbrains.compose.resources.DensityQualifier")
        .declaredFields.first { it.name == "MDPI" }.get(null)
    val envCtor = envClass.constructors.first()

    var self: Any? = null
    val envProxy = Proxy.newProxyInstance(
        iface.classLoader,
        arrayOf(iface),
    ) { _, method, args ->
        // Object 方法必须正确实现：组合层会比较 env 值（equals/hashCode），
        // 返回 null 会因 boolean 装箱拆箱失败直接 NPE。
        if (method.declaringClass == Any::class.java) {
            when (method.name) {
                "equals" -> self !== null && self === args?.get(0)
                "hashCode" -> System.identityHashCode(self)
                "toString" -> "AvboxComposeEnvironment"
                else -> null
            }
        } else if (method.name == "rememberEnvironment") {
            val locale = LanguageState.resolve()
            envCtor.newInstance(
                qualifier("LanguageQualifier", locale.language),
                qualifier("ScriptQualifier", locale.script),
                qualifier("RegionQualifier", locale.country),
                theme,
                density,
            )
        } else {
            null
        }
    }
    self = envProxy
    return local to envProxy
}

/** 反射失败（混淆改名 / 上游 API 变动）时退回普通资源环境，绝不让启动崩掉。 */
private val pinnedEnvironmentSingleton: Pair<CompositionLocal<*>, Any>? by lazy {
    runCatching { pinnedComposeEnvironment() }.getOrNull()
}

private fun qualifier(name: String, value: String): Any =
    Class.forName("org.jetbrains.compose.resources.$name")
        .constructors.first { it.parameterTypes.size == 1 }
        .newInstance(value)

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

    val ripple = LocalRippleConfiguration provides rememberRippleConfiguration()
    val themedContent: @Composable () -> Unit = {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AVBoxTypography,
            content = content,
        )
    }
    val pinned = pinnedEnvironmentSingleton
    if (pinned == null) {
        CompositionLocalProvider(ripple) { themedContent() }
    } else {
        @Suppress("UNCHECKED_CAST")
        val envProvided = (pinned.first as androidx.compose.runtime.ProvidableCompositionLocal<Any?>)
            .provides(pinned.second)
        CompositionLocalProvider(ripple, envProvided) { themedContent() }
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
