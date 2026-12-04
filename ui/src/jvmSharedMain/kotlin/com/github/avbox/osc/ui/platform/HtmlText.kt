package com.github.avbox.osc.ui.platform

/**
 * HTML 片段转纯文本。Android 走 `android.text.Html`（与旧实现一致）；
 * 桌面端用正则剥标签 + 常见实体解码（详情简介只含简单标签，够用）。
 */
expect fun htmlToPlainText(html: String): String
