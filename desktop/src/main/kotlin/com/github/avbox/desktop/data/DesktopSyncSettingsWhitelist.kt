package com.github.avbox.desktop.data

import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys

/**
 * PC ↔ PC 设置同步白名单（与手机端设置独立，用不同的远端文件）。
 *
 * 只纳入跨 PC 一致、且桌面端确实读取的偏好：
 *  - 11 个订阅/TMDB 键：与手机端 SyncSettingsWhitelist 交集，新设备重填成本最高；
 *  - 3 个桌面行为偏好：窗口不是几何位置，是「关窗是否退托盘」等行为开关。
 *
 * 明确排除：desktop_sync_*（含 WebDAV 密码/加密密码）、desktop_window_*（机器几何）、
 * desktop_gpu_render / desktop_home_source / desktop_local_folder（机器绑定）、
 * desktop_proxy_*（订阅含 token，结构与 app 不同）、desktop_vod_config_*（跟随订阅）、
 * desktop_follow_reminder_at（运行时刻）。
 */
object DesktopSyncSettingsWhitelist {

    private val KEYS: Set<String> = listOf(
        KVKeys.API_URL,
        KVKeys.LIVE_API_URL,
        KVKeys.SUBSCRIBE_LIST,
        KVKeys.LIVE_SUBSCRIBE_LIST,
        KVKeys.TMDB_ENABLE,
        KVKeys.TMDB_API_KEY,
        KVKeys.TMDB_API_BASE,
        KVKeys.TMDB_IMAGE_BASE,
        KVKeys.TMDB_IMAGE_QUALITY,
        KVKeys.TMDB_LOGO_ENABLED,
        KVKeys.TMDB_POSTER_STYLE,
        "desktop_close_to_tray",
        "desktop_auto_check_update",
        "desktop_detail_play_inline",
    ).toHashSet()

    fun snapshot(): Map<String, String> {
        val out = HashMap<String, String>()
        KEYS.forEach { key ->
            try {
                KV.rawGet(key)?.let { out[key] = it }
            } catch (ignore: Throwable) {
                // 单个键读取失败不影响整体
            }
        }
        return out
    }

    /** 下载设置：只接受白名单键，覆盖式写入。 */
    fun apply(values: Map<String, String>) {
        values.forEach { (key, raw) ->
            if (key in KEYS) {
                try {
                    KV.rawPut(key, raw)
                } catch (ignore: Throwable) {
                }
            }
        }
    }
}
