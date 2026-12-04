package com.github.avbox.osc.util

/**
 * 影片海报 URL 的纯字符串处理（不依赖 Android / 网络栈）。
 *
 * 从 `VodImages` 抽出来，是为了让 `:ui` 组件在两端都能调用；
 * `VodImages` 仍保留同名入口，行为不变。
 */
object VodPicUrls {

    private const val DOUBAN_SMALL_POSTER = "/s_ratio_poster/"
    private const val DOUBAN_LARGE_POSTER = "/l_ratio_poster/"

    /** 豆瓣的小图地址换成大图；data: 内联图与非豆瓣地址原样返回 */
    fun largePosterUrl(raw: String?): String? {
        if (raw.isNullOrEmpty() || raw.startsWith("data:")) return raw
        val url = raw.split("@")[0]
        if (!url.contains(DOUBAN_SMALL_POSTER)) return raw
        return url.replace(DOUBAN_SMALL_POSTER, DOUBAN_LARGE_POSTER) + raw.substring(url.length)
    }
}
