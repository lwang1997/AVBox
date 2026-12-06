package com.github.avbox.desktop.data

import com.github.avbox.osc.data.AppDataBase
import com.github.avbox.osc.data.HistoryWriter
import com.github.avbox.osc.data.MIGRATION_1_2
import com.github.avbox.osc.data.MIGRATION_2_3
import com.github.avbox.osc.data.MIGRATION_3_4
import com.github.avbox.osc.data.MIGRATION_4_5
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.io.File
import kotlinx.coroutines.Dispatchers

/**
 * 桌面端 Room 数据库（与手机端同一套 :core 实体/DAO，sqlite-bundled 驱动，
 * 对齐原作者 room3-runtime-jvm + sqlite-bundled-jvm 方案）。
 */
object DesktopDatabase {

    private const val DB_NAME = "tvbox.v4.db"

    @Volatile
    private var instance: AppDataBase? = null

    @Volatile
    private var dataDirRef: File? = null

    fun get(dataDir: File): AppDataBase {
        dataDirRef = dataDir
        return instance ?: synchronized(this) {
            instance ?: build(dataDir).also {
                instance = it
                // :core 的 HistoryWriter 走可插拔仓储（app=AppGraph，desktop=DesktopGraph）
                HistoryWriter.historyRepository = DesktopGraph.historyRepository
            }
        }
    }

    /** 已初始化的数据目录（播放器等组件存放临时资源用）。 */
    fun dataDir(): File? = dataDirRef

    private fun build(dataDir: File): AppDataBase {
        val dbFile = File(dataDir, DB_NAME)
        return Room.databaseBuilder<AppDataBase>(dbFile.absolutePath)
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
            .build()
    }
}
