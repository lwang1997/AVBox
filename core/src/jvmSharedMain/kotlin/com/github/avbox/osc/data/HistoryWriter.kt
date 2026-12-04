package com.github.avbox.osc.data

import com.github.avbox.osc.event.UiChange
import com.github.avbox.osc.event.UiEvents

import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.util.AppLog
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlinx.coroutines.runBlocking

object HistoryWriter {

    /** 平台侧注入仓储（app=AppGraph，desktop=DesktopGraph）；未注入时写入静默丢弃。 */
    @Volatile
    var historyRepository: HistoryRepository? = null

    private val writer: ExecutorService by lazy {
        Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "vod-history-writer") }
    }

    fun write(sourceKey: String, info: VodInfo) {
        writer.execute { writeNow(sourceKey, info) }
    }

    fun touch(sourceKey: String?, info: VodInfo?) {
        val vod = info ?: return
        val vodId = vod.id?.takeIf { it.isNotEmpty() }
        val key = resolveWriteKey(sourceKey, vod)
        if (vodId == null || key.isEmpty()) {
            AppLog.i("echo-history touch skipped key=" + key + " id=" + vod.id)
            return
        }
        writer.execute { touchNow(key, vodId) }
    }

    internal fun resolveWriteKey(sourceKey: String?, info: VodInfo): String =
        sourceKey?.takeIf { it.isNotEmpty() } ?: info.sourceKey.orEmpty()

    private fun touchNow(sourceKey: String, vodId: String) {
        val repo = historyRepository ?: return
        val updated = try {
            runBlocking { repo.touchVodRecord(sourceKey, vodId) }
        } catch (th: Throwable) {
            AppLog.e("HistoryWriter", "echo-history touch failed: " + th, th)
            return
        }
        if (!updated) {
            AppLog.i("echo-history touch no-row key=" + sourceKey + "|" + vodId)
            return
        }
        AppLog.i("echo-history touch key=" + sourceKey + "|" + vodId)
        UiEvents.post(UiChange.HistoryChanged)
    }

    private fun writeNow(sourceKey: String, info: VodInfo) {
        val repo = historyRepository ?: return
        try {
            runBlocking { repo.insertVodRecord(sourceKey, info) }
        } catch (th: Throwable) {
            AppLog.e("HistoryWriter", "echo-history insert failed: " + th, th)
            return
        }
        UiEvents.post(UiChange.HistoryChanged)
    }
}
