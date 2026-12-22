package com.github.avbox.osc.data

import com.github.avbox.osc.util.KV
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

/**
 * 同步删除墓碑。不新增 Room 表 / 不改 schema，借用 MMKV 单键存 JSON map。
 * 键格式：
 *   H<SEP>cid<SEP>sourceKey<SEP>vodId   历史单条删除
 *   C<SEP>cid<SEP>sourceKey<SEP>vodId   收藏单条删除
 *   F<SEP>cid<SEP>sourceKey<SEP>vodId   追剧单条删除
 *   P<SEP>progressKey                   进度单条删除
 *   X<SEP>kind<SEP>cid                  某类型按 cid 清空
 */
object SyncTombstones {

    const val KIND_HISTORY = "H"
    const val KIND_COLLECT = "C"
    const val KIND_FOLLOW = "F"
    const val KIND_PROGRESS = "P"
    const val KIND_CLEAR = "X"

    private const val SEP = "\u0001"
    private const val KEY = "sync_tombstones"

    private val gson = Gson()
    private val mapType = object : TypeToken<HashMap<String, Long>>() {}.type

    @Synchronized
    fun read(): HashMap<String, Long> = readLocked()

    private fun readLocked(): HashMap<String, Long> {
        val raw = KV.get(KEY, "")
        if (raw.isNullOrEmpty()) return HashMap()
        return try {
            gson.fromJson<HashMap<String, Long>>(raw, mapType) ?: HashMap()
        } catch (e: Exception) {
            HashMap()
        }
    }

    @Synchronized
    fun write(map: Map<String, Long>) {
        KV.put(KEY, gson.toJson(map))
    }

    @Synchronized
    fun mark(kind: String, cid: String?, sourceKey: String?, vodId: String?, at: Long = System.currentTimeMillis()) {
        val key = listOf(kind, cid.orEmpty(), sourceKey.orEmpty(), vodId.orEmpty()).joinToString(SEP)
        putMax(key, at)
    }

    @Synchronized
    fun markProgress(progressKey: String, at: Long = System.currentTimeMillis()) {
        if (progressKey.isEmpty()) return
        putMax(KIND_PROGRESS + SEP + progressKey, at)
    }

    @Synchronized
    fun markClear(kind: String, cid: String?, at: Long = System.currentTimeMillis()) {
        putMax(listOf(KIND_CLEAR, kind, cid.orEmpty()).joinToString(SEP), at)
    }

    @Synchronized
    private fun putMax(key: String, at: Long) {
        val map = readLocked()
        val old = map[key] ?: 0L
        if (at > old) {
            map[key] = at
            KV.put(KEY, gson.toJson(map))
        }
    }

    fun historyKey(cid: String?, sourceKey: String?, vodId: String?): String =
        listOf(KIND_HISTORY, cid.orEmpty(), sourceKey.orEmpty(), vodId.orEmpty()).joinToString(SEP)

    fun collectKey(cid: String?, sourceKey: String?, vodId: String?): String =
        listOf(KIND_COLLECT, cid.orEmpty(), sourceKey.orEmpty(), vodId.orEmpty()).joinToString(SEP)

    fun followKey(cid: String?, sourceKey: String?, vodId: String?): String =
        listOf(KIND_FOLLOW, cid.orEmpty(), sourceKey.orEmpty(), vodId.orEmpty()).joinToString(SEP)

    fun progressKey(progressKey: String): String = KIND_PROGRESS + SEP + progressKey

    fun clearKey(kind: String, cid: String?): String =
        listOf(KIND_CLEAR, kind, cid.orEmpty()).joinToString(SEP)

    /**
     * 单条墓碑是否删掉这条记录：墓碑时间必须不晚于当前时间（忽略时钟异常的未来墓碑），
     * 且不早于记录自身的更新时间；删除之后重新产生的记录（时间戳更新）不受影响。
     */
    fun isDeleted(tombstones: Map<String, Long>, key: String, recordTime: Long, now: Long): Boolean {
        val at = tombstones[key] ?: return false
        if (at > now) return false
        return at >= recordTime
    }

    /**
     * 清空墓碑是否覆盖这条记录。兼容按 cid 清空与全局清空（cid 为空）。
     * 同样按记录时间判断，避免清空之后重新添加的记录被永久过滤。
     */
    fun isCleared(
        tombstones: Map<String, Long>,
        kind: String,
        cid: String?,
        recordTime: Long,
        now: Long,
    ): Boolean {
        val scoped = tombstones[clearKey(kind, cid)]
        val global = tombstones[clearKey(kind, "")]
        val at = maxOf(
            if (scoped != null && scoped <= now && scoped >= recordTime) scoped else 0L,
            if (global != null && global <= now && global >= recordTime) global else 0L,
        )
        return at > 0L
    }

    /** 某类记录的单条墓碑列表（只含不晚于 now 的项）。 */
    data class DeletedRecord(
        val cid: String,
        val sourceKey: String,
        val vodId: String,
        val at: Long,
    )

    fun deletedRecords(tombstones: Map<String, Long>, kind: String, now: Long): List<DeletedRecord> {
        val out = ArrayList<DeletedRecord>()
        tombstones.forEach { (key, at) ->
            if (at > now) return@forEach
            val parts = key.split(SEP)
            if (parts.size >= 4 && parts[0] == kind) {
                out.add(DeletedRecord(parts[1], parts[2], parts[3], at))
            }
        }
        return out
    }

    /** 按 owner（sourceKey|vodId）聚合某类单条墓碑的最新删除时间。 */
    fun deletedOwners(tombstones: Map<String, Long>, kind: String, now: Long): Map<String, Long> {
        val out = HashMap<String, Long>()
        deletedRecords(tombstones, kind, now).forEach { record ->
            val owner = record.sourceKey + "|" + record.vodId
            if (record.at > (out[owner] ?: 0L)) out[owner] = record.at
        }
        return out
    }

    /** 某类清空墓碑的最新时间（含按 cid 与全局清空）。 */
    fun clearTime(tombstones: Map<String, Long>, kind: String, now: Long): Long? {
        var latest: Long? = null
        tombstones.forEach { (key, at) ->
            if (at > now) return@forEach
            val parts = key.split(SEP)
            if (parts.size >= 3 && parts[0] == KIND_CLEAR && parts[1] == kind) {
                if (latest == null || at > latest) latest = at
            }
        }
        return latest
    }

    /** 进度单条墓碑：progressKey -> 删除时间（只含不晚于 now 的项）。 */
    fun deletedProgress(tombstones: Map<String, Long>, now: Long): Map<String, Long> {
        val out = HashMap<String, Long>()
        tombstones.forEach { (key, at) ->
            if (at > now) return@forEach
            val parts = key.split(SEP, limit = 2)
            if (parts.size == 2 && parts[0] == KIND_PROGRESS) {
                val ep = parts[1]
                if (at > (out[ep] ?: 0L)) out[ep] = at
            }
        }
        return out
    }
}
