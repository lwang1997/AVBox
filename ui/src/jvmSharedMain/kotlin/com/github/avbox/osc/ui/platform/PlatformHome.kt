package com.github.avbox.osc.ui.platform

/**
 * 首页顶栏左上角的 App 图标。
 * 手机端保留品牌角标；桌面端按要求只显示订阅源名称，不再重复放启动图标。
 */
expect fun platformHomeTopBarLogoVisible(): Boolean
