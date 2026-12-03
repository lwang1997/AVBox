package com.github.avbox.osc.api

import java.util.concurrent.atomic.AtomicLong

// T1：:app 依赖 :core 后，app 侧（AppBootstrap）要构造它，跨模块 internal 不再可见 → public
class BootGeneration {

    private val latest = AtomicLong(0)

    fun next(): Long = latest.incrementAndGet()

    fun isLatest(generation: Long): Boolean = generation == latest.get()
}
