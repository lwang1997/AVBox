package com.github.avbox.osc.player.engine.iso

/**
 * 蓝光（BDAV）升级之后转 HLS 重放的会话判定。
 *
 * 场景：容器不支持的片源先被升级成 BDAV 解析（`isoSession = true`），若 BDAV 探针判定
 * 「这不是 BDAV 流」会抛 [BdavSkipException]，播放链路于是回退到 HLS 重试。此时若仍保留
 * iso 会话状态，后续 seek/时长/轨道都会继续走 ISO 管线，导致 HLS 正常起播但拖动失效或黑屏。
 *
 * 所以只有「由 BDAV 升级来的」且「错误链里确实是 BdavSkipException」才重置会话；
 * 普通网络错误、以及未经 BDAV 升级的 HLS 重试都保持原状。
 */
internal fun shouldResetIsoSessionOnHlsRetry(escalatedByBdav: Boolean, error: Throwable?): Boolean =
    escalatedByBdav && throwableChainHasBdavSkip(error)

internal fun throwableChainHasBdavSkip(error: Throwable?, maxDepth: Int = 6): Boolean {
    var current = error
    var depth = 0
    while (current != null && depth < maxDepth) {
        if (current is BdavSkipException) return true
        current = current.cause
        depth++
    }
    return false
}
