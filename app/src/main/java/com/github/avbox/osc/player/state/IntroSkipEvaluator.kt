package com.github.avbox.osc.player.state

import com.github.avbox.osc.api.IntroTimestamps

/**
 * 片头/片尾跳过判定。
 *
 * 手动 st/et 优先：st > 0 时不弹社区片头，et > 0 时不弹社区片尾（沿用现有自动行为）。
 * 每段每集只触发一次；取消后本段不再提示。
 */
class IntroSkipEvaluator {

    enum class Kind { INTRO, CREDITS }

    data class Decision(
        val kind: Kind,
        val targetMs: Long,
        val allowNextEpisode: Boolean,
    )

    private var token: String = ""
    private var manualStSeconds: Int = 0
    private var manualEtSeconds: Int = 0
    private var timestamps: IntroTimestamps? = null
    private var introTriggered = false
    private var creditsTriggered = false
    private var introCancelled = false
    private var creditsCancelled = false

    fun resetForEpisode(token: String, stSeconds: Int, etSeconds: Int) {
        this.token = token
        manualStSeconds = stSeconds
        manualEtSeconds = etSeconds
        timestamps = null
        introTriggered = false
        creditsTriggered = false
        introCancelled = false
        creditsCancelled = false
    }

    fun setTimestamps(token: String, value: IntroTimestamps?) {
        if (token != this.token) return
        timestamps = value
    }

    fun cancel(kind: Kind) {
        when (kind) {
            Kind.INTRO -> introCancelled = true
            Kind.CREDITS -> creditsCancelled = true
        }
    }

    fun onPosition(positionMs: Long, durationMs: Long): Decision? {
        val data = timestamps ?: return null
        if (manualStSeconds <= 0 && !introTriggered && !introCancelled) {
            val segment = data.intro.firstOrNull { positionMs >= it.startMs && positionMs < it.endMs }
            if (segment != null) {
                introTriggered = true
                return Decision(Kind.INTRO, segment.endMs, allowNextEpisode = false)
            }
        }
        if (manualEtSeconds <= 0 && !creditsTriggered && !creditsCancelled) {
            val segment = data.credits.firstOrNull { segment ->
                val end = if (segment.endMs < 0) durationMs else segment.endMs
                positionMs >= segment.startMs && positionMs < end
            }
            if (segment != null && durationMs > 0) {
                creditsTriggered = true
                val untilEnd = segment.endMs < 0
                return Decision(
                    kind = Kind.CREDITS,
                    targetMs = if (untilEnd) -1L else segment.endMs,
                    allowNextEpisode = !untilEnd,
                )
            }
        }
        return null
    }
}
