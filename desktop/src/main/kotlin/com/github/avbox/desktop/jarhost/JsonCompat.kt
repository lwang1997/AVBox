package com.github.avbox.desktop.jarhost

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * jar 爬虫里 `org.json` 的 Android 语义兼容层。
 *
 * Android 的 `JSONObject.getString` 遇到数字/布尔会把值转成字符串；桌面 JVM 用的
 * `org.json:json` 是严格版，直接抛 `JSONObject["aid"] is not a string
 * (class java.lang.Integer : 641107054)`。分类器不读这些字段所以能加载，
 * 详情页一读就炸（哔哩视频的 csp_BiliYS.detail 就是如此）。
 *
 * [JarBytecodeFixer] 在 defineClass 之前把 jar 里的 `getString` 调用改成本类的静态方法。
 * 只在宿主侧放宽类型，不动 org.json 依赖本身——共享层和 UI 的 JSON 处理仍走严格版。
 */
object JsonCompat {

    @JvmStatic
    fun getString(obj: JSONObject, key: String): String = stringify(obj.opt(key), key)

    @JvmStatic
    fun getString(array: JSONArray, index: Int): String = stringify(array.opt(index), "[$index]")

    private fun stringify(value: Any?, key: String): String {
        if (value == null || value === JSONObject.NULL) {
            throw JSONException("JSONObject[\"$key\"] is not a string (null).")
        }
        return value.toString()
    }
}
