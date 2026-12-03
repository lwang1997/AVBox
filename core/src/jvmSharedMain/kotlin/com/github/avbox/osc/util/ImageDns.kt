package com.github.avbox.osc.util

import okhttp3.Dns

/**
 * 图片加载用的 DNS 桥。
 *
 * `net/HttpClients` 在初始化完成后把主客户端的 `dns` 暴露到这里，
 * 图片栈（app 侧 `VodImages`）从同一个 DNS 解析，避免 DoH / 自定义 DNS 配置在图片请求上失效。
 */
object ImageDns {
    @Volatile
    @JvmStatic
    var provider: (() -> Dns?)? = null
}
