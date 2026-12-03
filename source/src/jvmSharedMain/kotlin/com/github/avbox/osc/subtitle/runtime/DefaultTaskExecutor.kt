/*
 *                       Copyright (C) of Avery
 *
 *                              _ooOoo_
 *                             o8888888o
 *                             88" . "88
 *                             (| -_- |)
 *                             O\  =  /O
 *                          ____/`- -'\____
 *                        .'  \\|     |//  `.
 *                       /  \\|||  :  |||//  \
 *                      /  _||||| -:- |||||-  \
 *                      |   | \\\  -  /// |   |
 *                      | \_|  ''\- -/''  |   |
 *                      \  .-\__  `-`  ___/-. /
 *                    ___`. .' /- -.- -\  `. . __
 *                 ."" '<  `.___\_<|>_/___.'  >'"".
 *                | | :  `- \`.;`\ _ /`;.`/ - ` : | |
 *                \  \ `-.   \_ __\ /__ _/   .-` /  /
 *           ======`-.____`-.___\_____/___.-`____.-'======
 *                              `=- -='
 *           ^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^
 *              Buddha bless, there will never be bug!!!
 */

package com.github.avbox.osc.subtitle.runtime

import com.github.avbox.shared.core.MainThread

import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 默认任务执行器。
 *
 * 原实现用 `android.os.Handler(Looper.getMainLooper())`；这里改走跨平台的 [MainThread]，
 * 由平台侧注入真正的"主线程"（Android 是主 Looper，桌面是 Swing EDT）。
 */
class DefaultTaskExecutor : TaskExecutor() {

    private val deskIO: ExecutorService = Executors.newFixedThreadPool(3)

    override fun executeOnDeskIO(task: Runnable) {
        deskIO.execute(task)
    }

    override fun postToMainThread(task: Runnable) {
        MainThread.post { task.run() }
    }

    override fun isMainThread(): Boolean = MainThread.isMain()
}
