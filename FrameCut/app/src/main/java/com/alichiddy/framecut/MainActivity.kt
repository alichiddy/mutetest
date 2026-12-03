package a.f

import android.content.ContentValues
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.content.pm.ActivityInfo
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.ui.PlayerView
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.util.Locale
import java.security.MessageDigest
import kotlin.math.roundToLong

private data class FrameThumb(val timeMs: Long, val bitmap: android.graphics.Bitmap)

class MainActivity : ComponentActivity() {
    @OptIn(UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                FrameCutScreen()
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun FrameCutScreen() {
    val context = LocalContext.current
    val activity = context as ComponentActivity
    val scope = rememberCoroutineScope()
    val settingsPrefs = remember {
        context.getSharedPreferences("af_settings", android.content.Context.MODE_PRIVATE)
    }
    val player = remember {
        ExoPlayer.Builder(context).build().apply {
            setSeekParameters(SeekParameters.EXACT)
        }
    }

    var videoUri by remember { mutableStateOf<Uri?>(null) }
    var videoTitle by remember { mutableStateOf("No video selected") }
    var durationMs by remember { mutableLongStateOf(0L) }
    var frameRate by remember { mutableFloatStateOf(30f) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var frameNumberText by remember { mutableStateOf("0") }
    var startMs by remember { mutableLongStateOf(0L) }
    var endMs by remember { mutableLongStateOf(0L) }
    var startText by remember { mutableStateOf("00:00:00.000") }
    var endText by remember { mutableStateOf("00:00:00.000") }
    var thumbnails by remember { mutableStateOf<List<FrameThumb>>(emptyList()) }
    var keepAudio by remember { mutableStateOf(settingsPrefs.getBoolean("keep_audio", true)) }
    var outputName by remember { mutableStateOf(settingsPrefs.getString("output_name", "AF_clip") ?: "AF_clip") }
    var status by remember { mutableStateOf("Choose a video or paste a YouTube link.") }
    var isExporting by remember { mutableStateOf(false) }
    var exportProgress by remember { mutableFloatStateOf(0f) }
    var transformer by remember { mutableStateOf<Transformer?>(null) }
    var linkInput by remember { mutableStateOf(settingsPrefs.getString("link_input", null) ?: settingsPrefs.getString("youtube_url", "") ?: "") }
    var youtubeUrl by remember { mutableStateOf(settingsPrefs.getString("youtube_url", "") ?: "") }
    var previewEngine by remember { mutableStateOf(settingsPrefs.getString("preview_engine", "light") ?: "light") }
    var isRemotePreview by remember { mutableStateOf(false) }
    var isLoadingYouTube by remember { mutableStateOf(false) }
    var isDownloadingYouTube by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableFloatStateOf(0f) }
    var downloadProcessId by remember { mutableStateOf<String?>(null) }
    var downloadStatus by remember { mutableStateOf("") }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var qualityHeight by remember { mutableStateOf(settingsPrefs.getInt("quality_height", 0)) }
    var subtitleLanguages by remember { mutableStateOf(settingsPrefs.getString("subtitle_languages", "en") ?: "en") }
    var includeManualSubtitles by remember { mutableStateOf(settingsPrefs.getBoolean("manual_subtitles", true)) }
    var includeAutoSubtitles by remember { mutableStateOf(settingsPrefs.getBoolean("auto_subtitles", false)) }
    var youtubeMetadata by remember { mutableStateOf("") }
    var showVideoDetails by remember { mutableStateOf(false) }
    var showEditorSettings by remember { mutableStateOf(false) }
    var showYouTubeSignIn by remember { mutableStateOf(false) }
    val logLines = remember { mutableStateListOf<String>() }
    var showYouTubeOptions by remember { mutableStateOf(false) }
    var showMoreTools by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(false) }
    var youtubeSignedIn by remember { mutableStateOf(YouTubeCookies.isSignedIn(context)) }
    var fullScreen by remember { mutableStateOf(false) }
    var fullControlsVisible by remember { mutableStateOf(true) }
    var fullControlHeightDp by remember { mutableFloatStateOf(44f) }
    var controlHideSeconds by remember { mutableFloatStateOf(4f) }
    var showPreviousFrame by remember { mutableStateOf(true) }
    var showNextFrame by remember { mutableStateOf(true) }
    var showPlayPause by remember { mutableStateOf(true) }
    var showSetStart by remember { mutableStateOf(true) }
    var showSetEnd by remember { mutableStateOf(true) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                activity.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) { }
            isRemotePreview = false
            videoUri = uri
            videoTitle = uri.lastPathSegment?.substringAfterLast('/') ?: "Selected video"
            status = "Loading video metadata…"
        }
    }

    val cookiePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val imported = YouTubeCookies.importFromUri(context, uri)
            youtubeSignedIn = YouTubeCookies.isSignedIn(context)
            status = if (imported) "YouTube cookies imported. Tap Read YouTube link again."
                else "That file does not look like a YouTube cookies.txt with a signed-in session."
        }
    }

    fun appendLog(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val line = java.text.SimpleDateFormat("HH:mm:ss", Locale.US).format(java.util.Date()) + "  " + clean
        // yt-dlp prints dozens of progress lines; keep only the latest one of a run.
        val isProgress = clean.startsWith("[download]") && clean.contains("%")
        if (isProgress && logLines.isNotEmpty() && logLines.last().contains("[download]") && logLines.last().contains("%")) {
            logLines[logLines.size - 1] = line
        } else {
            logLines.add(line)
        }
        while (logLines.size > 400) logLines.removeAt(0)
    }

    DisposableEffect(Unit) {
        YouTubeImport.logSink = { line -> mainHandler.post { appendLog(line) } }
        onDispose { YouTubeImport.logSink = null }
    }

    LaunchedEffect(status) { appendLog(status) }

    fun seekTo(ms: Long) {
        val bounded = ms.coerceIn(0L, durationMs.coerceAtLeast(0L))
        player.pause()
        player.seekTo(bounded)
        positionMs = bounded
        frameNumberText = frameIndex(bounded, frameRate).toString()
    }

    fun seekFrames(count: Int) {
        val fps = frameRate.coerceAtLeast(1f)
        val currentFrame = frameIndex(player.currentPosition, fps)
        val targetFrame = (currentFrame + count).coerceAtLeast(0L)
        seekTo((targetFrame * 1000.0 / fps).roundToLong())
    }

    DisposableEffect(player) {
        val playerListener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                val cause = error.cause
                val text = "Player error " + error.errorCodeName + ": " + (error.message ?: "no message") +
                    (if (cause != null) " | cause: " + (cause.message ?: cause.javaClass.simpleName) else "")
                mainHandler.post {
                    appendLog(text)
                    status = "Playback problem. Pull the page down to see the status log."
                }
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }
        }
        player.addListener(playerListener)
        onDispose {
            player.removeListener(playerListener)
            player.release()
        }
    }

    LaunchedEffect(videoUri) {
        val uri = videoUri ?: return@LaunchedEffect
        player.setMediaItem(MediaItem.fromUri(uri))
        player.prepare()
        player.pause()

        val metadata = withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L
                val fps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)
                    ?.toFloatOrNull()?.takeIf { it in 1f..240f } ?: 30f
                val thumbs = (0..9).mapNotNull { index ->
                    val at = if (duration > 0) duration * index / 9L else 0L
                    val bmp = try {
                        retriever.getFrameAtTime(at * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
                    } catch (_: Exception) { null }
                    if (bmp != null) FrameThumb(at, bmp) else null
                }
                Triple(duration, fps, thumbs)
            } finally {
                retriever.release()
            }
        }
        durationMs = metadata.first
        frameRate = metadata.second
        thumbnails = metadata.third
        positionMs = 0L
        frameNumberText = "0"
        val rangePrefs = context.getSharedPreferences("af_editor_ranges", android.content.Context.MODE_PRIVATE)
        val rangeKey = uri.toString()
        val restoredStart = rangePrefs.getLong("${rangeKey}_start", 0L).coerceIn(0L, durationMs)
        val restoredEnd = rangePrefs.getLong("${rangeKey}_end", durationMs).coerceIn(0L, durationMs)
        startMs = restoredStart
        endMs = if (restoredEnd > restoredStart) restoredEnd else durationMs
        startText = formatTime(startMs)
        endText = formatTime(endMs)
        status = if (durationMs > 0L) {
            "Ready • ${formatTime(durationMs)} • ${formatFps(frameRate)} fps"
        } else {
            "Video loaded. Duration metadata is unavailable; wait for the player to prepare."
        }
    }

    LaunchedEffect(videoUri, isRemotePreview) {
        while (videoUri != null || isRemotePreview) {
            if (player.isPlaying) positionMs = player.currentPosition
            delay(100L)
        }
    }

    LaunchedEffect(isExporting, transformer) {
        while (isExporting) {
            val holder = ProgressHolder()
            val current = transformer
            if (current != null) {
                try {
                    if (current.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                        exportProgress = holder.progress / 100f
                    }
                } catch (_: Exception) { }
            }
            delay(350L)
        }
    }

    fun captureStart() {
        player.pause()
        positionMs = player.currentPosition
        frameNumberText = frameIndex(positionMs, frameRate).toString()
        startMs = positionMs.coerceIn(0L, durationMs)
        startText = formatTime(startMs)
        val rangePrefs = context.getSharedPreferences("af_editor_ranges", android.content.Context.MODE_PRIVATE)
        if (videoUri != null) rangePrefs.edit().putLong("${videoUri}_start", startMs).apply()
        else if (isRemotePreview) rangePrefs.edit().putLong("yt_" + youtubeRangeKey(youtubeUrl) + "_start", startMs).apply()
        status = "Start point set to ${formatTime(startMs)}"
    }

    fun captureEnd() {
        player.pause()
        positionMs = player.currentPosition
        frameNumberText = frameIndex(positionMs, frameRate).toString()
        endMs = positionMs.coerceIn(0L, durationMs)
        endText = formatTime(endMs)
        val rangePrefs = context.getSharedPreferences("af_editor_ranges", android.content.Context.MODE_PRIVATE)
        if (videoUri != null) rangePrefs.edit().putLong("${videoUri}_end", endMs).apply()
        else if (isRemotePreview) rangePrefs.edit().putLong("yt_" + youtubeRangeKey(youtubeUrl) + "_end", endMs).apply()
        status = "End point set to ${formatTime(endMs)}"
    }

    fun exportClip() {
        val uri = videoUri
        if (uri == null) {
            status = "Choose a local video first."
            return
        }
        val parsedStart = parseTime(startText) ?: startMs
        val parsedEnd = parseTime(endText) ?: endMs
        if (parsedStart < 0L || parsedEnd <= parsedStart || parsedEnd > durationMs) {
            status = "Invalid range. End must be after start and within the video duration."
            return
        }
        startMs = parsedStart
        endMs = parsedEnd
        videoUri?.let { uri ->
            context.getSharedPreferences("af_editor_ranges", android.content.Context.MODE_PRIVATE).edit()
                .putLong("${uri}_start", parsedStart).putLong("${uri}_end", parsedEnd).apply()
        }
        player.pause()
        isExporting = true
        exportProgress = 0f
        status = "Preparing export…"

        val safeName = outputName.trim().ifBlank { "FrameCut_clip" }
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
        val tempFile = File(context.cacheDir, "${safeName}_${System.currentTimeMillis()}.mp4")
        val clippedItem = MediaItem.Builder()
            .setUri(uri)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(parsedStart)
                    .setEndPositionMs(parsedEnd)
                    .build()
            )
            .build()
        val edited = EditedMediaItem.Builder(clippedItem)
            .setRemoveAudio(!keepAudio)
            .build()

        val listener = object : Transformer.Listener {
            override fun onCompleted(composition: androidx.media3.transformer.Composition, result: ExportResult) {
                scope.launch {
                    status = "Saving finished clip…"
                    withContext(Dispatchers.IO) {
                        try {
                            val values = ContentValues().apply {
                                put(MediaStore.Video.Media.DISPLAY_NAME, "$safeName.mp4")
                                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/AF")
                                put(MediaStore.Video.Media.IS_PENDING, 1)
                            }
                            val outputUri = context.contentResolver.insert(
                                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values
                            ) ?: throw IllegalStateException("Could not create the output file.")
                            context.contentResolver.openOutputStream(outputUri)?.use { output ->
                                FileInputStream(tempFile).use { input -> input.copyTo(output) }
                            } ?: throw IllegalStateException("Could not open the output file.")
                            val finish = ContentValues().apply {
                                put(MediaStore.Video.Media.IS_PENDING, 0)
                            }
                            context.contentResolver.update(outputUri, finish, null, null)
                            tempFile.delete()
                            outputUri
                        } catch (e: Exception) {
                            tempFile.delete()
                            throw e
                        }
                    }
                    isExporting = false
                    transformer = null
                    exportProgress = 1f
                    status = "Export complete: saved in Movies/AF/${safeName}.mp4"
                    Toast.makeText(context, "Clip saved to Movies/AF", Toast.LENGTH_LONG).show()
                }
            }

            override fun onError(
                composition: androidx.media3.transformer.Composition,
                result: ExportResult,
                exception: ExportException
            ) {
                tempFile.delete()
                isExporting = false
                transformer = null
                status = "Export failed: ${exception.message ?: "unsupported video or codec"}"
            }
        }

        try {
            val activeTransformer = Transformer.Builder(context)
                .addListener(listener)
                .build()
            transformer = activeTransformer
            activeTransformer.start(edited, tempFile.absolutePath)
            status = "Exporting clip…"
        } catch (e: Exception) {
            tempFile.delete()
            isExporting = false
            transformer = null
            status = "Could not start export: ${e.message}"
        }
    }

    fun readYouTubeLink() {
        val url = youtubeUrl.trim()
        if (!isValidYouTubeUrl(url)) {
            status = "Enter a valid YouTube watch, youtu.be, Shorts or Music link."
            return
        }

        isLoadingYouTube = true
        youtubeMetadata = ""
        status = "Reading YouTube video information…"

        scope.launch {
            try {
                val preview = YouTubeImport.loadPreview(context, url, previewEngine, qualityHeight)

                if (preview.durationMs <= 0L) {
                    throw IllegalStateException("Video duration is unavailable.")
                }

                player.setMediaSource(preview.mediaSource)
                player.prepare()
                player.pause()

                videoUri = null
                isRemotePreview = true
                thumbnails = emptyList()
                videoTitle = preview.title
                durationMs = preview.durationMs
                frameRate = preview.frameRate.coerceIn(1f, 240f)
                positionMs = 0L
                frameNumberText = "0"
                val rangePrefs = context.getSharedPreferences("af_editor_ranges", android.content.Context.MODE_PRIVATE)
                val rangeKey = "yt_" + youtubeRangeKey(url)
                val restoredStart = if (rangePrefs.contains(rangeKey + "_start"))
                    rangePrefs.getLong(rangeKey + "_start", 0L).coerceIn(0L, durationMs) else 0L
                val restoredEnd = if (rangePrefs.contains(rangeKey + "_end"))
                    rangePrefs.getLong(rangeKey + "_end", durationMs).coerceIn(0L, durationMs) else durationMs
                startMs = restoredStart
                endMs = if (restoredEnd > restoredStart) restoredEnd else durationMs
                startText = formatTime(startMs)
                endText = formatTime(endMs)
                status = "YouTube preview ready • ${formatTime(durationMs)} • ${formatFps(frameRate)} fps"

                launch {
                    youtubeMetadata = try {
                        YouTubeImport.loadMetadata(context, url)
                    } catch (metadataError: Exception) {
                        val metadataText = metadataError.message ?: metadataError.javaClass.simpleName
                        appendLog("Metadata failed:\n" + metadataText)
                        "Extended metadata unavailable: " + metadataText
                    }
                }
            } catch (e: Exception) {
                appendLog("ERROR while reading the link:\n" + (e.message ?: e.javaClass.simpleName))
                status = "Could not read YouTube link. The full error is in the status log at the top."
            } finally {
                isLoadingYouTube = false
            }
        }
    }

    fun downloadSelectedSection() {
        val url = youtubeUrl.trim()
        if (!isValidYouTubeUrl(url)) {
            val msg = "Enter a valid YouTube watch, youtu.be, Shorts or Music link."
            downloadStatus = msg
            status = msg
            return
        }

        val parsedStart = (parseTime(startText) ?: startMs).coerceAtLeast(0L)
        var parsedEnd = (parseTime(endText) ?: endMs).coerceAtLeast(0L)

        if (isRemotePreview && durationMs > 0L) {
            if (parsedEnd in (durationMs + 1L)..(durationMs + 1500L)) {
                parsedEnd = durationMs
            }
            if (parsedStart < 0L || parsedEnd <= parsedStart || parsedEnd > durationMs) {
                val msg = "Invalid range. End must be after start and within the video duration."
                downloadStatus = msg
                status = msg
                return
            }
            val rangePrefs = context.getSharedPreferences("af_editor_ranges", android.content.Context.MODE_PRIVATE)
            val rangeKey = "yt_" + youtubeRangeKey(url)
            rangePrefs.edit().putLong(rangeKey + "_start", parsedStart).putLong(rangeKey + "_end", parsedEnd).apply()
        } else if (parsedEnd > 0L && parsedEnd <= parsedStart) {
            val msg = "Invalid range. End must be after start (or leave 00:00:00.000 for the full video)."
            downloadStatus = msg
            status = msg
            return
        }

        val processId = "AF_${System.currentTimeMillis()}"
        downloadProcessId = processId
        isDownloadingYouTube = true
        downloadProgress = 0f
        downloadStatus = "Preparing yt-dlp and FFmpeg…"
        status = downloadStatus

        scope.launch {
            try {
                val clip = YouTubeImport.downloadSection(
                    context = context,
                    url = url,
                    startMs = parsedStart,
                    endMs = if (isRemotePreview && durationMs > 0L) parsedEnd else if (parsedEnd > parsedStart) parsedEnd else 0L,
                    outputName = outputName,
                    processId = processId,
                    maxHeight = qualityHeight,
                    subtitleLanguages = subtitleLanguages,
                    includeManualSubtitles = includeManualSubtitles,
                    includeAutoSubtitles = includeAutoSubtitles,
                    totalDurationMs = if (isRemotePreview) durationMs else 0L
                ) { progress, line ->
                    mainHandler.post {
                        if (progress >= 0f) {
                            downloadProgress = (progress / 100f).coerceIn(0f, 1f)
                        }
                        if (line.isNotBlank()) {
                            val clean = line.trim().takeLast(180)
                            downloadStatus = clean
                            status = clean
                        }
                    }
                }

                videoUri = clip.uri
                videoTitle = clip.displayName
                isRemotePreview = false
                downloadProgress = 1f
                val doneMsg = "Saved to Downloads/AF/${clip.displayName}" +
                    if (clip.subtitleNames.isNotEmpty()) " • Subtitles: " + clip.subtitleNames.joinToString() else ""
                downloadStatus = doneMsg
                status = doneMsg
                Toast.makeText(context, "YouTube download complete", Toast.LENGTH_LONG).show()
            } catch (e: YouTubeDownloadCancelledException) {
                downloadStatus = "YouTube download cancelled."
                status = downloadStatus
            } catch (e: Exception) {
                val errMsg = "YouTube download failed: ${e.message ?: e.javaClass.simpleName}"
                appendLog("ERROR during the download:\n" + (e.message ?: e.javaClass.simpleName))
                downloadStatus = errMsg
                status = errMsg
            } finally {
                isDownloadingYouTube = false
                downloadProcessId = null
            }
        }
    }

    val focusManager = LocalFocusManager.current

    fun loadDirectUrl(clean: String) {
        isRemotePreview = false
        videoUri = Uri.parse(clean)
        videoTitle = clean.substringBefore('?').substringAfterLast('/').ifBlank { "Remote video" }
        status = "Loading direct video URL…"
    }

    // One smart field: a YouTube link opens the YouTube preview, any other http(s) link is
    // loaded as a direct video file, and the folder icon picks a file from the phone.
    fun loadFromInput() {
        if (isLoadingYouTube || isDownloadingYouTube) return
        val raw = linkInput.trim()
        focusManager.clearFocus()
        when {
            raw.isEmpty() -> status = "Paste a link, or tap the folder icon to pick a video from your phone."
            isValidYouTubeUrl(raw) -> {
                youtubeUrl = raw
                settingsPrefs.edit().putString("youtube_url", raw).apply()
                readYouTubeLink()
            }
            isUnsupportedSocialLink(raw) ->
                status = "Instagram, TikTok and similar links are not supported yet. Paste a YouTube link or a direct video-file link, or pick a file."
            raw.startsWith("https://") || raw.startsWith("http://") -> loadDirectUrl(raw)
            else -> status = "That does not look like a link. Paste a full https:// link."
        }
    }

    // The status log is the first block of the page and starts scrolled out of sight.
    // Pull the page down (or tap the status bar) to bring it back, like Telegram's archived chats.
    val logHeight = 230.dp
    val logHeightPx = with(LocalDensity.current) { logHeight.roundToPx() }
    val mainScroll = rememberScrollState(logHeightPx)
    val logScroll = rememberScrollState()
    LaunchedEffect(logLines.size) {
        delay(40L)
        logScroll.scrollTo(logScroll.maxValue)
    }
    LaunchedEffect(mainScroll, logHeightPx) {
        snapshotFlow { mainScroll.isScrollInProgress }.collect { scrolling ->
            if (!scrolling) {
                val v = mainScroll.value
                if (v in 1 until logHeightPx) {
                    mainScroll.animateScrollTo(if (v > logHeightPx / 2) logHeightPx else 0)
                }
            }
        }
    }
    val logReport = buildLogHeader(
        context, previewEngine, qualityHeight, subtitleLanguages,
        includeManualSubtitles, includeAutoSubtitles, youtubeUrl, isRemotePreview, videoUri != null
    ) + "\n\n" + logLines.joinToString("\n")

    val statusIsError = status.contains("fail", ignoreCase = true) ||
        status.contains("could not", ignoreCase = true) ||
        status.contains("invalid", ignoreCase = true) ||
        status.contains("error", ignoreCase = true) ||
        status.contains("not supported", ignoreCase = true) ||
        status.contains("problem", ignoreCase = true)
    val busy = isLoadingYouTube || isDownloadingYouTube || isExporting
    val busyProgress: Float? = when {
        isDownloadingYouTube -> downloadProgress
        isExporting -> exportProgress
        else -> null
    }
    val ytLinkReady = isRemotePreview || isValidYouTubeUrl(linkInput)

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
      Column(Modifier.fillMaxSize().statusBarsPadding()) {
        // Always visible: latest status, progress percent and the three header buttons.
        StatusStrip(
            status = status,
            isError = statusIsError,
            busy = busy,
            progress = busyProgress,
            scroll = mainScroll,
            logHeightPx = logHeightPx,
            onToggleLog = {
                scope.launch {
                    if (mainScroll.value < logHeightPx / 2) mainScroll.animateScrollTo(logHeightPx)
                    else mainScroll.animateScrollTo(0)
                }
            },
            onYouTubeOptions = { showYouTubeOptions = true },
            onEditorSettings = { showEditorSettings = true }
        )
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val viewportHeight = maxHeight
            Column(Modifier.fillMaxWidth().verticalScroll(mainScroll)) {
                // Page block 0: the status log (hidden until you pull down).
                Box(Modifier.fillMaxWidth().height(logHeight).padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Card(
                        modifier = Modifier.fillMaxSize(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Column(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Status log", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                Text("swipe up to hide", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                TextButton(onClick = {
                                    val clipboard = context.getSystemService(
                                        android.content.Context.CLIPBOARD_SERVICE
                                    ) as android.content.ClipboardManager
                                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("AF status log", logReport))
                                    Toast.makeText(context, "Log copied", Toast.LENGTH_SHORT).show()
                                }) { Text("Copy") }
                            }
                            Box(Modifier.fillMaxWidth().weight(1f).verticalScroll(logScroll)) {
                                SelectionContainer {
                                    Text(logReport, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                                }
                            }
                        }
                    }
                }

                // Page block 1: the editor. It is always at least one screen tall so the log can fully hide.
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(min = viewportHeight).padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // One field for everything: link or file.
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = linkInput,
                            onValueChange = { text ->
                                val grew = text.length - linkInput.length
                                linkInput = text
                                settingsPrefs.edit().putString("link_input", text).apply()
                                val t = text.trim()
                                if (grew >= 8 && (t.startsWith("http://") || t.startsWith("https://"))) loadFromInput()
                            },
                            placeholder = { Text("Paste a video link, or tap the folder") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = { loadFromInput() }),
                            trailingIcon = {
                                IconButton(onClick = { picker.launch(arrayOf("video/*")) }) {
                                    Icon(Icons.Default.FolderOpen, contentDescription = "Choose a video from your phone")
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = { loadFromInput() },
                            enabled = !isLoadingYouTube && !isDownloadingYouTube
                        ) { Text(if (isLoadingYouTube) "…" else "Load") }
                    }

                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            videoTitle,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (isRemotePreview && youtubeMetadata.isNotBlank()) {
                            TextButton(onClick = { showVideoDetails = !showVideoDetails }) {
                                Text(if (showVideoDetails) "Hide details" else "Details")
                            }
                        }
                    }
                    if (isRemotePreview && youtubeMetadata.isNotBlank() && showVideoDetails) {
                        Card {
                            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                                Text(youtubeMetadata, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }

                    // Preview, position, and all frame buttons on ONE row.
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                            if (videoUri != null || isRemotePreview) {
                                AndroidView(
                                    factory = { ctx ->
                                        PlayerView(ctx).also { view ->
                                            view.player = player
                                            view.useController = false
                                            view.resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
                                        }
                                    },
                                    update = { it.player = player },
                                    modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                                )
                            } else {
                                Box(
                                    modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(10.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("Video preview appears here", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Text(
                                "${formatTime(positionMs)}  •  Frame ${frameIndex(positionMs, frameRate)}  •  ${formatFps(frameRate)} fps",
                                fontSize = 12.sp,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                            if (durationMs > 0) {
                                Slider(
                                    value = positionMs.coerceIn(0L, durationMs).toFloat(),
                                    onValueChange = { seekTo(it.roundToLong()) },
                                    valueRange = 0f..durationMs.toFloat(),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = { seekFrames(-10) }, modifier = Modifier.weight(1f)) {
                                    Icon(Icons.Default.FastRewind, contentDescription = "Back ten frames")
                                }
                                IconButton(onClick = { seekFrames(-1) }, modifier = Modifier.weight(1f)) {
                                    Icon(Icons.Default.SkipPrevious, contentDescription = "Previous frame")
                                }
                                IconButton(onClick = { if (player.isPlaying) player.pause() else player.play() }, modifier = Modifier.weight(1f)) {
                                    Icon(
                                        if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                        contentDescription = "Play or pause"
                                    )
                                }
                                IconButton(onClick = { seekFrames(1) }, modifier = Modifier.weight(1f)) {
                                    Icon(Icons.Default.SkipNext, contentDescription = "Next frame")
                                }
                                IconButton(onClick = { seekFrames(10) }, modifier = Modifier.weight(1f)) {
                                    Icon(Icons.Default.FastForward, contentDescription = "Forward ten frames")
                                }
                                IconButton(
                                    onClick = {
                                        fullScreen = true
                                        fullControlsVisible = true
                                        if (!activity.isInMultiWindowMode) {
                                            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                        }
                                    },
                                    modifier = Modifier.weight(1f)
                                ) { Icon(Icons.Default.Fullscreen, contentDescription = "Fullscreen landscape") }
                            }
                            if (thumbnails.isNotEmpty()) {
                                LazyRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    items(thumbnails) { thumb ->
                                        Image(
                                            bitmap = thumb.bitmap.asImageBitmap(),
                                            contentDescription = "Frame at ${formatTime(thumb.timeMs)}",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.width(64.dp).height(38.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                                .clickable { seekTo(thumb.timeMs) }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Trim: start and end side by side, each with "Set here" (from the playhead) and "Jump".
                    Card {
                        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Trim", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                Text(
                                    "Length ${formatTime(((parseTime(endText) ?: endMs) - (parseTime(startText) ?: startMs)).coerceAtLeast(0L))}",
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    OutlinedTextField(
                                        value = startText,
                                        onValueChange = { startText = it },
                                        singleLine = true,
                                        label = { Text("Start") },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                                        OutlinedButton(
                                            onClick = { captureStart() },
                                            contentPadding = PaddingValues(horizontal = 4.dp),
                                            modifier = Modifier.weight(1f)
                                        ) { Text("Set here", fontSize = 13.sp, maxLines = 1) }
                                        OutlinedButton(
                                            onClick = { seekTo(startMs) },
                                            contentPadding = PaddingValues(horizontal = 4.dp),
                                            modifier = Modifier.weight(1f)
                                        ) { Text("Jump", fontSize = 13.sp, maxLines = 1) }
                                    }
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    OutlinedTextField(
                                        value = endText,
                                        onValueChange = { endText = it },
                                        singleLine = true,
                                        label = { Text("End") },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                                        OutlinedButton(
                                            onClick = { captureEnd() },
                                            contentPadding = PaddingValues(horizontal = 4.dp),
                                            modifier = Modifier.weight(1f)
                                        ) { Text("Set here", fontSize = 13.sp, maxLines = 1) }
                                        OutlinedButton(
                                            onClick = { seekTo(endMs) },
                                            contentPadding = PaddingValues(horizontal = 4.dp),
                                            modifier = Modifier.weight(1f)
                                        ) { Text("Jump", fontSize = 13.sp, maxLines = 1) }
                                    }
                                }
                            }
                        }
                    }

                    // Save: file name + audio, then ONE row with the action(s) that fit what is loaded.
                    Card {
                        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = outputName,
                                    onValueChange = { outputName = it; settingsPrefs.edit().putString("output_name", it).apply() },
                                    label = { Text("File name") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("Audio", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Switch(
                                        checked = keepAudio,
                                        onCheckedChange = { keepAudio = it; settingsPrefs.edit().putBoolean("keep_audio", it).apply() }
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                if (videoUri != null || !ytLinkReady) {
                                    Button(
                                        onClick = { exportClip() },
                                        enabled = videoUri != null && !isExporting && !isDownloadingYouTube,
                                        modifier = Modifier.weight(1f)
                                    ) { Text(if (isExporting) "Exporting…" else "Export clip") }
                                }
                                if (ytLinkReady) {
                                    Button(
                                        onClick = {
                                            if (!isRemotePreview && isValidYouTubeUrl(linkInput)) {
                                                youtubeUrl = linkInput.trim()
                                                settingsPrefs.edit().putString("youtube_url", youtubeUrl).apply()
                                            }
                                            downloadSelectedSection()
                                        },
                                        enabled = !isDownloadingYouTube && !isLoadingYouTube && !isExporting,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(
                                            when {
                                                isDownloadingYouTube -> "Downloading…"
                                                isRemotePreview -> "Download section"
                                                else -> "Download video"
                                            }
                                        )
                                    }
                                }
                            }
                            if (isDownloadingYouTube || isExporting) {
                                val p = (if (isDownloadingYouTube) downloadProgress else exportProgress).coerceIn(0f, 1f)
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    LinearProgressIndicator(progress = { p }, modifier = Modifier.weight(1f))
                                    Text("${(p * 100).toInt()}%", fontWeight = FontWeight.Bold)
                                    TextButton(onClick = {
                                        if (isDownloadingYouTube) {
                                            downloadProcessId?.let { YouTubeImport.cancelDownload(it) }
                                            downloadStatus = "Cancelling YouTube download…"
                                            status = downloadStatus
                                        } else {
                                            transformer?.cancel()
                                            transformer = null
                                            isExporting = false
                                            status = "Export cancelled."
                                        }
                                    }) { Text("Cancel") }
                                }
                            }
                        }
                    }

                    // Everything that is rarely needed lives here, collapsed.
                    Card {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp)) {
                            Row(
                                Modifier.fillMaxWidth().clickable { showMoreTools = !showMoreTools }.padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("More tools", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                Icon(
                                    if (showMoreTools) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                    contentDescription = null
                                )
                            }
                            if (showMoreTools) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 10.dp)) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        OutlinedTextField(
                                            value = frameNumberText,
                                            onValueChange = { frameNumberText = it.filter(Char::isDigit) },
                                            label = { Text("Go to frame #") },
                                            singleLine = true,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Button(onClick = {
                                            val frame = frameNumberText.toLongOrNull()
                                            if (frame != null) seekTo((frame * 1000.0 / frameRate.coerceAtLeast(1f)).roundToLong())
                                        }) { Text("Go") }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                        OutlinedButton(onClick = { seekTo(positionMs - 1000L) }, modifier = Modifier.weight(1f)) { Text("−1 s", maxLines = 1) }
                                        OutlinedButton(onClick = { seekTo(positionMs + 1000L) }, modifier = Modifier.weight(1f)) { Text("+1 s", maxLines = 1) }
                                        OutlinedButton(onClick = { seekTo(0L) }, modifier = Modifier.weight(1f)) { Text("Start", maxLines = 1) }
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            startMs = 500_000L
                                            endMs = 582_000L
                                            startText = "00:08:20.000"
                                            endText = "00:09:42.000"
                                            seekTo(startMs)
                                            status = "Test range selected: 08:20–09:42"
                                        },
                                        enabled = durationMs >= 582_000L,
                                        modifier = Modifier.fillMaxWidth()
                                    ) { Text("Set test range: 08:20–09:42") }
                                    Text(
                                        "Frame duration is estimated from source metadata; if the source is variable-frame-rate, frame timestamps can vary.",
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    Text(
                        "YouTube downloads require the full yt-dlp + FFmpeg engine. Only download videos you have permission to use.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
      }
    }

    if (showYouTubeOptions) {
        AlertDialog(
            onDismissRequest = { showYouTubeOptions = false },
            title = { Text("YouTube options") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Preview engine", fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { previewEngine = "light"; settingsPrefs.edit().putString("preview_engine", previewEngine).apply(); appendLog("Preview engine setting: Lightweight (YTDLPDroid)") },
                            enabled = !isLoadingYouTube,
                            contentPadding = PaddingValues(horizontal = 6.dp),
                            modifier = Modifier.weight(1f)
                        ) { Text(if (previewEngine == "light") "✓ Lightweight" else "Lightweight", maxLines = 1, fontSize = 13.sp) }
                        OutlinedButton(
                            onClick = { previewEngine = "full"; settingsPrefs.edit().putString("preview_engine", previewEngine).apply(); appendLog("Preview engine setting: Full yt-dlp") },
                            enabled = !isLoadingYouTube,
                            contentPadding = PaddingValues(horizontal = 6.dp),
                            modifier = Modifier.weight(1f)
                        ) { Text(if (previewEngine == "full") "✓ Full yt-dlp" else "Full yt-dlp", maxLines = 1, fontSize = 13.sp) }
                    }

                    Text("Video quality", fontWeight = FontWeight.SemiBold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(listOf(0, 144, 240, 360, 420, 480, 720, 1080, 1440, 2160, 4320)) { height ->
                            OutlinedButton(
                                onClick = { qualityHeight = height; settingsPrefs.edit().putInt("quality_height", height).apply() },
                                enabled = !isLoadingYouTube && !isDownloadingYouTube
                            ) {
                                val label = if (height == 0) "Best" else height.toString() + "p"
                                Text(if (qualityHeight == height) "✓ " + label else label)
                            }
                        }
                    }
                    Text("Best selects the highest format YouTube makes available. Other choices set a maximum resolution.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

                    Text("Subtitles", fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(
                        value = subtitleLanguages,
                        onValueChange = { subtitleLanguages = it; settingsPrefs.edit().putString("subtitle_languages", it).apply() },
                        label = { Text("Languages (en,es,fr or all)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Manual subtitles", modifier = Modifier.weight(1f))
                        Switch(checked = includeManualSubtitles, onCheckedChange = { includeManualSubtitles = it; settingsPrefs.edit().putBoolean("manual_subtitles", it).apply() })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Automatic captions", modifier = Modifier.weight(1f))
                        Switch(checked = includeAutoSubtitles, onCheckedChange = { includeAutoSubtitles = it; settingsPrefs.edit().putBoolean("auto_subtitles", it).apply() })
                    }

                    Text("Account", fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { showYouTubeOptions = false; showYouTubeSignIn = true },
                            enabled = !isLoadingYouTube && !isDownloadingYouTube,
                            contentPadding = PaddingValues(horizontal = 6.dp),
                            modifier = Modifier.weight(1f)
                        ) { Text(if (youtubeSignedIn) "Sign in again" else "Sign in", maxLines = 1, fontSize = 13.sp) }
                        OutlinedButton(
                            onClick = { cookiePicker.launch(arrayOf("*/*")) },
                            enabled = !isLoadingYouTube && !isDownloadingYouTube,
                            contentPadding = PaddingValues(horizontal = 6.dp),
                            modifier = Modifier.weight(1f)
                        ) { Text("Import cookies.txt", maxLines = 1, fontSize = 13.sp) }
                    }
                    if (youtubeSignedIn) {
                        OutlinedButton(
                            onClick = {
                                YouTubeCookies.clear(context)
                                youtubeSignedIn = false
                                status = "Signed out of YouTube."
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Sign out of YouTube") }
                    }
                    Text(
                        if (youtubeSignedIn)
                            "Signed in. AF uses your YouTube account for age-restricted videos and YouTube's bot check. Use a spare Google account: automated downloads can get an account restricted."
                        else
                            "Sign in so AF can open age-restricted videos and pass YouTube's bot check. Use a spare Google account.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "YTDLPDroid is the lightweight preview engine. The full yt-dlp + FFmpeg engine downloads the selected section in either mode.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = { TextButton(onClick = { showYouTubeOptions = false }) { Text("Done") } }
        )
    }

    if (showYouTubeSignIn) {
        YouTubeSignInDialog(
            onFinished = { savedCookies ->
                showYouTubeSignIn = false
                youtubeSignedIn = YouTubeCookies.isSignedIn(context)
                status = if (savedCookies) "Signed in to YouTube. Tap Read YouTube link again."
                    else "YouTube sign-in was not completed."
            }
        )
    }

    if (showEditorSettings) {
        AlertDialog(
            onDismissRequest = { showEditorSettings = false },
            title = { Text("Editor and fullscreen settings") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Fullscreen control row height: ${fullControlHeightDp.toInt()} dp")
                    Slider(value = fullControlHeightDp, onValueChange = { fullControlHeightDp = it }, valueRange = 32f..72f)
                    Text("Hide controls after: ${controlHideSeconds.toInt()} seconds")
                    Slider(value = controlHideSeconds, onValueChange = { controlHideSeconds = it }, valueRange = 1f..15f, steps = 13)
                    Text("Buttons shown in fullscreen")
                    Row(verticalAlignment = Alignment.CenterVertically) { Text("Previous frame", Modifier.weight(1f)); Switch(showPreviousFrame, { showPreviousFrame = it }) }
                    Row(verticalAlignment = Alignment.CenterVertically) { Text("Next frame", Modifier.weight(1f)); Switch(showNextFrame, { showNextFrame = it }) }
                    Row(verticalAlignment = Alignment.CenterVertically) { Text("Play / pause", Modifier.weight(1f)); Switch(showPlayPause, { showPlayPause = it }) }
                    Row(verticalAlignment = Alignment.CenterVertically) { Text("Set start", Modifier.weight(1f)); Switch(showSetStart, { showSetStart = it }) }
                    Row(verticalAlignment = Alignment.CenterVertically) { Text("Set end", Modifier.weight(1f)); Switch(showSetEnd, { showSetEnd = it }) }
                }
            },
            confirmButton = { TextButton(onClick = { showEditorSettings = false }) { Text("Done") } }
        )
    }

    if (fullScreen) {
        LaunchedEffect(fullScreen, fullControlsVisible) {
            if (fullScreen && fullControlsVisible) {
                delay((controlHideSeconds * 1000f).toLong())
                fullControlsVisible = false
            }
        }
        Dialog(
            onDismissRequest = {
                fullScreen = false
                if (!activity.isInMultiWindowMode) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
        ) {
            Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black)) {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
                    AndroidView(
                        factory = { ctx -> PlayerView(ctx).also { view ->
                            view.player = player
                            view.useController = false
                            view.resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
                            view.setOnClickListener { fullControlsVisible = !fullControlsVisible }
                        } },
                        update = { view -> view.player = player; view.setOnClickListener { fullControlsVisible = !fullControlsVisible } },
                        modifier = Modifier.fillMaxWidth().weight(1f)
                    )
                    if (fullControlsVisible) {
                        Row(
                            Modifier.fillMaxWidth().height(fullControlHeightDp.dp).background(androidx.compose.ui.graphics.Color(0xFF171717)).padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceEvenly
                        ) {
                            if (showPreviousFrame) IconButton(onClick = { seekFrames(-1) }, modifier = Modifier.size(fullControlHeightDp.dp)) { Icon(Icons.Default.SkipPrevious, "Previous frame", tint = androidx.compose.ui.graphics.Color.White) }
                            if (showPlayPause) IconButton(onClick = { if (player.isPlaying) player.pause() else player.play() }, modifier = Modifier.size(fullControlHeightDp.dp)) { Icon(if (player.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, "Play or pause", tint = androidx.compose.ui.graphics.Color.White) }
                            if (showNextFrame) IconButton(onClick = { seekFrames(1) }, modifier = Modifier.size(fullControlHeightDp.dp)) { Icon(Icons.Default.SkipNext, "Next frame", tint = androidx.compose.ui.graphics.Color.White) }
                            if (showSetStart) IconButton(onClick = { captureStart() }, modifier = Modifier.size(fullControlHeightDp.dp)) { Text("S", color = androidx.compose.ui.graphics.Color.White, fontWeight = FontWeight.Bold) }
                            if (showSetEnd) IconButton(onClick = { captureEnd() }, modifier = Modifier.size(fullControlHeightDp.dp)) { Text("E", color = androidx.compose.ui.graphics.Color.White, fontWeight = FontWeight.Bold) }
                            IconButton(onClick = {
                                fullScreen = false
                                if (!activity.isInMultiWindowMode) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                            }, modifier = Modifier.size(fullControlHeightDp.dp)) { Icon(Icons.Default.FullscreenExit, "Exit fullscreen", tint = androidx.compose.ui.graphics.Color.White) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusStrip(
    status: String,
    isError: Boolean,
    busy: Boolean,
    progress: Float?,
    scroll: ScrollState,
    logHeightPx: Int,
    onToggleLog: () -> Unit,
    onYouTubeOptions: () -> Unit,
    onEditorSettings: () -> Unit
) {
    val logShown = scroll.value < logHeightPx / 2
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant)) {
        Row(
            Modifier.fillMaxWidth().clickable { onToggleLog() }.padding(start = 12.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                Text("AF", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                Text(
                    status,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (progress != null) {
                Text(
                    "${(progress.coerceIn(0f, 1f) * 100).toInt()}%",
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
            IconButton(onClick = onToggleLog) {
                Icon(
                    if (logShown) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = if (logShown) "Hide status log" else "Show status log"
                )
            }
            IconButton(onClick = onYouTubeOptions) {
                Icon(Icons.Default.Tune, contentDescription = "YouTube options")
            }
            IconButton(onClick = onEditorSettings) {
                Icon(Icons.Default.Settings, contentDescription = "Editor settings")
            }
        }
        if (busy) {
            if (progress != null && progress > 0f) {
                LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        } else {
            Spacer(Modifier.height(4.dp))
        }
    }
}

private fun isUnsupportedSocialLink(raw: String): Boolean {
    val host = Uri.parse(raw.trim()).host?.lowercase(Locale.US).orEmpty()
    val names = listOf("instagram.com", "tiktok.com", "facebook.com", "fb.watch", "twitter.com", "x.com")
    return names.any { host == it || host.endsWith("." + it) }
}

// Names the exact source this build was made from, so an error report shows which code is installed.
private const val AF_SOURCE_TAG = "UI redesign: one link/file field, pull-down log, compact editor"

@Suppress("DEPRECATION")
private fun appVersionLabel(context: android.content.Context): String =
    try {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        "AF " + (info.versionName ?: "?") + " (build " + info.longVersionCode + ")"
    } catch (_: Exception) {
        "AF (version unknown)"
    }

private fun buildLogHeader(
    context: android.content.Context,
    previewEngine: String,
    qualityHeight: Int,
    subtitleLanguages: String,
    manualSubs: Boolean,
    autoSubs: Boolean,
    youtubeUrl: String,
    isRemotePreview: Boolean,
    hasLocalVideo: Boolean
): String {
    val engineName = if (previewEngine == "full") "Full yt-dlp" else "Lightweight (YTDLPDroid)"
    return appVersionLabel(context) + " - " + AF_SOURCE_TAG + "\n" +
        "Android " + android.os.Build.VERSION.RELEASE + " (SDK " + android.os.Build.VERSION.SDK_INT + "), " +
        android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL + "\n" +
        "Preview engine setting: " + engineName + "\n" +
        "Last preview used: " + YouTubeImport.lastPreviewEngine() + "\n" +
        "Downloads use: Full yt-dlp + FFmpeg (always)\n" +
        YouTubeImport.engineSummary(context) + "\n" +
        "YouTube sign-in: " + (if (YouTubeCookies.isSignedIn(context)) "yes" else "no") + "\n" +
        "Quality: " + (if (qualityHeight <= 0) "best" else qualityHeight.toString() + "p") +
        " | Subtitles: " + subtitleLanguages.trim().ifBlank { "en" } +
        " (manual " + (if (manualSubs) "on" else "off") + ", auto " + (if (autoSubs) "on" else "off") + ")\n" +
        "Source: " + (if (isRemotePreview) "YouTube preview" else if (hasLocalVideo) "local video" else "none loaded") + "\n" +
        "URL: " + youtubeUrl.trim().ifBlank { "(none)" } + "\n" +
        "--------------------"
}

private fun isValidYouTubeUrl(raw: String): Boolean {
    val url = raw.trim()
    if (url.isEmpty()) return false
    val parsedUri = Uri.parse(url)
    val host = parsedUri.host?.lowercase(Locale.US).orEmpty()
    val scheme = parsedUri.scheme?.lowercase(Locale.US)
    val validHost = host == "youtu.be" ||
        host == "youtube.com" ||
        host.endsWith(".youtube.com") ||
        host == "youtube-nocookie.com" ||
        host.endsWith(".youtube-nocookie.com")
    return (scheme == "https" || scheme == "http") && validHost
}

private fun youtubeRangeKey(url: String): String =
    MessageDigest.getInstance("SHA-256")
        .digest(url.trim().toByteArray(Charsets.UTF_8))
        .take(12).joinToString("") { "%02x".format(it) }

private fun formatTime(ms: Long): String {
    val safe = ms.coerceAtLeast(0L)
    val hours = safe / 3_600_000L
    val minutes = (safe % 3_600_000L) / 60_000L
    val seconds = (safe % 60_000L) / 1000L
    val millis = safe % 1000L
    return String.format(Locale.US, "%02d:%02d:%02d.%03d", hours, minutes, seconds, millis)
}

private fun parseTime(value: String): Long? {
    val text = value.trim()
    return try {
        if (text.contains(":")) {
            val parts = text.split(":")
            require(parts.size == 3)
            val secondsParts = parts[2].split(".")
            val seconds = secondsParts[0].toLong()
            val millis = secondsParts.getOrNull(1)?.padEnd(3, '0')?.take(3)?.toLong() ?: 0L
            parts[0].toLong() * 3_600_000L + parts[1].toLong() * 60_000L + seconds * 1000L + millis
        } else {
            (text.toDouble() * 1000.0).roundToLong()
        }
    } catch (_: Exception) { null }
}

private fun frameIndex(positionMs: Long, fps: Float): Long =
    (positionMs * fps / 1000.0).roundToLong()

private fun formatFps(fps: Float): String =
    if (fps % 1f == 0f) fps.toInt().toString() else String.format(Locale.US, "%.2f", fps)
