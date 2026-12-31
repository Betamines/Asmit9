package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [RecordingEntity::class, SecurityEventEntity::class],
    version = 1,
    exportSchema = false
)
abstract class AsmitDatabase : RoomDatabase() {

    abstract fun asmitDao(): AsmitDao

    companion object {
        @Volatile
        private var INSTANCE: AsmitDatabase? = null

        fun getInstance(context: Context): AsmitDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AsmitDatabase::class.java,
                    "asmit_vault.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
