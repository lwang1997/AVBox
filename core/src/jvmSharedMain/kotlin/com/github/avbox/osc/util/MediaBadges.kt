package com.github.avbox.osc.util

import java.util.Locale

/**
 * 从线路名 / 片名 / 备注里提取媒体规格徽章。
 *
 * 只做纯文本规则，不读取播放器真实轨道。每个分组最多取一枚，顺序固定：
 * 分辨率 → HDR → DV → 音频 → 来源，总上限 5 枚。
 */
object MediaBadges {

    private val resolution4K = Regex("(?<![A-Z0-9])(?:2160P|4K|UHD)(?![A-Z0-9])")

    private val resolution1080 = Regex("(?<![A-Z0-9])(?:1080P|FHD)(?![A-Z0-9])")

    private val resolution720 = Regex("(?<![A-Z0-9])(?:720P)(?![A-Z0-9])")

    private val hdr10Plus = Regex("HDR10\\+")

    private val hdr10 = Regex("(?<![A-Z0-9])HDR10(?![A-Z0-9])")

    private val hdrPlain = Regex("(?<![A-Z0-9])HDR(?![A-Z0-9+])")

    private val dolbyVision = Regex("(?<![A-Z0-9])(?:DV|DOVI)(?![A-Z0-9])|DOLBY\\s*VISION")

    private val atmos = Regex("(?<![A-Z0-9])ATMOS(?![A-Z0-9])")

    private val trueHd = Regex("(?<![A-Z0-9])TRUEHD(?![A-Z0-9])")

    private val dtsX = Regex("DTS[\\s:\\-]*X(?![A-Z0-9])")

    private val remux = Regex("(?<![A-Z0-9])REMUX(?![A-Z0-9])")

    private val bdrip = Regex("(?<![A-Z0-9])(?:BDRIP|BLU-?RAY)(?![A-Z0-9])")

    private val webDl = Regex("(?<![A-Z0-9])WEB-?DL(?![A-Z0-9])")

    private val restored4K = Regex("4K\\s*修复")

    fun detect(vararg texts: String?): List<String> {
        val raw = texts.filterNotNull().joinToString(" ").uppercase(Locale.ROOT)
        if (raw.isBlank()) return emptyList()
        // “4K修复”是修复版描述，不代表 4K 分辨率。
        val text = restored4K.replace(raw, " ")

        val badges = ArrayList<String>(5)
        when {
            resolution4K.containsMatchIn(text) -> badges += "4K"
            resolution1080.containsMatchIn(text) -> badges += "1080P"
            resolution720.containsMatchIn(text) -> badges += "720P"
        }
        when {
            hdr10Plus.containsMatchIn(text) -> badges += "HDR10+"
            hdr10.containsMatchIn(text) || hdrPlain.containsMatchIn(text) -> badges += "HDR"
        }
        if (dolbyVision.containsMatchIn(text)) badges += "DV"
        when {
            atmos.containsMatchIn(text) -> badges += "ATMOS"
            trueHd.containsMatchIn(text) -> badges += "TRUEHD"
            dtsX.containsMatchIn(text) -> badges += "DTS:X"
        }
        when {
            remux.containsMatchIn(text) -> badges += "REMUX"
            bdrip.containsMatchIn(text) -> badges += "BDRip"
            webDl.containsMatchIn(text) -> badges += "WEB-DL"
        }
        return badges.take(5)
    }
}
