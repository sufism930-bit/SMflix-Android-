package com.smflix.android.addons

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface AddonDao {
    @Query("SELECT * FROM installed_addons ORDER BY installed_at DESC")
    fun observeAll(): Flow<List<AddonEntity>>

    @Query("SELECT * FROM installed_addons ORDER BY installed_at DESC")
    suspend fun getAll(): List<AddonEntity>

    @Query("SELECT * FROM installed_addons WHERE id = :addonId LIMIT 1")
    suspend fun getById(addonId: String): AddonEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(addon: AddonEntity)

    @Query("UPDATE installed_addons SET is_enabled = :enabled WHERE id = :addonId")
    suspend fun setEnabled(addonId: String, enabled: Boolean): Int

    @Query("DELETE FROM installed_addons WHERE id = :addonId")
    suspend fun deleteById(addonId: String): Int
}
