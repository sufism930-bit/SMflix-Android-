package com.smflix.android

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.util.Rational
import android.util.Log
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.max
import org.json.JSONArray
import com.smflix.android.addons.AddonRepository
import com.smflix.android.addons.JsAddonRunner

private fun playbackDiagnosticLog(level: String, message: String, failure: Throwable? = null) {
    // Diagnostics are best-effort only. Never recurse back into this function or let logging
    // failures (including unexpected provider/JS exceptions) take down the player.
    runCatching {
        UniversalProviderEngine.recordPlaybackDiagnostic("SMflixPlayback", level, message)
    }
    try {
        when (level.uppercase()) {
            "ERROR" -> if (failure != null) Log.e("SMflixPlayback", message, failure) else Log.e("SMflixPlayback", message)
            "WARN", "WARNING" -> if (failure != null) Log.w("SMflixPlayback", message, failure) else Log.w("SMflixPlayback", message)
            else -> if (failure != null) Log.i("SMflixPlayback", message, failure) else Log.i("SMflixPlayback", message)
        }
    } catch (_: Throwable) {
        // Android logging is also non-fatal.
    }
}

private val PlayerInk = Color(0xFF050507)
private val PlayerPanel = Color(0xE617161B)
private val PlayerRose = Color(0xFFF2A7B8)
private val PlayerMuted = Color(0xFFAAA3AD)

internal fun validatePlayableStreamUrl(rawUrl: String, caller: String = "unknown caller"): String {
    val candidate = rawUrl.trim()
    require(candidate.isNotBlank() && !candidate.equals("kotlin.Unit", true)) {
        "Invalid stream URL from $caller (selected.url): '$candidate'. Provider returned Unit/empty data."
    }
    require(candidate.startsWith("http://", true) || candidate.startsWith("https://", true)) {
        "Invalid stream URL from $caller (selected.url): '$candidate'. URL must start with http:// or https://."
    }
    val parsed = runCatching { java.net.URL(candidate) }.getOrElse {
        throw IllegalArgumentException("Invalid stream URL: expected a complete HTTP(S) URL.", it)
    }
    require(parsed.protocol.equals("http", true) || parsed.protocol.equals("https", true)) {
        "Unsupported stream URL protocol. Only HTTP and HTTPS streams can be played."
    }
    require(parsed.host.isNotBlank()) { "Invalid stream URL: host is missing." }
    require(parsed.userInfo == null) { "Invalid stream URL: embedded credentials are not allowed." }
    return parsed.toExternalForm()
}

internal fun resolveStreamProviderContentType(film: Film): String = when {
    film.seasonNumber != null && film.episodeNumber != null -> "series"
    film.type.startsWith("ANIME", true) && film.type.contains("MOVIE", true) -> "movie"
    film.type.startsWith("ANIME", true) -> "series"
    film.type.startsWith("SERIES", true) -> "series"
    else -> "movie"
}

private fun cleanStreamName(value: String?): String {
    val cleaned = value.orEmpty().trim()
    val withoutTag = listOf("[HLS]", "[DASH]", "[MP4]", "[PROGRESSIVE]")
        .firstOrNull { cleaned.startsWith(it, true) }
        ?.let { cleaned.removePrefix(it).trimStart(' ', '-', '•', ':') } ?: cleaned
    return withoutTag.takeIf { it.isNotBlank() && !it.equals("null", true) }.orEmpty()
}

private fun describePlaybackError(playbackError: PlaybackException): String {
    val httpError = generateSequence<Throwable>(playbackError) { it.cause }
        .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
        .firstOrNull()
    if (httpError != null) {
        val explanation = when (httpError.responseCode) {
            401 -> "provider authentication is required"
            403 -> "provider denied access (check Referer/token/headers)"
            404 -> "stream URL was not found or has expired"
            408, 504 -> "provider request timed out"
            429 -> "provider rate limit was reached"
            in 500..599 -> "provider server error"
            else -> "HTTP request failed"
        }
        return "HTTP ${httpError.responseCode}: $explanation"
    }
    val detail = playbackError.cause?.message
        ?.takeIf { it.isNotBlank() }
        ?: playbackError.message?.takeIf { it.isNotBlank() }
        ?: "The selected source could not be decoded."
    return "${playbackError.errorCodeName}: $detail"
}


private data class PlayerTrackChoice(
    val group: androidx.media3.common.TrackGroup,
    val index: Int,
    val type: Int,
    val label: String,
    val selected: Boolean
)

@OptIn(UnstableApi::class)
@Composable
fun SMflixPlaybackScreen(film: Film, addonStream: com.smflix.android.addons.AddonStream? = null, onClose: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("smflix_playback", Context.MODE_PRIVATE) }
    val appPrefs = remember(context) { context.getSharedPreferences("smflix_settings", Context.MODE_PRIVATE) }
    val selector = remember(context) { DefaultTrackSelector(context) }
    val player = remember(context) {
        ExoPlayer.Builder(context).setTrackSelector(selector).build().apply {
            playWhenReady = true
        }
    }
    var stream by remember(film) { mutableStateOf<ExtensionEngine.StreamSource?>(null) }
    var availableSources by remember(film) { mutableStateOf<List<ExtensionEngine.StreamSource>>(emptyList()) }
    var switchTarget by remember(film) { mutableStateOf<ExtensionEngine.StreamSource?>(null) }
    var showSourceDialog by remember(film) { mutableStateOf(false) }
    var providerSetupComplete by remember(film) { mutableStateOf(false) }
    var loading by remember(film) { mutableStateOf(true) }
    var error by remember(film) { mutableStateOf<String?>(null) }
    var playbackDiagnostic by remember(film) { mutableStateOf<String?>(null) }
    val streamDisplayName = addonStream?.title?.takeIf { it.isNotBlank() }
        ?: stream?.let { cleanStreamName(it.name).ifBlank { cleanStreamName(it.title) } }
            ?.takeIf { it.isNotBlank() } ?: film.title
    var detectedFormatLabel by remember(film) { mutableStateOf<String?>(null) }
    var controlsVisible by remember { mutableStateOf(true) }
    val hoverSource = remember { MutableInteractionSource() }
    val isHovered by hoverSource.collectIsHoveredAsState()
    var speed by remember { mutableFloatStateOf(prefs.getFloat("speed", 1f)) }
    var quality by remember { mutableStateOf(appPrefs.getString("playback_quality", "Auto") ?: "Auto") }
    var aspect by remember { mutableStateOf(prefs.getString("aspect", "Fit") ?: "Fit") }
    var subtitleSize by remember { mutableFloatStateOf(when (appPrefs.getString("subtitle_size", "Medium")) { "Small" -> 14f; "Large" -> 22f; "Extra large" -> 26f; else -> 18f }) }
    var sleepMinutes by remember { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf<String?>(null) }
    var showStats by remember { mutableStateOf(false) }
    var abStart by remember { mutableLongStateOf(-1L) }
    var abEnd by remember { mutableLongStateOf(-1L) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var buffered by remember { mutableLongStateOf(0L) }
    var isPlaying by remember { mutableStateOf(false) }
    var tracks by remember { mutableStateOf<List<PlayerTrackChoice>>(emptyList()) }
    var gestureEnabled by remember { mutableStateOf(prefs.getBoolean("gestures", true)) }
    var pipEnabled by remember { mutableStateOf(appPrefs.getBoolean("picture_in_picture", true)) }
    var resumeEnabled by remember { mutableStateOf(appPrefs.getBoolean("resume_position", true)) }
    var dataSaver by remember { mutableStateOf(appPrefs.getBoolean("playback_data_saver", false)) }
    var keepAwake by remember { mutableStateOf(prefs.getBoolean("keep_awake", true)) }
    var repeat by remember { mutableStateOf(prefs.getBoolean("loop_video", false)) }

    LaunchedEffect(isHovered) { if (isHovered) controlsVisible = true }
    LaunchedEffect(controlsVisible, isPlaying) { if (controlsVisible && isPlaying) { delay(3500); controlsVisible = false } }

    BackHandler { onClose() }

    DisposableEffect(player) {
        val listener = object : androidx.media3.common.Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    androidx.media3.common.Player.STATE_BUFFERING -> loading = true
                    androidx.media3.common.Player.STATE_READY -> {
                        loading = false
                        error = null
                        duration = player.duration.coerceAtLeast(0L)
                    }
                    androidx.media3.common.Player.STATE_ENDED -> loading = false
                }
            }
            override fun onPlayerError(playbackError: PlaybackException) {
                loading = false
                error = describePlaybackError(playbackError)
            }
            override fun onTracksChanged(value: androidx.media3.common.Tracks) {
                tracks = buildList {
                    value.groups.forEach { group ->
                        if (group.type == C.TRACK_TYPE_AUDIO || group.type == C.TRACK_TYPE_TEXT) {
                            for (i in 0 until group.length) {
                                val f = group.getTrackFormat(i)
                                val lang = f.language?.takeIf { it.isNotBlank() }?.let { Locale.forLanguageTag(it).displayName }
                                val label = f.label?.takeIf { it.isNotBlank() } ?: lang ?: (if (group.type == C.TRACK_TYPE_AUDIO) "Audio" else "Subtitle") + " " + (i + 1)
                                add(PlayerTrackChoice(group.mediaTrackGroup, i, group.type, label, group.isTrackSelected(i)))
                            }
                        }
                    }
                }
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }

    LaunchedEffect(film, addonStream) {
        loading = true
        error = null
        playbackDiagnostic = null
        detectedFormatLabel = null
        playbackDiagnosticLog(
            "INFO",
            "Playback resolution START title=${film.title} type=${film.type} addonStream=${addonStream != null}"
        )
        if (addonStream != null) {
            stream = null
            try {
                player.stop()
                player.clearMediaItems()
                // Build a fresh stream-scoped HTTP source; addon headers never enter the
                // legacy provider pipeline or carry over to another playback session.
                player.setMediaSource(
                    com.smflix.android.addons.AddonStreamMediaSourceFactory.createMediaSource(context, addonStream)
                )
                if (resumeEnabled) player.seekTo(appPrefs.getLong("resume_position_" + film.externalId, 0L))
                player.prepare()
                player.playWhenReady = true
                player.setPlaybackSpeed(speed)
                if (repeat) player.repeatMode = androidx.media3.common.Player.REPEAT_MODE_ONE
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                playbackDiagnosticLog("ERROR", "Addon stream rejected/failed for film='${film.title}'", failure)
                error = failure.message ?: "Could not prepare the selected addon stream."
                loading = false
            }
            providerSetupComplete = true
            return@LaunchedEffect
        }
        stream = withContext(Dispatchers.IO) {
            val sourcePrefs = context.getSharedPreferences("smflix_settings", Context.MODE_PRIVATE)
            val safeMode=sourcePrefs.getBoolean("addons_safe_mode", true)
            ExtensionEngine.setSafeMode(safeMode)
            val activeProfile = sourcePrefs.getString("active_profile", "Main Profile") ?: "Main Profile"
            val profileSourcesKey = if(activeProfile=="Main Profile") "smflix_addons" else "smflix_addons_profile_"+activeProfile.lowercase().replace(Regex("[^a-z0-9]+"),"_")
            ExtensionEngine.deactivateAllProviders()
            val savedSources = runCatching { JSONArray(sourcePrefs.getString(profileSourcesKey, if(activeProfile=="Main Profile") "[]" else "[]")) }.getOrDefault(JSONArray())
            val directUrl = film.externalId.takeIf { (it.startsWith("https://",true)||it.startsWith("http://",true)) && UniversalProviderEngine.isDirectMedia(it) }
            if(directUrl!=null) runCatching {
                UniversalProviderEngine.validateRemoteUrl(directUrl)
                if(directUrl.substringBefore('?').endsWith(".m3u",true)) {
                    val playlist=UniversalProviderEngine.testUrl(directUrl)
                    UniversalProviderEngine.parsePlaylist(playlist.raw,directUrl).firstOrNull()?.let { entry ->
                        ExtensionEngine.StreamSource(entry.name,entry.title,entry.url,entry.quality,entry.type,entry.headers,entry.subtitles)
                    }
                } else ExtensionEngine.StreamSource("Direct link",film.title,directUrl,null,
                    if(directUrl.substringBefore('?').endsWith(".m3u8",true)) "HLS" else "HTTP")
            }.getOrNull() else {
                for (i in 0 until savedSources.length()) {
                    val entry = savedSources.optJSONObject(i) ?: continue
                    if (!entry.optBoolean("enabled", true)) continue
                    val url = entry.optString("url").trim()
                    if (url.isBlank()) continue
                    runCatching {
                        val imported = ExtensionEngine.install(url)
                        // Direct manifests may be enabled from the user's saved source list.
                        // Repository children remain opt-in and are never bulk-enabled here.
                        imported.filter { it.format == ExtensionEngine.Format.MANIFEST && it.repositoryUrl == null }
                            .forEach { ExtensionEngine.setProviderEnabled(it.id, true) }
                        val indexedRepository = ExtensionEngine.state().repositories.firstOrNull { it.url == url }
                        if (indexedRepository != null && entry.optBoolean("trust_unverified", false)) {
                            RepositoryTrustStore.restore(context, RepoIndexAdapter(indexedRepository))
                        }
                    }
                }
                val type = resolveStreamProviderContentType(film)
                val lookupIds = resolvePlaybackExternalLookupIds(context, film)
                val manifestLookupIds = if (type == "series") lookupIds.map { "$it:${film.seasonNumber ?: 1}:${film.episodeNumber ?: 1}" } + lookupIds else lookupIds
                val providerSnapshot = ExtensionEngine.state()
                val manifestProviders = providerSnapshot.providers
                    .filter { it.enabled && it.format == ExtensionEngine.Format.MANIFEST &&
                        ExtensionEngine.Category.STREAMS in it.categories &&
                        !ExtensionEngine.isStaticManifestProvider(it) }
                    .map { ManifestAdapter(it, type) }
                val manifestStream = if (providerSnapshot.safeMode) null else {
                    MediaProviderRouter({ manifestProviders }, timeoutMs = 15_000L).firstSuccessful("playable streams") { provider ->
                        val manifest = providerSnapshot.providers.firstOrNull { it.id == provider.providerId }?.manifest
                        val prefixArray = manifest?.optJSONArray("idPrefixes")
                        val advertisedPrefixes = (0 until (prefixArray?.length() ?: 0))
                            .map { prefixArray?.optString(it).orEmpty().trim().lowercase() }
                            .filter { it.isNotBlank() }
                        fun supportsLookupId(id: String): Boolean {
                            if (advertisedPrefixes.isEmpty()) return true
                            return advertisedPrefixes.any { id.lowercase().startsWith(it) }
                        }
                        val providerLookupIds = manifestLookupIds.filter(::supportsLookupId)
                        if (providerLookupIds.isEmpty()) {
                            playbackDiagnosticLog("INFO", "Skipping provider=${provider.displayName} type=$type lookupIdCandidates=${lookupIds.joinToString()} reason=no matching manifest idPrefixes=${advertisedPrefixes.joinToString()}")
                            return@firstSuccessful null
                        }
                        var lastFailure: Exception? = null
                        var playable: ExtensionEngine.StreamSource? = null
                        for (lookupId in providerLookupIds) {
                            playbackDiagnosticLog("INFO", "getStreams provider=${provider.displayName} providerId=${provider.providerId} type=$type lookupId=$lookupId")
                            val candidates = try {
                                provider.getStreams(lookupId)
                            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                lastFailure = failure
                                playbackDiagnosticLog("WARN", "getStreams failed provider=${provider.providerId} type=$type lookupId=$lookupId: ${failure.message}")
                                continue
                            }
                            if (candidates.isEmpty()) {
                                lastFailure = IllegalStateException("Provider returned an empty stream list for $lookupId")
                                playbackDiagnosticLog("INFO", "getStreams empty provider=${provider.providerId} type=$type lookupId=$lookupId; trying next ID")
                                continue
                            }
                            for (normalized in candidates) {
                                val probeStarted = System.nanoTime()
                                try {
                                    val safeUrl = normalized.validatedUrl()
                                    val streamType = when (normalized.mimeType) {
                                        StreamMime.DASH -> "DASH"
                                        StreamMime.HLS -> "HLS"
                                        StreamMime.MATROSKA -> "MKV"
                                        StreamMime.MP4 -> "MP4"
                                        else -> "HTTP"
                                    }
                                    val candidate = ExtensionEngine.StreamSource(
                                        provider.displayName, normalized.name, safeUrl, normalized.quality, streamType,
                                        normalized.headers,
                                        normalized.subtitles.map {
                                            ExtensionEngine.Subtitle(it.id, it.url, it.language, it.label)
                                        }
                                    )
                                    val probe = StreamInspector.inspect(
                                        safeUrl, normalized.headers, "$streamType $safeUrl",
                                        connectTimeoutMs = 3_000, readTimeoutMs = 3_000, maxRedirects = 2
                                    )
                                    if (probe.httpStatus !in 200..299) {
                                        throw IllegalStateException("HTTP ${probe.httpStatus}: stream probe failed")
                                    }
                                    if (probe.isHtml || probe.contentType.equals("text/html", true) ||
                                        probe.contentType.equals("application/xhtml+xml", true)) {
                                        throw IllegalStateException("HTTP ${probe.httpStatus}: provider returned an HTML page, not media")
                                    }
                                    val probeElapsed = (System.nanoTime() - probeStarted) / 1_000_000
                                    UniversalProviderEngine.recordAttempt(
                                        provider.providerId, true, probeElapsed, "Stream candidate accepted"
                                    )
                                    playable = candidate
                                    break
                                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                    throw cancelled
                                } catch (failure: Exception) {
                                    val probeElapsed = (System.nanoTime() - probeStarted) / 1_000_000
                                    val failureMessage = failure.message ?: failure.javaClass.simpleName
                                    val httpCode = Regex("""HTTP\s+(\d{3})""", RegexOption.IGNORE_CASE)
                                        .find(failureMessage)?.groupValues?.getOrNull(1)?.toIntOrNull()
                                    UniversalProviderEngine.recordAttempt(
                                        provider.providerId, false, probeElapsed, failureMessage, httpCode
                                    )
                                    lastFailure = failure
                                }
                            }
                            if (playable != null) break
                        }
                        if (playable == null && lastFailure != null) {
                            throw IllegalStateException(
                                "Provider ${provider.displayName} returned no playable stream for lookupIds=${providerLookupIds.joinToString()}: ${lastFailure.message}",
                                lastFailure
                            )
                        }
                        playable
                    }
                }
                // Repository JS providers are explicitly permissioned in RepositoryTrustStore.
                // Their category metadata is advisory: a valid provider.js may implement getStreams
                // even when a repository labels its capabilities as OTHER or omits them.
                val jsProviders = providerSnapshot.providers.filter {
                    it.enabled && it.format == ExtensionEngine.Format.JS_QUARANTINED
                }.sortedBy { it.priority }
                playbackDiagnosticLog("INFO", "QuickJS provider scan enabled=${jsProviders.size} totalJs=${providerSnapshot.providers.count { it.format == ExtensionEngine.Format.JS_QUARANTINED }} safeMode=${providerSnapshot.safeMode} manifestStreamFound=${manifestStream != null}")
                val jsStream = if (providerSnapshot.safeMode || manifestStream != null) {
                    if (jsProviders.isNotEmpty()) playbackDiagnosticLog("INFO", "QuickJS resolution skipped reason=${if (providerSnapshot.safeMode) "safe_mode" else "manifest_stream_already_selected"} enabledProviders=${jsProviders.size}")
                    null
                } else {
                    val addonRepository = AddonRepository(context)
                    var playable: ExtensionEngine.StreamSource? = null
                    for (provider in jsProviders) {
                        playbackDiagnosticLog("INFO", "QuickJS provider attempt START name=${provider.name} id=${provider.id} categories=${provider.categories.joinToString { it.name }} type=$type lookupIds=${lookupIds.size}")
                        try {
                            val installedAddon = addonRepository.installQuarantinedScript(provider)
                            playbackDiagnosticLog("INFO", "QuickJS provider script ready name=${provider.name} id=${provider.id} addonId=${installedAddon.id}")
                            for (lookupId in lookupIds) {
                                playbackDiagnosticLog("INFO", "QuickJS getStreams START provider=${provider.name} providerId=${provider.id} type=$type lookupId=$lookupId")
                                val response = try {
                                    kotlinx.coroutines.withTimeout(18_000L) {
                                        JsAddonRunner(context, installedAddon).getStreams(
                                            lookupId,
                                            type,
                                            com.smflix.android.addons.AddonPlaybackContext(
                                                title = film.title,
                                                year = film.year,
                                                type = type,
                                                season = if (type == "series") film.seasonNumber ?: 1 else film.seasonNumber,
                                                episode = if (type == "series") film.episodeNumber ?: 1 else film.episodeNumber
                                            )
                                        )
                                    }
                                } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
                                    playbackDiagnosticLog("WARN", "QuickJS getStreams TIMEOUT provider=${provider.name} id=${provider.id} lookupId=$lookupId timeoutMs=18000", timeout)
                                    continue
                                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                    throw cancelled
                                } catch (failure: Throwable) {
                                    playbackDiagnosticLog("ERROR", "QuickJS getStreams FAILED provider=${provider.name} id=${provider.id} lookupId=$lookupId reason=${failure.javaClass.simpleName}: ${failure.message}", failure)
                                    continue
                                }
                                playbackDiagnosticLog("INFO", "QuickJS getStreams RESULT provider=${provider.name} id=${provider.id} lookupId=$lookupId streamCount=${response.streams.size}")
                                for (candidate in response.streams) {
                                    try {
                                        val safeUrl = validatePlayableStreamUrl(candidate.url, "QuickJS provider ${provider.name}")
                                        // Do not reject valid provider streams solely because a CDN
                                        // refuses the inspector's preflight request (common with hotlink
                                        // protection). Let Media3 perform the real GET with the exact headers.
                                        val declaredFormat = listOfNotNull(candidate.type, candidate.container, candidate.kind)
                                            .joinToString(" ").lowercase(Locale.ROOT)
                                        val streamPath = safeUrl.substringBefore('?').lowercase(Locale.ROOT)
                                        val streamType = when {
                                            streamPath.endsWith(".m3u8") || declaredFormat.contains("hls") ||
                                                declaredFormat.contains("mpegurl") -> "HLS"
                                            streamPath.endsWith(".mpd") || declaredFormat.contains("dash") -> "DASH"
                                            streamPath.endsWith(".mkv") || declaredFormat.contains("matroska") -> "MKV"
                                            streamPath.endsWith(".mp4") || declaredFormat.contains("mp4") -> "MP4"
                                            else -> "Addon"
                                        }
                                        playbackDiagnosticLog("INFO", "QuickJS stream accepted for player format=$streamType headers=${candidate.headers.keys.sorted()}")
                                        playable = ExtensionEngine.StreamSource(
                                            provider.name,
                                            candidate.title?.takeIf { it.isNotBlank() } ?: candidate.quality ?: provider.name,
                                            safeUrl,
                                            candidate.quality,
                                            streamType,
                                            candidate.headers
                                        )
                                        break
                                    } catch (failure: Exception) {
                                        playbackDiagnosticLog("INFO", "QuickJS stream rejected provider=${provider.id}: ${failure.javaClass.simpleName}: ${failure.message}")
                                    }
                                }
                                if (playable != null) break
                            }
                            playbackDiagnosticLog("INFO", "QuickJS provider attempt END name=${provider.name} id=${provider.id} playable=${playable != null}")
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (failure: Throwable) {
                            playbackDiagnosticLog("ERROR", "QuickJS provider attempt EXCEPTION name=${provider.name} id=${provider.id} reason=${failure.javaClass.simpleName}: ${failure.message}", failure)
                        }
                        if (playable != null) break
                    }
                    playable
                }
                manifestStream ?: jsStream ?: ExtensionRestRuntime.configs(context,activeProfile).asSequence().filter{it.enabled}.mapNotNull { cfg ->
                    lookupIds.asSequence().mapNotNull { lookupId ->
                        runCatching {
                            ExtensionRestRuntime.getStreams(context,cfg,lookupId,activeProfile).firstOrNull()?.let { value ->
                                playbackDiagnosticLog("INFO", "REST getStreams provider=${cfg.name} type=$type lookupId=$lookupId")
                                ExtensionEngine.StreamSource(value.name,value.title,value.url,value.quality,value.type,value.headers,value.subtitles)
                            }
                        }.getOrNull()
                    }.firstOrNull()
                }.firstOrNull()
            }
        }
        providerSetupComplete = true
        val selected = stream
        if (selected == null) {
            loading = false
            error = if (ExtensionEngine.state().safeMode) "Safe Mode is enabled. External streams are paused."
            else "No playable stream was returned by an enabled provider for this title."
        } else {
            try {
                player.stop()
                player.clearMediaItems()
                error = null
                loading = true
                val displayName = selected.name.takeIf { it.isNotBlank() && !it.equals("null", true) }
                    ?: selected.title.takeIf { it.isNotBlank() && !it.equals("null", true) }
                    ?: film.title
                // Trace the exact source/caller before URL parsing or any Media3 object creation.
                val streamCaller = "provider='${selected.name}', title='${selected.title}', film='${film.title}'"
                val playableUrl = try {
                    validatePlayableStreamUrl(selected.url, streamCaller)
                } catch (invalid: Exception) {
                    playbackDiagnosticLog("ERROR", "Rejected stream URL caller=$streamCaller variable=selected.url value='${selected.url}'", invalid)
                    throw invalid
                }
                val inspection = withContext(Dispatchers.IO) {
                    // Preserve the original URL as a format hint when a CDN redirects .mpd to an extensionless URL.
                    StreamInspector.inspect(playableUrl, selected.headers, "${selected.type} $playableUrl")
                }
                detectedFormatLabel = when (inspection.format) {
                    StreamInspector.Format.HLS -> "HLS"
                    StreamInspector.Format.DASH -> "DASH"
                    StreamInspector.Format.PROGRESSIVE -> "MP4 / Progressive"
                }
                playbackDiagnostic = StreamInspector.diagnostic(displayName, inspection)
                if (inspection.httpStatus !in 200..299 && inspection.httpStatus !in setOf(401, 403, 405, 416)) {
                    throw IllegalStateException("$playbackDiagnostic • server did not return a successful response")
                }
                if (inspection.isHtml || inspection.contentType.equals("text/html", true) ||
                    inspection.contentType.equals("application/xhtml+xml", true)) {
                    throw IllegalStateException("$playbackDiagnostic • server returned a web page instead of a media stream")
                }
                val userAgent = selected.headers.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.value
                    ?: com.smflix.android.addons.AddonStreamMediaSourceFactory.DEFAULT_USER_AGENT
                val httpFactory = DefaultHttpDataSource.Factory()
                    .setUserAgent(userAgent)
                    .setAllowCrossProtocolRedirects(true)
                    .setDefaultRequestProperties(selected.headers)
                // Use the inspected redirect target and match Media3 MIME type to detected format.
                val finalPlayableUrl = validatePlayableStreamUrl(inspection.finalUrl, "$streamCaller / StreamInspector.finalUrl")
                val itemBuilder = MediaItem.Builder().setUri(Uri.parse(finalPlayableUrl))
                when {
                    selected.type.equals("HLS", true) || inspection.format == StreamInspector.Format.HLS -> itemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
                    selected.type.equals("DASH", true) || inspection.format == StreamInspector.Format.DASH -> itemBuilder.setMimeType(MimeTypes.APPLICATION_MPD)
                    else -> {
                        val path = runCatching { java.net.URL(inspection.finalUrl).path.lowercase(Locale.ROOT) }.getOrDefault("")
                        if (inspection.contentType.equals("video/mp4", true) ||
                            inspection.contentType.equals("application/mp4", true) || path.endsWith(".mp4") || path.endsWith(".m4v")) {
                            itemBuilder.setMimeType(MimeTypes.VIDEO_MP4)
                        }
                    }
                }
                val externalSubtitles = selected.subtitles.mapNotNull { subtitle ->
                    // The stream's HTTP factory carries provider headers. Never let those
                    // credentials/Referer values reach a third-party subtitle host.
                    if (!isSameOriginSubtitleUrl(finalPlayableUrl, subtitle.url)) return@mapNotNull null
                    val safeSubtitleUrl = runCatching {
                        validatePlayableStreamUrl(subtitle.url, "external subtitle")
                    }.getOrNull() ?: return@mapNotNull null
                    val uri = runCatching { Uri.parse(safeSubtitleUrl) }.getOrNull() ?: return@mapNotNull null
                    val path = uri.path.orEmpty().lowercase()
                    val mime = when {
                        path.endsWith(".srt") -> MimeTypes.APPLICATION_SUBRIP
                        path.endsWith(".ttml") || path.endsWith(".xml") -> MimeTypes.APPLICATION_TTML
                        else -> MimeTypes.TEXT_VTT
                    }
                    MediaItem.SubtitleConfiguration.Builder(uri)
                        .setMimeType(mime)
                        .setLanguage(subtitle.lang ?: "und")
                        .setLabel(subtitle.label ?: subtitle.lang ?: "External subtitle")
                        .build()
                }
                if (externalSubtitles.isNotEmpty()) itemBuilder.setSubtitleConfigurations(externalSubtitles)
                val mediaSource = DefaultMediaSourceFactory(context).setDataSourceFactory(httpFactory).createMediaSource(itemBuilder.build())
                player.setMediaSource(mediaSource)
                if (resumeEnabled) player.seekTo(appPrefs.getLong("resume_position_" + film.externalId, 0L))
                player.prepare()
                player.playWhenReady = true
                player.setPlaybackSpeed(speed)
                if (repeat) player.repeatMode = androidx.media3.common.Player.REPEAT_MODE_ONE
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                // Compose lifecycle cancellation must never become a visible playback error.
                throw cancelled
            } catch (e: Exception) {
                playbackDiagnosticLog("ERROR", "Player launch rejected/failed for film='${film.title}', stream='${selected.name}', variable=selected.url, value='${selected.url}'", e)
                error = e.message ?: "Could not prepare this stream: unknown playback error"
                loading = false
            }
        }
    }

    LaunchedEffect(addonStream) {
        val addon = addonStream ?: return@LaunchedEffect
        availableSources = listOf(
            ExtensionEngine.StreamSource(
                "Addon", addon.title?.takeIf { it.isNotBlank() } ?: film.title,
                addon.url, addon.quality, "Addon", addon.headers
            )
        )
    }

    LaunchedEffect(film, stream, addonStream) {
        if ((stream != null || addonStream != null) && loading && error == null) {
            delay(35_000L)
            if (loading && player.playbackState != androidx.media3.common.Player.STATE_READY) {
                player.stop()
                loading = false
                error = "Stream timed out before video became ready. Try another enabled source or check its URL, access headers and network."
            }
        }
    }

    LaunchedEffect(player) {
        while (true) {
            position = player.currentPosition.coerceAtLeast(0L)
            duration = player.duration.takeIf { it > 0 } ?: 0L
            buffered = player.bufferedPosition.coerceAtLeast(0L)
            if (resumeEnabled && position > 0L && player.playbackState != androidx.media3.common.Player.STATE_ENDED) {
                appPrefs.edit().putLong("resume_position_" + film.externalId, position).apply()
            } else if (player.playbackState == androidx.media3.common.Player.STATE_ENDED) {
                appPrefs.edit().remove("resume_position_" + film.externalId).apply()
            }
            if (abStart >= 0 && abEnd > abStart && position >= abEnd) player.seekTo(abStart)
            delay(400)
        }
    }


    // Discover alternate manifest-provider streams without delaying the first playable source.
    LaunchedEffect(film, stream, addonStream, providerSetupComplete) {
        if (!providerSetupComplete) return@LaunchedEffect
        val first = stream
        val existingSources = availableSources
        val alreadyKnown = existingSources.map { it.url }.toSet() + listOfNotNull(first?.url)
        val discovered = withContext(Dispatchers.IO) {
            val prefs = context.getSharedPreferences("smflix_settings", Context.MODE_PRIVATE)
            val activeProfile = prefs.getString("active_profile", "Main Profile") ?: "Main Profile"
            val type = resolveStreamProviderContentType(film)
            val lookupIds = resolvePlaybackExternalLookupIds(context, film)
            val manifestLookupIds = if (type == "series") lookupIds.map { "$it:${film.seasonNumber ?: 1}:${film.episodeNumber ?: 1}" } + lookupIds else lookupIds
            val snapshot = ExtensionEngine.state()
            if (snapshot.safeMode) return@withContext emptyList()
            val providers = snapshot.providers.filter {
                it.enabled && it.format == ExtensionEngine.Format.MANIFEST &&
                    ExtensionEngine.Category.STREAMS in it.categories &&
                    !ExtensionEngine.isStaticManifestProvider(it)
            }.sortedBy { it.priority }
            val results = mutableListOf<ExtensionEngine.StreamSource>()
            for (provider in providers) {
                val prefixes = provider.manifest?.optJSONArray("idPrefixes")
                val supportedPrefixes = (0 until (prefixes?.length() ?: 0))
                    .map { prefixes?.optString(it).orEmpty().trim().lowercase() }
                    .filter { it.isNotBlank() }
                val ids = manifestLookupIds.filter { id ->
                    supportedPrefixes.isEmpty() || supportedPrefixes.any { id.lowercase().startsWith(it) }
                }
                for (lookupId in ids) {
                    val streams = try {
                        kotlinx.coroutines.withTimeout(15_000L) {
                            ManifestAdapter(provider, type).getStreams(lookupId)
                        }
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        playbackDiagnosticLog("WARN", "Alternate source fetch failed provider=${provider.name} id=$lookupId: ${failure.message}")
                        emptyList()
                    }
                    for (candidate in streams) {
                        if (candidate.url in alreadyKnown || results.any { it.url == candidate.url }) continue
                        try {
                            val safeUrl = candidate.validatedUrl()
                            val probe = StreamInspector.inspect(
                                safeUrl, candidate.headers, "${candidate.mimeType} $safeUrl",
                                connectTimeoutMs = 3_000, readTimeoutMs = 3_000, maxRedirects = 2
                            )
                            if (probe.httpStatus !in 200..299 || probe.isHtml ||
                                probe.contentType.equals("text/html", true) ||
                                probe.contentType.equals("application/xhtml+xml", true)) continue
                            results += ExtensionEngine.StreamSource(
                                provider.name, candidate.name, safeUrl, candidate.quality,
                                candidate.mimeType, candidate.headers,
                                candidate.subtitles.map {
                                    ExtensionEngine.Subtitle(it.id, it.url, it.language, it.label)
                                }
                            )
                        } catch (failure: Exception) {
                            playbackDiagnosticLog("INFO", "Rejected alternate source provider=${provider.name}: ${failure.message}")
                        }
                    }
                    if (streams.isNotEmpty()) break
                }
            }
            val jsProviders = snapshot.providers.filter {
                it.enabled && it.format == ExtensionEngine.Format.JS_QUARANTINED
            }.sortedBy { it.priority }
            playbackDiagnosticLog("INFO", "SourceSwitcher QuickJS scan enabled=${jsProviders.size} totalJs=${snapshot.providers.count { it.format == ExtensionEngine.Format.JS_QUARANTINED }}")
            val addonRepository = AddonRepository(context)
            for (provider in jsProviders) {
                playbackDiagnosticLog("INFO", "SourceSwitcher QuickJS provider attempt START name=${provider.name} id=${provider.id}")
                try {
                    val installedAddon = addonRepository.installQuarantinedScript(provider)
                    for (lookupId in lookupIds) {
                        val addonStreams = try {
                            kotlinx.coroutines.withTimeout(18_000L) {
                                JsAddonRunner(context, installedAddon).getStreams(
                                    lookupId,
                                    type,
                                    com.smflix.android.addons.AddonPlaybackContext(
                                        title = film.title,
                                        year = film.year,
                                        type = type,
                                        season = if (type == "series") film.seasonNumber ?: 1 else film.seasonNumber,
                                        episode = if (type == "series") film.episodeNumber ?: 1 else film.episodeNumber
                                    )
                                ).streams
                            }
                        } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
                            playbackDiagnosticLog("WARN", "SourceSwitcher QuickJS TIMEOUT provider=${provider.name} id=${provider.id} lookupId=$lookupId timeoutMs=18000")
                            emptyList()
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            playbackDiagnosticLog("WARN", "SourceSwitcher QuickJS EXCEPTION provider=${provider.name} id=${provider.id} lookupId=$lookupId reason=${failure.javaClass.simpleName}: ${failure.message}")
                            emptyList()
                        }
                        playbackDiagnosticLog("INFO", "SourceSwitcher QuickJS RESULT provider=${provider.name} id=${provider.id} lookupId=$lookupId streamCount=${addonStreams.size}")
                        for (candidate in addonStreams) {
                            if (candidate.url in alreadyKnown || results.any { it.url == candidate.url }) continue
                            try {
                                val safeUrl = validatePlayableStreamUrl(candidate.url, "QuickJS provider ${provider.name}")
                                val declaredFormat = listOfNotNull(candidate.type, candidate.container, candidate.kind)
                                    .joinToString(" ").lowercase(Locale.ROOT)
                                val streamPath = safeUrl.substringBefore('?').lowercase(Locale.ROOT)
                                val streamType = when {
                                    streamPath.endsWith(".m3u8") || declaredFormat.contains("hls") || declaredFormat.contains("mpegurl") -> "HLS"
                                    streamPath.endsWith(".mpd") || declaredFormat.contains("dash") -> "DASH"
                                    streamPath.endsWith(".mkv") || declaredFormat.contains("matroska") -> "MKV"
                                    streamPath.endsWith(".mp4") || declaredFormat.contains("mp4") -> "MP4"
                                    else -> "Addon"
                                }
                                results += ExtensionEngine.StreamSource(
                                    provider.name,
                                    candidate.title?.takeIf { it.isNotBlank() } ?: candidate.quality ?: provider.name,
                                    safeUrl,
                                    candidate.quality,
                                    streamType,
                                    candidate.headers
                                )
                            } catch (failure: Exception) {
                                playbackDiagnosticLog("INFO", "Rejected alternate QuickJS source provider=${provider.id}: ${failure.message}")
                            }
                        }
                        if (addonStreams.isNotEmpty()) break
                    }
                    playbackDiagnosticLog("INFO", "SourceSwitcher QuickJS provider attempt END name=${provider.name} id=${provider.id}")
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    playbackDiagnosticLog("WARN", "SourceSwitcher QuickJS provider EXCEPTION name=${provider.name} id=${provider.id} reason=${failure.javaClass.simpleName}: ${failure.message}", failure)
                }
            }
            val restProviders = ExtensionRestRuntime.configs(context, activeProfile).filter { it.enabled }
            for (config in restProviders) {
                for (lookupId in lookupIds) {
                    val streams = try {
                        kotlinx.coroutines.withTimeout(15_000L) {
                            ExtensionRestRuntime.getStreams(context, config, lookupId, activeProfile)
                        }
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        playbackDiagnosticLog("WARN", "Alternate REST source fetch failed provider=${config.name} id=$lookupId: ${failure.message}")
                        emptyList()
                    }
                    for (candidate in streams) {
                        if (candidate.url in alreadyKnown || results.any { it.url == candidate.url }) continue
                        try {
                            val safeUrl = validatePlayableStreamUrl(candidate.url, "REST provider ${config.name}")
                            val probe = StreamInspector.inspect(
                                safeUrl, candidate.headers, "${candidate.type} $safeUrl",
                                connectTimeoutMs = 3_000, readTimeoutMs = 3_000, maxRedirects = 2
                            )
                            if (probe.httpStatus !in 200..299 || probe.isHtml ||
                                probe.contentType.equals("text/html", true) ||
                                probe.contentType.equals("application/xhtml+xml", true)) continue
                            results += ExtensionEngine.StreamSource(
                                name = config.name,
                                title = candidate.name,
                                url = safeUrl,
                                quality = candidate.quality,
                                type = candidate.type,
                                headers = candidate.headers,
                                subtitles = candidate.subtitles
                            )
                        } catch (failure: Exception) {
                            playbackDiagnosticLog("INFO", "Rejected alternate REST source provider=${config.name}: ${failure.message}")
                        }
                    }
                    if (streams.isNotEmpty()) break
                }
            }
            results
        }
        if (stream?.url == first?.url) {
            availableSources = (listOfNotNull(first) + existingSources + discovered)
                .distinctBy { it.url }
        }
    }

    // User-initiated source changes are isolated from the initial autoplay path.
    LaunchedEffect(switchTarget) {
        val selected = switchTarget ?: return@LaunchedEffect
        val resumeAt = player.currentPosition.coerceAtLeast(0L)
        loading = true
        error = null
        playbackDiagnostic = null
        detectedFormatLabel = null
        try {
            if (selected.type.equals("Addon", true)) {
                val addonCandidate = com.smflix.android.addons.AddonStream(
                    url = selected.url,
                    quality = selected.quality,
                    title = selected.title,
                    headers = selected.headers,
                    type = selected.type
                )
                val addonMediaSource = com.smflix.android.addons.AddonStreamMediaSourceFactory
                    .createMediaSource(context, addonCandidate)
                player.stop()
                player.clearMediaItems()
                player.setMediaSource(addonMediaSource)
                player.seekTo(resumeAt)
                player.prepare()
                player.playWhenReady = true
                player.setPlaybackSpeed(speed)
                if (repeat) player.repeatMode = androidx.media3.common.Player.REPEAT_MODE_ONE
                stream = selected
                detectedFormatLabel = selected.quality ?: "Addon"
                return@LaunchedEffect
            }
            val playableUrl = validatePlayableStreamUrl(selected.url, "source switch: ${selected.name}")
            val inspection = withContext(Dispatchers.IO) {
                StreamInspector.inspect(playableUrl, selected.headers, "${selected.type} $playableUrl")
            }
            playbackDiagnostic = StreamInspector.diagnostic(selected.name, inspection)
            if ((inspection.httpStatus !in 200..299 && inspection.httpStatus !in setOf(401, 403, 405, 416)) || inspection.isHtml ||
                inspection.contentType.equals("text/html", true) ||
                inspection.contentType.equals("application/xhtml+xml", true)) {
                throw IllegalStateException(playbackDiagnostic ?: "Selected source is not playable.")
            }
            detectedFormatLabel = when (inspection.format) {
                StreamInspector.Format.HLS -> "HLS"
                StreamInspector.Format.DASH -> "DASH"
                StreamInspector.Format.PROGRESSIVE -> "MP4 / Progressive"
            }
            val finalUrl = validatePlayableStreamUrl(inspection.finalUrl, "source switch redirect")
            val userAgent = selected.headers.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.value
                ?: com.smflix.android.addons.AddonStreamMediaSourceFactory.DEFAULT_USER_AGENT
            val httpFactory = DefaultHttpDataSource.Factory()
                .setUserAgent(userAgent)
                .setAllowCrossProtocolRedirects(true)
                .setDefaultRequestProperties(selected.headers)
            val itemBuilder = MediaItem.Builder().setUri(Uri.parse(finalUrl))
            when {
                selected.type.equals("HLS", true) || inspection.format == StreamInspector.Format.HLS -> itemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
                selected.type.equals("DASH", true) || inspection.format == StreamInspector.Format.DASH -> itemBuilder.setMimeType(MimeTypes.APPLICATION_MPD)
                else -> {
                    val path = runCatching { java.net.URL(finalUrl).path.lowercase(Locale.ROOT) }.getOrDefault("")
                    if (inspection.contentType.equals("video/mp4", true) ||
                        inspection.contentType.equals("application/mp4", true) ||
                        path.endsWith(".mp4") || path.endsWith(".m4v")) {
                        itemBuilder.setMimeType(MimeTypes.VIDEO_MP4)
                    }
                }
            }
            val subtitles = selected.subtitles.mapNotNull { subtitle ->
                if (!isSameOriginSubtitleUrl(finalUrl, subtitle.url)) return@mapNotNull null
                val safe = runCatching { validatePlayableStreamUrl(subtitle.url, "source subtitle") }.getOrNull()
                    ?: return@mapNotNull null
                val uri = Uri.parse(safe)
                val path = uri.path.orEmpty().lowercase()
                val mime = when {
                    path.endsWith(".srt") -> MimeTypes.APPLICATION_SUBRIP
                    path.endsWith(".ttml") || path.endsWith(".xml") -> MimeTypes.APPLICATION_TTML
                    else -> MimeTypes.TEXT_VTT
                }
                MediaItem.SubtitleConfiguration.Builder(uri).setMimeType(mime)
                    .setLanguage(subtitle.lang ?: "und")
                    .setLabel(subtitle.label ?: subtitle.lang ?: "External subtitle").build()
            }
            if (subtitles.isNotEmpty()) itemBuilder.setSubtitleConfigurations(subtitles)
            val source = DefaultMediaSourceFactory(context)
                .setDataSourceFactory(httpFactory).createMediaSource(itemBuilder.build())
            player.stop()
            player.clearMediaItems()
            player.setMediaSource(source)
            player.seekTo(resumeAt)
            player.prepare()
            player.playWhenReady = true
            player.setPlaybackSpeed(speed)
            if (repeat) player.repeatMode = androidx.media3.common.Player.REPEAT_MODE_ONE
            stream = selected
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            playbackDiagnosticLog("ERROR", "Source switch failed provider=${selected.name}", failure)
            error = failure.message ?: "Could not switch to the selected source."
            loading = false
        } finally {
            switchTarget = null
        }
    }

    if (showSourceDialog) {
        AlertDialog(
            onDismissRequest = { showSourceDialog = false },
            containerColor = PlayerPanel,
            titleContentColor = Color.White,
            textContentColor = Color.White,
            title = { Text("Select playback source") },
            text = {
                Column(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                    if (availableSources.isEmpty()) {
                        Text("No alternate sources are available yet.", color = PlayerMuted)
                    } else {
                        availableSources.forEachIndexed { index, source ->
                            val provider = source.name.ifBlank { "Provider ${index + 1}" }
                            val title = source.title.ifBlank { film.title }
                            val qualityLabel = source.quality?.takeIf { it.isNotBlank() }
                                ?: source.type.takeIf { it.isNotBlank() } ?: "Auto"
                            PlayerMenuRow("$provider • $title • $qualityLabel", source.url == stream?.url) {
                                showSourceDialog = false
                                if (source.url != stream?.url) switchTarget = source
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSourceDialog = false }) { Text("Close", color = PlayerRose) }
            }
        )
    }

    LaunchedEffect(sleepMinutes) {
        if (sleepMinutes > 0) {
            delay(sleepMinutes * 60_000L)
            player.pause()
            sleepMinutes = 0
        }
    }

    LaunchedEffect(keepAwake) {
        val activity = context.findActivity()
        if (keepAwake) activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    LaunchedEffect(quality, dataSaver) {
        val maxSize = if (dataSaver) 1280 to 720 else when (quality) {
            "4K" -> 3840 to 2160
            "1080p" -> 1920 to 1080
            "720p" -> 1280 to 720
            "480p" -> 854 to 480
            else -> 3840 to 2160
        }
        selector.parameters = selector.buildUponParameters()
            .setMaxVideoSize(maxSize.first, maxSize.second)
            .build()
        appPrefs.edit().putString("playback_quality", quality).apply()
    }

    LaunchedEffect(tracks) {
        if (tracks.isNotEmpty()) {
            val preferredAudio = appPrefs.getString("audio_language", "English") ?: "English"
            val preferOriginal = appPrefs.getBoolean("prefer_original_audio", false)
            if (!preferOriginal && preferredAudio != "Ask every time") {
                val audioTracks = tracks.filter { it.type == C.TRACK_TYPE_AUDIO }
                val preferred = if (preferredAudio == "Original") audioTracks.firstOrNull() else audioTracks.firstOrNull { it.label.contains(preferredAudio, true) }
                if (preferred != null && !preferred.selected) player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setOverrideForType(TrackSelectionOverride(preferred.group, listOf(preferred.index))).build()
            }
            val preferredSubtitle = appPrefs.getString("subtitle_language", "Off") ?: "Off"
            if (preferredSubtitle == "Off") {
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
            } else {
                val textTracks = tracks.filter { it.type == C.TRACK_TYPE_TEXT }
                val preferred = if (preferredSubtitle == "Auto") textTracks.firstOrNull() else textTracks.firstOrNull { it.label.contains(preferredSubtitle, true) }
                if (preferred != null && !preferred.selected) player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .setOverrideForType(TrackSelectionOverride(preferred.group, listOf(preferred.index))).build()
            }
        }
    }
    LaunchedEffect(speed) {
        player.setPlaybackSpeed(speed)
        prefs.edit().putFloat("speed", speed).apply()
    }

    LaunchedEffect(aspect) { prefs.edit().putString("aspect", aspect).apply() }
    LaunchedEffect(subtitleSize) { prefs.edit().putFloat("subtitle_size", subtitleSize).apply(); appPrefs.edit().putString("subtitle_size", when { subtitleSize < 16f -> "Small"; subtitleSize < 20f -> "Medium"; subtitleSize < 24f -> "Large"; else -> "Extra large" }).apply() }

    val videoResizeMode = when (aspect) {
        "Fill" -> AspectRatioFrameLayout.RESIZE_MODE_FILL
        "Zoom" -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        "16:9" -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        "4:3" -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
    }

    Column(Modifier.fillMaxSize().background(PlayerInk)) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose) { Icon(Icons.Default.ArrowBack, "Close player", tint = PlayerRose) }
            Column(Modifier.weight(1f)) {
                Text(film.title, color = Color.White, fontSize = 15.sp, maxLines = 1)
                Text(stream?.let {
                    val streamKind = detectedFormatLabel
                        ?: it.type.takeIf { value -> value.isNotBlank() && !value.equals("null", true) }
                        ?: "Auto-detected"
                    "$streamDisplayName • $streamKind"
                } ?: "SMflix Player", color = PlayerMuted, fontSize = 10.sp)
            }
            IconButton(onClick = { showStats = !showStats }) { Icon(Icons.Default.Analytics, "Stats for Nerds", tint = if (showStats) PlayerRose else PlayerMuted) }
            IconButton(onClick = {
                if (pipEnabled && Build.VERSION.SDK_INT >= 26) {
                    context.findActivity()?.enterPictureInPictureMode(
                        PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build()
                    )
                }
            }, enabled = pipEnabled && Build.VERSION.SDK_INT >= 26) {
                Icon(Icons.Default.PictureInPictureAlt, "Picture in Picture", tint = PlayerMuted)
            }
        }

        Box(
            Modifier.fillMaxWidth().weight(1f).background(Color.Black)
                .pointerInput(gestureEnabled) {
                    detectTapGestures(
                        onTap = { controlsVisible = !controlsVisible },
                        onDoubleTap = { offset ->
                            if (gestureEnabled) {
                                if (offset.x < size.width / 2f) player.seekTo(max(0L, player.currentPosition - 10_000L))
                                else player.seekTo(player.currentPosition + 10_000L)
                            }
                            controlsVisible = true
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            val playerInstance = player
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { viewContext ->
                    PlayerView(viewContext).apply {
                        this.player = playerInstance
                        useController = false
                        resizeMode = videoResizeMode
                        keepScreenOn = keepAwake
                        setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    }
                },
                update = { view ->
                    view.player = player
                    view.resizeMode = videoResizeMode
                    view.keepScreenOn = keepAwake
                    view.subtitleView?.setFixedTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, subtitleSize)
                }
            )
            if (loading) CircularProgressIndicator(color = PlayerRose)
            if (error != null) {
                Column(Modifier.padding(26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.CloudOff, null, tint = PlayerRose, modifier = Modifier.size(38.dp))
                    Text("Playback unavailable", color = Color.White, fontSize = 16.sp)
                    Text(error.orEmpty(), color = PlayerMuted, fontSize = 11.sp)
                    playbackDiagnostic?.let { Text(it, color = PlayerRose, fontSize = 10.sp) }
                    Text("Check the provider stream URL, access headers and supported format.", color = PlayerMuted, fontSize = 10.sp)
                    OutlinedButton(onClick = { showSourceDialog = true }) { Text("Source (${availableSources.size})") }
                    if (stream != null) {
                        OutlinedButton(onClick = {
                            error = null
                            loading = true
                            player.prepare()
                            player.playWhenReady = true
                        }) { Text("Retry stream") }
                    }
                }
            }
            if (showStats && stream != null) {
                Column(Modifier.align(Alignment.TopStart).padding(12.dp).background(Color.Black.copy(.78f), RoundedCornerShape(10.dp)).padding(10.dp)) {
                    val vf = player.videoFormat
                    Text("STATS FOR NERDS", color = PlayerRose, fontSize = 10.sp)
                    Text("Resolution: ${vf?.width ?: "—"} × ${vf?.height ?: "—"}", color = Color.White, fontSize = 10.sp)
                    Text("Bitrate: ${vf?.bitrate?.takeIf { it > 0 }?.let { "${it / 1000} kbps" } ?: "—"}", color = Color.White, fontSize = 10.sp)
                    Text("Position: ${formatPlayerTime(position)} / ${formatPlayerTime(duration)}", color = Color.White, fontSize = 10.sp)
                    Text("Buffered: ${formatPlayerTime(buffered)}", color = Color.White, fontSize = 10.sp)
                    Text("State: ${player.playbackState}", color = Color.White, fontSize = 10.sp)
                }
            }
            if (controlsVisible && error == null) {
                Row(
                    Modifier.align(Alignment.Center).fillMaxWidth().padding(horizontal = 18.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledTonalIconButton(onClick = { player.seekTo(max(0L, player.currentPosition - 10_000L)) }) {
                        Icon(Icons.Default.Replay10, "-10 seconds")
                    }
                    FilledIconButton(onClick = { if (player.isPlaying) player.pause() else player.play() },
                        modifier = Modifier.size(62.dp), colors = IconButtonDefaults.filledIconButtonColors(containerColor = PlayerRose, contentColor = PlayerInk)) {
                        Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, "Play/Pause", modifier = Modifier.size(32.dp))
                    }
                    FilledTonalIconButton(onClick = { player.seekTo(player.currentPosition + 10_000L) }) {
                        Icon(Icons.Default.Forward10, "+10 seconds")
                    }
                }
            }
        }

        if (controlsVisible && error == null) {
            Column(Modifier.fillMaxWidth().background(PlayerPanel).navigationBarsPadding().padding(horizontal = 14.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(formatPlayerTime(position), color = PlayerMuted, fontSize = 10.sp)
                    Slider(
                        value = position.coerceAtMost(duration.coerceAtLeast(1L)).toFloat(),
                        onValueChange = { position = it.toLong() },
                        onValueChangeFinished = { player.seekTo(position) },
                        valueRange = 0f..duration.coerceAtLeast(1L).toFloat(),
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                        colors = SliderDefaults.colors(thumbColor = PlayerRose, activeTrackColor = PlayerRose)
                    )
                    Text(formatPlayerTime(duration), color = PlayerMuted, fontSize = 10.sp)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    PlayerMenuButton("Speed", "${speed}×") { menu = "speed" }
                    PlayerMenuButton("Quality", quality) { menu = "quality" }
                    PlayerMenuButton("Audio", "Track") { menu = "audio" }
                    PlayerMenuButton("Subtitles", if (tracks.any { it.type == C.TRACK_TYPE_TEXT }) "Tracks" else "Off") { menu = "subtitles" }
                    PlayerMenuButton("Source", "${availableSources.size}") { showSourceDialog = true }
                    PlayerMenuButton("More", "⋯") { menu = "more" }
                }
                if (abStart >= 0L) {
                    Text(if (abEnd >= 0L) "A–B repeat active" else "A point set • choose B", color = PlayerRose, fontSize = 10.sp)
                }
            }
        }
    }

    if (menu != null) {
        val currentMenu = menu
        AlertDialog(
            onDismissRequest = { menu = null },
            containerColor = PlayerPanel,
            titleContentColor = Color.White,
            textContentColor = Color.White,
            title = { Text(when (currentMenu) { "speed" -> "Playback speed"; "quality" -> "Video quality"; "audio" -> "Audio track"; "subtitles" -> "Subtitles"; else -> "Player settings & tools" }) },
            text = {
                Column(Modifier.fillMaxWidth().heightIn(max = 440.dp)) {
                    when (currentMenu) {
                        "speed" -> listOf(.5f, .75f, 1f, 1.25f, 1.5f, 1.75f, 2f).forEach { value ->
                            PlayerMenuRow("${value}×", speed == value) { speed = value; menu = null }
                        }
                        "quality" -> listOf("Auto", "4K", "1080p", "720p", "480p").forEach { value ->
                            PlayerMenuRow(value, quality == value) { quality = value; menu = null }
                        }
                        "audio", "subtitles" -> {
                            val kind = if (currentMenu == "audio") C.TRACK_TYPE_AUDIO else C.TRACK_TYPE_TEXT
                            if (kind == C.TRACK_TYPE_TEXT) PlayerMenuRow("Off", !tracks.any { it.type == kind && player.currentTracks.groups.any { g -> g.type == kind && (0 until g.length).any { i -> g.isTrackSelected(i) } } }) {
                                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
                                menu = null
                            }
                            tracks.filter { it.type == kind }.forEach { choice ->
                                PlayerMenuRow(choice.label, choice.selected) {
                                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                        .setTrackTypeDisabled(kind, false)
                                        .setOverrideForType(TrackSelectionOverride(choice.group, listOf(choice.index)))
                                        .build()
                                    menu = null
                                }
                            }
                            if (tracks.none { it.type == kind }) Text("No alternate tracks are provided by this stream.", color = PlayerMuted, fontSize = 11.sp)
                        }
                        else -> {
                            PlayerMenuRow("Aspect ratio: $aspect") { menu = "aspect" }
                            PlayerMenuRow("Subtitle size: ${subtitleSize.toInt()} sp") { menu = "subtitle_size" }
                            PlayerMenuRow("Resume position: ${if (resumeEnabled) "On" else "Off"}") { resumeEnabled = !resumeEnabled; appPrefs.edit().putBoolean("resume_position", resumeEnabled).apply(); menu = null }
                            PlayerMenuRow("Data saver: ${if (dataSaver) "On" else "Off"}") { dataSaver = !dataSaver; appPrefs.edit().putBoolean("playback_data_saver", dataSaver).apply(); menu = null }
                            PlayerMenuRow("A–B repeat: set A / set B / clear") {
                                if (abStart < 0L) { abStart = player.currentPosition; abEnd = -1L }
                                else if (abEnd < 0L) abEnd = player.currentPosition
                                else { abStart = -1L; abEnd = -1L }
                                menu = null
                            }
                            PlayerMenuRow("Sleep timer: ${if (sleepMinutes == 0) "Off" else "$sleepMinutes min"}") { menu = "sleep" }
                            PlayerMenuRow("Stats for Nerds: ${if (showStats) "On" else "Off"}") { showStats = !showStats; menu = null }
                            PlayerMenuRow("Double-tap gestures: ${if (gestureEnabled) "On" else "Off"}") { gestureEnabled = !gestureEnabled; prefs.edit().putBoolean("gestures", gestureEnabled).apply(); menu = null }
                            PlayerMenuRow("Picture-in-Picture: ${if (pipEnabled) "On" else "Off"}") { pipEnabled = !pipEnabled; appPrefs.edit().putBoolean("picture_in_picture", pipEnabled).apply(); menu = null }
                            PlayerMenuRow("Keep screen awake: ${if (keepAwake) "On" else "Off"}") { keepAwake = !keepAwake; prefs.edit().putBoolean("keep_awake", keepAwake).apply(); menu = null }
                            PlayerMenuRow("Repeat video: ${if (repeat) "On" else "Off"}") { repeat = !repeat; player.repeatMode = if (repeat) androidx.media3.common.Player.REPEAT_MODE_ONE else androidx.media3.common.Player.REPEAT_MODE_OFF; prefs.edit().putBoolean("loop_video", repeat).apply(); menu = null }
                        }
                    }
                    if (currentMenu == "aspect") listOf("Fit", "Fill", "Zoom").forEach { value -> PlayerMenuRow(value, aspect == value) { aspect = value; menu = null } }
                    if (currentMenu == "subtitle_size") listOf(14f, 18f, 22f, 26f).forEach { value ->
                        PlayerMenuRow("${value.toInt()} sp", subtitleSize == value) { subtitleSize = value; menu = null }
                    }
                    if (currentMenu == "sleep") listOf(0, 15, 30, 45, 60, 90).forEach { value -> PlayerMenuRow(if (value == 0) "Off" else "$value minutes", sleepMinutes == value) { sleepMinutes = value; menu = null } }

                }
            },
            confirmButton = { TextButton(onClick = { menu = null }) { Text("Close", color = PlayerRose) } }
        )
    }
}

@Composable
private fun PlayerMenuButton(label: String, value: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 7.dp, vertical = 4.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, color = PlayerMuted, fontSize = 9.sp)
            Text(value, color = PlayerRose, fontSize = 10.sp)
        }
    }
}

@Composable
private fun PlayerMenuRow(text: String, selected: Boolean = false, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 3.dp)) {
        Text(if (selected) "✓  $text" else text, color = if (selected) PlayerRose else Color.White, fontSize = 12.sp)
    }
}

private fun formatPlayerTime(ms: Long): String {
    val seconds = (ms / 1000L).coerceAtLeast(0L)
    return "%d:%02d".format(seconds / 60L, seconds % 60L)
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}
