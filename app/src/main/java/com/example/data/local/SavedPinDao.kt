package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SavedPinDao {
    @Query("SELECT * FROM saved_pins ORDER BY savedAtMillis DESC")
    fun observeAll(): Flow<List<SavedPinEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: SavedPinEntity): Long

    @Query("DELETE FROM saved_pins WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM saved_pins")
    suspend fun clearAll()
}
