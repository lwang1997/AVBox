package com.github.avbox.osc.util

import java.io.File

/**
 * 顶层 spider jar（引擎）的自动重新下载策略。
 *
 * 存 KV [KVKeys.JAR_REFRESH_POLICY]，四个档位（[ALL] 顺序即偏好设置页选项顺序）：
 * - [ALWAYS] 每次启动都重新下载（缓存永不新鲜）
 * - [SIX_HOURS] / [TWELVE_HOURS] 距上次下载超过窗口才重新下载
 * - [NEVER] 只要本地有缓存就一直用，不自动下载（手动更新按钮 / 清除缓存仍可强制刷新）
 *
 * 默认 [DEFAULT] = 12h：旧行为是固定 3 天（`FileUtils.isWeekAgo`），已由本策略取代。
 * 注意：`spider` 字段带 `;md5;` 时仍先做内容校验（配置钉死了期望内容），策略只决定"要不要重新下载"。
 *
 * 「重新下载」= 过期后整包拉取（远端多半不支持条件请求，不下载就不知道变没变），
 * 下载结果先过 [com.github.avbox.osc.io.FileUtils.looksLikeJar] 再落盘；内容与本地一致时
 * 只刷新 `lastModified` 续窗口、不覆盖文件 —— 见 `SpiderLoader.installCache`。
 */
object JarRefreshPolicy {

    const val ALWAYS = "always"
    const val SIX_HOURS = "6h"
    const val TWELVE_HOURS = "12h"
    const val NEVER = "never"

    /** 全部档位，顺序 = UI 选项顺序。 */
    val ALL = listOf(ALWAYS, SIX_HOURS, TWELVE_HOURS, NEVER)

    const val DEFAULT = TWELVE_HOURS

    private const val HOUR_MS = 60 * 60 * 1000L

    /** 当前策略；KV 里是脏值时回退 [DEFAULT]。 */
    fun current(): String {
        val value: String = KV.get(KVKeys.JAR_REFRESH_POLICY, DEFAULT)
        return if (value in ALL) value else DEFAULT
    }

    fun set(policy: String) {
        KV.put(KVKeys.JAR_REFRESH_POLICY, if (policy in ALL) policy else DEFAULT)
    }

    /** 当前策略在 [ALL] 中的下拉选中项下标。 */
    fun indexOf(policy: String): Int {
        val index = ALL.indexOf(policy)
        return if (index >= 0) index else ALL.indexOf(DEFAULT)
    }

    /** 缓存可用窗口（毫秒）：ALWAYS=0（永不新鲜），NEVER=Long.MAX_VALUE（恒新鲜）。 */
    fun windowMs(policy: String): Long = when (policy) {
        ALWAYS -> 0L
        NEVER -> Long.MAX_VALUE
        SIX_HOURS -> 6 * HOUR_MS
        else -> 12 * HOUR_MS
    }

    /** 给定策略下，`lastModified` 的缓存在 `now` 时刻是否仍可直接使用（不触发重新下载）。 */
    fun isFresh(policy: String, lastModified: Long, now: Long = System.currentTimeMillis()): Boolean =
        now - lastModified < windowMs(policy)

    /** 本地 jar 快照是否仍可直接使用（文件不存在 = 不新鲜）。 */
    fun isFresh(cache: File): Boolean =
        cache.exists() && isFresh(current(), cache.lastModified())
}
