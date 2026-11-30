package com.github.avbox.osc.data

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface VodFollowDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(record: VodFollow): Long

    @Query("select * from vodFollow order by addedTime desc")
    fun observeAll(): Flow<List<VodFollow>>

    @Query("select * from vodFollow where `cid`=:cid and `sourceKey`=:sourceKey and `vodId`=:vodId")
    suspend fun getVodFollow(cid: String?, sourceKey: String?, vodId: String?): VodFollow?

    @Query("delete from vodFollow where `id` in (:ids)")
    suspend fun deleteSelected(ids: List<Int>)

    @Query("select * from vodFollow")
    suspend fun getAllRaw(): List<VodFollow>

    @Query("update vodFollow set `tmdbInfo`=:raw where `id`=:id")
    suspend fun updateTmdbInfo(id: Int, raw: String)

    @Query("update vodFollow set `reminderEnabled`=:enabled, `updatedAt`=:updatedAt where `id`=:id")
    suspend fun setReminderEnabled(id: Int, enabled: Boolean, updatedAt: Long)

    @Query("DELETE FROM vodFollow where `cid`=:cid and `sourceKey`=:sourceKey and `vodId`=:vodId")
    suspend fun deleteByKey(cid: String?, sourceKey: String?, vodId: String?)

    @Query("DELETE FROM vodFollow where `cid`=:cid")
    suspend fun deleteByCid(cid: String?)

    /** 本地备份恢复用：整表清空（无 cid 过滤） */
    @Query("DELETE FROM vodFollow")
    suspend fun clearAll()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(records: List<VodFollow>)
}
