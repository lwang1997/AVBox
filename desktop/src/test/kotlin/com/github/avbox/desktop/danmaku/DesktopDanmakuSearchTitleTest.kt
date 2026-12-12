package com.github.avbox.desktop.danmaku

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 弹幕检索关键词清洗。
 *
 * 站点给的剧名经常不是剧名本身，而是「剧名·文件名」或纯文件名（网盘源尤甚），
 * 直接拿去查弹幕接口必然空结果——实测 `光阴之外·[G 光！阴]08.mp4[2.33GB]` 查不到，
 * `光阴之外` 能查到。
 */
class DesktopDanmakuSearchTitleTest {

    @Test
    fun `剥掉剧名后面的文件名`() {
        assertEquals("光阴之外", DesktopDanmaku.searchTitle("光阴之外·[G 光！阴]08.mp4[2.33GB]"))
    }

    @Test
    fun `纯文件名也能还原剧名`() {
        assertEquals("光阴之外", DesktopDanmaku.searchTitle("【光阴之外】[1080p]08.mp4"))
    }

    @Test
    fun `正常剧名保持原样`() {
        assertEquals("疯狂动物城2", DesktopDanmaku.searchTitle("疯狂动物城2"))
        assertEquals("赛博朋克·边缘行者", DesktopDanmaku.searchTitle("赛博朋克·边缘行者"))
        assertEquals("第01集", DesktopDanmaku.searchTitle("第01集"))
    }

    @Test
    fun `带体积与画质标签的目录名`() {
        assertEquals("流浪地球2", DesktopDanmaku.searchTitle("流浪地球2 [4K HDR] [18.2GB]"))
    }

    @Test
    fun `清空了也要有兜底`() {
        assertEquals("1080p", DesktopDanmaku.searchTitle("1080p"))
    }
}
