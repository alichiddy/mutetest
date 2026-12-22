package com.alichiddy.clipforge

import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.Arrangement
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
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.alichiddy.clipforge.export.StreamCopyExporter
import com.alichiddy.clipforge.media.MediaInfo
import com.alichiddy.clipforge.media.MediaInspector
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Surface { ClipForgeScreen() } } }
    }
}

private enum class ExportMode { TRIM, REPLACE_AUDIO }

@Composable
private fun ClipForgeScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var videoUri by remember { mutableStateOf<Uri?>(null) }
    var audioUri by remember { mutableStateOf<Uri?>(null) }
    var mediaInfo by remember { mutableStateOf<MediaInfo?>(null) }
    var startMs by remember { mutableStateOf(0f) }
    var endMs by remember { mutableStateOf(0f) }
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var pendingMode by remember { mutableStateOf(ExportMode.TRIM) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Choose a video to begin.") }

    val videoPicker = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            videoUri = uri
            audioUri = null
            status = "Video selected. Reading metadata…"
        }
    }
    val audioPicker = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            audioUri = uri
            status = "Replacement audio selected. Original video packets will be copied."
        }
    }

    val outputPicker = rememberLauncherForActivityResult(CreateDocument("video/mp4")) { destination ->
        if (destination != null) {
            val sourceVideo = videoUri
            val sourceAudio = audioUri
            scope.launch {
                busy = true
                status = "Exporting with direct stream copy…"
                val temp = File(context.cacheDir, "clipforge-export-${System.currentTimeMillis()}.mp4")
                try {
                    val result = withContext(Dispatchers.IO) {
                        when (pendingMode) {
                            ExportMode.TRIM -> StreamCopyExporter.trimVideo(
                                context, requireNotNull(sourceVideo), temp,
                                startMs.toLong(), endMs.toLong()
                            )
                            ExportMode.REPLACE_AUDIO -> StreamCopyExporter.replaceAudio(
                                context, requireNotNull(sourceVideo), requireNotNull(sourceAudio), temp
                            )
                        }
                    }
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(destination, "w")?.use { out ->
                            temp.inputStream().use { input -> input.copyTo(out) }
                        } ?: error("Could not open the selected output location.")
                    }
                    status = "Export completed. ${result.note}"
                    Toast.makeText(context, "Saved video", Toast.LENGTH_LONG).show()
                } catch (e: Exception) {
                    status = "Export failed: ${e.message ?: e.javaClass.simpleName}"
                    Toast.makeText(context, status, Toast.LENGTH_LONG).show()
                } finally {
                    temp.delete()
                    busy = false
                }
            }
        }
    }

    LaunchedEffect(videoUri) {
        val uri = videoUri ?: return@LaunchedEffect
        status = "Reading video metadata…"
        try {
            val info = withContext(Dispatchers.IO) { MediaInspector.inspect(context, uri) }
            mediaInfo = info
            startMs = 0f
            endMs = info.durationMs.toFloat().coerceAtLeast(1f)
            status = "${info.width}×${info.height} · ${"%.3f".format(info.frameRate)} fps · ${info.durationMs} ms"
        } catch (e: Exception) {
            status = "Metadata error: ${e.message}"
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
    val duration = info?.durationMs?.toFloat()?.coerceAtLeast(1f) ?: 1f
    val frameMs = info?.frameDurationMs?.toFloat() ?: (1000f / 30f)

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("ClipForge", style = MaterialTheme.typography.headlineMedium)
        Text("Lossless-first video cutting and audio replacement", style = MaterialTheme.typography.bodyMedium)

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
                modifier = Modifier.fillMaxWidth().height(220.dp),
                factory = { viewContext -> PlayerView(viewContext).apply { useController = true; player = this@ClipForgeScreenPlayer(player) } },
                update = { it.player = player }
            )
        } else {
            Card(Modifier.fillMaxWidth()) {
                Text("Video preview appears here after you select a file.", Modifier.padding(20.dp))
            }
        }

        if (info != null) {
            Text("Cut range", style = MaterialTheme.typography.titleLarge)
            Text("Start: ${startMs.toLong()} ms")
            Slider(
                value = startMs.coerceIn(0f, duration),
                onValueChange = { startMs = it.coerceAtMost(endMs - 1f) },
                valueRange = 0f..duration
            )
            Text("End: ${endMs.toLong()} ms")
            Slider(
                value = endMs.coerceIn(1f, duration),
                onValueChange = { endMs = it.coerceAtLeast(startMs + 1f) },
                valueRange = 1f..duration
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { player?.let { it.seekTo((it.currentPosition - frameMs).toLong().coerceAtLeast(0L)) } }) {
                    Text("−1 frame")
                }
                OutlinedButton(onClick = { player?.let { it.seekTo((it.currentPosition + frameMs).toLong().coerceAtMost(info.durationMs)) } }) {
                    Text("+1 frame")
                }
            }
            Text("Frame stepping uses the reported frame rate. The export engine currently stream-copies from a keyframe boundary; arbitrary non-keyframe exact cuts are not claimed as frame-accurate.")
            Button(
                onClick = {
                    pendingMode = ExportMode.TRIM
                    outputPicker.launch("ClipForge-cut.mp4")
                },
                enabled = !busy && videoUri != null && endMs > startMs
            ) { Text("Export cut (no video re-encode)") }
        }

        if (audioUri != null) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Audio replacement", style = MaterialTheme.typography.titleLarge)
                    Text("Volume is left completely untouched. No normalization, gain, filters or audio processing are applied.")
                    Button(
                        onClick = {
                            pendingMode = ExportMode.REPLACE_AUDIO
                            outputPicker.launch("ClipForge-audio-replaced.mp4")
                        },
                        enabled = !busy && videoUri != null
                    ) { Text("Replace audio (direct copy)") }
                }
            }
        }

        if (busy) Text("Working…")
        Text(status, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(16.dp))
    }
}
