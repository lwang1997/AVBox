package com.github.avbox.osc.bean

import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import java.io.Serializable

/**
 * 爬虫卡片样式契约：type = rect / oval / list，ratio 为宽高比（宽 / 高）。
 * 来源优先级：Vod.style > Class.land/circle/ratio > Site.style。
 */
class VodStyle : Serializable {

    @JvmField
    @SerializedName("type")
    var type: String? = null

    @JvmField
    @SerializedName("ratio")
    var ratio: Float = 0f

    fun styleType(): String = if (type.isNullOrEmpty()) "rect" else requireNotNull(type)

    fun styleRatio(): Float = when {
        ratio > 0f -> ratio.coerceAtMost(4f)
        isOval() -> 1f
        else -> 0.75f
    }

    fun isRect(): Boolean = styleType() == "rect"

    fun isOval(): Boolean = styleType() == "oval"

    fun isList(): Boolean = styleType() == "list"

    fun isLand(): Boolean = isRect() && styleRatio() > 1f

    companion object {
        private val gson = Gson()

        @JvmStatic
        fun list(): VodStyle = VodStyle().apply { type = "list" }

        @JvmStatic
        fun from(land: Int, circle: Int, ratio: Float): VodStyle? {
            if (land == 1) return VodStyle().apply {
                type = "rect"
                this.ratio = if (ratio == 0f) 1.33f else ratio
            }
            if (circle == 1) return VodStyle().apply {
                type = "oval"
                this.ratio = if (ratio == 0f) 1f else ratio
            }
            return null
        }

        @JvmStatic
        fun parse(json: String?): VodStyle? {
            if (json.isNullOrBlank()) return null
            return try {
                gson.fromJson(json, VodStyle::class.java)?.takeIf { it.type != null || it.ratio > 0f }
            } catch (th: Throwable) {
                null
            }
        }
    }
}
