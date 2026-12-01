package com.caloriemate.ai.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface FoodDao {
    @Insert suspend fun insert(entry: FoodEntry)
    @Query("DELETE FROM food_entries WHERE id = :id") suspend fun delete(id: Long)
    @Query("SELECT * FROM food_entries WHERE createdAt >= :start AND createdAt < :end ORDER BY createdAt DESC")
    fun entriesBetween(start: Long, end: Long): Flow<List<FoodEntry>>
    @Query("SELECT * FROM food_entries ORDER BY createdAt DESC")
    fun allEntries(): Flow<List<FoodEntry>>
}
