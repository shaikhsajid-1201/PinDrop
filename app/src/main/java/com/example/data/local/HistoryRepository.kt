package com.example.data.local

import kotlinx.coroutines.flow.Flow

class HistoryRepository(
    private val dao: SavedPinDao,
) {
    val allSavedPins: Flow<List<SavedPinEntity>> = dao.observeAll()

    suspend fun save(entity: SavedPinEntity): Long = dao.insert(entity)

    suspend fun deleteById(id: Long) = dao.deleteById(id)

    suspend fun clearAll() = dao.clearAll()
}
