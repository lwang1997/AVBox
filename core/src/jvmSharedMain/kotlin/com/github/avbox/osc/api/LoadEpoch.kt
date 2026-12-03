package com.github.avbox.osc.api

import java.util.concurrent.atomic.AtomicLong

// T1：:app（SpiderLoader）跨模块使用 → public
class LoadEpoch {

    private val latest = AtomicLong(0)

    fun next(): Long = latest.incrementAndGet()

    fun current(): Long = latest.get()

    fun isStale(snapshot: Long): Boolean = snapshot != latest.get()
}
