package com.github.avbox.osc.util

/**
 * 本机代理地址判定（`/proxy` 端口可能漂移：9978 被占时会自动上探）。
 *
 * 单独放在 [com.github.avbox.osc.util] 这一层，是因为 `player.usecase` 与 `player.engine`
 * 都需要它：若两边都从 `player.engine.SourcePolicy` 取，`usecase -> engine` 会把已有的
 * 打包环扩大一格（`.tools/pkg_cycles.py` 判定为新增环）。
 */
object LocalProxy {

    @JvmStatic
    fun isLocalProxyUrl(url: String?): Boolean {
        if (url == null) return false
        return url.startsWith("http://127.0.0.1") || url.startsWith("https://127.0.0.1") ||
            url.startsWith("http://localhost") || url.startsWith("https://localhost")
    }
}
