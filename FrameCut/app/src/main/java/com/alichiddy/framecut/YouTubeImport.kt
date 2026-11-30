package a.f

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.ytdlpdroid.YTDLPDroid
import com.ytdlpdroid.model.ExtractionOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.util.Locale

data class YouTubePreview(
    val title: String,
    val durationMs: Long,
    val frameRate: Float,
    val mediaSource: MediaSource
)

data class DownloadedYouTubeClip(
    val uri: Uri,
    val displayName: String
)

class YouTubeDownloadCancelledException : Exception("Download cancelled.")

object YouTubeImport {
    @Volatile
    private var downloaderInitialized = false

    @Volatile
    private var ffmpegInitialized = false

    private var lightweightExtractor: YTDLPDroid? = null

    @Synchronized
    fun initializeFullEngine(context: Context, includeFfmpeg: Boolean) {
        val appContext = context.applicationContext

        if (!downloaderInitialized) {
            YoutubeDL.getInstance().init(appContext)
            downloaderInitialized = true
        }

        if (includeFfmpeg && !ffmpegInitialized) {
            FFmpeg.getInstance().init(appContext)
            ffmpegInitialized = true
        }
    }

    private fun getLightweightExtractor(context: Context): YTDLPDroid =
        synchronized(this) {
            lightweightExtractor ?: YTDLPDroid.Builder(context.cacheDir)
                .build()
                .also { lightweightExtractor = it }
        }

    suspend fun loadPreview(
        context: Context,
        url: String,
        engine: String,
        maxHeight: Int = 1080
    ): YouTubePreview = withContext(Dispatchers.IO) {
        if (engine == "light") {
            val result = getLightweightExtractor(context).extract(
                url,
                ExtractionOptions(
                    maxVideoHeight = maxHeight,
                    preferH264 = true,
                    preferOpusAudio = false,
                    includeMuxedFallback = true
                )
            )

            if (result.metadata.isLive) {
                throw IllegalStateException("Live streams cannot be frame-trimmed.")
            }

            val headers = mapOf(
                "Referer" to "https://www.youtube.com/",
                "Origin" to "https://www.youtube.com"
            )

            val dataSourceFactory = DefaultHttpDataSource.Factory()
                .setUserAgent(result.streamUserAgent)
                .setDefaultRequestProperties(headers)

            val mediaFactory = ProgressiveMediaSource.Factory(dataSourceFactory)
            val videoStream = result.videoStream

            val source: MediaSource = if (videoStream != null) {
                MergingMediaSource(
                    mediaFactory.createMediaSource(
                        MediaItem.fromUri(videoStream.url)
                    ),
                    mediaFactory.createMediaSource(
                        MediaItem.fromUri(result.audioStream.url)
                    )
                )
            } else {
                val muxedUrl = result.muxedStream?.url
                    ?: throw IllegalStateException("No playable video stream was found.")

                mediaFactory.createMediaSource(MediaItem.fromUri(muxedUrl))
            }

            YouTubePreview(
                title = result.metadata.title,
                durationMs = result.metadata.durationSeconds * 1000L,
                frameRate = (
                    videoStream?.fps
                        ?: result.muxedStream?.fps
                        ?: 30
                    ).toFloat(),
                mediaSource = source
            )
        } else {
            initializeFullEngine(context, includeFfmpeg = false)

            val request = YoutubeDLRequest(url)
                .addOption("--no-playlist")
                .addOption("-f", formatSelector(maxHeight))

            val info = YoutubeDL.getInstance().getInfo(request)
            val streamUrl = info.url
                ?: throw IllegalStateException("The full engine did not return a playable video URL.")

            val dataSourceFactory = DefaultHttpDataSource.Factory()
                .setDefaultRequestProperties(info.httpHeaders ?: emptyMap())

            val source = ProgressiveMediaSource.Factory(dataSourceFactory)
                .createMediaSource(MediaItem.fromUri(streamUrl))

            YouTubePreview(
                title = info.title ?: "YouTube video",
                durationMs = info.duration.toLong() * 1000L,
                frameRate = 30f,
                mediaSource = source
            )
        }
    }

    suspend fun downloadSection(
        context: Context,
        url: String,
        startMs: Long,
        endMs: Long,
        outputName: String,
        processId: String,
        maxHeight: Int = 1080,
        onProgress: (Float, String) -> Unit
    ): DownloadedYouTubeClip = withContext(Dispatchers.IO) {
        require(startMs >= 0L && endMs > startMs) {
            "Invalid selected time range."
        }

        initializeFullEngine(context, includeFfmpeg = true)

        val baseDirectory = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: context.cacheDir
        val outputDirectory = File(baseDirectory, "AF")

        if (!outputDirectory.exists() && !outputDirectory.mkdirs()) {
            throw IllegalStateException("Could not create the download folder.")
        }

        val safeName = outputName.trim().ifBlank { "AF_clip" }
            .replace(Regex("[^A-Za-z0-9._-]"), "_")

        val outputStem = "${safeName}_${System.currentTimeMillis()}"
        val outputTemplate = File(
            outputDirectory,
            "$outputStem.%(ext)s"
        ).absolutePath

        val request = YoutubeDLRequest(url)
            .addOption("--no-playlist")
            .addOption("--newline")
            .addOption("--no-mtime")
            .addOption(
                "--download-sections",
                "*${formatSectionTime(startMs)}-${formatSectionTime(endMs)}"
            )
            .addOption("--force-keyframes-at-cuts")
            .addOption(
                "-f",
                formatSelector(maxHeight)
            )
            .addOption("--merge-output-format", "mp4")
            .addOption("-o", outputTemplate)

        var outputFile: File? = null

        try {
            YoutubeDL.getInstance().execute(request, processId, false) {
                    progress, _, line ->
                onProgress(progress, line)
            }

            outputFile = outputDirectory.listFiles()
                ?.filter {
                    it.isFile &&
                        it.name.startsWith("$outputStem.") &&
                        !it.name.endsWith(".part")
                }
                ?.maxByOrNull { it.lastModified() }
                ?: throw IllegalStateException("The downloader finished but no clip file was created.")

            if (outputFile.length() <= 0L) {
                throw IllegalStateException("The downloaded clip is empty.")
            }

            val displayName = outputFile.name
            val extension = outputFile.extension.lowercase(Locale.US)
            val mimeType = when (extension) {
                "webm" -> "video/webm"
                "mkv" -> "video/x-matroska"
                else -> "video/mp4"
            }

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    "${Environment.DIRECTORY_DOWNLOADS}/AF"
                )
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }

            val outputUri = context.contentResolver.insert(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                values
            ) ?: throw IllegalStateException("Could not create the Downloads/AF output.")

            try {
                context.contentResolver.openOutputStream(outputUri)?.use { output ->
                    FileInputStream(outputFile).use { input ->
                        input.copyTo(output)
                    }
                } ?: throw IllegalStateException("Could not open the output file.")

                val publishValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }

                context.contentResolver.update(
                    outputUri,
                    publishValues,
                    null,
                    null
                )
            } catch (e: Exception) {
                context.contentResolver.delete(outputUri, null, null)
                throw e
            }

            outputFile.delete()
            DownloadedYouTubeClip(outputUri, displayName)
        } catch (e: YoutubeDL.CanceledException) {
            outputFile?.delete()
            throw YouTubeDownloadCancelledException()
        } catch (e: Exception) {
            outputFile?.delete()
            throw e
        } finally {
            outputDirectory.listFiles()
                ?.filter { it.name.startsWith("$outputStem.") }
                ?.forEach { it.delete() }
        }
    }

    private fun formatSelector(maxHeight: Int): String {
        val height = maxHeight.coerceIn(144, 4320)
        return "bv*[height<=$height][ext=mp4]+ba[ext=m4a]/b[height<=$height][ext=mp4]/best[height<=$height]/best"
    }

    fun cancelDownload(processId: String) {
        YoutubeDL.getInstance().destroyProcessById(processId)
    }

    private fun formatSectionTime(ms: Long): String {
        val hours = ms / 3_600_000L
        val minutes = (ms % 3_600_000L) / 60_000L
        val seconds = (ms % 60_000L) / 1000L
        val millis = ms % 1000L

        return String.format(
            Locale.US,
            "%02d:%02d:%02d.%03d",
            hours,
            minutes,
            seconds,
            millis
        )
    }
}
