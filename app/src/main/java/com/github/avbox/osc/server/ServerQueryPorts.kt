package com.github.avbox.osc.server

interface ServerQueryPort {

    fun dashData(): String?

    fun proxyLocal(params: MutableMap<String, String>): Array<Any?>?

    /** /action?do=refresh&type=danmaku&path= */
    fun refreshDanmaku(path: String?): Boolean = false

    /** /action?do=push&url= */
    fun pushUrl(url: String?): Boolean = false
}

object ServerQueryPorts {

    @Volatile
    var ports: ServerQueryPort? = null
}
