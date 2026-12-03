package com.github.avbox.osc.ui.theme

import android.app.Activity
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme

/**
 * Android 宿主的窗口层设置（主题本体已下沉到 `:ui`，这里只留 Activity 专属的窗口装饰）。
 *
 * 18 个 Activity 都通过 `com.github.avbox.osc.ui.theme.enableTransparentEdgeToEdge`
 * 这个扩展函数进来，所以包名与函数名保持不变。
 */
fun ComponentActivity.enableTransparentEdgeToEdge() {
    enableEdgeToEdge(
        statusBarStyle = SystemBarStyle.auto(
            android.graphics.Color.TRANSPARENT,
            android.graphics.Color.TRANSPARENT,
        ),
        navigationBarStyle = SystemBarStyle.light(
            android.graphics.Color.TRANSPARENT,
            android.graphics.Color.TRANSPARENT,
        ),
    )
    window.setBackgroundDrawable(ColorDrawable(windowSurfaceArgb()))
}

private fun Activity.windowSurfaceArgb(): Int {
    val dark = AppThemeState.isDark(isSystemNight())
    val dynamic = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (dark) dynamicDarkColorScheme(this) else dynamicLightColorScheme(this)
    } else {
        null
    }
    return AppThemeState.surfaceArgb(dark, dynamic)
}

private fun Activity.isSystemNight(): Boolean =
    (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES
