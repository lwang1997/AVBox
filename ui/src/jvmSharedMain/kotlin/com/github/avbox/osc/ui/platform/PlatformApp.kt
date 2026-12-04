package com.github.avbox.osc.ui.platform

/**
 * 进程级应用动作端口。
 *
 * 目前只有一个「重启应用」：切换语言后需要重建进程让资源覆盖生效。
 * 具体做法两端不同（Android 重新拉起启动 Activity 后自杀；桌面重启子进程），
 * 由 `:app` / `:desktop` 在启动阶段注入。
 */
object PlatformApp {

    var restart: () -> Unit = {}
}
