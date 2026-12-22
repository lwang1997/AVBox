package com.github.avbox.desktop.data

import com.github.avbox.osc.data.CacheEntry
import com.github.avbox.osc.data.EpisodeTotals
import com.github.avbox.osc.data.FollowWatched
import com.github.avbox.osc.data.PlaybackProgress
import com.github.avbox.osc.data.SyncTombstones
import com.github.avbox.osc.data.SyncTrackCleanup
import com.github.avbox.osc.data.WatchProgressStore
import com.github.avbox.osc.data.VodCollect
import com.github.avbox.osc.data.VodFollow
import com.github.avbox.osc.data.VodRecord
import com.github.avbox.osc.data.WatchProgressIndex
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.MD5
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 桌面端双向同步快照：与手机端 `SyncModels/SyncMerger/SyncSnapshot` 同一份 JSON 契约，
 * 因此两端可以读写同一个 `avbox-sync-data.json` 并做 Last-Write-Wins 合并。
 *
 * 桌面端只同步「数据类」：历史 / 收藏 / 追剧 / 进度 / 百分比 / 集数 / 打卡 / 轨道记忆，
 * 不含代理订阅与设置白名单（设置走独立的 [DesktopSyncSettingsEnvelope] 文件）。
 */

data class DesktopSyncEnvelope(
    val schema: Int = 1,
    val deviceId: String = "",
    val exportedAt: Long = 0L,
    val appVersion: String = "",
    val data: DesktopSyncData? = null,
)

/** PC ↔ PC 设置同步信封（独立文件，与 app 的 avbox-sync-settings.json 隔离）。 */
data class DesktopSyncSettingsEnvelope(
    val schema: Int = 1,
    val deviceId: String = "",
    val exportedAt: Long = 0L,
    val values: Map<String, String> = emptyMap(),
)

data class DesktopSyncData(
    val history: List<DesktopSyncHistory> = emptyList(),
    val collect: List<DesktopSyncCollect> = emptyList(),
    val follow: List<DesktopSyncFollow> = emptyList(),
    val progress: List<DesktopSyncProgress> = emptyList(),
    val percent: Map<String, String> = emptyMap(),
    val totals: Map<String, String> = emptyMap(),
    val watched: Map<String, String> = emptyMap(),
    val tracks: Map<String, String> = emptyMap(),
    val tombstones: Map<String, Long> = emptyMap(),
)

data class DesktopSyncHistory(
    val cid: String? = null,
    val sourceKey: String? = null,
    val vodId: String? = null,
    val updateTime: Long = 0L,
    val dataJson: String? = null,
)

data class DesktopSyncCollect(
    val cid: String? = null,
    val sourceKey: String? = null,
    val vodId: String? = null,
    val updateTime: Long = 0L,
    val name: String? = null,
    val pic: String? = null,
)

data class DesktopSyncFollow(
    val cid: String? = null,
    val sourceKey: String? = null,
    val vodId: String? = null,
    val addedTime: Long = 0L,
    val name: String? = null,
    val pic: String? = null,
    val updateDays: String = "",
    val updateHour: Int = 21,
    val tmdbInfo: String = "",
    val reminderEnabled: Boolean = true,
    val updatedAt: Long = 0L,
)

data class DesktopSyncProgress(
    val owner: String = "",
    val ep: String = "",
    val positionMs: Long = 0L,
    val at: Long = 0L,
)

object DesktopSyncMerger {

    fun merge(
        local: DesktopSyncData,
        remote: DesktopSyncData,
        now: Long,
        syncHistory: Boolean = true,
        syncCollect: Boolean = true,
        syncFollow: Boolean = true,
        syncProgress: Boolean = true,
    ): DesktopSyncData {
        val historyMerged = mergeByKey(
            local.history, remote.history,
            key = { businessKey(it.cid, it.sourceKey, it.vodId) },
            merge = { a, b -> if (a.updateTime >= b.updateTime) a else b },
        )
        val collectMerged = mergeByKey(
            local.collect, remote.collect,
            key = { businessKey(it.cid, it.sourceKey, it.vodId) },
            merge = { a, b -> if (a.updateTime >= b.updateTime) a else b },
        )
        val followMerged = mergeByKey(
            local.follow, remote.follow,
            key = { businessKey(it.cid, it.sourceKey, it.vodId) },
            merge = { a, b -> if (followStamp(a) >= followStamp(b)) a else b },
        )
        val progressMerged = mergeProgress(local.progress, remote.progress)

        val tombs = HashMap<String, Long>()
        listOf(local.tombstones, remote.tombstones).forEach { map ->
            map.forEach { (key, at) -> if (at > (tombs[key] ?: 0L)) tombs[key] = at }
        }
        val history = if (!syncHistory) {
            emptyList()
        } else {
            historyMerged.filterNot {
                SyncTombstones.isDeleted(
                    tombs, SyncTombstones.historyKey(it.cid, it.sourceKey, it.vodId), it.updateTime, now,
                ) || SyncTombstones.isCleared(
                    tombs, SyncTombstones.KIND_HISTORY, it.cid, it.updateTime, now,
                )
            }
        }
        val collect = if (!syncCollect) {
            emptyList()
        } else {
            collectMerged.filterNot {
                SyncTombstones.isDeleted(
                    tombs, SyncTombstones.collectKey(it.cid, it.sourceKey, it.vodId), it.updateTime, now,
                ) || SyncTombstones.isCleared(
                    tombs, SyncTombstones.KIND_COLLECT, it.cid, it.updateTime, now,
                )
            }
        }
        val follow = if (!syncFollow) {
            emptyList()
        } else {
            followMerged.filterNot {
                SyncTombstones.isDeleted(
                    tombs, SyncTombstones.followKey(it.cid, it.sourceKey, it.vodId), it.addedTime, now,
                ) || SyncTombstones.isCleared(
                    tombs, SyncTombstones.KIND_FOLLOW, it.cid, it.addedTime, now,
                )
            }
        }

        val historyOwners = history.mapTo(HashSet()) { it.sourceKey.orEmpty() + "|" + it.vodId.orEmpty() }
        val historyContentKeys = history.mapTo(HashSet()) { it.sourceKey.orEmpty() + "@" + it.vodId.orEmpty() }
        val followOwners = follow.mapTo(HashSet()) { it.sourceKey.orEmpty() + "|" + it.vodId.orEmpty() }

        val historyOwnerTombs = if (syncHistory) {
            SyncTombstones.deletedOwners(tombs, SyncTombstones.KIND_HISTORY, now)
        } else {
            emptyMap()
        }
        val historyClearAt = if (syncHistory) {
            SyncTombstones.clearTime(tombs, SyncTombstones.KIND_HISTORY, now)
        } else {
            null
        }
        val historyContentTombs = if (syncHistory) {
            SyncTombstones.deletedRecords(tombs, SyncTombstones.KIND_HISTORY, now)
                .mapTo(HashSet()) { it.sourceKey + "@" + it.vodId }
        } else {
            emptySet()
        }
        val followOwnerTombs = if (syncFollow) {
            SyncTombstones.deletedOwners(tombs, SyncTombstones.KIND_FOLLOW, now)
        } else {
            emptyMap()
        }
        val followClearAt = if (syncFollow) {
            SyncTombstones.clearTime(tombs, SyncTombstones.KIND_FOLLOW, now)
        } else {
            null
        }

        val progressTombs = SyncTombstones.deletedProgress(tombs, now)
        val progress = if (!syncProgress) {
            emptyList()
        } else {
            progressMerged.filterNot { it ->
                val pTomb = progressTombs[it.ep] ?: 0L
                val hTomb = maxOf(historyOwnerTombs[it.owner] ?: 0L, historyClearAt ?: 0L)
                (pTomb > 0L && pTomb >= it.at) || (hTomb > 0L && hTomb >= it.at)
            }
        }

        val percentMerged = mergeKVMap(local.percent, remote.percent) { rawTime(it) }
        val percent = if (!syncProgress) {
            emptyMap()
        } else {
            percentMerged.filterKeys { owner ->
                val at = rawTime(percentMerged[owner].orEmpty())
                val tomb = maxOf(historyOwnerTombs[owner] ?: 0L, historyClearAt ?: 0L)
                !(tomb > 0L && tomb >= at)
            }
        }
        val totals = if (!syncProgress) {
            emptyMap()
        } else {
            mergeKVMap(local.totals, remote.totals) { 0L }.filterKeys { owner ->
                !(owner !in historyOwners && (historyOwnerTombs.containsKey(owner) || historyClearAt != null))
            }
        }
        val watched = if (!syncFollow) {
            emptyMap()
        } else {
            mergeKVMap(local.watched, remote.watched) { it.toLongOrNull() ?: 0L }.filterKeys { rawKey ->
                val owner = FollowWatched.ownerFromKey(rawKey)
                !(owner !in followOwners && (followOwnerTombs.containsKey(owner) || followClearAt != null))
            }
        }
        val tracks = if (!syncProgress) {
            emptyMap()
        } else {
            mergeKVMap(local.tracks, remote.tracks) { 0L }.filterKeys { key ->
                val contentKey = key.removePrefix("track_mem_").substringBeforeLast('_')
                !(contentKey !in historyContentKeys &&
                    (contentKey in historyContentTombs || historyClearAt != null))
            }
        }

        return DesktopSyncData(
            history = history,
            collect = collect,
            follow = follow,
            progress = progress,
            percent = percent,
            totals = totals,
            watched = watched,
            tracks = tracks,
            tombstones = tombs,
        )
    }

    private fun businessKey(cid: String?, sourceKey: String?, vodId: String?): String =
        listOf(cid.orEmpty(), sourceKey.orEmpty(), vodId.orEmpty()).joinToString("\u0001")

    private fun followStamp(entry: DesktopSyncFollow): Long = maxOf(entry.addedTime, entry.updatedAt)

    private fun <T> mergeByKey(
        local: List<T>,
        remote: List<T>,
        key: (T) -> String,
        merge: (T, T) -> T,
    ): List<T> {
        val best = LinkedHashMap<String, T>()
        local.forEach { best[key(it)] = it }
        remote.forEach { item ->
            val k = key(item)
            val cur = best[k]
            best[k] = if (cur == null) item else merge(cur, item)
        }
        return best.values.toList()
    }

    private fun mergeProgress(
        local: List<DesktopSyncProgress>,
        remote: List<DesktopSyncProgress>,
    ): List<DesktopSyncProgress> {
        val best = LinkedHashMap<String, DesktopSyncProgress>()
        local.forEach { best[it.ep] = it }
        remote.forEach { item ->
            val cur = best[item.ep]
            if (cur == null || item.at >= cur.at) best[item.ep] = item
        }
        val ownerAt = HashMap<String, Long>()
        best.values.forEach { ownerAt[it.owner] = maxOf(ownerAt[it.owner] ?: 0L, it.at) }
        return best.values.map { it.copy(at = ownerAt[it.owner] ?: it.at) }
    }

    private fun mergeKVMap(
        local: Map<String, String>,
        remote: Map<String, String>,
        timeOf: (String) -> Long,
    ): Map<String, String> {
        val out = LinkedHashMap(local)
        remote.forEach { (key, value) ->
            val cur = out[key]
            if (cur == null || timeOf(value) >= timeOf(cur)) out[key] = value
        }
        return out
    }

    private fun rawTime(raw: String): Long {
        val json = if (raw.startsWith("\u0001json:")) raw.substring("\u0001json:".length) else raw
        return runCatching { JsonParser.parseString(json).asJsonObject.get("t")?.asLong ?: 0L }
            .getOrDefault(0L)
    }
}

object DesktopSyncSnapshot {

    private const val KEY_PERCENT = "playback_progress"
    private const val KEY_TOTALS = "episode_totals"
    private const val KEY_WATCHED = "follow_watched"
    private const val TRACK_PREFIX = "track_mem_"

    private val gson = Gson()

    suspend fun export(dataDir: File): DesktopSyncData {
        val db = DesktopDatabase.get(dataDir)
        val history = db.getVodRecordDao().getAllRaw().map {
            DesktopSyncHistory(it.cid, it.sourceKey, it.vodId, it.updateTime, it.dataJson)
        }
        val collect = db.getVodCollectDao().getAll().map {
            DesktopSyncCollect(it.cid, it.sourceKey, it.vodId, it.updateTime, it.name, it.pic)
        }
        val follow = db.getVodFollowDao().getAllRaw().map {
            DesktopSyncFollow(
                it.cid, it.sourceKey, it.vodId, it.addedTime, it.name, it.pic,
                it.updateDays, it.updateHour, it.tmdbInfo, it.reminderEnabled, it.updatedAt,
            )
        }

        val progress = ArrayList<DesktopSyncProgress>()
        KV.keys(WatchProgressIndex.KEY_PREFIX).forEach { indexKey ->
            val owner = WatchProgressIndex.ownerOf(indexKey)
            val entry = WatchProgressIndex.decode(KV.get(indexKey, "")) ?: return@forEach
            for (ep in entry.eps) {
                val hashed = MD5.string2MD5(ep) ?: continue
                val cached = db.getCacheDao().getCache(hashed)?.data ?: continue
                val position = toLong(cached) ?: continue
                progress.add(DesktopSyncProgress(owner, ep, position, entry.at))
            }
        }

        val tracks = HashMap<String, String>()
        KV.keys(TRACK_PREFIX).forEach { key ->
            KV.rawGet(key)?.let { tracks[key] = it }
        }

        return DesktopSyncData(
            history = history,
            collect = collect,
            follow = follow,
            progress = progress,
            percent = readMapRaw(KEY_PERCENT),
            totals = readMapRaw(KEY_TOTALS),
            watched = readMapRaw(KEY_WATCHED),
            tracks = tracks,
            tombstones = SyncTombstones.read(),
        )
    }

    /**
     * 应用合并后的快照：按业务键 upsert，不动已有 id；
     * 并按删除墓碑真正删掉本地记录及其派生数据（进度 / 百分比 / 集数 / 打卡 / 轨道记忆）。
     */
    suspend fun apply(
        dataDir: File,
        data: DesktopSyncData,
        syncHistory: Boolean = true,
        syncCollect: Boolean = true,
        syncFollow: Boolean = true,
        syncProgress: Boolean = true,
    ) {
        val db = DesktopDatabase.get(dataDir)
        val now = System.currentTimeMillis()

        val historyDao = db.getVodRecordDao()
        data.history.forEach { e ->
            if (e.vodId.isNullOrEmpty()) return@forEach
            val record = historyDao.getVodRecord(e.cid, e.sourceKey, e.vodId) ?: VodRecord()
            record.cid = e.cid
            record.sourceKey = e.sourceKey
            record.vodId = e.vodId
            record.updateTime = e.updateTime
            record.dataJson = e.dataJson
            historyDao.insert(record)
        }

        val collectDao = db.getVodCollectDao()
        data.collect.forEach { e ->
            if (e.vodId.isNullOrEmpty()) return@forEach
            val record = collectDao.getVodCollect(e.cid, e.sourceKey, e.vodId) ?: VodCollect()
            record.cid = e.cid
            record.sourceKey = e.sourceKey
            record.vodId = e.vodId
            record.updateTime = e.updateTime
            record.name = e.name
            record.pic = e.pic
            collectDao.insert(record)
        }

        val followDao = db.getVodFollowDao()
        data.follow.forEach { e ->
            if (e.vodId.isNullOrEmpty()) return@forEach
            val record = followDao.getVodFollow(e.cid, e.sourceKey, e.vodId) ?: VodFollow()
            if (record.id == 0) {
                record.cid = e.cid
                record.sourceKey = e.sourceKey
                record.vodId = e.vodId
                record.addedTime = e.addedTime
            }
            record.name = e.name
            record.pic = e.pic
            record.updateDays = e.updateDays
            record.updateHour = e.updateHour
            record.tmdbInfo = e.tmdbInfo
            record.reminderEnabled = e.reminderEnabled
            record.updatedAt = e.updatedAt
            followDao.insert(record)
        }

        // 墓碑取并集（时间戳大者）
        val tombstones = SyncTombstones.read()
        data.tombstones.forEach { (key, at) ->
            if (at > (tombstones[key] ?: 0L)) tombstones[key] = at
        }
        SyncTombstones.write(tombstones)

        // 单条删除 / 清空：真正删掉本地仍存在的记录
        if (syncHistory) {
            val historyDao = db.getVodRecordDao()
            historyDao.getAllRaw().forEach { r ->
                if (
                    SyncTombstones.isDeleted(
                        tombstones,
                        SyncTombstones.historyKey(r.cid, r.sourceKey, r.vodId),
                        r.updateTime,
                        now,
                    ) || SyncTombstones.isCleared(
                        tombstones,
                        SyncTombstones.KIND_HISTORY,
                        r.cid,
                        r.updateTime,
                        now,
                    )
                ) {
                    historyDao.deleteByKey(r.cid, r.sourceKey, r.vodId)
                }
            }
        }
        if (syncCollect) {
            val collectDao = db.getVodCollectDao()
            collectDao.getAll().forEach { r ->
                if (
                    SyncTombstones.isDeleted(
                        tombstones,
                        SyncTombstones.collectKey(r.cid, r.sourceKey, r.vodId),
                        r.updateTime,
                        now,
                    ) || SyncTombstones.isCleared(
                        tombstones,
                        SyncTombstones.KIND_COLLECT,
                        r.cid,
                        r.updateTime,
                        now,
                    )
                ) {
                    collectDao.deleteByKey(r.cid, r.sourceKey, r.vodId)
                }
            }
        }
        if (syncFollow) {
            val followDao = db.getVodFollowDao()
            followDao.getAllRaw().forEach { r ->
                if (
                    SyncTombstones.isDeleted(
                        tombstones,
                        SyncTombstones.followKey(r.cid, r.sourceKey, r.vodId),
                        r.addedTime,
                        now,
                    ) || SyncTombstones.isCleared(
                        tombstones,
                        SyncTombstones.KIND_FOLLOW,
                        r.cid,
                        r.addedTime,
                        now,
                    )
                ) {
                    followDao.deleteByKey(r.cid, r.sourceKey, r.vodId)
                }
            }
        }

        val cacheDao = db.getCacheDao()
        data.progress.forEach { e ->
            if (e.ep.isEmpty() || e.positionMs <= 0) return@forEach
            val hashed = MD5.string2MD5(e.ep) ?: return@forEach
            val entry = cacheDao.getCache(hashed) ?: CacheEntry()
            entry.key = hashed
            entry.data = toBytes(e.positionMs)
            cacheDao.save(entry)
            if (e.owner.isNotEmpty()) {
                val indexKey = WatchProgressIndex.keyOf(e.owner)
                KV.put(indexKey, WatchProgressIndex.withEp(KV.get(indexKey, ""), e.ep, e.at))
            }
        }

        applyMapRaw(KEY_PERCENT, data.percent)
        applyMapRaw(KEY_TOTALS, data.totals)
        applyMapRaw(KEY_WATCHED, data.watched)
        data.tracks.forEach { (key, raw) ->
            if (key.startsWith(TRACK_PREFIX)) KV.rawPut(key, raw)
        }

        // 删除墓碑也清掉由历史记录派生的数据，避免“记录删了但进度还在”
        if (syncProgress) {
            WatchProgressStore.pruneDeletedByTombstones(tombstones, now, syncHistory)
            if (syncHistory) {
                val historyRows = db.getVodRecordDao().getAllRaw()
                val historyOwners = historyRows.mapTo(HashSet()) {
                    it.sourceKey.orEmpty() + "|" + it.vodId.orEmpty()
                }
                val historyContentKeys = historyRows.mapTo(HashSet()) {
                    it.sourceKey.orEmpty() + "@" + it.vodId.orEmpty()
                }
                PlaybackProgress.pruneDeleted(tombstones, now)
                EpisodeTotals.pruneDeleted(tombstones, now, historyOwners)
                SyncTrackCleanup.prune(tombstones, now, historyContentKeys)
            }
        }
        if (syncFollow) {
            val followOwners = db.getVodFollowDao().getAllRaw().mapTo(HashSet()) {
                it.sourceKey.orEmpty() + "|" + it.vodId.orEmpty()
            }
            FollowWatched.pruneDeleted(tombstones, now, followOwners)
        }

        PlaybackProgress.reload()
    }

    private fun readMapRaw(key: String): Map<String, String> {
        val raw = KV.rawGet(key) ?: return emptyMap()
        val json = if (raw.startsWith("\u0001json:")) raw.substring("\u0001json:".length) else raw
        return runCatching {
            val type = object : TypeToken<Map<String, String>>() {}.type
            gson.fromJson<Map<String, String>>(json, type) ?: emptyMap()
        }.getOrDefault(emptyMap())
    }

    private fun applyMapRaw(key: String, incoming: Map<String, String>) {
        if (incoming.isEmpty()) return
        val current = LinkedHashMap(readMapRaw(key))
        current.putAll(incoming)
        KV.rawPut(key, "\u0001json:" + gson.toJson(current))
    }

    private fun toLong(bytes: ByteArray): Long? = runCatching {
        ObjectInputStream(ByteArrayInputStream(bytes)).use { it.readObject() as? Long }
    }.getOrNull()

    private fun toBytes(value: Long): ByteArray = runCatching {
        ByteArrayOutputStream().use { out ->
            ObjectOutputStream(out).use { it.writeObject(value) }
            out.toByteArray()
        }
    }.getOrDefault(ByteArray(0))
}

/**
 * 快照压缩/加密：与手机端 `SyncCrypto` 完全同格式（GZIP_MAGIC / SEAL_MAGIC + 标准 Base64），
 * 因此桌面端写出的文件手机端能解开，反之亦然。
 */
object DesktopSyncCrypto {

    private const val SEAL_MAGIC = "AVBX1:"
    private const val GZIP_MAGIC = "AVBXG1:"
    private const val CIPHER = "AES/GCM/NoPadding"
    private const val KDF = "PBKDF2WithHmacSHA256"
    private const val ITERATIONS = 120_000
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val TAG_BYTES = 16

    private val random = SecureRandom()

    fun seal(plain: String, password: String): String {
        val compressed = gzip(plain.toByteArray(Charsets.UTF_8))
        if (password.isEmpty()) {
            return GZIP_MAGIC + Base64.getEncoder().encodeToString(compressed)
        }
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(password, salt), GCMParameterSpec(128, iv))
        val payload = salt + iv + cipher.doFinal(compressed)
        return SEAL_MAGIC + Base64.getEncoder().encodeToString(payload)
    }

    fun open(raw: String, password: String): String = when {
        raw.startsWith(SEAL_MAGIC) -> openSealed(raw, password)
        raw.startsWith(GZIP_MAGIC) -> openGzip(raw)
        else -> raw
    }

    private fun openSealed(raw: String, password: String): String {
        if (password.isEmpty()) throw IllegalArgumentException("需要同步加密密码")
        val payload = runCatching { Base64.getDecoder().decode(raw.substring(SEAL_MAGIC.length)) }
            .getOrElse { throw IllegalArgumentException("同步文件已损坏") }
        if (payload.size <= SALT_BYTES + IV_BYTES + TAG_BYTES) {
            throw IllegalArgumentException("同步文件已损坏")
        }
        val salt = payload.copyOfRange(0, SALT_BYTES)
        val iv = payload.copyOfRange(SALT_BYTES, SALT_BYTES + IV_BYTES)
        val body = payload.copyOfRange(SALT_BYTES + IV_BYTES, payload.size)
        return try {
            decrypt(password, salt, iv, body)
        } catch (e: GeneralSecurityException) {
            // 兼容旧 Android（无 PBKDF2WithHmacSHA256 时回退 SHA1）写出的密文
            runCatching { decrypt(password, salt, iv, body, "PBKDF2WithHmacSHA1") }
                .getOrElse { throw IllegalArgumentException("同步密码错误") }
        } catch (e: IOException) {
            throw IllegalArgumentException("同步文件已损坏")
        }
    }

    private fun decrypt(
        password: String,
        salt: ByteArray,
        iv: ByteArray,
        body: ByteArray,
        algorithm: String = KDF,
    ): String {
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.DECRYPT_MODE, deriveKey(password, salt, algorithm), GCMParameterSpec(128, iv))
        return String(gunzip(cipher.doFinal(body)), Charsets.UTF_8)
    }

    private fun openGzip(raw: String): String {
        val bytes = runCatching { Base64.getDecoder().decode(raw.substring(GZIP_MAGIC.length)) }
            .getOrElse { throw IllegalArgumentException("同步文件已损坏") }
        return try {
            String(gunzip(bytes), Charsets.UTF_8)
        } catch (e: IOException) {
            throw IllegalArgumentException("同步文件已损坏")
        }
    }

    private fun deriveKey(
        password: String,
        salt: ByteArray,
        algorithm: String = KDF,
    ): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, ITERATIONS, KEY_BITS)
        val factory = SecretKeyFactory.getInstance(algorithm)
        return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
    }

    private fun gzip(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(data) }
        return out.toByteArray()
    }

    private fun gunzip(data: ByteArray): ByteArray =
        GZIPInputStream(ByteArrayInputStream(data)).use { it.readBytes() }
}
