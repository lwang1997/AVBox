package com.github.avbox.osc.ui.platform

/**
 * 展示用的构建/内核信息。平台在启动时注入；未注入时给占位值。
 */
object PlatformBuildInfo {

    /** 内置 mihomo 内核版本（app 侧 ProxyController.CORE_VERSION；桌面同值）。 */
    var proxyCoreVersion: String = ""
}
