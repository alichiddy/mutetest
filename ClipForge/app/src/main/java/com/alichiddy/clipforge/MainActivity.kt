package com.alichiddy.clipforge

import android.net.Uri
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.ui.PlayerView
import com.alichiddy.clipforge.audio.AudioGainTranscoder
import com.alichiddy.clipforge.export.SmartTrimExporter
import com.alichiddy.clipforge.export.StreamCopyExporter
import com.alichiddy.clipforge.media.FrameIndex
import com.alichiddy.clipforge.media.FrameIndexReader
import com.alichiddy.clipforge.media.MediaInfo
import com.alichiddy.clipforge.media.MediaInspector
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DebugReport.record("App", "A CF started; applicationId=a.cf")
        setContent { MaterialTheme { Surface { ClipForgeScreen() } } }
    }
}

private enum class ExportMode { TRIM, REPLACE_AUDIO }

@OptIn(UnstableApi::class)
@Composable
private fun ClipForgeScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var videoUri by remember { mutableStateOf<Uri?>(null) }
    var audioUri by remember { mutableStateOf<Uri?>(null) }
    var mediaInfo by remember { mutableStateOf<MediaInfo?>(null) }
    var frameIndex by remember { mutableStateOf<FrameIndex?>(null) }
    var startFrame by remember { mutableStateOf(0) }
    var endFrame by remember { mutableStateOf(0) }
    var programmaticSeekFrame by remember { mutableStateOf<Int?>(null) }
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var pendingMode by remember { mutableStateOf(ExportMode.TRIM) }
    var adjustVolume by remember { mutableStateOf(false) }
    var volumePercent by remember { mutableStateOf(100f) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Choose a video to begin.") }

    val videoPicker = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            videoUri = uri
            audioUri = null
            frameIndex = null
            mediaInfo = null
            status = "Video selected. Indexing its frames…"
            DebugReport.record("Picker", "Selected video; URI scheme=${uri.scheme}")
        }
    }
    val audioPicker = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            audioUri = uri
            status = "Replacement audio selected."
            DebugReport.record("Picker", "Selected replacement audio; URI scheme=${uri.scheme}")
        }
    }

    val outputPicker = rememberLauncherForActivityResult(CreateDocument("video/mp4")) { destination ->
        if (destination != null) {
            val sourceVideo = videoUri
            val sourceAudio = audioUri
            val selectedIndex = frameIndex
            val selectedInfo = mediaInfo
            val start = startFrame
            val end = endFrame
            val gain = volumePercent.roundToInt()
            val applyGain = adjustVolume && gain != 100
            scope.launch {
                busy = true
                DebugReport.record("Export", "Starting mode=$pendingMode startFrame=$start endFrame=$end gain=$gain applyGain=$applyGain")
                status = if (pendingMode == ExportMode.TRIM) {
                    "Trimming selected frames with MP4 edit list…"
                } else if (applyGain) {
                    "Processing replacement audio at $gain%…"
                } else {
                    "Replacing audio with direct stream copy…"
                }
                val temp = File(context.cacheDir, "acf-export-${System.currentTimeMillis()}.mp4")
                val processedAudio = File(context.cacheDir, "acf-audio-${System.currentTimeMillis()}.mp4")
                try {
                    val result = withContext(Dispatchers.IO) {
                        when (pendingMode) {
                            ExportMode.TRIM -> {
                                val index = requireNotNull(selectedIndex) { "Frame index is not ready." }
                                val info = requireNotNull(selectedInfo) { "Video information is not ready." }
                                require(end >= start) { "The end frame must not precede the start frame." }
                                val startUs = index.timeUs(start)
                                val endUs = index.boundaryAfter(end, info.durationMs * 1000L)
                                SmartTrimExporter.export(context, requireNotNull(sourceVideo), temp, startUs, endUs, end - start + 1)
                            }
                            ExportMode.REPLACE_AUDIO -> {
                                val video = requireNotNull(sourceVideo)
                                val audio = requireNotNull(sourceAudio)
                                val replacement = if (applyGain) {
                                    AudioGainTranscoder.export(context, audio, processedAudio, gain)
                                    Uri.fromFile(processedAudio)
                                } else audio
                                StreamCopyExporter.replaceAudio(context, video, replacement, temp)
                            }
                        }
                    }
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(destination, "w")?.use { out ->
                            temp.inputStream().use { input -> input.copyTo(out) }
                        } ?: error("Could not open the selected output location.")
                    }
                    status = "Export completed. ${result.note}"
                    DebugReport.record("Export", "Completed: ${result.note}; bytes=${temp.length()}")
                    Toast.makeText(context, "Saved video", Toast.LENGTH_LONG).show()
                } catch (e: Exception) {
                    DebugReport.record("Export", "FAILED: ${e.message ?: e.javaClass.simpleName}", e)
                    status = "Export failed: ${e.message ?: e.javaClass.simpleName}"
                    Toast.makeText(context, status, Toast.LENGTH_LONG).show()
                } finally {
                    temp.delete()
                    processedAudio.delete()
                    busy = false
                }
            }
        }
    }

    LaunchedEffect(videoUri) {
        val uri = videoUri ?: return@LaunchedEffect
        status = "Reading metadata and indexing every video frame…"
        DebugReport.record("Indexer", "Started indexing selected video; URI scheme=${uri.scheme}")
        try {
            val infoAndIndex = withContext(Dispatchers.IO) {
                MediaInspector.inspect(context, uri) to FrameIndexReader.read(context, uri)
            }
            mediaInfo = infoAndIndex.first
            frameIndex = infoAndIndex.second
            startFrame = 0
            endFrame = (infoAndIndex.second.frameCount - 1).coerceAtLeast(0)
            status = "${infoAndIndex.first.width}×${infoAndIndex.first.height} · ${"%.3f".format(infoAndIndex.first.frameRate)} nominal fps · ${infoAndIndex.second.frameCount} indexed frames"
            DebugReport.record("Indexer", "Success: ${infoAndIndex.first.width}x${infoAndIndex.first.height}, durationMs=${infoAndIndex.first.durationMs}, fps=${infoAndIndex.first.frameRate}, frames=${infoAndIndex.second.frameCount}")
        } catch (e: Exception) {
            DebugReport.record("Indexer", "FAILED: ${e.message}", e)
            status = "Video indexing failed: ${e.message}"
        }
    }

    DisposableEffect(player, frameIndex) {
        val activePlayer = player
        val activeIndex = frameIndex
        if (activePlayer == null || activeIndex == null) {
            onDispose { }
        } else {
            val listener = object : Player.Listener {
                private fun syncStartFrameFromPlayerPosition() {
                    val landedFrame = activeIndex.nearestFrame(activePlayer.currentPosition * 1000L)
                    val newStart = landedFrame.coerceIn(0, (activeIndex.frameCount - 2).coerceAtLeast(0))
                    startFrame = newStart
                    if (endFrame < newStart + 1) endFrame = (newStart + 1).coerceAtMost(activeIndex.frameCount - 1)
                }

                override fun onEvents(player: Player, events: Player.Events) {
                    if (events.contains(Player.EVENT_POSITION_DISCONTINUITY)) {
                        val requestedFrame = programmaticSeekFrame
                        if (requestedFrame != null) {
                            // A programmatic frame step owns the selection. Do not let an
                            // intermediate player position overwrite it while seeking.
                            val landedFrame = activeIndex.nearestFrame(player.currentPosition * 1000L)
                            DebugReport.record("FrameSeek", "Requested=$requestedFrame landed=$landedFrame positionMs=${player.currentPosition}")
                            programmaticSeekFrame = null
                        } else {
                            syncStartFrameFromPlayerPosition()
                        }
                    }
                }

                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    if (!playWhenReady &&
                        reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST &&
                        programmaticSeekFrame == null
                    ) {
                        syncStartFrameFromPlayerPosition()
                    }
                }
            }
            activePlayer.addListener(listener)
            onDispose { activePlayer.removeListener(listener) }
        }
    }

    DisposableEffect(videoUri) {
        val uri = videoUri
        if (uri == null) {
            player = null
            onDispose { }
        } else {
            val newPlayer = ExoPlayer.Builder(context).build()
            newPlayer.setMediaItem(MediaItem.fromUri(uri))
            newPlayer.prepare()
            player = newPlayer
            onDispose {
                newPlayer.release()
                if (player === newPlayer) player = null
            }
        }
    }

    val info = mediaInfo
    val index = frameIndex
    val frameCount = index?.frameCount ?: 0

    fun seekToFrame(frame: Int) {
        val activeIndex = frameIndex ?: return
        val safeFrame = frame.coerceIn(0, activeIndex.frameCount - 1)
        programmaticSeekFrame = safeFrame
        player?.let {
            // Default ExoPlayer seeking may land on a nearby sync sample. EXACT is
            // required for frame stepping so +1/-1 do not jump or appear stuck.
            // Apply this before each explicit seek, including both step directions.
            it.setSeekParameters(SeekParameters.EXACT)
            it.pause()
            val targetTimeMs = (activeIndex.timeUs(safeFrame) + 500L) / 1000L
            DebugReport.record("FrameSeek", "Seeking frame=$safeFrame timeMs=$targetTimeMs")
            it.seekTo(targetTimeMs)
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("A CF", style = MaterialTheme.typography.headlineMedium)
        Text("Frame-accurate editing with lossless-first export", style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { videoPicker.launch(arrayOf("video/*")) }, enabled = !busy) {
                Text(if (videoUri == null) "Choose video" else "Change video")
            }
            OutlinedButton(onClick = { audioPicker.launch(arrayOf("audio/*")) }, enabled = videoUri != null && !busy) {
                Text("Choose audio")
            }
        }
        if (player != null) {
            AndroidView(
                modifier = Modifier.fillMaxWidth().aspectRatio(
                    if (info != null && info.height > 0) info.width.toFloat() / info.height.toFloat() else 9f / 16f
                ),
                factory = { viewContext -> PlayerView(viewContext).apply { useController = true; this.player = player } },
                update = { it.player = player }
            )
        } else {
            Card(Modifier.fillMaxWidth()) {
                Text("Video preview appears here after you select a file.", Modifier.padding(20.dp))
            }
        }
        if (info != null && index != null && frameCount > 1) {
            Text("Frame selection", style = MaterialTheme.typography.titleLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        val targetFrame = (startFrame - 1).coerceAtLeast(0)
                        startFrame = targetFrame
                        seekToFrame(targetFrame)
                    },
                    enabled = startFrame > 0
                ) { Text("−1 frame") }
                OutlinedButton(
                    onClick = {
                        val targetFrame = (startFrame + 1).coerceAtMost(frameCount - 2)
                        startFrame = targetFrame
                        seekToFrame(targetFrame)
                    },
                    enabled = startFrame < frameCount - 2
                ) { Text("+1 frame") }
            }
            Text("Start frame: $startFrame")
            if (frameCount > 2) {
                Slider(
                    value = startFrame.toFloat(),
                    onValueChange = {
                        startFrame = it.roundToInt().coerceIn(0, (endFrame - 1).coerceAtLeast(0))
                        seekToFrame(startFrame)
                    },
                    valueRange = 0f..(frameCount - 2).toFloat(),
                    steps = 0
                )
            }
            Text("End frame (inclusive): $endFrame")
            if (frameCount > 2) {
                Slider(
                    value = endFrame.toFloat(),
                    onValueChange = {
                        endFrame = it.roundToInt().coerceIn(startFrame + 1, frameCount - 1)
                        seekToFrame(endFrame)
                    },
                    valueRange = (startFrame + 1).toFloat()..(frameCount - 1).toFloat(),
                    steps = 0
                )
            }
            Text("The app indexes actual video-frame timestamps, including variable-frame-rate timing.")
            Text("MP4 edit-list trim copies the existing compressed video. Some players may ignore the edit-list pre-roll and show a few earlier frames.")
            Button(
                onClick = {
                    pendingMode = ExportMode.TRIM
                    outputPicker.launch("A-CF-cut.mp4")
                },
                enabled = !busy && videoUri != null && endFrame >= startFrame + 1
            ) { Text("Export selected frames") }
        } else if (videoUri != null) {
            Text("Indexing frames…")
        }
        if (audioUri != null) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Audio replacement", style = MaterialTheme.typography.titleLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Checkbox(checked = adjustVolume, onCheckedChange = { adjustVolume = it })
                        Text("Adjust replacement audio volume")
                    }
                    if (adjustVolume) {
                        Text("Volume: ${volumePercent.roundToInt()}%")
                        Slider(value = volumePercent, onValueChange = { volumePercent = it }, valueRange = 0f..200f, steps = 39)
                    }
                    Text(
                        if (adjustVolume && volumePercent.roundToInt() != 100) {
                            "The chosen gain is applied to audio only. The original video stream is still copied directly."
                        } else {
                            "At 100% (default), no gain, normalization, filters or audio processing run. The new audio is copied directly for the fastest replacement."
                        }
                    )
                    Button(
                        onClick = {
                            pendingMode = ExportMode.REPLACE_AUDIO
                            outputPicker.launch("A-CF-audio-replaced.mp4")
                        },
                        enabled = !busy && videoUri != null
                    ) { Text(if (adjustVolume && volumePercent.roundToInt() != 100) "Replace audio + apply volume" else "Replace audio (fast direct copy)") }
                }
            }
        }
        if (busy) Text("Working…")
        Text(status, style = MaterialTheme.typography.bodySmall)
        OutlinedButton(
            onClick = {
                val report = DebugReport.snapshot()
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                clipboard.setPrimaryClip(ClipData.newPlainText("A CF debug report", report))
                Toast.makeText(context, "Copied ${report.lineSequence().count()} diagnostic lines", Toast.LENGTH_LONG).show()
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Copy debug report (last 200 lines)") }
        Spacer(Modifier.height(16.dp))
    }
}
