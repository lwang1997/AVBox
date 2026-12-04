package com.github.avbox.desktop.data

import com.github.avbox.osc.data.CacheRepository
import com.github.avbox.osc.data.CollectRepository
import com.github.avbox.osc.data.DownloadRepository
import com.github.avbox.osc.data.FollowRepository
import com.github.avbox.osc.data.HistoryRepository
import com.github.avbox.osc.data.RoomCacheRepository
import com.github.avbox.osc.data.RoomCollectRepository
import com.github.avbox.osc.data.RoomDownloadRepository
import com.github.avbox.osc.data.RoomFollowRepository
import com.github.avbox.osc.data.RoomHistoryRepository

/** 桌面端 DI 根：仓储复用 :core 的 Room*Repository，DAO 来自 DesktopDatabase。 */
object DesktopGraph {

    lateinit var dataDir: java.io.File

    val historyRepository: HistoryRepository by lazy {
        RoomHistoryRepository { DesktopDatabase.get(dataDir).getVodRecordDao() }
    }

    val collectRepository: CollectRepository by lazy {
        RoomCollectRepository { DesktopDatabase.get(dataDir).getVodCollectDao() }
    }

    val cacheRepository: CacheRepository by lazy {
        RoomCacheRepository { DesktopDatabase.get(dataDir).getCacheDao() }
    }

    val followRepository: FollowRepository by lazy {
        RoomFollowRepository { DesktopDatabase.get(dataDir).getVodFollowDao() }
    }

    val downloadRepository: DownloadRepository by lazy {
        RoomDownloadRepository { DesktopDatabase.get(dataDir).getDownloadTaskDao() }
    }
}
