package com.github.avbox.desktop.data

import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.MemoryKeyValueStore
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 同步项开关语义：关掉某类只是停止「本机 → 云端」写入，不能把云端已有数据清空。
 * 回归 2026-12-19 的 P0（桌面曾对 local 和 remote 都做 filteredForSync，导致云端被清空）。
 */
class DesktopSyncFallbackTest {

    @BeforeTest
    fun setUp() {
        KV.install(MemoryKeyValueStore())
    }

    private val remote = DesktopSyncData(
        history = listOf(DesktopSyncHistory(cid = "c1", vodId = "v1", updateTime = 100L)),
        collect = listOf(DesktopSyncCollect(cid = "c1", vodId = "v1", updateTime = 100L)),
        follow = listOf(DesktopSyncFollow(cid = "c1", vodId = "v1", addedTime = 100L)),
        progress = listOf(DesktopSyncProgress(owner = "o1", ep = "e1", positionMs = 500L, at = 100L)),
        percent = mapOf("o1" to "p1"),
        totals = mapOf("o1" to "10"),
        watched = mapOf("o1" to "100"),
        tracks = mapOf("track_mem_1" to "t1"),
    )

    @Test
    fun disabledHistoryIsBackfilledFromRemote() {
        val original = DesktopSyncSettings.history
        try {
            DesktopSyncSettings.history = false
            val merged = DesktopSyncData()
            val upload = uploadWithRemoteFallback(merged, remote)
            assertEquals(remote.history, upload.history)
        } finally {
            DesktopSyncSettings.history = original
        }
    }

    @Test
    fun allEnabledKeepsMergedResult() {
        val originals = listOf(
            DesktopSyncSettings.history, DesktopSyncSettings.collect,
            DesktopSyncSettings.follow, DesktopSyncSettings.progress,
        )
        try {
            DesktopSyncSettings.history = true
            DesktopSyncSettings.collect = true
            DesktopSyncSettings.follow = true
            DesktopSyncSettings.progress = true
            val merged = DesktopSyncData(history = remote.history)
            val upload = uploadWithRemoteFallback(merged, remote)
            assertEquals(merged.history, upload.history)
            assertEquals(merged.collect, upload.collect)
        } finally {
            restore(originals)
        }
    }

    @Test
    fun eachDisabledGroupIsBackfilledIndependently() {
        val originals = listOf(
            DesktopSyncSettings.history, DesktopSyncSettings.collect,
            DesktopSyncSettings.follow, DesktopSyncSettings.progress,
        )
        try {
            DesktopSyncSettings.history = false
            DesktopSyncSettings.collect = true
            DesktopSyncSettings.follow = false
            DesktopSyncSettings.progress = true
            // 模拟合并结果：本地有历史，其他为空
            val merged = DesktopSyncData(history = listOf(DesktopSyncHistory(cid = "local", vodId = "x")))
            val upload = uploadWithRemoteFallback(merged, remote)
            assertEquals(remote.history, upload.history, "关闭的组用远端回填")
            assertEquals(merged.collect, upload.collect, "开启但本地为空时保持合并结果")
            assertEquals(remote.follow, upload.follow, "关闭的组用远端回填")
            assertEquals(merged.percent, upload.percent, "开启的组保持合并结果")
        } finally {
            restore(originals)
        }
    }

    @Test
    fun nullRemoteKeepsMergedResult() {
        val merged = DesktopSyncData()
        assertEquals(merged, uploadWithRemoteFallback(merged, null))
    }

    @Test
    fun percentFollowsProgressSwitchNotHistory() {
        val originals = listOf(
            DesktopSyncSettings.history, DesktopSyncSettings.collect,
            DesktopSyncSettings.follow, DesktopSyncSettings.progress,
        )
        try {
            // 关历史、开进度：历史被裁掉，进度百分比必须保留（否则上传空 map 覆盖云端）
            DesktopSyncSettings.history = false
            DesktopSyncSettings.progress = true
            val kept = remote.filteredForSync()
            assertEquals(emptyList<DesktopSyncHistory>(), kept.history)
            assertEquals(remote.percent, kept.percent)
            assertEquals(remote.totals, kept.totals)

            // 开历史、关进度：历史保留，进度百分比被裁掉
            DesktopSyncSettings.history = true
            DesktopSyncSettings.progress = false
            val dropped = remote.filteredForSync()
            assertEquals(remote.history, dropped.history)
            assertEquals(emptyMap<String, String>(), dropped.percent)
            assertEquals(emptyMap<String, String>(), dropped.totals)
        } finally {
            restore(originals)
        }
    }

    private fun restore(values: List<Boolean>) {
        DesktopSyncSettings.history = values[0]
        DesktopSyncSettings.collect = values[1]
        DesktopSyncSettings.follow = values[2]
        DesktopSyncSettings.progress = values[3]
    }
}
