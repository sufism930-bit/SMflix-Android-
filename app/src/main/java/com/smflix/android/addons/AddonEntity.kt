package com.smflix.android.addons

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import org.json.JSONArray

/**
 * Persisted installation record for a client-side addon.
 *
 * The script itself is stored under filesDir/smflix_addons/{id}/provider.js;
 * only its private app-local path is stored in Room.
 */
@Entity(tableName = "installed_addons")
@TypeConverters(AddonEntityConverters::class)
data class AddonEntity(
    @PrimaryKey
    val id: String,
    val name: String,
    val version: String,
    @ColumnInfo(name = "manifest_url")
    val manifestUrl: String,
    @ColumnInfo(name = "local_script_path")
    val localScriptPath: String,
    val types: List<String>,
    val logo: String?,
    @ColumnInfo(name = "installed_at")
    val installedAt: Long,
    @ColumnInfo(name = "is_enabled")
    val isEnabled: Boolean = true
)

/** Room converters for the manifest's string-list content types. */
class AddonEntityConverters {
    @TypeConverter
    fun fromStringList(values: List<String>): String =
        JSONArray(values).toString()

    @TypeConverter
    fun toStringList(value: String): List<String> {
        val json = JSONArray(value)
        return List(json.length()) { index -> json.getString(index) }
    }
}
