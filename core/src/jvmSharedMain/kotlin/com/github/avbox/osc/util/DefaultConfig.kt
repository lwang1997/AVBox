package com.github.avbox.osc.util

import com.google.gson.JsonObject
import java.util.ArrayList
import java.util.regex.Pattern

/**
 * 纯 JVM 的 `DefaultConfig`。
 *
 * 语义与 `:app` 原实现逐字对齐（包括"对象/数组值按 JSON 串返回"、"非法值回落到默认值"
 * 这两个容易被忽略的分支，以及 `isVideoFormat` 里"先判 path 再跑嗅探正则"的顺序）。
 *
 * T1 丢掉的三个方法在 APK 侧本来就是死代码（`fileSuffix` / `filePrefixName` /
 * `appVersionCode` 全仓库 0 引用）；`appVersionName` 依赖 `Context`，留在 `:app`
 * 的 `AndroidAppInfo` 里。
 */
object DefaultConfig {

    @JvmStatic
    fun safeJsonString(obj: JsonObject, key: String, defaultVal: String): String {
        try {
            if (obj.has(key)) {
                return if (obj.get(key).isJsonObject || obj.get(key).isJsonArray) {
                    obj.get(key).toString().trim { it <= ' ' }
                } else {
                    obj.getAsJsonPrimitive(key).asString.trim { it <= ' ' }
                }
            }
            return defaultVal
        } catch (th: Throwable) {
            AppLog.d("DefaultConfig", "json key '" + key + "' not a plain string, use default")
        }
        return defaultVal
    }

    @JvmStatic
    fun safeJsonInt(obj: JsonObject, key: String, defaultVal: Int): Int {
        try {
            if (obj.has(key)) {
                return obj.getAsJsonPrimitive(key).asInt
            }
            return defaultVal
        } catch (th: Throwable) {
            AppLog.d("DefaultConfig", "json key '" + key + "' not a number, use default")
        }
        return defaultVal
    }

    @JvmStatic
    fun safeJsonStringList(obj: JsonObject, key: String): ArrayList<String> {
        val result = ArrayList<String>()
        try {
            if (obj.has(key)) {
                if (obj.get(key).isJsonObject) {
                    result.add(obj.get(key).asString)
                } else {
                    for (opt in obj.getAsJsonArray(key)) {
                        result.add(opt.asString)
                    }
                }
            }
        } catch (th: Throwable) {
            AppLog.d("DefaultConfig", "json key '" + key + "' not a string list, use empty")
        }
        return result
    }

    private val snifferMatch = Pattern.compile(
        "http((?!http).){12,}?\\.(m3u8|mp4|flv|avi|mkv|rm|wmv|mpg|m4a|mp3|aac|mpd)\\?.*|" +
            "http((?!http).){12,}\\.(m3u8|mp4|flv|avi|mkv|rm|wmv|mpg|m4a|mp3|aac|mpd)|" +
            "http((?!http).)*?video/tos*|" +
            "http((?!http).){20,}?/m3u8\\?pt=m3u8.*|" +
            "http((?!http).)*?default\\.ixigua\\.com/.*|" +
            "http((?!http).)*?dycdn-tos\\.pstatp[^\\?]*|" +
            "http.*?/player/m3u8play\\.php\\?url=.*|" +
            "http.*?/player/.*?[pP]lay\\.php\\?url=.*|" +
            "http.*?/playlist/m3u8/\\?vid=.*|" +
            "http.*?\\.php\\?type=m3u8&.*|" +
            "http.*?/download.aspx\\?.*|" +
            "http.*?/api/up_api.php\\?.*|" +
            "https.*?\\.66yk\\.cn.*|" +
            "http((?!http).)*?netease\\.com/file/.*"
    )

    /**
     * URL 的 path 部分，对应 Android `Uri.parse(url).path`。
     *
     * 两者差异只在**解析失败**时：`Uri.parse` 从不抛异常，这里返回 null，调用方于是跳过
     * 「path 为空就返回 false」这道守卫，直接看嗅探正则。对正常 http(s) 链接结果一致。
     */
    private fun uriPath(url: String): String? {
        return try {
            java.net.URI(url).path
        } catch (t: Throwable) {
            null
        }
    }

    @JvmStatic
    fun isVideoFormat(url: String): Boolean {
        val path = uriPath(url)
        if (path != null && path.isEmpty()) {
            return false
        }
        return snifferMatch.matcher(url).find()
    }

    @JvmStatic
    fun checkReplaceProxy(urlOri: String): String {
        if (urlOri.startsWith("proxy://")) {
            return urlOri.replace("proxy://", LocalAddress.get() + "proxy?")
        }
        return urlOri
    }

    private val NO_AD_KEYWORDS = listOf(
        "tx", "youku", "qq", "qiyi", "letv", "leshi", "sohu", "mgtv", "bilibili", "imgo", "优酷", "芒果", "腾讯", "奇艺" // i18n: keep(默认配置数据)
    )

    @JvmStatic
    fun noAd(flag: String?): Boolean {
        if (flag == null || flag.isEmpty()) return false
        for (keyword in NO_AD_KEYWORDS) {
            if (flag == keyword || flag.contains(keyword)) {
                return true
            }
        }
        return false
    }
}
