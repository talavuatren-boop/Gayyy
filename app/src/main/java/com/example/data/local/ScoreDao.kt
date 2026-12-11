package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ScoreDao {
    @Query("SELECT * FROM scores ORDER BY lastOpenedAt DESC, createdAt DESC")
    fun observeAllScores(): Flow<List<ScoreEntity>>

    @Query("SELECT * FROM scores WHERE id = :id LIMIT 1")
    suspend fun getScoreById(id: String): ScoreEntity?

    @Query("SELECT COUNT(*) FROM scores")
    suspend fun getCount(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertScore(score: ScoreEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(scores: List<ScoreEntity>)

    @Query("UPDATE scores SET isFavorite = :favorite WHERE id = :id")
    suspend fun setFavorite(id: String, favorite: Boolean)

    @Query("UPDATE scores SET lastOpenedAt = :timestamp WHERE id = :id")
    suspend fun markOpened(id: String, timestamp: Long)

    @Query("DELETE FROM scores WHERE id = :id")
    suspend fun deleteById(id: String)
}
