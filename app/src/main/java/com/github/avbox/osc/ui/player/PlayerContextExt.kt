package com.github.avbox.osc.ui.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper

/** 从 Context 链上找宿主 Activity（CastSheet/SubtitleSheets 等平台侧用）。 */
internal fun Context.findActivityOrNull(): Activity? {
    var ctx = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}
