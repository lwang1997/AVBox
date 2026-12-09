package com.github.avbox.osc.download

import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys

object DownloadSettings {

    const val METHOD_ASK = 0
    const val METHOD_BUILTIN = 1
    const val METHOD_IDM = 2

    /**
     * 关掉「仅 Wi-Fi」时要立刻放行队列里等网络的任务。
     * 下载队列是平台侧实现（Android 有前台服务），这里只留一个钩子。
     */
    var onWifiOnlyDisabled: () -> Unit = {}

    var concurrency: Int
        get() = KV.get(KVKeys.DOWNLOAD_CONCURRENCY, 2).coerceIn(1, 3)
        set(value) {
            KV.put(KVKeys.DOWNLOAD_CONCURRENCY, value.coerceIn(1, 3))
        }

    /**
     * 单个任务的下载连接数：HLS 分片并行数 / 直链分段并行数。
     * 直链只有在服务端支持 Range 且文件足够大时才会真正开多连接，否则自动回落单连接。
     */
    var threads: Int
        get() = KV.get(KVKeys.DOWNLOAD_THREADS, 3).coerceIn(1, 8)
        set(value) {
            KV.put(KVKeys.DOWNLOAD_THREADS, value.coerceIn(1, 8))
        }

    /**
     * 是否按影片建立独立子目录（Download/AVBox/<影片名>/）。
     * 关掉后所有文件直接落在 Download/AVBox/ 根目录，文件名本身已含「片名 - 集名」不会撞名。
     */
    var subfolder: Boolean
        get() = KV.get(KVKeys.DOWNLOAD_SUBFOLDER, true)
        set(value) {
            KV.put(KVKeys.DOWNLOAD_SUBFOLDER, value)
        }

    var wifiOnly: Boolean
        get() = KV.get(KVKeys.DOWNLOAD_WIFI_ONLY, false)
        set(value) {
            KV.put(KVKeys.DOWNLOAD_WIFI_ONLY, value)
            if (!value) onWifiOnlyDisabled()
        }

    var method: Int
        get() = KV.get(KVKeys.DOWNLOAD_METHOD, METHOD_ASK).coerceIn(0, 2)
        set(value) {
            KV.put(KVKeys.DOWNLOAD_METHOD, value.coerceIn(0, 2))
        }

    var autoResume: Boolean
        get() = KV.get(KVKeys.DOWNLOAD_AUTO_RESUME, false)
        set(value) {
            KV.put(KVKeys.DOWNLOAD_AUTO_RESUME, value)
        }

    var notifyCompleted: Boolean
        get() = KV.get(KVKeys.DOWNLOAD_NOTIFY, true)
        set(value) {
            KV.put(KVKeys.DOWNLOAD_NOTIFY, value)
        }
}
