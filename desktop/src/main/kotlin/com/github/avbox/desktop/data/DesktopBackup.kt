package com.github.avbox.desktop.data

import androidx.room3.withWriteTransaction
import com.github.avbox.osc.data.VodCollect
import com.github.avbox.osc.data.VodFollow
import com.github.avbox.osc.data.VodRecord
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 桌面端本地备份：观看数据（记录 / 收藏 / 追剧）+ 设置（KV）+ 配置缓存 → 单个 zip。
 *
 * 与手机端 `SyncBackup` 的区别：桌面端数据都落在 `~/.avbox`，没有 SAF 授权、代理订阅目录
 * 这类 Android 专有内容；jar 与 HTTP 缓存可随时重下，不进备份。恢复走 DAO 整表替换，
 * 因此不需要重启应用（设置对象里已缓存的 UI 状态由调用方 reload / 提示重启）。
 */
object DesktopBackup {

    private const val APP_ID = "AVBox-Desktop"
    private const val FORMAT_VERSION = 1
    private const val ENTRY_NAME = "avbox-desktop-backup.json"

    private val gson = Gson()

    sealed class ImportResult {
        object Success : ImportResult()
        object Empty : ImportResult()
        data class Failed(val message: String) : ImportResult()
    }

    /** 默认文件名：`avbox-backup_yyyyMMdd_HHmmss.zip`（与手机端同一命名习惯）。 */
    fun defaultFileName(): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return "avbox-backup_$stamp.zip"
    }

    fun backupDir(dataDir: File): File = File(dataDir, "backup")

    /** 导出到用户选择的文件；父目录不存在时自动创建。 */
    suspend fun exportTo(dataDir: File, target: File, versionName: String): File =
        withContext(Dispatchers.IO) {
            val db = DesktopDatabase.get(dataDir)
            val payload = BackupPayload(
                version = versionName,
                exportedAt = System.currentTimeMillis(),
                records = db.getVodRecordDao().getAllRaw().map { it.toDto() },
                collects = db.getVodCollectDao().getAll().map { it.toDto() },
                follows = db.getVodFollowDao().getAllRaw().map { it.toDto() },
                settings = snapshotSettings(),
                configCache = readTextOrNull(File(dataDir, "config_cache.json")),
                configCacheUrl = readTextOrNull(File(dataDir, "config_cache.url")),
            )
            val json = gson.toJson(payload)
            target.parentFile?.mkdirs()
            ZipOutputStream(BufferedOutputStream(target.outputStream())).use { zip ->
                zip.putNextEntry(ZipEntry(ENTRY_NAME))
                zip.write(json.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            AppLog.i(
                "echo-desktop backup exported records=${payload.records.size} " +
                    "collects=${payload.collects.size} follows=${payload.follows.size} " +
                    "settings=${payload.settings.size}",
            )
            target
        }

    /** 读取 zip 备份并整体替换本机观看数据与设置。 */
    suspend fun importFrom(dataDir: File, source: File): ImportResult = withContext(Dispatchers.IO) {
        try {
            val json = readBackupEntry(source)
            val payload = gson.fromJson(json, BackupPayload::class.java)
            if (payload == null || payload.exportedAt <= 0L) {
                return@withContext ImportResult.Failed("不是有效的桌面端备份文件")
            }
            if (payload.format > FORMAT_VERSION) {
                return@withContext ImportResult.Failed("备份版本过新，请升级应用后再恢复")
            }
            if (payload.records.isEmpty() && payload.collects.isEmpty() &&
                payload.follows.isEmpty() && payload.settings.isEmpty()
            ) {
                return@withContext ImportResult.Empty
            }

            val db = DesktopDatabase.get(dataDir)
            db.withWriteTransaction {
                db.getVodRecordDao().apply {
                    clearAll()
                    insertAll(payload.records.map { it.toEntity() })
                }
                db.getVodCollectDao().apply {
                    deleteAll()
                    insertAll(payload.collects.map { it.toEntity() })
                }
                db.getVodFollowDao().apply {
                    clearAll()
                    insertAll(payload.follows.map { it.toEntity() })
                }
            }

            payload.settings.forEach { (key, raw) ->
                if (!isExcluded(key)) runCatching { KV.rawPut(key, raw) }
            }
            payload.configCache?.let {
                runCatching { File(dataDir, "config_cache.json").writeText(it) }
            }
            payload.configCacheUrl?.let {
                runCatching { File(dataDir, "config_cache.url").writeText(it) }
            }
            AppLog.i(
                "echo-desktop backup imported records=${payload.records.size} " +
                    "collects=${payload.collects.size} follows=${payload.follows.size} " +
                    "settings=${payload.settings.size}",
            )
            ImportResult.Success
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            AppLog.e("echo-desktop backup import failed: " + e.message)
            ImportResult.Failed(e.message ?: "读取备份失败")
        }
    }

    // ------------------------------------------------------------------
    // 设置快照：与手机端同一份黑名单思路，只排除「恢复出来就是错的」键
    // ------------------------------------------------------------------

    private val EXCLUDED_KEYS: Set<String> = setOf(
        KVKeys.THUNDER_IMEI,
        KVKeys.THUNDER_MAC,
        KVKeys.SYNC_DEVICE_ID,
        KVKeys.LOCAL_SOURCE_TREES,
        KVKeys.SYNC_DATA_ETAG,
        KVKeys.SYNC_DATA_CACHE,
        KVKeys.SYNC_LAST_SYNC_AT,
        // 站点健康是设备本地判定，跟网络环境走
        KVKeys.SITE_HEALTH_RESULTS,
        KVKeys.SITE_HEALTH_CHECKED_AT,
        KVKeys.SITE_HEALTH_IDLE_LAST_AT,
        KVKeys.SOURCE_HEALTH_SNAPSHOT,
    )

    // desktop_sync_ / desktop_proxy_ 存的是云同步与代理账号密码，不能跟着备份跑
    private val EXCLUDED_PREFIXES =
        listOf("cache_", "jsRuntime_", "boot_", "desktop_window_", "desktop_sync_", "desktop_proxy_")

    private fun isExcluded(key: String): Boolean =
        key in EXCLUDED_KEYS || EXCLUDED_PREFIXES.any { key.startsWith(it) }

    private fun snapshotSettings(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        KV.keys("").forEach { key ->
            if (isExcluded(key)) return@forEach
            runCatching { KV.rawGet(key) }.getOrNull()?.let { out[key] = it }
        }
        return out
    }

    private fun readTextOrNull(file: File): String? =
        runCatching { if (file.isFile) file.readText() else null }.getOrNull()

    private fun readBackupEntry(source: File): String {
        ZipInputStream(source.inputStream().buffered()).use { zip ->
            var entry = zip.nextEntry ?: throw IOException("备份文件为空")
            while (entry.isDirectory) {
                entry = zip.nextEntry ?: throw IOException("备份文件为空")
            }
            val text = zip.readBytes().toString(Charsets.UTF_8)
            if (text.isBlank()) throw IOException("备份文件为空")
            return text
        }
    }

    // ------------------------------------------------------------------
    // zip 内的数据契约：DTO 全部带默认值（Kotlin 会生成无参构造），
    // 缺字段的旧备份也能解析，避免 Gson 绕过构造器后出现 null 非空字段。
    // ------------------------------------------------------------------

    private data class BackupPayload(
        val app: String = APP_ID,
        val format: Int = FORMAT_VERSION,
        val version: String = "",
        val exportedAt: Long = 0L,
        val records: List<RecordDto> = emptyList(),
        val collects: List<CollectDto> = emptyList(),
        val follows: List<FollowDto> = emptyList(),
        val settings: Map<String, String> = emptyMap(),
        val configCache: String? = null,
        val configCacheUrl: String? = null,
    )

    private data class RecordDto(
        val id: Int = 0,
        val vodId: String? = null,
        val updateTime: Long = 0L,
        val sourceKey: String? = null,
        val cid: String? = null,
        val dataJson: String? = null,
    ) {
        fun toEntity(): VodRecord = VodRecord().apply {
            id = this@RecordDto.id
            vodId = this@RecordDto.vodId
            updateTime = this@RecordDto.updateTime
            sourceKey = this@RecordDto.sourceKey
            cid = this@RecordDto.cid
            dataJson = this@RecordDto.dataJson
        }
    }

    private data class CollectDto(
        val id: Int = 0,
        val vodId: String? = null,
        val updateTime: Long = 0L,
        val sourceKey: String? = null,
        val name: String? = null,
        val pic: String? = null,
        val cid: String? = null,
    ) {
        fun toEntity(): VodCollect = VodCollect().apply {
            id = this@CollectDto.id
            vodId = this@CollectDto.vodId
            updateTime = this@CollectDto.updateTime
            sourceKey = this@CollectDto.sourceKey
            name = this@CollectDto.name
            pic = this@CollectDto.pic
            cid = this@CollectDto.cid
        }
    }

    private data class FollowDto(
        val id: Int = 0,
        val vodId: String? = null,
        val sourceKey: String? = null,
        val cid: String? = null,
        val name: String? = null,
        val pic: String? = null,
        val addedTime: Long = 0L,
        val updateDays: String = "",
        val updateHour: Int = 21,
        val reminderEnabled: Boolean = true,
        val updatedAt: Long = 0L,
        val tmdbInfo: String = "",
    ) {
        fun toEntity(): VodFollow = VodFollow().apply {
            id = this@FollowDto.id
            vodId = this@FollowDto.vodId
            sourceKey = this@FollowDto.sourceKey
            cid = this@FollowDto.cid
            name = this@FollowDto.name
            pic = this@FollowDto.pic
            addedTime = this@FollowDto.addedTime
            updateDays = this@FollowDto.updateDays
            updateHour = this@FollowDto.updateHour
            reminderEnabled = this@FollowDto.reminderEnabled
            updatedAt = this@FollowDto.updatedAt
            tmdbInfo = this@FollowDto.tmdbInfo
        }
    }

    private fun VodRecord.toDto(): RecordDto = RecordDto(
        id = id,
        vodId = vodId,
        updateTime = updateTime,
        sourceKey = sourceKey,
        cid = cid,
        dataJson = dataJson,
    )

    private fun VodCollect.toDto(): CollectDto = CollectDto(
        id = id,
        vodId = vodId,
        updateTime = updateTime,
        sourceKey = sourceKey,
        name = name,
        pic = pic,
        cid = cid,
    )

    private fun VodFollow.toDto(): FollowDto = FollowDto(
        id = id,
        vodId = vodId,
        sourceKey = sourceKey,
        cid = cid,
        name = name,
        pic = pic,
        addedTime = addedTime,
        updateDays = updateDays,
        updateHour = updateHour,
        reminderEnabled = reminderEnabled,
        updatedAt = updatedAt,
        tmdbInfo = tmdbInfo,
    )
}
