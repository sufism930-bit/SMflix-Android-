package com.smflix.android.addons

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [AddonEntity::class],
    version = 1,
    exportSchema = false
)
abstract class AddonDatabase : RoomDatabase() {
    abstract fun addonDao(): AddonDao

    companion object {
        @Volatile
        private var instance: AddonDatabase? = null

        fun getInstance(context: Context): AddonDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AddonDatabase::class.java,
                    "smflix_addons.db"
                ).build().also { instance = it }
            }
    }
}
