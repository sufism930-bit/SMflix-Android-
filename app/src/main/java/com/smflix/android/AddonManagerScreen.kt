package com.smflix.android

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smflix.android.addons.AddonCatalogDefinition
import com.smflix.android.addons.AddonCatalogItem
import com.smflix.android.addons.AddonEntity
import com.smflix.android.addons.AddonRepository
import com.smflix.android.addons.AddonStream
import com.smflix.android.addons.JsAddonRunner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Process-lifetime IO scope for provider operations that must survive Compose navigation. */
internal object AppIoScope {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
}

private val AddonScreenPanel = Color(0xFF151419)
private val AddonScreenRose = Color(0xFFF2A7B8)
private val AddonScreenMuted = Color(0xFF9B969F)

@Composable
fun AddonManagerScreen(fg: Color, onPlayAddonStream: (String, AddonStream) -> Unit) {
    val context = LocalContext.current
    val repository = remember(context) { AddonRepository(context) }
    val installed by repository.observeInstalledAddons().collectAsState(initial = emptyList())

    var showInstallDialog by remember { mutableStateOf(false) }
    var manifestUrl by remember { mutableStateOf("") }
    var selectedAddon by remember { mutableStateOf<AddonEntity?>(null) }
    var catalogs by remember { mutableStateOf<List<AddonCatalogDefinition>>(emptyList()) }
    var selectedCatalog by remember { mutableStateOf<AddonCatalogDefinition?>(null) }
    var catalogItems by remember { mutableStateOf<List<AddonCatalogItem>>(emptyList()) }
    var selectedItem by remember { mutableStateOf<AddonCatalogItem?>(null) }
    var streams by remember { mutableStateOf<List<AddonStream>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun navigateBack() {
        when {
            selectedItem != null -> { selectedItem = null; streams = emptyList() }
            selectedCatalog != null -> { selectedCatalog = null; catalogItems = emptyList() }
            else -> { selectedAddon = null; catalogs = emptyList() }
        }
        error = null
    }
    BackHandler(enabled = selectedAddon != null, onBack = ::navigateBack)

    val pageTitle = when {
        selectedItem != null -> selectedItem!!.title
        selectedCatalog != null -> selectedCatalog!!.name
        selectedAddon != null -> selectedAddon!!.name
        else -> "Installed Add-ons"
    }

    Column(Modifier.fillMaxSize().background(Color(0xFF050507))) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (selectedAddon != null) {
                IconButton(onClick = ::navigateBack) { Icon(Icons.Default.ArrowBack, "Back", tint = AddonScreenRose) }
            } else {
                Icon(Icons.Default.Extension, null, tint = AddonScreenRose, modifier = Modifier.size(23.dp))
            }
            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                Text(pageTitle, color = fg, fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Universal client-side providers", color = AddonScreenMuted, fontSize = 10.sp)
            }
            if (selectedAddon == null) {
                FilledTonalButton(
                    onClick = { manifestUrl = ""; error = null; showInstallDialog = true },
                    colors = ButtonDefaults.filledTonalButtonColors(containerColor = AddonScreenRose.copy(alpha = .15f), contentColor = AddonScreenRose)
                ) {
                    Icon(Icons.Default.Add, null, modifier = Modifier.size(17.dp))
                    Text(" Add URL", fontSize = 11.sp)
                }
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = AddonScreenRose, trackColor = AddonScreenPanel)
        error?.let { Text(it, color = Color(0xFFFF8A8A), fontSize = 11.sp, modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp)) }

        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            when {
                selectedAddon == null -> {
                    item { Text("Install a compatible addon using its manifest.json URL. Addons execute in an isolated JavaScript process.", color = AddonScreenMuted, fontSize = 11.sp) }
                    if (installed.isEmpty()) item { Text("No client-side addons installed yet.", color = AddonScreenMuted, fontSize = 12.sp, modifier = Modifier.padding(vertical = 24.dp)) }
                    items(installed, key = { it.id }) { addon ->
                        Column(Modifier.fillMaxWidth().background(AddonScreenPanel, RoundedCornerShape(15.dp)).padding(13.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Extension, null, tint = AddonScreenRose)
                                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                                    Text(addon.name, color = fg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Text("v\${addon.version} • \${addon.types.joinToString()}", color = AddonScreenMuted, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                Switch(checked = addon.isEnabled, onCheckedChange = { enabled ->
                                    AppIoScope.scope.launch {
                                        busy = true
                                        error = null
                                        runCatching { repository.setEnabled(addon.id, enabled) }.onFailure { error = it.message ?: "Unable to update addon." }
                                        busy = false
                                    }
                                }, colors = SwitchDefaults.colors(checkedThumbColor = AddonScreenRose))
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        selectedAddon = addon
                                        selectedCatalog = null
                                        selectedItem = null
                                        error = null
                                        AppIoScope.scope.launch {
                                            busy = true
                                            try {
                                                catalogs = repository.getCatalogDefinitions(addon.id)
                                                if (catalogs.isEmpty()) error = "This addon does not declare any catalogs."
                                            } catch (failure: Exception) {
                                                error = failure.message ?: "Unable to load addon catalogs."
                                                selectedAddon = null
                                            } finally { busy = false }
                                        }
                                    },
                                    enabled = addon.isEnabled && !busy,
                                    colors = ButtonDefaults.buttonColors(containerColor = AddonScreenRose.copy(alpha = .16f), contentColor = AddonScreenRose)
                                ) { Text("Browse", fontSize = 11.sp) }
                                TextButton(onClick = {
                                    AppIoScope.scope.launch {
                                        busy = true
                                        error = null
                                        runCatching { repository.uninstall(addon.id) }.onFailure { error = it.message ?: "Unable to uninstall addon." }
                                        busy = false
                                    }
                                }, enabled = !busy, colors = ButtonDefaults.textButtonColors(contentColor = AddonScreenMuted)) { Text("Uninstall", fontSize = 11.sp) }
                            }
                        }
                    }
                }
                selectedItem != null -> {
                    item { Text("Choose a stream. Each selection keeps its own HTTP headers for playback.", color = AddonScreenMuted, fontSize = 11.sp) }
                    items(streams) { addonStream ->
                        Column(Modifier.fillMaxWidth().background(AddonScreenPanel, RoundedCornerShape(13.dp)).clickable {
                            onPlayAddonStream(selectedItem!!.title, addonStream)
                        }.padding(13.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.PlayCircle, null, tint = AddonScreenRose)
                                Text(addonStream.title?.takeIf { it.isNotBlank() } ?: addonStream.quality ?: "Addon stream", color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).padding(start = 10.dp))
                                Text(addonStream.quality.orEmpty(), color = AddonScreenMuted, fontSize = 10.sp)
                            }
                        }
                    }
                    if (streams.isEmpty() && !busy) item { Text("No playable streams were returned for this title.", color = AddonScreenMuted, fontSize = 11.sp) }
                }
                selectedCatalog != null -> {
                    items(catalogItems, key = { it.id }) { content ->
                        Column(Modifier.fillMaxWidth().background(AddonScreenPanel, RoundedCornerShape(13.dp)).clickable(enabled = !busy) {
                            selectedItem = content
                            AppIoScope.scope.launch {
                                busy = true
                                error = null
                                try { streams = if (selectedAddon!!.localScriptPath.isBlank()) repository.getManifestStreams(selectedAddon!!.id, content.type, content.id) else JsAddonRunner(context, selectedAddon!!).getStreams(content.id, content.type).streams }
                                catch (failure: Exception) { error = failure.message ?: "Unable to load streams for this title."; streams = emptyList() }
                                finally { busy = false }
                            }
                        }.padding(13.dp)) {
                            Text(content.title, color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text(listOfNotNull(content.releaseYear?.toString(), content.type, content.rating).joinToString(" • "), color = AddonScreenMuted, fontSize = 10.sp)
                        }
                    }
                    if (catalogItems.isEmpty() && !busy) item { Text("This catalog returned no titles.", color = AddonScreenMuted, fontSize = 11.sp) }
                }
                else -> {
                    items(catalogs, key = { it.id }) { catalog ->
                        Row(Modifier.fillMaxWidth().background(AddonScreenPanel, RoundedCornerShape(13.dp)).clickable(enabled = !busy) {
                            selectedCatalog = catalog
                            AppIoScope.scope.launch {
                                busy = true
                                error = null
                                try { catalogItems = if (selectedAddon!!.localScriptPath.isBlank()) repository.getManifestCatalog(selectedAddon!!.id, catalog.id, 1) else JsAddonRunner(context, selectedAddon!!).getCatalog(catalog.id, 1).items }
                                catch (failure: Exception) { error = failure.message ?: "Unable to load this catalog."; catalogItems = emptyList() }
                                finally { busy = false }
                            }
                        }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(catalog.name, color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Text(catalog.type, color = AddonScreenMuted, fontSize = 10.sp)
                            }
                            Icon(Icons.Default.ChevronRight, null, tint = AddonScreenMuted)
                        }
                    }
                }
            }
        }
    }

    if (showInstallDialog) AlertDialog(
        onDismissRequest = { if (!busy) showInstallDialog = false },
        title = { Text("Add Addon by URL", color = fg) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Paste the HTTPS URL ending in manifest.json.", color = AddonScreenMuted, fontSize = 11.sp)
                OutlinedTextField(value = manifestUrl, onValueChange = { manifestUrl = it }, label = { Text("Addon manifest URL") }, placeholder = { Text("https://example.com/addon/manifest.json") }, singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
                error?.let { Text(it, color = Color(0xFFFF8A8A), fontSize = 10.sp) }
            }
        },
        confirmButton = {
            TextButton(enabled = manifestUrl.isNotBlank() && !busy, onClick = {
                AppIoScope.scope.launch {
                    busy = true
                    error = null
                    try { repository.install(manifestUrl.trim()); showInstallDialog = false; manifestUrl = "" }
                    catch (failure: Exception) { error = failure.message ?: "Addon installation failed." }
                    finally { busy = false }
                }
            }) { Text("Install", color = AddonScreenRose) }
        },
        dismissButton = { TextButton(onClick = { showInstallDialog = false }, enabled = !busy) { Text("Cancel", color = AddonScreenMuted) } },
        containerColor = AddonScreenPanel
    )
}
