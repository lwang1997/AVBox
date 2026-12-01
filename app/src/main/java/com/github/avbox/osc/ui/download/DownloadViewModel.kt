package com.github.avbox.osc.ui.download

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast

import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope

import com.github.avbox.osc.R
import com.github.avbox.osc.bean.DownloadStatus
import com.github.avbox.osc.bean.DownloadTask
import com.github.avbox.osc.download.DownloadManager
import com.github.avbox.osc.download.DownloadStorage
import com.github.avbox.osc.util.AppLog

import java.io.File
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class DownloadViewModel : ViewModel() {

    val tasks: StateFlow<List<DownloadTask>> = DownloadManager.tasks

    fun pause(id: String) = DownloadManager.pause(id)

    fun resume(id: String) = DownloadManager.resume(id)

    fun cancel(id: String) = DownloadManager.cancel(id)

    fun retry(id: String) = DownloadManager.retry(id)

    fun delete(id: String, deleteFile: Boolean) {
        viewModelScope.launch {
            runCatching { DownloadManager.delete(id, deleteFile) }
                .onFailure { AppLog.e("DownloadManager", it) }
        }
    }

    fun clearCompleted() {
        viewModelScope.launch {
            tasks.value
                .filter { it.status == DownloadStatus.COMPLETED }
                .forEach { runCatching { DownloadManager.delete(it.id, true) } }
        }
    }

    fun open(context: Context, task: DownloadTask) {
        val raw = DownloadStorage.playableUri(task) ?: return
        val ext = task.fileName.substringAfterLast('.', "")
        val uri = viewUri(context, raw) ?: return
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, DownloadStorage.mimeForExtension(ext))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
            .onFailure {
                AppLog.e("DownloadManager", it)
                Toast.makeText(context, context.getString(R.string.download_open_external_failed), Toast.LENGTH_SHORT).show()
            }
    }

    /** App 内播放：交给内置播放器，不再依赖系统里装了哪个播放器。 */
    fun play(context: Context, task: DownloadTask) {
        if (DownloadStorage.playableUri(task) == null) return
        runCatching { LocalPlayActivity.start(context, task.id) }
            .onFailure { AppLog.e("DownloadManager", it) }
    }

    /**
     * Android 7+ 不允许把 file:// 直接交给别的应用，先换成 FileProvider 的 content://；
     * MediaStore 出来的 content:// 本身已带读权限，原样用。
     */
    private fun viewUri(context: Context, raw: String): Uri? {
        if (!raw.startsWith("file://")) return Uri.parse(raw)
        val path = Uri.parse(raw).path ?: return null
        return runCatching {
            FileProvider.getUriForFile(context, context.packageName + ".fileprovider", File(path))
        }.getOrElse {
            AppLog.e("DownloadManager", it)
            null
        }
    }
}
