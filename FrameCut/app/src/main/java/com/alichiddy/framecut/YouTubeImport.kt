package a.f

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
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
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

data class YouTubePreview(
    val title: String,
    val durationMs: Long,
    val frameRate: Float,
    val mediaSource: MediaSource
)

data class DownloadedYouTubeClip(
    val uri: Uri,
    val displayName: String,
    val subtitleNames: List<String> = emptyList()
)

class YouTubeDownloadCancelledException : Exception("Download cancelled.")

object YouTubeImport {
    @Volatile private var downloaderInitialized = false
    @Volatile private var ytDlpUpdateChecked = false
    @Volatile private var ffmpegInitialized = false
    private var lightweightExtractor: YTDLPDroid? = null

    @Synchronized
    fun initializeFullEngine(context: Context, includeFfmpeg: Boolean) {
        val appContext = context.applicationContext
        if (!downloaderInitialized) {
            YoutubeDL.getInstance().init(appContext)
            downloaderInitialized = true
        }
        if (!ytDlpUpdateChecked) {
            try {
                val pythonVersion = detectBundledPythonVersion(appContext)
                // yt-dlp 2026.10.26+ requires Python 3.11. The bundled runtime is
                // checked first; Python 3.10 uses the last compatible stable release.
                val updateChannel = if (pythonVersion != null &&
                    (pythonVersion.first > 3 || (pythonVersion.first == 3 && pythonVersion.second >= 11))) {
                    YoutubeDL.UpdateChannel.STABLE
                } else {
                    YoutubeDL.UpdateChannel(
                        "https://api.github.com/repos/yt-dlp/yt-dlp/releases/tags/2026.10.21"
                    )
                }
                val updateStatus = YoutubeDL.getInstance().updateYoutubeDL(appContext, updateChannel)
                ytDlpUpdateChecked = true
                Log.i("FrameCutYouTube", "yt-dlp update check complete: $updateStatus; Python=$pythonVersion")
            } catch (e: Exception) {
                // Keep the bundled version usable offline; retry the update on the next engine use.
                Log.w("FrameCutYouTube", "Could not update yt-dlp; continuing with bundled version", e)
            }
        }
        if (includeFfmpeg && !ffmpegInitialized) {
            FFmpeg.getInstance().init(appContext)
            ffmpegInitialized = true
        }
    }

    private fun detectBundledPythonVersion(context: Context): Pair<Int, Int>? {
        val pythonExecutable = File(context.applicationInfo.nativeLibraryDir, "libpython.so")
        if (!pythonExecutable.isFile) return null
        val pythonHome = File(
            File(File(context.noBackupFilesDir, YoutubeDL.baseName), "packages"),
            "python/usr"
        )
        val process = try {
            ProcessBuilder(pythonExecutable.absolutePath, "--version")
                .redirectErrorStream(true)
                .apply {
                    environment()["PYTHONHOME"] = pythonHome.absolutePath
                    environment()["HOME"] = pythonHome.absolutePath
                    environment()["LD_LIBRARY_PATH"] = File(pythonHome, "lib").absolutePath
                    environment()["SSL_CERT_FILE"] = File(pythonHome, "etc/tls/cert.pem").absolutePath
                    environment()["TMPDIR"] = context.cacheDir.absolutePath
                }
                .start()
        } catch (_: Exception) {
            return null
        }
        if (!process.waitFor(8, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return null
        }
        if (process.exitValue() != 0) return null
        val output = process.inputStream.bufferedReader().use { it.readText() }
        val match = Regex("Python\\s+(\\d+)\\.(\\d+)").find(output) ?: return null
        return match.groupValues[1].toIntOrNull()?.let { major ->
            match.groupValues[2].toIntOrNull()?.let { minor -> major to minor }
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
        maxHeight: Int = 0
    ): YouTubePreview = withContext(Dispatchers.IO) {
        if (engine == "light") {
            try {
                loadLightPreview(context, url, maxHeight)
            } catch (e: Exception) {
                // The lightweight engine cannot sign in. When the user is signed in, retry with the
                // full engine, which uses the saved YouTube cookies (age-restricted videos etc.).
                if (YouTubeCookies.isSignedIn(context)) {
                    Log.w("FrameCutYouTube", "Lightweight preview failed; retrying with full engine", e)
                    loadFullPreview(context, url, maxHeight)
                } else {
                    throw e
                }
            }
        } else {
            loadFullPreview(context, url, maxHeight)
        }
    }

    private suspend fun loadLightPreview(context: Context, url: String, maxHeight: Int): YouTubePreview {
        val result = getLightweightExtractor(context).extract(
            url,
            ExtractionOptions(
                maxVideoHeight = if (maxHeight <= 0) 4320 else maxHeight,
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
                mediaFactory.createMediaSource(MediaItem.fromUri(videoStream.url)),
                mediaFactory.createMediaSource(MediaItem.fromUri(result.audioStream.url))
            )
        } else {
            val muxedUrl = result.muxedStream?.url
                ?: throw IllegalStateException("No playable video stream was found.")
            mediaFactory.createMediaSource(MediaItem.fromUri(muxedUrl))
        }
        return YouTubePreview(
            title = result.metadata.title,
            durationMs = result.metadata.durationSeconds * 1000L,
            frameRate = (videoStream?.fps ?: result.muxedStream?.fps ?: 30).toFloat(),
            mediaSource = source
        )
    }

    private suspend fun loadFullPreview(context: Context, url: String, maxHeight: Int): YouTubePreview {
        initializeFullEngine(context, includeFfmpeg = false)
        val cleanUrl = canonicalYouTubeUrl(url)
        val cookies = cookiePath(context)
        val info = withClientFallback(cookies != null) { client ->
            val request = YoutubeDLRequest(cleanUrl)
                .addOption("--no-playlist")
                .addOption("-f", previewSelector(maxHeight))
            if (cookies != null) request.addOption("--cookies", cookies)
            if (client != null) request.addOption("--extractor-args", "youtube:player_client=" + client)
            YoutubeDL.getInstance().getInfo(request)
        }
        val streamUrl = info.url
            ?: throw IllegalStateException("The full engine did not return a playable video URL.")
        val dataSourceFactory = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(info.httpHeaders ?: emptyMap())
        val source = ProgressiveMediaSource.Factory(dataSourceFactory)
            .createMediaSource(MediaItem.fromUri(streamUrl))
        return YouTubePreview(
            title = info.title ?: "YouTube video",
            durationMs = info.duration.toLong() * 1000L,
            frameRate = 30f,
            mediaSource = source
        )
    }

    suspend fun loadMetadata(context: Context, url: String): String = withContext(Dispatchers.IO) {
        initializeFullEngine(context, includeFfmpeg = false)
        val metadataRequest = YoutubeDLRequest(canonicalYouTubeUrl(url)).addOption("--no-playlist")
        cookiePath(context)?.let { metadataRequest.addOption("--cookies", it) }
        val info = YoutubeDL.getInstance().getInfo(metadataRequest)
        val lines = ArrayList<String>()
        fun add(label: String, value: String?) {
            if (!value.isNullOrBlank()) lines.add(label + ": " + value)
        }
        add("Uploader", info.uploader)
        add("Upload date", info.uploadDate)
        add("Duration", if (info.duration > 0) formatDuration(info.duration.toLong()) else null)
        add("Views", info.viewCount)
        add("Likes", info.likeCount)
        add("Resolution", info.resolution ?: if (info.width > 0 && info.height > 0) info.width.toString() + " × " + info.height else null)
        add("Format", info.format)
        val bytes = if (info.fileSizeApproximate > 0) info.fileSizeApproximate else info.fileSize
        add("Approx. size", if (bytes > 0) formatBytes(bytes) else null)
        add("Categories", info.categories?.take(6)?.joinToString(", "))
        add("Tags", info.tags?.take(12)?.joinToString(", "))
        add("Description", info.description?.take(1400))
        lines.joinToString("\n").ifBlank { "No extended metadata was provided by YouTube." }
    }

    suspend fun downloadSection(
        context: Context,
        url: String,
        startMs: Long,
        endMs: Long,
        outputName: String,
        processId: String,
        maxHeight: Int = 0,
        subtitleLanguages: String = "en",
        includeManualSubtitles: Boolean = true,
        includeAutoSubtitles: Boolean = false,
        onProgress: (Float, String) -> Unit
    ): DownloadedYouTubeClip = withContext(Dispatchers.IO) {
        require(startMs >= 0L && endMs > startMs) { "Invalid selected time range." }
        initializeFullEngine(context, includeFfmpeg = true)

        val baseDirectory = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: context.filesDir
        val jobsDirectory = File(File(baseDirectory, "AF"), "jobs")
        if (!jobsDirectory.exists() && !jobsDirectory.mkdirs()) {
            throw IllegalStateException("Could not create the persistent download folder.")
        }

        val safeName = outputName.trim().ifBlank { "AF_clip" }
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
        val languageArg = subtitleLanguages.trim().ifBlank { "en" }
        val identity = listOf(
            url.trim(), startMs.toString(), endMs.toString(), maxHeight.toString(),
            safeName, languageArg, includeManualSubtitles.toString(), includeAutoSubtitles.toString()
        ).joinToString("|")
        val jobId = MessageDigest.getInstance("SHA-256")
            .digest(identity.toByteArray(Charsets.UTF_8))
            .take(12).joinToString("") { "%02x".format(it) }
        val jobDirectory = File(jobsDirectory, jobId)
        if (!jobDirectory.exists() && !jobDirectory.mkdirs()) {
            throw IllegalStateException("Could not create this download's resume folder.")
        }

        val outputTemplate = File(jobDirectory, safeName + ".%(ext)s").absolutePath

        try {
            runDownloadAttempts(
                url = canonicalYouTubeUrl(url),
                startMs = startMs,
                endMs = endMs,
                outputTemplate = outputTemplate,
                maxHeight = maxHeight,
                languageArg = languageArg,
                includeManualSubtitles = includeManualSubtitles,
                includeAutoSubtitles = includeAutoSubtitles,
                cookiePath = cookiePath(context),
                processId = processId,
                onProgress = onProgress
            )

            val generated = jobDirectory.listFiles()?.filter {
                it.isFile && it.length() > 0L && !it.name.endsWith(".part")
            }.orEmpty()
            val subtitleExtensions = setOf("vtt", "srt", "ass", "ssa", "lrc", "ttml")
            val mediaFile = generated.filter {
                it.extension.lowercase(Locale.US) !in subtitleExtensions &&
                    it.extension.lowercase(Locale.US) !in setOf("json", "txt", "jpg", "webp", "png")
            }.sortedWith(
                compareByDescending<File> { it.name.equals(safeName + ".mp4", ignoreCase = true) }
                    .thenByDescending { it.lastModified() }
            ).firstOrNull() ?: throw IllegalStateException(
                "The downloader did not produce a finished video. Any partial download has been kept for retry."
            )

            val mediaMime = when (mediaFile.extension.lowercase(Locale.US)) {
                "webm" -> "video/webm"
                "mkv" -> "video/x-matroska"
                else -> "video/mp4"
            }
            val outputUri = publishFile(context, mediaFile, mediaMime)
            val subtitleNames = ArrayList<String>()
            generated.filter { it != mediaFile && it.extension.lowercase(Locale.US) in subtitleExtensions }
                .forEach { subtitle ->
                    val mime = when (subtitle.extension.lowercase(Locale.US)) {
                        "srt" -> "application/x-subrip"
                        "ass", "ssa" -> "text/x-ssa"
                        else -> "text/vtt"
                    }
                    try {
                        publishFile(context, subtitle, mime)
                        subtitleNames.add(subtitle.name)
                    } catch (_: Exception) {
                        // Keep the local subtitle if Android storage publication fails.
                    }
                }

            val displayName = mediaFile.name
            jobDirectory.deleteRecursively()
            DownloadedYouTubeClip(outputUri, displayName, subtitleNames)
        } catch (e: YoutubeDL.CanceledException) {
            // Keep yt-dlp's .part and fragment files. The same job can resume on the next attempt.
            throw YouTubeDownloadCancelledException()
        } catch (e: Exception) {
            // Never delete a partial or completed temporary download on failure.
            throw e
        }
    }

    private fun publishFile(context: Context, file: File, mimeType: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/AF")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Could not create the Downloads/AF output.")
        try {
            context.contentResolver.openOutputStream(uri)?.use { output ->
                FileInputStream(file).use { input -> input.copyTo(output) }
            } ?: throw IllegalStateException("Could not open the Downloads/AF output.")
            val ready = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            context.contentResolver.update(uri, ready, null, null)
            return uri
        } catch (e: Exception) {
            context.contentResolver.delete(uri, null, null)
            throw e
        }
    }

    // The preview player needs ONE playable URL, so ask for a single combined audio+video file.
    // (A merged video+audio selection has no top-level URL.) Downloads use their own selectors.
    private fun previewSelector(maxHeight: Int): String {
        val cap = if (maxHeight <= 0) "" else "[height<=" + maxHeight.coerceIn(144, 4320) + "]"
        return "b" + cap + "[vcodec!^=av01]/b" + cap + "/b"
    }

    // Strips tracking parameters and mobile/shorts/embed variants down to a plain watch URL.
    private fun canonicalYouTubeUrl(url: String): String {
        val trimmed = url.trim()
        return try {
            val uri = Uri.parse(trimmed)
            val host = uri.host?.lowercase(Locale.US).orEmpty()
            val segments = uri.pathSegments
            val id: String? = when {
                host == "youtu.be" -> segments.firstOrNull()
                uri.getQueryParameter("v") != null -> uri.getQueryParameter("v")
                segments.size >= 2 &&
                    (segments[0] == "shorts" || segments[0] == "embed" || segments[0] == "live") -> segments[1]
                else -> null
            }
            if (id != null && Regex("[A-Za-z0-9_-]{11}").matches(id)) {
                "https://www.youtube.com/watch?v=" + id
            } else {
                trimmed
            }
        } catch (_: Exception) {
            trimmed
        }
    }

    private fun cookiePath(context: Context): String? =
        if (YouTubeCookies.isSignedIn(context)) YouTubeCookies.cookieFile(context).absolutePath else null

    private fun isBotWall(e: Exception): Boolean {
        val text = e.message ?: return false
        return text.contains("not a bot", ignoreCase = true) ||
            text.contains("Sign in to confirm", ignoreCase = true)
    }

    // YouTube applies its "confirm you're not a bot" check differently per client. When the default
    // client is blocked, try the clients that do not need a proof-of-origin token, one at a time.
    private fun <T> withClientFallback(signedIn: Boolean, block: (String?) -> T): T {
        val clients = if (signedIn) listOf<String?>(null)
            else listOf<String?>(null, "tv", "web_embedded", "android_vr")
        var firstError: Exception? = null
        for (client in clients) {
            try {
                return block(client)
            } catch (e: Exception) {
                if (!isBotWall(e)) throw e
                if (firstError == null) firstError = e
                Log.w("FrameCutYouTube", "YouTube bot check on client " + (client ?: "default"), e)
            }
        }
        val summary = firstError?.let { summarizeError(it) } ?: "YouTube refused the request."
        throw IllegalStateException(
            summary + " (Also tried the tv, web_embedded and android_vr clients. " +
                "Turn off any VPN or private DNS, or try another network.)"
        )
    }

    // Highest quality first, but never AV1: the bundled FFmpeg may be unable to decode it and it is
    // extremely slow to re-encode on a phone. AV1 is only used if nothing else exists.
    private fun downloadFormatSelector(maxHeight: Int): String {
        val cap = if (maxHeight <= 0) "" else "[height<=" + maxHeight.coerceIn(144, 4320) + "]"
        return "bv*" + cap + "[vcodec!^=av01]+ba" +
            "/b" + cap + "[vcodec!^=av01]" +
            "/bv*" + cap + "+ba" +
            "/b" + cap +
            "/best"
    }

    // The original widely compatible H.264 + AAC selector, capped at 1080p.
    private fun compatibleFormatSelector(maxHeight: Int): String {
        val height = if (maxHeight <= 0) 1080 else maxHeight.coerceIn(144, 1080)
        return "bv*[height<=" + height + "][vcodec^=avc1][ext=mp4]+ba[ext=m4a]" +
            "/b[height<=" + height + "][ext=mp4]" +
            "/best[height<=" + height + "]" +
            "/best"
    }

    private data class DownloadPlan(
        val label: String,
        val format: String,
        val preciseCut: Boolean,
        val clients: String? = null
    )

    private fun buildDownloadRequest(
        url: String,
        startMs: Long,
        endMs: Long,
        outputTemplate: String,
        plan: DownloadPlan,
        languageArg: String,
        includeManualSubtitles: Boolean,
        includeAutoSubtitles: Boolean,
        cookiePath: String?
    ): YoutubeDLRequest {
        val request = YoutubeDLRequest(url)
            .addOption("--no-playlist")
            .addOption("--newline")
            .addOption("--no-mtime")
            .addOption("--continue")
            .addOption("--download-sections", "*" + formatSectionTime(startMs) + "-" + formatSectionTime(endMs))
        if (cookiePath != null) request.addOption("--cookies", cookiePath)
        if (plan.preciseCut) request.addOption("--force-keyframes-at-cuts")
        if (plan.clients != null) request.addOption("--extractor-args", "youtube:player_client=" + plan.clients)
        request.addOption("-f", plan.format)
        request.addOption("--merge-output-format", "mp4")
        request.addOption("-o", outputTemplate)

        if (includeManualSubtitles || includeAutoSubtitles) {
            if (includeManualSubtitles) request.addOption("--write-subs")
            if (includeAutoSubtitles) request.addOption("--write-auto-subs")
            request.addOption("--sub-langs", languageArg)
            request.addOption("--sub-format", "vtt/best")
            request.addOption("--no-embed-subs")
        }
        return request
    }

    // Tries the best-quality precise cut first, then progressively more compatible methods, so a
    // codec/FFmpeg problem no longer ends the whole download. Returns as soon as one attempt works.
    private fun runDownloadAttempts(
        url: String,
        startMs: Long,
        endMs: Long,
        outputTemplate: String,
        maxHeight: Int,
        languageArg: String,
        includeManualSubtitles: Boolean,
        includeAutoSubtitles: Boolean,
        cookiePath: String?,
        processId: String,
        onProgress: (Float, String) -> Unit
    ) {
        val allPlans = listOf(
            DownloadPlan("precise cut", downloadFormatSelector(maxHeight), true),
            DownloadPlan("fast keyframe cut", downloadFormatSelector(maxHeight), false),
            DownloadPlan("H.264 compatibility mode", compatibleFormatSelector(maxHeight), false),
            DownloadPlan("tv client", downloadFormatSelector(maxHeight), true, "tv"),
            DownloadPlan("web_embedded client", downloadFormatSelector(maxHeight), true, "web_embedded"),
            DownloadPlan("android_vr client", downloadFormatSelector(maxHeight), false, "android_vr")
        )
        // When signed in, the account cookies are used with the default client; the other clients
        // do not support cookies, so they are only worth trying when signed out.
        val plans = if (cookiePath != null) allPlans.filter { it.clients == null } else allPlans
        val failures = ArrayList<String>()
        val blockedClients = HashSet<String>()
        var attempted = 0
        for (plan in plans) {
            val clientKey = plan.clients ?: "default"
            // A bot check is about the client, not the format: do not retry formats on the same client.
            if (blockedClients.contains(clientKey)) continue
            if (attempted > 0) onProgress(0f, "Retrying: " + plan.label + "…")
            attempted++
            val request = buildDownloadRequest(
                url, startMs, endMs, outputTemplate, plan,
                languageArg, includeManualSubtitles, includeAutoSubtitles, cookiePath
            )
            try {
                YoutubeDL.getInstance().execute(request, processId, false) { progress, _, line ->
                    onProgress(progress, line)
                }
                return
            } catch (e: YoutubeDL.CanceledException) {
                throw YouTubeDownloadCancelledException()
            } catch (e: Exception) {
                Log.w("FrameCutYouTube", "Download attempt failed (" + plan.label + ")", e)
                failures.add(plan.label + ": " + summarizeError(e))
                if (isBotWall(e)) blockedClients.add(clientKey)
            }
        }
        val hint = if (blockedClients.isNotEmpty())
            " YouTube is asking this connection to prove it is not a bot: turn off any VPN or private DNS, or try another network."
        else ""
        throw IllegalStateException("All download methods failed. " + failures.joinToString(" | ") + hint)
    }

    private fun summarizeError(e: Exception): String {
        val text = (e.message ?: e.javaClass.simpleName).trim()
        val lines = text.lines()
        val errorLine = lines.lastOrNull { it.contains("ERROR", ignoreCase = true) }
        return (errorLine ?: lines.lastOrNull { it.isNotBlank() } ?: text).trim().take(200)
    }

    fun cancelDownload(processId: String) {
        YoutubeDL.getInstance().destroyProcessById(processId)
    }

    private fun formatSectionTime(ms: Long): String {
        val hours = ms / 3_600_000L
        val minutes = (ms % 3_600_000L) / 60_000L
        val seconds = (ms % 60_000L) / 1000L
        val millis = ms % 1000L
        return String.format(Locale.US, "%02d:%02d:%02d.%03d", hours, minutes, seconds, millis)
    }

    private fun formatDuration(seconds: Long): String {
        val h = seconds / 3600L
        val m = (seconds % 3600L) / 60L
        val s = seconds % 60L
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
            else String.format(Locale.US, "%d:%02d", m, s)
    }

    private fun formatBytes(bytes: Long): String {
        val mb = bytes / 1_048_576.0
        return if (mb >= 1024.0) String.format(Locale.US, "%.2f GB", mb / 1024.0)
            else String.format(Locale.US, "%.1f MB", mb)
    }
}
