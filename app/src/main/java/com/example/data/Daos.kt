package com.example.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface GatewayProfileDao {

    @Query("SELECT * FROM gateway_profiles ORDER BY isLastApplied DESC, sortOrder ASC, updatedAt DESC")
    fun observeAllProfiles(): Flow<List<GatewayProfileEntity>>

    @Query("SELECT * FROM gateway_profiles WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): GatewayProfileEntity?

    @Query("SELECT * FROM gateway_profiles WHERE isLastApplied = 1 ORDER BY lastAppliedAt DESC LIMIT 1")
    suspend fun getLastApplied(): GatewayProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(profile: GatewayProfileEntity): Long

    @Delete
    suspend fun delete(profile: GatewayProfileEntity)

    @Query("DELETE FROM gateway_profiles WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("UPDATE gateway_profiles SET isLastApplied = 0")
    suspend fun clearLastAppliedFlags()

    @Query("UPDATE gateway_profiles SET isLastApplied = 1, lastAppliedAt = :timestamp WHERE id = :id")
    suspend fun setLastApplied(id: Long, timestamp: Long)

    @Transaction
    suspend fun markProfileApplied(id: Long, timestamp: Long = System.currentTimeMillis()) {
        clearLastAppliedFlags()
        setLastApplied(id, timestamp)
    }
}

@Dao
interface ExecutionLogDao {

    @Query("SELECT * FROM execution_logs ORDER BY executedAt DESC LIMIT 100")
    fun observeRecentLogs(): Flow<List<ExecutionLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(log: ExecutionLogEntity): Long

    @Query("DELETE FROM execution_logs")
    suspend fun clearAll()
}
