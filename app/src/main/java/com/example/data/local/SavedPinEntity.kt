package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "saved_pins")
data class SavedPinEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val sourceUrl: String,
    val title: String,
    val mediaType: String, // IMAGE, VIDEO, GIF
    val qualityLabel: String,
    val fileName: String,
    val mimeType: String,
    val contentUri: String,
    val thumbnailUrl: String,
    val fileSizeBytes: Long,
    val savedAtMillis: Long = System.currentTimeMillis(),
)
