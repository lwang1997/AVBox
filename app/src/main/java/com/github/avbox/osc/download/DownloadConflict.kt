package com.github.avbox.osc.download

import android.app.Activity

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/**
 * 下载同名冲突的一次询问（覆盖 / 跳过 / 加序号）。
 * 由宿主 Activity 的 Compose 树通过 [DownloadConflict.current] 渲染 [com.github.avbox.osc.ui.download.DownloadConflictDialog]，
 * 用户的选择通过回调传回挂起的询问方。
 */
class DownloadConflictPrompt internal constructor(
    val fileName: String,
    private val onResolve: (Int) -> Unit,
) {
    fun overwrite() = resolve(CHOICE_OVERWRITE)

    fun skip() = resolve(CHOICE_SKIP)

    fun keep() = resolve(CHOICE_KEEP)

    /** 点窗外 / 返回键关闭对话框：按保守策略处理（加序号，不覆盖不跳过）。 */
    fun cancel() = keep()

    private fun resolve(choice: Int) {
        if (DownloadConflict.clearCurrent(this)) {
            onResolve(choice)
        }
    }

    companion object {
        const val CHOICE_OVERWRITE = 0
        const val CHOICE_SKIP = 1
        const val CHOICE_KEEP = 2
    }
}

/**
 * 下载同名冲突的三选一询问。批量下载时首个冲突弹一次，同一个选择会被记忆并应用到本批后续冲突。
 */
object DownloadConflict {

    val current: StateFlow<DownloadConflictPrompt?> get() = _current
    private val _current = MutableStateFlow<DownloadConflictPrompt?>(null)

    /**
     * 弹对话框并挂起直到用户选择。
     * 没有可用的前台 Activity（后台批量、Activity 正在销毁）时自动回落「加序号」，
     * 宁可多占空间也不能静默覆盖用户文件。
     */
    suspend fun ask(activity: Activity?, fileName: String): Int = withContext(Dispatchers.Main) {
        val valid = activity?.takeIf { !it.isFinishing && !it.isDestroyed }
            ?: return@withContext DownloadConflictPrompt.CHOICE_KEEP
        val deferred = CompletableDeferred<Int>()
        _current.value = DownloadConflictPrompt(fileName) { deferred.complete(it) }
        try {
            deferred.await()
        } finally {
            // 挂起被取消（Activity 销毁等）时也要把弹窗状态收掉。
            clearCurrent(_current.value)
        }
    }

    internal fun clearCurrent(prompt: DownloadConflictPrompt?): Boolean {
        if (prompt == null) return false
        if (_current.value !== prompt) return false
        _current.value = null
        return true
    }
}
