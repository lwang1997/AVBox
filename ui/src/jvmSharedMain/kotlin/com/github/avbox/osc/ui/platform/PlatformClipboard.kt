package com.github.avbox.osc.ui.platform

/** 剪贴板接缝（复制分享链接、订阅地址等） */
expect object PlatformClipboard {
    fun copy(text: String)
    fun paste(): String?
}
