package com.github.avbox.osc.player.core

/**
 * 内置内核在 `play_type` 里的 id。
 *
 * 放在 `player.core` 是为了让 `osc.base.App` 能判定「某个 id 是不是已知内置内核」
 * 而不必 import 具体实现包（`player.mpv`）：`App` 是进程装配根，一旦 import
 * 具体内核，`base → player.mpv` 这条边就会把两条已有的包环焊成一个大环
 * （门禁 `pkg_cycles` 判为新增环）。
 *
 * 约束：**id 必须小于 10**。`PlaybackStarter` / `PlayContainer` / `PlaybackRetryDelegate`
 * 把 `pl >= 10` 当作「交给外置应用、本进程不播」；`ExternalPlayerLauncher` 只认 13。
 */
object KernelPlayType {

    /** libmpv 内置内核（`MpvKernel.PLAY_TYPE` 与本值同源）。 */
    const val MPV = 9
}
