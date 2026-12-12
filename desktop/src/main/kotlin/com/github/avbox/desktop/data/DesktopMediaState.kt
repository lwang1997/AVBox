package com.github.avbox.desktop.data

import com.github.avbox.osc.util.AppLog
import org.json.JSONObject

/**
 * 桌面端「当前播放媒体状态」，对齐手机端 `PlaybackService.buildMediaJson()`。
 *
 * 供 spider.jar 读 `http://127.0.0.1:9978/media`：
 * - `Danmu.getDanmuFromOK360()` / `getDanmuFromPanOK360()` 第一步就要这里的
 *   `duration`（**毫秒**，jar 里 `/1000/60` 换算成分钟：<30 动漫、<70 电视剧、否则电影），
 *   缺这条路由时这两条弹幕线恒空；
 * - `do=danmu` 的 `site=js` 分支也会拿它取当前剧名。
 *
 * 字段名与单位严格照抄手机端，别改：jar 用 `optLong("duration")` 直取。
 */
object DesktopMediaState {

    @Volatile private var playing: Boolean = false
    @Volatile private var speed: Double = 1.0
    @Volatile private var durationMs: Long = 0L
    @Volatile private var positionMs: Long = 0L
    @Volatile private var url: String = ""
    @Volatile private var title: String = ""
    @Volatile private var artist: String = ""
    @Volatile private var artwork: String = ""

    /** 每帧 tick 调用：只更新播放进度，别在这里做 IO。 */
    fun progress(playing: Boolean, speed: Double, durationMs: Long, positionMs: Long) {
        this.playing = playing
        this.speed = if (speed > 0.0) speed else 1.0
        this.durationMs = durationMs.coerceAtLeast(0L)
        this.positionMs = positionMs.coerceAtLeast(0L)
    }

    /** 起播时调用：剧名/集名/封面/地址。 */
    fun meta(url: String, title: String, artist: String, artwork: String) {
        this.url = url
        this.title = title
        this.artist = artist
        this.artwork = artwork
    }

    fun reset() {
        playing = false
        speed = 1.0
        durationMs = 0L
        positionMs = 0L
        url = ""
        title = ""
        artist = ""
        artwork = ""
    }

    /** `/media` 的响应体：`state` 3=播放中 2=暂停（与手机端一致）。 */
    fun json(): String = try {
        JSONObject().apply {
            put("state", if (playing) 3 else 2)
            put("speed", speed)
            put("duration", durationMs)
            put("position", positionMs)
            put("url", url)
            put("title", title)
            put("artist", artist)
            put("artwork", artwork)
        }.toString()
    } catch (th: Throwable) {
        AppLog.e("desktop media json failed: " + th.message)
        "{}"
    }
}
