package com.smflix.android.presentation.player

import com.smflix.android.Film
import com.smflix.android.ExtensionEngine
import com.smflix.android.StreamInspector
import com.smflix.android.validatePlayableStreamUrl
import com.smflix.android.core.storage.PlaybackPreferencesStore
import com.smflix.android.core.storage.PlaybackProgressStore

import com.smflix.android.data.datasource.PlaybackStreamDataSource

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
import com.smflix.android.data.datasource.PolicyHttpDataSource
import com.smflix.android.core.network.RemoteHttpPolicy
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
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

private val PlayerInk = Color(0xFF050507)
private val PlayerPanel = Color(0xE617161B)
private val PlayerRose = Color(0xFFF2A7B8)
private val PlayerMuted = Color(0xFFAAA3AD)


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
fun SMflixPlaybackScreen(film: Film, onClose: () -> Unit) {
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
    var loading by remember(film) { mutableStateOf(true) }
    var error by remember(film) { mutableStateOf<String?>(null) }
    var playbackDiagnostic by remember(film) { mutableStateOf<String?>(null) }
    val streamDisplayName = stream?.let { cleanStreamName(it.name).ifBlank { cleanStreamName(it.title) } }
        ?.takeIf { it.isNotBlank() } ?: film.title
    var detectedFormatLabel by remember(film) { mutableStateOf<String?>(null) }
    var controlsVisible by remember { mutableStateOf(true) }
    val hoverSource = remember { MutableInteractionSource() }
    val isHovered by hoverSource.collectIsHoveredAsState()
    var speed by remember { mutableFloatStateOf(PlaybackPreferencesStore.readSpeed(prefs)) }
    var quality by remember { mutableStateOf(PlaybackPreferencesStore.readQuality(appPrefs)) }
    var aspect by remember { mutableStateOf(PlaybackPreferencesStore.readAspect(prefs)) }
    var subtitleSize by remember { mutableFloatStateOf(PlaybackPreferencesStore.readSubtitleSize(appPrefs)) }
    var sleepMinutes by remember { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf<String?>(null) }
    var showStats by remember { mutableStateOf(false) }
    var abStart by remember { mutableLongStateOf(-1L) }
    var abEnd by remember { mutableLongStateOf(-1L) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var buffered by remember { mutableLongStateOf(0L) }
    var isSeeking by remember { mutableStateOf(false) }
    var hasReachedReady by remember(film) { mutableStateOf(false) }
    var startupRetryCount by remember(film) { mutableIntStateOf(0) }
    var isPlaying by remember { mutableStateOf(false) }
    var tracks by remember { mutableStateOf<List<PlayerTrackChoice>>(emptyList()) }
    var gestureEnabled by remember { mutableStateOf(PlaybackPreferencesStore.readGestures(prefs)) }
    var pipEnabled by remember { mutableStateOf(PlaybackPreferencesStore.readPictureInPicture(appPrefs)) }
    var resumeEnabled by remember { mutableStateOf(PlaybackPreferencesStore.readResumeEnabled(appPrefs)) }
    val latestResumeEnabled = rememberUpdatedState(resumeEnabled)
    var dataSaver by remember { mutableStateOf(PlaybackPreferencesStore.readDataSaver(appPrefs)) }
    var keepAwake by remember { mutableStateOf(PlaybackPreferencesStore.readKeepAwake(prefs)) }
    var repeat by remember { mutableStateOf(PlaybackPreferencesStore.readRepeat(prefs)) }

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
                        hasReachedReady = true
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
                                val languageTag = f.language?.takeIf { it.isNotBlank() && !it.equals("und", true) }
                                val lang = languageTag?.let { Locale.forLanguageTag(it).displayLanguage }
                                    ?.takeIf { it.isNotBlank() && !it.equals("und", true) }
                                val sourceLabel = f.label?.takeIf { it.isNotBlank() }
                                val label = listOfNotNull(sourceLabel, lang?.takeIf { !it.equals(sourceLabel, true) })
                                    .distinct().joinToString(" • ")
                                    .ifBlank { (if (group.type == C.TRACK_TYPE_AUDIO) "Audio" else "Subtitle") + " " + (i + 1) }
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
            val finalPosition = player.currentPosition.coerceAtLeast(0L)
            val activeMediaId = player.currentMediaItem?.mediaId.orEmpty()
            if (activeMediaId.isNotBlank() && player.playbackState == androidx.media3.common.Player.STATE_ENDED) {
                PlaybackProgressStore.clear(appPrefs, activeMediaId)
            } else if (activeMediaId.isNotBlank() && latestResumeEnabled.value && finalPosition > 0L) {
                // Persist against the media actually loaded, not whichever title recomposed last.
                // The periodic saver may not get another 400 ms tick before release.
                PlaybackProgressStore.save(appPrefs, activeMediaId, finalPosition)
            }
            player.release()
        }
    }

    LaunchedEffect(film, startupRetryCount) {
        loading = true
        hasReachedReady = false
        error = null
        playbackDiagnostic = null
        detectedFormatLabel = null
        stream = null
        player.stop()
        player.clearMediaItems()
        var resolutionFailure: String? = null
        val candidates = try {
            PlaybackStreamDataSource.resolveCandidates(context, film)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            resolutionFailure = failure.message?.takeIf { it.isNotBlank() }
                ?: "Stream lookup failed. Check the provider and try again."
            emptyList()
        }
        var selected: ExtensionEngine.StreamSource? = null
        val rejectedCandidates = mutableListOf<String>()
        for (candidate in candidates) {
            try {
                val candidateUrl = validatePlayableStreamUrl(candidate.url,
                    "provider='${candidate.name}', title='${candidate.title}', film='${film.title}'")
                val candidateInspection = withContext(Dispatchers.IO) {
                    StreamInspector.inspect(candidateUrl, candidate.headers, "${candidate.type} $candidateUrl")
                }
                val htmlResponse = candidateInspection.contentType.equals("text/html", true) ||
                    candidateInspection.contentType.equals("application/xhtml+xml", true)
                if (candidateInspection.httpStatus !in 200..299 || htmlResponse) {
                    rejectedCandidates += "${candidate.name}: HTTP ${candidateInspection.httpStatus}, ${candidateInspection.contentType}"
                    continue
                }
                selected = candidate
                break
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                rejectedCandidates += "${candidate.name}: ${failure.message ?: "stream validation failed"}"
            }
        }
        stream = selected
        if (selected == null) {
            loading = false
            error = resolutionFailure
                ?: if (ExtensionEngine.state().safeMode) "Safe Mode is enabled. External streams are paused."
                else if (candidates.isEmpty()) "No stream candidates were returned by enabled providers."
                else "All ${candidates.size} stream candidate(s) were rejected. First failure: ${rejectedCandidates.firstOrNull() ?: "unknown stream response"}"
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
                    Log.e("SMflixPlayback", "Rejected stream URL caller=$streamCaller variable=selected.url value='${selected.url}'", invalid)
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
                if (inspection.httpStatus !in 200..299) {
                    throw IllegalStateException("$playbackDiagnostic • server did not return a successful response")
                }
                if (inspection.contentType.equals("text/html", true) ||
                    inspection.contentType.equals("application/xhtml+xml", true)) {
                    throw IllegalStateException("$playbackDiagnostic • server returned a web page instead of a media stream")
                }
                val finalPlayableUrl = validatePlayableStreamUrl(inspection.finalUrl, "$streamCaller / StreamInspector.finalUrl")
                val playbackHeaders = RemoteHttpPolicy.headersAfterMediaRedirect(
                    selected.headers,
                    java.net.URL(playableUrl),
                    java.net.URL(finalPlayableUrl)
                )
                val subtitleRequestHeaders = linkedMapOf<String, Map<String,String>>()
                selected.subtitles.forEach { subtitle ->
                    if (ExternalSubtitlePolicy.isSupportedRemoteUrl(subtitle.url) && subtitle.headers.isNotEmpty() &&
                        !subtitleRequestHeaders.containsKey(subtitle.url)) {
                        // Even an empty sanitized map is intentional: do not fall back to stream credentials.
                        subtitleRequestHeaders[subtitle.url] = ExternalSubtitlePolicy.sanitizeHeaders(subtitle.headers)
                    }
                }
                val httpFactory = PolicyHttpDataSource.Factory(
                    defaultRequestProperties = playbackHeaders,
                    credentialOrigin = finalPlayableUrl,
                    requestHeadersByUri = subtitleRequestHeaders
                )
                // Use the inspected redirect target and match Media3 MIME type to detected format.
                val itemBuilder = MediaItem.Builder()
                    .setMediaId(film.externalId)
                    .setUri(Uri.parse(finalPlayableUrl))
                when (inspection.format) {
                    StreamInspector.Format.HLS -> itemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
                    StreamInspector.Format.DASH -> itemBuilder.setMimeType(MimeTypes.APPLICATION_MPD)
                    StreamInspector.Format.PROGRESSIVE -> {
                        val path = runCatching { java.net.URL(inspection.finalUrl).path.lowercase(Locale.ROOT) }.getOrDefault("")
                        if (inspection.contentType.equals("video/mp4", true) ||
                            inspection.contentType.equals("application/mp4", true) || path.endsWith(".mp4") || path.endsWith(".m4v")) {
                            itemBuilder.setMimeType(MimeTypes.VIDEO_MP4)
                        }
                    }
                }
                val externalSubtitles = selected.subtitles.mapNotNull { subtitle ->
                    val uri = runCatching { Uri.parse(subtitle.url) }.getOrNull() ?: return@mapNotNull null
                    if (!ExternalSubtitlePolicy.isSupportedRemoteUrl(subtitle.url)) return@mapNotNull null
                    val mime = ExternalSubtitlePolicy.mimeTypeFor(subtitle.url, subtitle.mimeType)
                    MediaItem.SubtitleConfiguration.Builder(uri)
                        .setMimeType(mime)
                        .setLanguage(subtitle.lang ?: "und")
                        .setLabel(subtitle.label ?: subtitle.lang ?: "External subtitle")
                        .build()
                }
                if (externalSubtitles.isNotEmpty()) itemBuilder.setSubtitleConfigurations(externalSubtitles)
                // Give transient network failures a bounded retry window. Media3's default policy
                // still treats non-retryable HTTP responses according to its built-in rules.
                val loadErrorPolicy = DefaultLoadErrorHandlingPolicy(4)
                val mediaSource = DefaultMediaSourceFactory(context)
                    .setDataSourceFactory(httpFactory)
                    .setLoadErrorHandlingPolicy(loadErrorPolicy)
                    .createMediaSource(itemBuilder.build())
                player.setMediaSource(mediaSource)
                if (resumeEnabled) player.seekTo(PlaybackProgressStore.read(appPrefs, film.externalId))
                player.prepare()
                player.playWhenReady = true
                player.setPlaybackSpeed(speed)
                if (repeat) player.repeatMode = androidx.media3.common.Player.REPEAT_MODE_ONE
            } catch (e: Exception) {
                Log.e("SMflixPlayback", "Player launch rejected/failed for film='${film.title}', stream='${selected.name}', variable=selected.url, value='${selected.url}'", e)
                error = e.message ?: "Could not prepare this stream: unknown playback error"
                loading = false
            }
        }
    }

    LaunchedEffect(film, stream, hasReachedReady, startupRetryCount) {
        if (stream != null && !hasReachedReady && loading && error == null) {
            delay(35_000L)
            if (!hasReachedReady && loading && player.playbackState != androidx.media3.common.Player.STATE_READY) {
                player.stop()
                loading = false
                error = "Stream timed out before video became ready. Try another enabled source or check its URL, access headers and network."
            }
        }
    }

    LaunchedEffect(player) {
        while (true) {
            if (!isSeeking) position = player.currentPosition.coerceAtLeast(0L)
            duration = player.duration.takeIf { it > 0 } ?: 0L
            buffered = player.bufferedPosition.coerceAtLeast(0L)
            val activeMediaId = player.currentMediaItem?.mediaId.orEmpty()
            if (activeMediaId.isNotBlank() && latestResumeEnabled.value && position > 0L &&
                player.playbackState != androidx.media3.common.Player.STATE_ENDED) {
                PlaybackProgressStore.save(appPrefs, activeMediaId, position)
            } else if (activeMediaId.isNotBlank() && player.playbackState == androidx.media3.common.Player.STATE_ENDED) {
                PlaybackProgressStore.clear(appPrefs, activeMediaId)
            }
            if (abStart >= 0 && abEnd > abStart && position >= abEnd) player.seekTo(abStart)
            delay(400)
        }
    }

    LaunchedEffect(sleepMinutes) {
        if (sleepMinutes > 0) {
            delay(sleepMinutes * 60_000L)
            player.pause()
            sleepMinutes = 0
        }
    }

    DisposableEffect(keepAwake) {
        val activity = context.findActivity()
        if (keepAwake) activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            // Do not leave the host Activity forced awake after the player screen closes.
            if (keepAwake) activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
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
        PlaybackPreferencesStore.writeQuality(appPrefs, quality)
    }

    // Track selection flags change after a user choice. Key this effect only to the
    // available-track inventory so preference defaults never overwrite manual choices.
    val trackInventoryKey = tracks.map { listOf(it.type, System.identityHashCode(it.group), it.index, it.label) }
    LaunchedEffect(film, trackInventoryKey) {
        if (tracks.isNotEmpty()) {
            val preferredAudio = PlaybackPreferencesStore.readAudioLanguage(appPrefs)
            val preferOriginal = PlaybackPreferencesStore.readPreferOriginalAudio(appPrefs)
            val audioTracks = tracks.filter { it.type == C.TRACK_TYPE_AUDIO }
            val audioBuilder = player.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            if (preferOriginal || preferredAudio == "Original" || preferredAudio == "Ask every time") {
                // Let Media3/provider stream defaults decide the original audio track.
                player.trackSelectionParameters = audioBuilder.build()
            } else {
                val preferred = audioTracks.firstOrNull {
                    PlayerTrackPolicy.matchesPreferredLanguage(
                        languageTag = it.group.getFormat(it.index).language,
                        label = it.label,
                        preferredLanguage = preferredAudio
                    )
                }
                player.trackSelectionParameters = if (preferred != null) {
                    audioBuilder.setOverrideForType(TrackSelectionOverride(preferred.group, listOf(preferred.index))).build()
                } else audioBuilder.build()
            }

            val preferredSubtitle = PlaybackPreferencesStore.readSubtitleLanguage(appPrefs)
            val subtitleBuilder = player.trackSelectionParameters.buildUpon()
            when (preferredSubtitle) {
                "Off" -> player.trackSelectionParameters = subtitleBuilder
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                    .build()
                "Auto" -> player.trackSelectionParameters = subtitleBuilder
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                    .build()
                else -> {
                    val preferred = tracks.filter { it.type == C.TRACK_TYPE_TEXT }.firstOrNull {
                        PlayerTrackPolicy.matchesPreferredLanguage(
                            languageTag = it.group.getFormat(it.index).language,
                            label = it.label,
                            preferredLanguage = preferredSubtitle
                        )
                    }
                    player.trackSelectionParameters = if (preferred != null) {
                        subtitleBuilder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                            .setOverrideForType(TrackSelectionOverride(preferred.group, listOf(preferred.index)))
                            .build()
                    } else subtitleBuilder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                        .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                        .build()
                }
            }
        }
    }
    LaunchedEffect(speed) {
        player.setPlaybackSpeed(speed)
        PlaybackPreferencesStore.writeSpeed(prefs, speed)
    }

    LaunchedEffect(aspect) { PlaybackPreferencesStore.writeAspect(prefs, aspect) }
    LaunchedEffect(subtitleSize) { PlaybackPreferencesStore.writeSubtitleSize(prefs, appPrefs, subtitleSize) }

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
                    OutlinedButton(onClick = {
                        error = null
                        loading = true
                        hasReachedReady = false
                        startupRetryCount += 1
                        // Retry the complete provider lookup, URL validation, inspection and player setup.
                    }) { Text("Retry stream") }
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
                        onValueChange = { isSeeking = true; position = it.toLong() },
                        onValueChangeFinished = {
                            player.seekTo(position.coerceAtLeast(0L))
                            isSeeking = false
                        },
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
                            PlayerMenuRow("Resume position: ${if (resumeEnabled) "On" else "Off"}") { resumeEnabled = !resumeEnabled; PlaybackPreferencesStore.writeResumeEnabled(appPrefs, resumeEnabled); menu = null }
                            PlayerMenuRow("Data saver: ${if (dataSaver) "On" else "Off"}") { dataSaver = !dataSaver; PlaybackPreferencesStore.writeDataSaver(appPrefs, dataSaver); menu = null }
                            PlayerMenuRow("A–B repeat: set A / set B / clear") {
                                if (abStart < 0L) { abStart = player.currentPosition; abEnd = -1L }
                                else if (abEnd < 0L) abEnd = player.currentPosition
                                else { abStart = -1L; abEnd = -1L }
                                menu = null
                            }
                            PlayerMenuRow("Sleep timer: ${if (sleepMinutes == 0) "Off" else "$sleepMinutes min"}") { menu = "sleep" }
                            PlayerMenuRow("Stats for Nerds: ${if (showStats) "On" else "Off"}") { showStats = !showStats; menu = null }
                            PlayerMenuRow("Double-tap gestures: ${if (gestureEnabled) "On" else "Off"}") { gestureEnabled = !gestureEnabled; PlaybackPreferencesStore.writeGestures(prefs, gestureEnabled); menu = null }
                            PlayerMenuRow("Picture-in-Picture: ${if (pipEnabled) "On" else "Off"}") { pipEnabled = !pipEnabled; PlaybackPreferencesStore.writePictureInPicture(appPrefs, pipEnabled); menu = null }
                            PlayerMenuRow("Keep screen awake: ${if (keepAwake) "On" else "Off"}") { keepAwake = !keepAwake; PlaybackPreferencesStore.writeKeepAwake(prefs, keepAwake); menu = null }
                            PlayerMenuRow("Repeat video: ${if (repeat) "On" else "Off"}") { repeat = !repeat; player.repeatMode = if (repeat) androidx.media3.common.Player.REPEAT_MODE_ONE else androidx.media3.common.Player.REPEAT_MODE_OFF; PlaybackPreferencesStore.writeRepeat(prefs, repeat); menu = null }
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
