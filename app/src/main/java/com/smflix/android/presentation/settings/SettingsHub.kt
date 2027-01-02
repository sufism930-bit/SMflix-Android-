package com.smflix.android.presentation.settings

import com.smflix.android.Ink
import com.smflix.android.Muted
import com.smflix.android.Panel
import com.smflix.android.Rose
import com.smflix.android.ContentRatingPin
import com.smflix.android.ExtensionEngine
import com.smflix.android.ApiManagerSection
import com.smflix.android.UniversalExtensionHub

import com.smflix.android.data.datasource.AddonSourceDataSource

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject

private data class SettingsCategory(val title: String, val subtitle: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)
private val settingsCategories = listOf(
    SettingsCategory("Account & Profile", "Profiles and account controls", Icons.Default.Person),
    SettingsCategory("Playback Settings", "Quality, autoplay and playback preferences", Icons.Default.PlayCircle),
    SettingsCategory("Download Settings", "Network, storage and cleanup preferences", Icons.Default.Download),
    SettingsCategory("Audio & Subtitles", "Default language and subtitle appearance", Icons.Default.Subtitles),
    SettingsCategory("App Language", "Choose the interface language", Icons.Default.Language),
    SettingsCategory("Content Rating Lock", "Content rating preferences and protection status", Icons.Default.Lock),
    SettingsCategory("Network & Connection", "Wi-Fi and mobile data preferences", Icons.Default.Wifi),
    SettingsCategory("Cast & Devices", "External display and device compatibility", Icons.Default.Cast),
    SettingsCategory("Search & Personalization", "Discovery and recommendation controls", Icons.Default.Tune),
    SettingsCategory("Notifications", "Choose which alerts SMflix may send", Icons.Default.Notifications),
    SettingsCategory("Accessibility", "Appearance and readability preferences", Icons.Default.Accessibility),
    SettingsCategory("App Info & Updates", "Version, update page and app information", Icons.Default.Info)
)

@Composable
fun SettingsHubScreen(
    fg: androidx.compose.ui.graphics.Color,
    dark: Boolean, setDark: (Boolean) -> Unit,
    autoplay: Boolean, setAutoplay: (Boolean) -> Unit,
    hapticIntensity: String, setHapticIntensity: (String) -> Unit,
    refresh: String, setRefresh: (String) -> Unit,
    logo: String, setLogo: (String) -> Unit,
    appVersion: String,
    activeProfile: String, onProfileChanged: (String) -> Unit, onPlayDirect: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("smflix_settings", Context.MODE_PRIVATE) }
    var page by remember { mutableStateOf<String?>(null) }
    var extensions by remember { mutableStateOf(false) }

    // Handle Android/system Back inside Settings before the app-level tab handler.
    BackHandler(enabled = page != null || extensions) {
        page = null
        extensions = false
    }
    Column(Modifier.fillMaxSize()) {
        if (page == null && !extensions) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 22.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                item {
                    Text("Settings", color = fg, fontSize = 27.sp, fontWeight = FontWeight.Black)
                    Text("Personalise your SMflix experience.", color = Muted, fontSize = 12.sp)
                    Text("PREFERENCES", color = Rose, fontSize = 10.sp, letterSpacing = 1.6.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 22.dp, bottom = 3.dp))
                }
                items(settingsCategories) { category -> SettingsCategoryCard(category, fg) { page = category.title } }
                item {
                    SettingsCategoryCard(SettingsCategory("Extensions & APIs", "Add-ons, data providers, API credentials and backup", Icons.Default.Extension), fg) { extensions = true }
                    Text("SMflix " + appVersion + " • Metadata catalogue", color = Muted, fontSize = 10.sp, modifier = Modifier.padding(top = 14.dp, bottom = 12.dp))
                }
            }
        } else {
            val title = page ?: "Extensions & APIs"
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { page = null; extensions = false }) { Icon(Icons.Default.ArrowBack, "Back", tint = Rose) }
                Column(Modifier.weight(1f)) {
                    Text(title, color = fg, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("SMflix settings", color = Muted, fontSize = 10.sp)
                }
            }
            when {
                extensions -> UniversalExtensionHub(fg, prefs, activeProfile, onPlayDirect)
                page == "Account & Profile" -> AccountProfileSettings(fg, prefs, activeProfile, onProfileChanged)
                page == "Playback Settings" -> PlaybackSettings(fg, prefs, autoplay, setAutoplay)
                page == "Download Settings" -> DownloadSettings(fg, prefs)
                page == "Audio & Subtitles" -> AudioSubtitleSettings(fg, prefs)
                page == "App Language" -> AppLanguageSettings(fg, prefs)
                page == "Content Rating Lock" -> ContentRatingSettings(fg, prefs)
                page == "Network & Connection" -> NetworkSettings(fg, prefs)
                page == "Cast & Devices" -> CastSettings(fg, prefs)
                page == "Search & Personalization" -> SearchPersonalizationSettings(fg, prefs, activeProfile)
                page == "Notifications" -> NotificationSettings(fg, prefs)
                page == "Accessibility" -> AccessibilitySettings(fg, prefs, dark, setDark, hapticIntensity, setHapticIntensity, refresh, setRefresh, logo, setLogo)
                page == "App Info & Updates" -> AppInfoSettings(fg, appVersion, context)
            }
        }
    }
}

@Composable
private fun SettingsCategoryCard(category: SettingsCategory, fg: androidx.compose.ui.graphics.Color, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(15.dp)).clickable { click() }.padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).background(Rose.copy(alpha = .12f), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
            Icon(category.icon, null, tint = Rose, modifier = Modifier.size(21.dp))
        }
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp)) {
            Text(category.title, color = fg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(category.subtitle, color = Muted, fontSize = 10.sp)
        }
        Icon(Icons.Default.ChevronRight, null, tint = Muted)
    }
}
@Composable
private fun SettingsGroup(title: String, subtitle: String? = null) {
    Column(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp)) {
        Text(title.uppercase(), color = Rose, fontSize = 10.sp, letterSpacing = 1.3.sp, fontWeight = FontWeight.Bold)
        if (subtitle != null) Text(subtitle, color = Muted, fontSize = 10.sp, modifier = Modifier.padding(top = 3.dp))
    }
}
@Composable
private fun PrefSwitch(title: String, summary: String, key: String, default: Boolean, prefs: android.content.SharedPreferences, fg: androidx.compose.ui.graphics.Color) {
    var checked by remember(key) { mutableStateOf(prefs.getBoolean(key, default)) }
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).background(Panel, RoundedCornerShape(13.dp)).padding(horizontal = 13.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(summary, color = Muted, fontSize = 10.sp)
        }
        Switch(checked, onCheckedChange = { checked = it; prefs.edit().putBoolean(key, it).apply() })
    }
}
@Composable
private fun PrefChoice(title: String, summary: String, key: String, options: List<String>, default: String, prefs: android.content.SharedPreferences, fg: androidx.compose.ui.graphics.Color) {
    var selected by remember(key) { mutableStateOf(prefs.getString(key, default) ?: default) }
    Column(Modifier.fillMaxWidth().padding(vertical = 3.dp).background(Panel, RoundedCornerShape(13.dp)).padding(13.dp)) {
        Text(title, color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Text(summary, color = Muted, fontSize = 10.sp, modifier = Modifier.padding(top = 2.dp, bottom = 9.dp))
        options.forEach { option ->
            Row(Modifier.fillMaxWidth().clickable { selected = option; prefs.edit().putString(key, option).apply() }.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected == option, onClick = { selected = option; prefs.edit().putString(key, option).apply() }, colors = RadioButtonDefaults.colors(selectedColor = Rose))
                Text(option, color = fg, fontSize = 11.sp)
            }
        }
    }
}
@Composable
private fun InfoPanel(text: String) {
    Text(text, color = Muted, fontSize = 10.sp, modifier = Modifier.fillMaxWidth().padding(vertical = 9.dp))
}
@Composable
private fun AccountProfileSettings(fg: androidx.compose.ui.graphics.Color, prefs: android.content.SharedPreferences, activeProfile: String, onProfileChanged: (String) -> Unit) {
    var profiles by remember { mutableStateOf(prefs.getStringSet("profile_names", setOf("Main Profile"))?.toList()?.sorted() ?: listOf("Main Profile")) }
    var active by remember(activeProfile) { mutableStateOf(activeProfile) }
    var addDialog by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 4.dp)) {
        item {
            SettingsGroup("Profiles", "Create and switch local app profiles on this device.")
            profiles.forEach { name ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).background(Panel, RoundedCornerShape(13.dp)).clickable {
                    active = name; prefs.edit().putString("active_profile", name).apply(); onProfileChanged(name)
                }.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.AccountCircle, null, tint = Rose)
                    Text(name, color = fg, fontSize = 12.sp, modifier = Modifier.weight(1f).padding(start = 10.dp))
                    if (active == name) Icon(Icons.Default.CheckCircle, null, tint = Rose)
                }
            }
            OutlinedButton(onClick = { addDialog = true }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Add, null); Text(" Add profile") }
            SettingsGroup("Account security")
            InfoPanel("SMflix currently supports local profiles only. Online sign-in, password changes and remote device logout are not connected; these are not presented as working features.")
            PrefSwitch("Kids profile reminder", "Show a reminder when using a child-focused profile.", "kids_profile_reminder", false, prefs, fg)
        }
    }
    if (addDialog) AlertDialog(
        onDismissRequest = { addDialog = false },
        title = { Text("Add profile") },
        text = { OutlinedTextField(newName, { newName = it }, label = { Text("Profile name") }, singleLine = true) },
        confirmButton = { TextButton(onClick = {
            val clean = newName.trim()
            if (clean.isNotEmpty() && profiles.none { it.equals(clean, true) }) {
                profiles = (profiles + clean).sorted()
                prefs.edit().putStringSet("profile_names", profiles.toSet()).putString("active_profile", clean).apply()
                active = clean; onProfileChanged(clean)
            }
            newName = ""; addDialog = false
        }) { Text("Add") } },
        dismissButton = { TextButton(onClick = { addDialog = false }) { Text("Cancel") } }
    )
}
@Composable
private fun PlaybackSettings(fg: androidx.compose.ui.graphics.Color, prefs: android.content.SharedPreferences, autoplay: Boolean, setAutoplay: (Boolean) -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 4.dp)) {
        item {
            SettingsGroup("Video quality")
            PrefChoice("Preferred quality", "Applied by the Media3 player when a matching stream track is available.", "playback_quality", listOf("Auto", "1080p", "4K", "720p", "480p"), "Auto", prefs, fg)
            SettingsGroup("Automatic playback")
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).background(Panel, RoundedCornerShape(13.dp)).padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text("Hero autoplay", color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold); Text("Advance featured titles on Home.", color = Muted, fontSize = 10.sp) }
                Switch(autoplay, setAutoplay)
            }
        }
        item { PrefSwitch("Auto-play next episode", "Requires a verified next-episode stream and episode mapping.", "autoplay_next_episode", true, prefs, fg) }
        item { PrefSwitch("Auto-play trailers", "Preference saved for supported title pages.", "autoplay_trailers", false, prefs, fg) }
        item { PrefSwitch("Skip intro automatically", "Requires episode markers from a playback provider.", "skip_intro", false, prefs, fg) }
        item { PrefSwitch("Skip recap automatically", "Requires episode markers from a playback provider.", "skip_recap", false, prefs, fg) }
        item { PrefSwitch("Resume playback position", "Save and restore the last playback timestamp for this title.", "resume_position", true, prefs, fg) }
        item { PrefSwitch("Picture-in-picture", "Allow the player to enter Android floating-window mode.", "picture_in_picture", true, prefs, fg) }
        item { PrefSwitch("Background audio", "Preference saved; background playback is not connected.", "background_audio", false, prefs, fg) }
        item { PrefSwitch("HDR / Dolby Vision", "Actual HDR depends on source and device.", "hdr_preference", true, prefs, fg) }
        item { PrefSwitch("Data saver mode", "Limit the player resolution to 720p when enabled.", "playback_data_saver", false, prefs, fg) }
        item { InfoPanel("SMflix uses AndroidX Media3 for actual stream playback. Auto-next and automatic intro/recap skipping still require episode mapping and provider markers; background audio requires a MediaSession service.") }
    }
}
@Composable
private fun DownloadSettings(fg: androidx.compose.ui.graphics.Color, prefs: android.content.SharedPreferences) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 4.dp)) {
        item { SettingsGroup("Download preferences") }
        item { PrefSwitch("Download over Wi-Fi only", "Saved preference for a future download manager.", "download_wifi_only", true, prefs, fg) }
        item { PrefSwitch("Auto-delete after watching", "Cleanup preference; download manager is not connected.", "download_auto_delete", false, prefs, fg) }
        item { PrefChoice("Storage location", "Preferred location when downloads are supported.", "download_storage", listOf("Internal storage", "SD Card"), "Internal storage", prefs, fg) }
        item { PrefChoice("Download quality", "Preferred quality for future offline downloads.", "download_quality", listOf("Auto", "High", "Medium", "Low"), "High", prefs, fg) }
        item { InfoPanel("The current catalogue build does not download video files. These preferences are stored locally for a future supported download provider.") }
    }
}
@Composable
private fun AudioSubtitleSettings(fg: androidx.compose.ui.graphics.Color, prefs: android.content.SharedPreferences) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 4.dp)) {
        item { SettingsGroup("Audio") }
        item { PrefChoice("Default audio language", "Preferred audio track when available.", "audio_language", listOf("English", "Hindi", "Original", "Ask every time"), "English", prefs, fg) }
        item { PrefSwitch("Prefer original audio", "Use original-language audio when supported.", "prefer_original_audio", false, prefs, fg) }
        item { SettingsGroup("Subtitles") }
        item { PrefChoice("Subtitle language", "Preferred subtitle language.", "subtitle_language", listOf("Off", "English", "Hindi", "Auto"), "Off", prefs, fg) }
        item { PrefChoice("Subtitle size", "Applied to subtitles exposed by the active stream.", "subtitle_size", listOf("Small", "Medium", "Large", "Extra large"), "Medium", prefs, fg) }
        item { PrefChoice("Subtitle style", "Saved preference for a future player.", "subtitle_style", listOf("Default", "High contrast", "Yellow text", "Dark background"), "Default", prefs, fg) }
        item { InfoPanel("The player applies preferred audio language, subtitle language and subtitle size when the stream exposes matching tracks. Subtitle style and subtitle timing offset are not yet supported.") }
    }
}
@Composable
private fun AppLanguageSettings(fg: androidx.compose.ui.graphics.Color, prefs: android.content.SharedPreferences) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 4.dp)) {
        item {
            SettingsGroup("Interface language")
            PrefChoice("App language", "Choose the preferred language.", "app_language", listOf("English", "Hindi"), "English", prefs, fg)
            InfoPanel("Language preference is saved. Full app-wide translations are not yet available; this does not claim to translate every screen.")
        }
    }
}
@Composable
private fun ContentRatingSettings(fg: androidx.compose.ui.graphics.Color, prefs: android.content.SharedPreferences) {
    var enabled by remember { mutableStateOf(prefs.getBoolean("rating_filter_enabled", false)) }
    var hasPin by remember { mutableStateOf(ContentRatingPin.isConfigured(prefs)) }
    var maximumRating by remember { mutableStateOf(prefs.getString("maximum_content_rating", "PG-13") ?: "PG-13") }
    var dialogMode by remember { mutableStateOf<String?>(null) }
    var pendingAction by remember { mutableStateOf<String?>(null) }
    var pin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }

    fun applyProtectedAction(action: String) {
        when {
            action == "filter_on" || action == "filter_off" -> {
                enabled = action == "filter_on"
                prefs.edit().putBoolean("rating_filter_enabled", enabled).apply()
            }
            action == "remove" -> {
                ContentRatingPin.clear(prefs)
                hasPin = false
            }
            action == "change" -> dialogMode = "setup"
            action.startsWith("rating:") -> {
                maximumRating = action.removePrefix("rating:")
                prefs.edit().putString("maximum_content_rating", maximumRating).apply()
            }
        }
    }
    fun requestProtectedAction(action: String) {
        pendingAction = action
        pin = ""
        confirmPin = ""
        status = ""
        if (hasPin) {
            dialogMode = "verify"
        } else if (action == "change") {
            dialogMode = "setup"
        } else {
            applyProtectedAction(action)
            dialogMode = null
        }
    }



    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 4.dp)) {
        item {
            SettingsGroup("Content preferences")
            Row(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(13.dp)).padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Enable rating filter", color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text("Only titles with known ratings at or below your limit appear.", color = Muted, fontSize = 10.sp)
                }
                Switch(enabled, { requestProtectedAction(if (it) "filter_on" else "filter_off") })
            }
            Column(Modifier.fillMaxWidth().padding(vertical = 3.dp).background(Panel, RoundedCornerShape(13.dp)).padding(13.dp)) {
                Text("Maximum rating", color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text("PIN verification is required before changing this limit.", color = Muted, fontSize = 10.sp, modifier = Modifier.padding(top = 2.dp, bottom = 8.dp))
                listOf("G", "PG", "PG-13", "16+", "18+").forEach { option ->
                    Row(Modifier.fillMaxWidth().clickable {
                        if (option != maximumRating) requestProtectedAction("rating:$option")
                    }.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(maximumRating == option, onClick = {
                            if (option != maximumRating) requestProtectedAction("rating:$option")
                        }, colors = RadioButtonDefaults.colors(selectedColor = Rose))
                        Text(option, color = fg, fontSize = 11.sp)
                    }
                }
            }
            SettingsGroup("PIN protection")
            SettingInfo("PIN status", if (hasPin) "PIN configured • verification enabled" else "No PIN configured", fg)
            Button(onClick = { requestProtectedAction("change") }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Rose, contentColor = Ink)) {
                Text(if (hasPin) "Change PIN" else "Set PIN")
            }
            if (hasPin) TextButton(onClick = { requestProtectedAction("remove") }) { Text("Remove PIN", color = Rose) }
            InfoPanel("A 4–8 digit PIN is stored as a salted PBKDF2-HMAC-SHA256 hash. Protected rating changes require verification. Five failed attempts trigger a temporary 30-second lockout. The filter only works when providers supply a known content rating; unknown ratings are excluded while filtering is enabled.")
            InfoPanel("Forgot PIN recovery is not available in this build. It will not silently bypass the PIN; a secure device-authenticated recovery flow is a separate follow-up.")
        }
    }

    if (dialogMode != null) {
        val verifying = dialogMode == "verify"
        val settingUp = dialogMode == "setup"
        AlertDialog(
            onDismissRequest = { dialogMode = null; status = ""; pin = ""; confirmPin = "" },
            title = { Text(if (verifying) "Verify content PIN" else if (settingUp) if (hasPin) "Set new content PIN" else "Set content PIN" else "Content PIN") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = pin,
                        onValueChange = { pin = it.filter(Char::isDigit).take(8); status = "" },
                        label = { Text(if (verifying) "Current PIN" else "PIN (4–8 digits)") },
                        singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword)
                    )
                    if (settingUp) {
                        OutlinedTextField(
                            value = confirmPin,
                            onValueChange = { confirmPin = it.filter(Char::isDigit).take(8); status = "" },
                            label = { Text("Confirm PIN") },
                            singleLine = true,
                            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword)
                        )
                    }
                    if (status.isNotBlank()) Text(status, color = Rose, fontSize = 10.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (verifying) {
                        val remaining = ContentRatingPin.lockoutRemainingSeconds(prefs)
                        if (remaining > 0) {
                            status = "Too many attempts. Try again in ${remaining}s."
                        } else if (ContentRatingPin.verify(prefs, pin)) {
                            ContentRatingPin.clearFailures(prefs)
                            val action = pendingAction
                            if (action == "change") {
                                dialogMode = "setup"
                                pin = ""
                                confirmPin = ""
                                status = ""
                            } else {
                                if (action != null) applyProtectedAction(action)
                                dialogMode = null
                                pin = ""
                                status = ""
                            }
                        } else {
                            val remainingAfterFailure = ContentRatingPin.recordFailure(prefs)
                            status = if (remainingAfterFailure > 0) "Incorrect PIN. Locked for ${remainingAfterFailure}s." else "Incorrect PIN. Please try again."
                            pin = ""
                        }
                    } else if (settingUp) {
                        when {
                            pin.length !in 4..8 -> status = "PIN must contain 4–8 digits."
                            pin != confirmPin -> status = "PINs do not match."
                            else -> {
                                try {
                                    ContentRatingPin.save(prefs, pin)
                                    hasPin = true
                                    dialogMode = null
                                    pendingAction = null
                                    pin = ""
                                    confirmPin = ""
                                    status = ""
                                } catch (_: Exception) {
                                    status = "Secure PIN setup failed. Please try again."
                                }
                            }
                        }
                    }
                }) { Text(if (verifying) "Verify" else "Save PIN") }
            },
            dismissButton = { TextButton(onClick = { dialogMode = null; pin = ""; confirmPin = ""; status = "" }) { Text("Cancel") } }
        )
    }
}
@Composable
private fun NetworkSettings(fg: androidx.compose.ui.graphics.Color, prefs: android.content.SharedPreferences) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 4.dp)) {
        item {
            SettingsGroup("Connection preferences")
            PrefSwitch("Wi-Fi only mode", "Saved preference; catalogue requests are not blocked on mobile data.", "network_wifi_only", false, prefs, fg)
            PrefSwitch("Warn before using mobile data", "Preference for future network-aware playback and downloads.", "network_data_warning", true, prefs, fg)
            PrefChoice("Preferred network", "Choose a preferred connection type.", "preferred_network", listOf("Auto", "Wi-Fi", "Mobile data"), "Auto", prefs, fg)
            InfoPanel("Network restrictions will be integrated with playback and download managers. These preferences do not currently block catalogue API calls.")
        }
    }
}
@Composable
private fun CastSettings(fg: androidx.compose.ui.graphics.Color, prefs: android.content.SharedPreferences) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 4.dp)) {
        item {
            SettingsGroup("External devices")
            PrefSwitch("Enable cast discovery preference", "Saved preference; Chromecast discovery is not integrated.", "cast_enabled", true, prefs, fg)
            PrefSwitch("Allow screen mirroring preference", "Mirroring is controlled by Android and the receiving device.", "screen_mirroring_preference", true, prefs, fg)
            InfoPanel("No Chromecast SDK or connected-device manager is included. Android system screen-cast controls remain available outside SMflix.")
        }
    }
}
@Composable
private fun SearchPersonalizationSettings(fg: androidx.compose.ui.graphics.Color, prefs: android.content.SharedPreferences, activeProfile: String) {
    val hideKey = "hide_watched_content_" + activeProfile.trim().lowercase().replace(Regex("[^a-z0-9]+"), "_")
    var hideWatched by remember(activeProfile) { mutableStateOf(prefs.getBoolean(hideKey, prefs.getBoolean("hide_watched_content", false))) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 4.dp)) {
        item { SettingsGroup("Search") }
        item {
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).background(Panel, RoundedCornerShape(13.dp)).padding(horizontal = 13.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text("Hide watched content", color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text("Hide titles you marked as watched in this profile.", color = Muted, fontSize = 10.sp)
                }
                Switch(hideWatched, { hideWatched = it; prefs.edit().putBoolean(hideKey, it).apply() })
            }
        }
        item { PrefSwitch("Save recent searches", "Keep recent search terms on this device.", "save_recent_searches", true, prefs, fg) }
        item { PrefSwitch("Personalised recommendations", "Use local activity when recommendation support is available.", "personal_recommendations", true, prefs, fg) }
        item { PrefSwitch("Use watchlist for suggestions", "Use saved titles as recommendation signals when supported.", "watchlist_recommendations", true, prefs, fg) }
    }
}
@Composable
private fun NotificationSettings(fg: androidx.compose.ui.graphics.Color, prefs: android.content.SharedPreferences) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 4.dp)) {
        item { SettingsGroup("Notification preferences") }
        item { PrefSwitch("New episode alerts", "Saved preference; episode alert service is not connected.", "notify_new_episodes", true, prefs, fg) }
        item { PrefSwitch("Recommendations", "Saved preference for future recommendation alerts.", "notify_recommendations", false, prefs, fg) }
        item { PrefSwitch("Promotional notifications", "Saved preference; promotional messaging is not active.", "notify_promotions", false, prefs, fg) }
        item { InfoPanel("Android notification permission and a notification scheduler are required before SMflix can deliver alerts.") }
    }
}
@Composable
private fun LiveSettingChoice(title: String, options: List<String>, selected: String, change: (String) -> Unit, fg: androidx.compose.ui.graphics.Color) {
    Column(Modifier.fillMaxWidth().padding(vertical = 3.dp).background(Panel, RoundedCornerShape(13.dp)).padding(13.dp)) {
        Text(title, color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        options.forEach { option ->
            Row(Modifier.fillMaxWidth().clickable { change(option) }.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected == option, onClick = { change(option) }, colors = RadioButtonDefaults.colors(selectedColor = Rose))
                Text(option, color = fg, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun AccessibilitySettings(
    fg: androidx.compose.ui.graphics.Color, prefs: android.content.SharedPreferences,
    dark: Boolean, setDark: (Boolean) -> Unit,
    haptics: String, setHaptics: (String) -> Unit,
    refresh: String, setRefresh: (String) -> Unit,
    logo: String, setLogo: (String) -> Unit
) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 4.dp)) {
        item {
            SettingsGroup("Appearance")
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).background(Panel, RoundedCornerShape(13.dp)).padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text("Dark / OLED appearance", color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold); Text("Use the app's dark appearance.", color = Muted, fontSize = 10.sp) }
                Switch(dark, setDark)
            }
            PrefChoice("Font size", "Saved accessibility preference.", "accessibility_font_scale", listOf("0.9×", "1.0×", "1.05×", "1.1×", "1.15×"), "1.0×", prefs, fg)
            PrefChoice("Contrast", "Saved readability preference.", "accessibility_contrast", listOf("Standard", "High contrast"), "Standard", prefs, fg)
            PrefSwitch("Reduce animations", "Saved preference for reduced-motion mode.", "reduce_animations", false, prefs, fg)
            SettingsGroup("Device feedback")
            LiveSettingChoice("Haptic intensity", listOf("Off", "Light", "Strong"), haptics, setHaptics, fg)
            LiveSettingChoice("Refresh rate", listOf("Auto", "60 Hz", "120 Hz"), refresh, setRefresh, fg)
            LiveSettingChoice("Logo theme", listOf("Burgundy", "Ocean", "Violet", "Crimson", "Silver"), logo, setLogo, fg)
        }
        item { InfoPanel("Dark appearance, font scaling, high contrast and reduced-motion screen transitions are applied app-wide. Refresh rate remains subject to Android and display support.") }
    }
}
@Composable
private fun AppInfoSettings(fg: androidx.compose.ui.graphics.Color, appVersion: String, context: Context) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 4.dp)) {
        item {
            SettingsGroup("Application")
            SettingInfo("App version", appVersion + " • Native Android", fg)
            SettingInfo("Package", "com.myapp.streamingapp", fg)
            SettingInfo("SMflix", "Your cinematic universe", fg)
            SettingsGroup("Updates")
            Button(onClick = {
                try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/sufism930-bit/SMflix-Android-/releases"))) }
                catch (_: Exception) { Toast.makeText(context, "Could not open releases page.", Toast.LENGTH_SHORT).show() }
            }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Rose, contentColor = Ink)) {
                Icon(Icons.Default.SystemUpdate, null); Text("  Check updates")
            }
            OutlinedButton(onClick = { Toast.makeText(context, "Opening introduction is not available in this build.", Toast.LENGTH_SHORT).show() }, modifier = Modifier.fillMaxWidth()) { Text("Replay opening scene") }
            SettingsGroup("Data attribution")
            InfoPanel("This product uses the TMDB API but is not endorsed or certified by TMDB. TVmaze data is licensed under CC BY-SA. Other catalogue sources include OMDb, AniList, Kitsu and MDBList; provider terms and attribution rules apply.")
        }
    }
}
@Composable
private fun SettingInfo(title: String, value: String, fg: androidx.compose.ui.graphics.Color) {
    Column(Modifier.fillMaxWidth().padding(vertical = 9.dp)) { Text(title, color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold); Text(value, color = Muted, fontSize = 10.sp) }
}

@Composable
private fun ExtensionsAndApisScreen(fg: androidx.compose.ui.graphics.Color, prefs: android.content.SharedPreferences) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = remember(context) { context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager }
    var selectedTab by remember { mutableStateOf("Add-ons") }
    var addDialog by remember { mutableStateOf(false) }
    var addonUrl by remember { mutableStateOf("") }
    var addonName by remember { mutableStateOf("") }
    var installing by remember { mutableStateOf(false) }
    var engineProviders by remember { mutableStateOf(runCatching { ExtensionEngine.state().providers }.getOrDefault(emptyList())) }
    var repositories by remember { mutableStateOf(runCatching { ExtensionEngine.state().repositories }.getOrDefault(emptyList())) }
    var safeMode by remember { mutableStateOf(prefs.getBoolean("addons_safe_mode", true)) }
    var addons by remember {
        mutableStateOf(runCatching {
            val array = JSONArray(prefs.getString("smflix_addons", "[]"))
            (0 until array.length()).map { i ->
                val item = array.getJSONObject(i)
                JSONObject().put("name", item.optString("name")).put("url", item.optString("url"))
                    .put("enabled", item.optBoolean("enabled", true)).put("category", item.optString("category", "Metadata"))
            }
        }.getOrDefault(emptyList()))
    }
    fun saveAddons() {
        val array = JSONArray()
        addons.forEach { array.put(it) }
        prefs.edit().putString("smflix_addons", array.toString()).apply()
    }
    fun installSource(url: String, enabled: Boolean) {
        scope.launch {
            installing = true
            val result = runCatching { AddonSourceDataSource.install(url, enabled) }
            val snapshot = AddonSourceDataSource.snapshot()
            engineProviders = snapshot.providers
            repositories = snapshot.repositories
            installing = false
            result.onSuccess { providers ->
                val message = if (providers.any { it.format == ExtensionEngine.Format.MANIFEST })
                    "Manifest installed • ${providers.size} provider(s)"
                else "Repository indexed / source quarantined • ${providers.size} item(s)"
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }.onFailure {
                Toast.makeText(context, "Install failed • ${it.message ?: "check URL"}", Toast.LENGTH_LONG).show()
            }
        }
    }
    LaunchedEffect(Unit) {
        val snapshot = AddonSourceDataSource.restoreEnabledSources(
            addons.filter { it.optBoolean("enabled", true) }.map { it.optString("url") },
            safeMode,
        )
        val savedProviderChoices = runCatching {
            JSONObject(prefs.getString("smflix_provider_enabled", "{}"))
        }.getOrDefault(JSONObject())
        snapshot.providers.forEach { provider ->
            val sourceEnabled = addons.any { addon ->
                addon.optBoolean("enabled", true) &&
                    (addon.optString("url") == provider.url || addon.optString("url") == provider.repositoryUrl)
            }
            if (sourceEnabled && savedProviderChoices.has(provider.id)) {
                ExtensionEngine.setProviderEnabled(provider.id, savedProviderChoices.optBoolean(provider.id, provider.enabled))
            }
        }
        engineProviders = ExtensionEngine.state().providers
        repositories = snapshot.repositories
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Add-ons", "API Manager").forEach { tab -> FilterChip(selectedTab == tab, onClick = { selectedTab = tab }, label = { Text(tab) }) }
        }
        if (selectedTab == "API Manager") {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp)) { item { ApiManagerSection(fg) } }
        } else {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp)) {
                item {
                    Text("Add-on sources", color = fg, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    InfoPanel("Install Stremio-compatible HTTP manifests or index repository lists. Remote JavaScript and package files remain quarantined and are never executed.")
                    Button(onClick = { addDialog = true }, modifier = Modifier.fillMaxWidth(), enabled = !installing, colors = ButtonDefaults.buttonColors(containerColor = Rose, contentColor = Ink)) {
                        Icon(Icons.Default.Add, null); Text(if (installing) "  Installing source…" else "  Add manifest / repository URL")
                    }
                    SettingsGroup("Installed sources (${addons.size})")
                }
                // URL alone is not a safe LazyColumn key: duplicate saved URLs crash Compose.
                // Include the row index so legacy/duplicated entries still receive unique keys.
                items(addons.indices.toList(), key = { index -> "${index}:${addons[index].optString("url")}" }) { index ->
                    val addon = addons[index]
                    val url = addon.optString("url")
                    val engineMatch = engineProviders.filter { it.url == url }
                    val health = engineMatch.firstOrNull()?.health?.name ?: "NOT INSTALLED"
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).background(Panel, RoundedCornerShape(13.dp)).padding(11.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = 6.dp)) {
                            Text(addon.optString("name"), color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text(addon.optString("category") + " • " + url, color = Muted, fontSize = 9.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(health, color = if (health == "ONLINE") Rose else Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                            repositories.firstOrNull { it.url == url }?.let { repo ->
                                Text("Repository • ${repo.packageCount} packages • ${repo.version}", color = Muted, fontSize = 9.sp)
                            }
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            if (repositories.any { it.url == url }) {
                                IconButton(onClick = {
                                    scope.launch {
                                        installing = true
                                        val refreshed = runCatching { AddonSourceDataSource.refresh(url) }
                                        val snapshot = AddonSourceDataSource.snapshot()
                                        engineProviders = snapshot.providers
                                        repositories = snapshot.repositories
                                        installing = false
                                        Toast.makeText(context, refreshed.fold({ "Repository refreshed • ${it.size} packages" }, { "Refresh failed • ${it.message}" }), Toast.LENGTH_LONG).show()
                                    }
                                }, enabled = !installing) { Icon(Icons.Default.Refresh, "Refresh repository", tint = Rose) }
                            }
                            Switch(addon.optBoolean("enabled", true), onCheckedChange = { value ->
                                addons = addons.toMutableList().also { it[index].put("enabled", value) }; saveAddons()
                                val snapshot = AddonSourceDataSource.setEnabled(url, value)
                                engineProviders = snapshot.providers
                                repositories = snapshot.repositories
                            })
                            Row {
                                IconButton(onClick = {
                                    if (index > 0) { addons = addons.toMutableList().also { list -> val current = list.removeAt(index); list.add(index - 1, current) }; saveAddons() }
                                }, enabled = index > 0) { Icon(Icons.Default.ArrowUpward, "Move up", tint = Rose) }
                                IconButton(onClick = {
                                    addons = addons.toMutableList().also { it.removeAt(index) }; saveAddons()
                                    val snapshot = AddonSourceDataSource.remove(url, repositories.any { it.url == url })
                                    engineProviders = snapshot.providers
                                    repositories = snapshot.repositories
                                }) { Icon(Icons.Default.DeleteOutline, "Remove", tint = Muted) }
                            }
                        }
                    }
                }
                item { SettingsGroup("Individual providers (${engineProviders.size})") }
                items(engineProviders, key = { it.id }) { provider ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 3.dp)
                            .background(Panel, RoundedCornerShape(12.dp)).padding(11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(provider.name, color = fg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                "${provider.format.name} • ${provider.categories.joinToString { it.name }} • ${provider.health.name}",
                                color = Muted, fontSize = 9.sp
                            )
                            if (provider.format == ExtensionEngine.Format.JS_QUARANTINED) {
                                Text("Isolated JavaScript • manual enable required", color = Muted, fontSize = 9.sp)
                            }
                        }
                        Switch(provider.enabled, onCheckedChange = { enabled ->
                            ExtensionEngine.setProviderEnabled(provider.id, enabled)
                            val savedChoices = runCatching {
                                JSONObject(prefs.getString("smflix_provider_enabled", "{}"))
                            }.getOrDefault(JSONObject())
                            savedChoices.put(provider.id, enabled)
                            prefs.edit().putString("smflix_provider_enabled", savedChoices.toString()).apply()
                            engineProviders = ExtensionEngine.state().providers
                        })
                    }
                }
                item {
                    SettingsGroup("Provider engine")
                    Row(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(13.dp)).padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Safe mode", color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text("Blocks external provider requests while enabled.", color = Muted, fontSize = 10.sp)
                        }
                        Switch(safeMode, onCheckedChange = {
                            safeMode = it
                            prefs.edit().putBoolean("addons_safe_mode", it).apply()
                            AddonSourceDataSource.setSafeMode(it)
                        })
                    }
                    val logCount = runCatching { ExtensionEngine.state().logs.size }.getOrDefault(0)
                    Text("Loaded providers: ${engineProviders.size} • Repositories: ${repositories.size} • Logs: $logCount", color = Muted, fontSize = 10.sp, modifier = Modifier.padding(vertical = 8.dp))
                    OutlinedButton(onClick = {
                        val json = JSONArray().apply { addons.forEach { put(it) } }.toString(2)
                        clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("SMflix add-on backup", json))
                        Toast.makeText(context, if (clipboard != null) "Add-on backup copied. API credentials are not included." else "Clipboard unavailable.", Toast.LENGTH_SHORT).show()
                    }, modifier = Modifier.fillMaxWidth()) { Text("Copy add-on backup JSON") }
                    InfoPanel("JavaScript providers run only after you enable each provider here, with Safe Mode OFF. They execute in an isolated process through the bounded network broker. ZIP / CS3 packages remain quarantined.")
                }
            }
        }
    }
    if (addDialog) AlertDialog(
        onDismissRequest = { addDialog = false },
        title = { Text("Add add-on source") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(addonName, { addonName = it }, label = { Text("Name") }, singleLine = true)
            OutlinedTextField(addonUrl, { addonUrl = it }, label = { Text("Manifest / repository URL") }, singleLine = true)
        } },
        confirmButton = { TextButton(onClick = {
            val url = addonUrl.trim()
            if (url.startsWith("https://", true) || url.startsWith("http://", true)) {
                val cleanName = addonName.trim().ifBlank { "Custom source" }
                addons = addons + JSONObject().put("name", cleanName).put("url", url).put("enabled", true).put("category", "Metadata")
                saveAddons()
                installSource(url, true)
            } else Toast.makeText(context, "Enter a valid HTTP(S) URL.", Toast.LENGTH_SHORT).show()
            addonName = ""; addonUrl = ""; addDialog = false
        }) { Text("Install") } },
        dismissButton = { TextButton(onClick = { addDialog = false }) { Text("Cancel") } }
    )
}
