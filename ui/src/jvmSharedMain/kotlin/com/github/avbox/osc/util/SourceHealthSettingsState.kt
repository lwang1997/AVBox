package com.github.avbox.osc.util

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 源体检的并发与单站超时设置：源诊断面板的滑杆写、执行器开跑时读一次。
 * 跑动中改值不影响进行中的体检，下一次开始/重测才生效。
 */
object SourceHealthSettingsState {

    /** 接口源并发：与搜索线程同档位（16/32/48/64）。 */
    const val THREADS_MIN = 16
    const val THREADS_MAX = 64
    const val THREADS_STEP = 16

    /** spider 源并发：临时 JS 引擎吃内存，档位比接口源细、上限低。 */
    const val SPIDER_THREADS_MIN = 4
    const val SPIDER_THREADS_MAX = 24
    const val SPIDER_THREADS_STEP = 4

    /** 单站超时（秒）：太短会把慢站点误判为失败，太长会让坏站点拖尾。 */
    const val TIMEOUT_MIN_S = 5
    const val TIMEOUT_MAX_S = 60
    const val TIMEOUT_STEP_S = 5

    private var threadsValue by mutableStateOf(
        KV.get(KVKeys.HEALTH_THREADS, KVKeys.HEALTH_THREADS_DEFAULT).coerceIn(THREADS_MIN, THREADS_MAX),
    )
    private var spiderThreadsValue by mutableStateOf(
        KV.get(KVKeys.HEALTH_SPIDER_THREADS, KVKeys.HEALTH_SPIDER_THREADS_DEFAULT)
            .coerceIn(SPIDER_THREADS_MIN, SPIDER_THREADS_MAX),
    )
    private var timeoutSecondsValue by mutableStateOf(
        KV.get(KVKeys.HEALTH_TIMEOUT_SECONDS, KVKeys.HEALTH_TIMEOUT_SECONDS_DEFAULT)
            .coerceIn(TIMEOUT_MIN_S, TIMEOUT_MAX_S),
    )

    var threads: Int
        get() = threadsValue
        set(value) {
            val next = value.coerceIn(THREADS_MIN, THREADS_MAX)
            threadsValue = next
            KV.put(KVKeys.HEALTH_THREADS, next)
        }

    var spiderThreads: Int
        get() = spiderThreadsValue
        set(value) {
            val next = value.coerceIn(SPIDER_THREADS_MIN, SPIDER_THREADS_MAX)
            spiderThreadsValue = next
            KV.put(KVKeys.HEALTH_SPIDER_THREADS, next)
        }

    var timeoutSeconds: Int
        get() = timeoutSecondsValue
        set(value) {
            val next = value.coerceIn(TIMEOUT_MIN_S, TIMEOUT_MAX_S)
            timeoutSecondsValue = next
            KV.put(KVKeys.HEALTH_TIMEOUT_SECONDS, next)
        }
}
