package com.github.avbox.osc.ui.platform

/** DoH 服务商列表端口（设置页下拉选项），由平台层注入当前可用的预设 */
object DohOptions {
    var provider: () -> List<String> = { emptyList() }
}
