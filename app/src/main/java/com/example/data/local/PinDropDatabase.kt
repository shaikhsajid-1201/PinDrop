package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [SavedPinEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class PinDropDatabase : RoomDatabase() {
    abstract fun savedPinDao(): SavedPinDao

    companion object {
        @Volatile
        private var INSTANCE: PinDropDatabase? = null

        fun getInstance(context: Context): PinDropDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    PinDropDatabase::class.java,
                    "pindrop.db",
                ).build().also { INSTANCE = it }
            }
        }
    }
}
