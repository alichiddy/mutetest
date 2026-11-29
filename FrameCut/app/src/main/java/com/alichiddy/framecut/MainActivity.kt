
package com.alichiddy.framecut

import android.content.ContentValues
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.Environment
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    var keepAudio by remember { mutableStateOf(true) }
    var outputName by remember { mutableStateOf("FrameCut_clip") }
    var status by remember { mutableStateOf("Choose a video to begin.") }
    var isExporting by remember { mutableStateOf(false) }
    var exportProgress by remember { mutableFloatStateOf(0f) }
    var transformer by remember { mutableStateOf<Transformer?>(null) }
    var directUrl by remember { mutableStateOf("") }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                activity.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) { }
            videoUri = uri
            videoTitle = uri.lastPathSegment?.substringAfterLast('/') ?: "Selected video"
            status = "Loading video metadata…"
        }
    }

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
        onDispose { player.release() }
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
        startMs = 0L
        endMs = durationMs
        startText = formatTime(0L)
        endText = formatTime(durationMs)
        status = if (durationMs > 0L) {
            "Ready • ${formatTime(durationMs)} • ${formatFps(frameRate)} fps"
        } else {
            "Video loaded. Duration metadata is unavailable; wait for the player to prepare."
        }
    }

    LaunchedEffect(videoUri) {
        while (videoUri != null) {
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
        status = "Start point set to ${formatTime(startMs)}"
    }

    fun captureEnd() {
        player.pause()
        positionMs = player.currentPosition
        frameNumberText = frameIndex(positionMs, frameRate).toString()
        endMs = positionMs.coerceIn(0L, durationMs)
        endText = formatTime(endMs)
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
                                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/FrameCut")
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
                    status = "Export complete: saved in Movies/FrameCut/${safeName}.mp4"
                    Toast.makeText(context, "Clip saved to Movies/FrameCut", Toast.LENGTH_LONG).show()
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

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("FrameCut", fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Text("Frame-accurate video trimming • local processing", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(onClick = { picker.launch(arrayOf("video/*")) }, modifier = Modifier.weight(1f)) {
                    Text("Choose video")
                }
                OutlinedButton(
                    onClick = {
                        val clean = directUrl.trim()
                        if (clean.contains("youtube.com") || clean.contains("youtu.be")) {
                            status = "YouTube watch links are web pages, not direct video files. Import a video file you have permission to edit."
                        } else if (clean.startsWith("https://") || clean.startsWith("http://")) {
                            videoUri = Uri.parse(clean)
                            videoTitle = clean.substringAfterLast('/').ifBlank { "Remote video" }
                            status = "Loading direct video URL…"
                        } else {
                            status = "Enter a direct HTTP(S) video-file URL."
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("Load direct URL") }
            }
            OutlinedTextField(
                value = directUrl,
                onValueChange = { directUrl = it },
                label = { Text("Direct video URL (MP4 or supported stream)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Text(videoTitle, fontWeight = FontWeight.SemiBold)
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                    if (videoUri != null) {
                        AndroidView(
                            factory = { ctx ->
                                PlayerView(ctx).also { view ->
                                    view.player = player
                                    view.useController = true
                                    view.resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
                                }
                            },
                            update = { it.player = player },
                            modifier = Modifier.fillMaxWidth().height(210.dp)
                        )
                    } else {
                        Box(
                            modifier = Modifier.fillMaxWidth().height(210.dp)
                                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(10.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("Video preview appears here", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("${formatTime(positionMs)}  •  Frame ${frameIndex(positionMs, frameRate)}  •  ${formatFps(frameRate)} fps")
                    if (durationMs > 0) {
                        Slider(
                            value = positionMs.coerceIn(0L, durationMs).toFloat(),
                            onValueChange = { seekTo(it.roundToLong()) },
                            valueRange = 0f..durationMs.toFloat(),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            Card {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Frame stepping", fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(onClick = { seekFrames(-10) }, modifier = Modifier.weight(1f)) { Text("−10") }
                        OutlinedButton(onClick = { seekFrames(-1) }, modifier = Modifier.weight(1f)) { Text("◀ 1 frame") }
                        OutlinedButton(onClick = { seekFrames(1) }, modifier = Modifier.weight(1f)) { Text("1 frame ▶") }
                        OutlinedButton(onClick = { seekFrames(10) }, modifier = Modifier.weight(1f)) { Text("+10") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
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
                        OutlinedButton(onClick = { seekTo(positionMs - 1000L) }, modifier = Modifier.weight(1f)) { Text("−1 second") }
                        OutlinedButton(onClick = { seekTo(positionMs + 1000L) }, modifier = Modifier.weight(1f)) { Text("+1 second") }
                        OutlinedButton(onClick = { seekTo(0L) }, modifier = Modifier.weight(1f)) { Text("Beginning") }
                    }
                    Text("Frame duration is estimated from source metadata; if the source is variable-frame-rate, frame timestamps can vary.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            if (thumbnails.isNotEmpty()) {
                Text("Timeline thumbnails", fontWeight = FontWeight.Bold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(thumbnails) { thumb ->
                        Card(
                            modifier = Modifier.width(112.dp),
                            onClick = { seekTo(thumb.timeMs) }
                        ) {
                            Column {
                                Image(
                                    bitmap = thumb.bitmap.asImageBitmap(),
                                    contentDescription = "Frame at ${formatTime(thumb.timeMs)}",
                                    modifier = Modifier.fillMaxWidth().height(68.dp)
                                )
                                Text(formatTime(thumb.timeMs), fontSize = 11.sp, modifier = Modifier.padding(5.dp))
                            }
                        }
                    }
                }
            }

            Card {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Exact trim range", fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Start", fontSize = 12.sp)
                            OutlinedTextField(
                                value = startText,
                                onValueChange = { startText = it },
                                singleLine = true,
                                label = { Text("HH:MM:SS.mmm") },
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedButton(onClick = { captureStart() }, modifier = Modifier.fillMaxWidth()) {
                                Text("Use current frame")
                            }
                            OutlinedButton(onClick = { seekTo(startMs) }, modifier = Modifier.fillMaxWidth()) {
                                Text("Preview start")
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            Text("End", fontSize = 12.sp)
                            OutlinedTextField(
                                value = endText,
                                onValueChange = { endText = it },
                                singleLine = true,
                                label = { Text("HH:MM:SS.mmm") },
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedButton(onClick = { captureEnd() }, modifier = Modifier.fillMaxWidth()) {
                                Text("Use current frame")
                            }
                            OutlinedButton(onClick = { seekTo(endMs) }, modifier = Modifier.fillMaxWidth()) {
                                Text("Preview end")
                            }
                        }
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
                    Text("Selected length: ${formatTime(((parseTime(endText) ?: endMs) - (parseTime(startText) ?: startMs)).coerceAtLeast(0L))}", color = MaterialTheme.colorScheme.primary)
                }
            }

            Card {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Export options", fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = outputName,
                        onValueChange = { outputName = it },
                        label = { Text("Output filename") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Keep original audio", modifier = Modifier.weight(1f))
                        Switch(checked = keepAudio, onCheckedChange = { keepAudio = it })
                    }
                    Button(
                        onClick = { exportClip() },
                        enabled = videoUri != null && !isExporting,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (isExporting) "Exporting…" else "Export selected clip") }
                    if (isExporting) {
                        Slider(value = exportProgress.coerceIn(0f, 1f), onValueChange = {}, enabled = false)
                        OutlinedButton(
                            onClick = {
                                transformer?.cancel()
                                transformer = null
                                isExporting = false
                                status = "Export cancelled."
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Cancel export") }
                    }
                }
            }

            Divider()
            Text(status, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            Text(
                "First build: local files and direct video-file URLs. YouTube watch-page URLs cannot be frame-stepped or exported directly; import a permitted local copy instead.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}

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
