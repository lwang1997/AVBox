package com.github.avbox.osc.util

import android.content.Context
import android.content.pm.PackageManager

/**
 * APK 自身的版本信息。
 *
 * 合并前这两个方法是 `DefaultConfig` 里的成员；`DefaultConfig` 进 `:core` 后只剩纯 JVM 部分，
 * 依赖 `Context` 的查询留在这里（`appVersionCode` 全仓库 0 引用，已随合并删除）。
 */
object AndroidAppInfo {

    @JvmStatic
    fun versionName(hostContext: Context): String? {
        val pm = hostContext.packageManager
        try {
            val packageInfo = pm.getPackageInfo(hostContext.packageName, 0)
            return packageInfo.versionName
        } catch (e: PackageManager.NameNotFoundException) {
            AppLog.e("AndroidAppInfo", e)
        }
        return ""
    }
}
