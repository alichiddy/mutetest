package a.f

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.mapper.VideoFormat
import com.ytdlpdroid.YTDLPDroid
import com.ytdlpdroid.model.ExtractionOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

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

// YouTube wants a signed-in account (age check or "confirm you're not a bot"). Retrying the same
// request, or falling back to a full download, cannot fix this, so it is reported straight away.
private class SignInWallException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

@OptIn(UnstableApi::class)
object YouTubeImport {
    @Volatile private var downloaderInitialized = false
    @Volatile private var ytDlpUpdateChecked = false
    @Volatile private var ffmpegInitialized = false
    @Volatile private var cachedYtDlpVersion: String? = null
    @Volatile private var cachedPythonLabel: String? = null
    @Volatile private var lastPreviewEngineLabel: String = "no preview read yet"
    private var lightweightExtractor: YTDLPDroid? = null
    // yt-dlp rewrites the cookies file when it exits, so two yt-dlp runs must not overlap while signed in
    // (the metadata read starts in the background right after the preview).
    private val cookieJarLock = Any()
    private val cancelledIds = Collections.synchronizedSet(HashSet<String>())
    private val activeTransformers = ConcurrentHashMap<String, Transformer>()

    /** Receives every engine event as one line; the screen shows them in its status log. */
    @Volatile var logSink: ((String) -> Unit)? = null

    private fun log(message: String) {
        Log.i("FrameCutYouTube", message)
        runCatching { logSink?.invoke(message) }
    }

    /** The yt-dlp version found on the last engine start, or null if the full engine has not started yet. */
    fun ytDlpVersionOrNull(): String? = cachedYtDlpVersion

    /** Which engine produced the last preview (Lightweight, Full, or Full after the Lightweight engine failed). */
    fun lastPreviewEngine(): String = lastPreviewEngineLabel

    /** Engine facts for the log header; reads only values that are already known. */
    fun engineSummary(context: Context): String {
        val quickJs = File(context.applicationInfo.nativeLibraryDir, "libqjs.so").isFile
        return "yt-dlp: " + (cachedYtDlpVersion ?: "not started yet") +
            " | Python: " + (cachedPythonLabel ?: "unknown") + "\n" +
            "QuickJS runtime: " + (if (quickJs) "present" else "missing") +
            " | FFmpeg: " + (if (ffmpegInitialized) "started" else "not started yet") +
            " | Lightweight extractor: " + (if (lightweightExtractor != null) "created" else "not created yet")
    }

    @Synchronized
    fun initializeFullEngine(context: Context, includeFfmpeg: Boolean) {
        val appContext = context.applicationContext
        if (!downloaderInitialized) {
            YoutubeDL.getInstance().init(appContext)
            downloaderInitialized = true
        }
        val pythonVersion = detectBundledPythonVersion(appContext)
        cachedPythonLabel = pythonVersion?.let { it.first.toString() + "." + it.second }
        if (!ytDlpUpdateChecked) {
            // The first version of this step deleted the whole youtubedl-android folder whenever this probe
            // returned nothing. The library's init() does not extract again once it has started, so that
            // removed Python's libraries (libandroid-support.so) and broke every later yt-dlp run. The
            // probe can fail for harmless reasons, so it now only writes a log line.
            if (detectYtDlpVersion(appContext) == null) {
                log("Full engine: the yt-dlp version probe returned nothing (the library's own files are left untouched)")
            }
            try {
                // yt-dlp 2026.10.26+ requires Python 3.11. The bundled runtime is
                // checked first; Python 3.10 or older uses the last compatible stable release.
                val updateChannel = if (pythonVersion != null &&
                    (pythonVersion.first > 3 || (pythonVersion.first == 3 && pythonVersion.second >= 11))
                ) {
                    YoutubeDL.UpdateChannel.STABLE
                } else {
                    YoutubeDL.UpdateChannel(
                        "https://api.github.com/repos/yt-dlp/yt-dlp/releases/tags/2026.10.21"
                    )
                }
                val updateStatus = YoutubeDL.getInstance().updateYoutubeDL(appContext, updateChannel)
                ytDlpUpdateChecked = true
                Log.i("FrameCutYouTube", "yt-dlp update check complete: $updateStatus; Python=$pythonVersion")
                log("Full engine: yt-dlp update check finished (" + updateStatus + ")")
            } catch (e: Throwable) {
                // Keep the bundled version usable offline; retry the update on the next engine use.
                Log.w("FrameCutYouTube", "Could not update yt-dlp; continuing with bundled version", e)
                log("Full engine: could not update yt-dlp (" + (e.message ?: e.javaClass.simpleName) + "); using the bundled version")
            }
            cachedYtDlpVersion = detectYtDlpVersion(appContext)
            log("Full engine ready: yt-dlp " + (cachedYtDlpVersion ?: "unknown") + ", Python " + (cachedPythonLabel ?: "unknown"))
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

    private fun detectYtDlpVersion(context: Context): String? {
        val pythonExecutable = File(context.applicationInfo.nativeLibraryDir, "libpython.so")
        val baseDir = File(context.noBackupFilesDir, YoutubeDL.baseName)
        val pythonHome = File(File(baseDir, "packages"), "python/usr")
        val ytDlpBin = listOf(
            File(File(baseDir, "yt-dlp"), "yt-dlp"),
            File(File(baseDir, "packages/yt-dlp"), "yt-dlp")
        ).firstOrNull { it.isFile } ?: return null
        if (!pythonExecutable.isFile) return null
        val process = try {
            ProcessBuilder(pythonExecutable.absolutePath, ytDlpBin.absolutePath, "--version")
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
        return process.inputStream.bufferedReader().use { it.readText() }.trim().ifBlank { null }
    }

    private fun supportsJsRuntimeOptions(context: Context): Boolean {
        val ver = cachedYtDlpVersion ?: detectYtDlpVersion(context)?.also { cachedYtDlpVersion = it }
            ?: return true
        val match = Regex("(\\d{4})\\.(\\d{1,2})").find(ver) ?: return true
        val year = match.groupValues[1].toIntOrNull() ?: return true
        val month = match.groupValues[2].toIntOrNull() ?: return true
        return year > 2025 || (year == 2025 && month >= 11)
    }

    private fun applyRuntimeOptions(context: Context, request: YoutubeDLRequest, enableJsRuntime: Boolean) {
        if (!enableJsRuntime || !supportsJsRuntimeOptions(context)) return
        val qjsExecutable = File(context.applicationInfo.nativeLibraryDir, "libqjs.so")
        if (qjsExecutable.isFile) {
            request.addOption("--js-runtimes", "quickjs:${qjsExecutable.absolutePath}")
        }
        request.addOption("--remote-components", "ejs:github")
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
            log("Preview: trying the Lightweight engine (YTDLPDroid)")
            try {
                val preview = loadLightPreview(context, url, maxHeight)
                lastPreviewEngineLabel = "Lightweight (YTDLPDroid)"
                log("Preview: the Lightweight engine worked")
                preview
            } catch (e: Exception) {
                if (e.message?.contains("Live streams", ignoreCase = true) == true) throw e
                Log.w("FrameCutYouTube", "Lightweight preview failed; falling back to full engine", e)
                log("Preview: the Lightweight engine failed (" + summarizeError(e.message) + "); falling back to the Full yt-dlp engine")
                val preview = loadFullPreview(context, url, maxHeight)
                lastPreviewEngineLabel = "Full yt-dlp (the Lightweight engine failed first)"
                preview
            }
        } else {
            log("Preview: using the Full yt-dlp engine")
            val preview = loadFullPreview(context, url, maxHeight)
            lastPreviewEngineLabel = "Full yt-dlp"
            preview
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
        log("Full engine: reading " + cleanUrl + " | signed in: " + (if (cookies != null) "yes" else "no"))
        val info = withClientFallback(signedIn = cookies != null) { client ->
            val request = YoutubeDLRequest(cleanUrl)
                .addOption("--no-playlist")
                .apply { applyRuntimeOptions(context, this, enableJsRuntime = true) }
            if (cookies != null) request.addOption("--cookies", cookies)
            if (client != null) request.addOption("--extractor-args", "youtube:player_client=" + client)
            synchronized(cookieJarLock) { YoutubeDL.getInstance().getInfo(request) }
        }
        val dataSourceFactory = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(info.httpHeaders ?: emptyMap())
        val mediaFactory = ProgressiveMediaSource.Factory(dataSourceFactory)

        val formats = info.formats.orEmpty()
        val heightLimit = if (maxHeight <= 0) Int.MAX_VALUE else maxHeight
        val videoFormats = formats.filter {
            !it.url.isNullOrBlank() &&
                !it.vcodec.isNullOrBlank() &&
                it.vcodec != "none" &&
                (it.height <= 0 || it.height <= heightLimit)
        }
        val chosenVideo: VideoFormat? = videoFormats.maxWithOrNull(
            compareBy<VideoFormat>(
                { it.height },
                { if (it.ext == "mp4") 1 else 0 },
                { if (it.acodec != null && it.acodec != "none") 1 else 0 }
            )
        ) ?: formats.firstOrNull { !it.url.isNullOrBlank() && !it.vcodec.isNullOrBlank() && it.vcodec != "none" }

        log("Full engine: " + formats.size + " formats found; chosen video: " +
            (chosenVideo?.let { "" + it.height + "p " + it.ext + " " + it.vcodec } ?: "none"))
        val source: MediaSource = if (chosenVideo != null && !chosenVideo.url.isNullOrBlank()) {
            val hasMuxedAudio = !chosenVideo.acodec.isNullOrBlank() && chosenVideo.acodec != "none"
            if (hasMuxedAudio) {
                mediaFactory.createMediaSource(MediaItem.fromUri(chosenVideo.url!!))
            } else {
                val chosenAudio = formats.filter {
                    !it.url.isNullOrBlank() &&
                        !it.acodec.isNullOrBlank() &&
                        it.acodec != "none" &&
                        (it.vcodec.isNullOrBlank() || it.vcodec == "none")
                }.maxWithOrNull(
                    compareBy<VideoFormat> { if (it.ext == "m4a") 1 else 0 }
                )
                if (chosenAudio != null && !chosenAudio.url.isNullOrBlank()) {
                    MergingMediaSource(
                        mediaFactory.createMediaSource(MediaItem.fromUri(chosenVideo.url!!)),
                        mediaFactory.createMediaSource(MediaItem.fromUri(chosenAudio.url!!))
                    )
                } else {
                    mediaFactory.createMediaSource(MediaItem.fromUri(chosenVideo.url!!))
                }
            }
        } else {
            val directUrl = info.url
                ?: throw IllegalStateException("The full engine did not return a playable video URL.")
            mediaFactory.createMediaSource(MediaItem.fromUri(directUrl))
        }

        return YouTubePreview(
            title = info.title ?: "YouTube video",
            durationMs = info.duration.toLong() * 1000L,
            frameRate = 30f,
            mediaSource = source
        )
    }

    suspend fun loadMetadata(context: Context, url: String): String = withContext(Dispatchers.IO) {
        initializeFullEngine(context, includeFfmpeg = false)
        val request = YoutubeDLRequest(canonicalYouTubeUrl(url))
            .addOption("--no-playlist")
            .apply { applyRuntimeOptions(context, this, enableJsRuntime = true) }
        cookiePath(context)?.let { request.addOption("--cookies", it) }
        log("Metadata: loading extended video details | signed in: " + (if (YouTubeCookies.isSignedIn(context)) "yes" else "no"))
        val info = synchronized(cookieJarLock) { YoutubeDL.getInstance().getInfo(request) }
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
        totalDurationMs: Long = 0L,
        onProgress: (Float, String) -> Unit
    ): DownloadedYouTubeClip = withContext(Dispatchers.IO) {
        require(startMs >= 0L && (endMs == 0L || endMs > startMs)) { "Invalid selected time range." }
        cancelledIds.remove(processId)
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
        val hasSection = endMs > startMs &&
            !(startMs == 0L && totalDurationMs > 0L && endMs >= totalDurationMs - 1000L)

        val identity = listOf(
            url.trim(),
            if (hasSection) startMs.toString() else "0",
            if (hasSection) endMs.toString() else "full",
            maxHeight.toString(),
            safeName,
            languageArg,
            includeManualSubtitles.toString(),
            includeAutoSubtitles.toString()
        ).joinToString("|")
        val jobId = MessageDigest.getInstance("SHA-256")
            .digest(identity.toByteArray(Charsets.UTF_8))
            .take(12).joinToString("") { "%02x".format(it) }
        val jobDirectory = File(jobsDirectory, jobId)
        if (!jobDirectory.exists() && !jobDirectory.mkdirs()) {
            throw IllegalStateException("Could not create this download's resume folder.")
        }

        val cookies = cookiePath(context)
        val signedIn = cookies != null
        val requestUrl = canonicalYouTubeUrl(url)
        log("Download: " +
            (if (hasSection) "section " + formatSectionTime(startMs) + " to " + formatSectionTime(endMs) else "whole video") +
            " | quality: " + (if (maxHeight <= 0) "best" else maxHeight.toString() + "p") +
            " | signed in: " + (if (signedIn) "yes" else "no") + " | " + requestUrl)

        val subtitleExtensions = setOf("vtt", "srt", "ass", "ssa", "lrc", "ttml")
        val ignoredExtensions = setOf("json", "txt", "jpg", "webp", "png", "part", "ytdl", "tmp")

        fun buildRequest(
            template: String,
            selector: String,
            includeContinue: Boolean,
            includeSection: Boolean,
            includeJsRuntime: Boolean,
            client: String?
        ): YoutubeDLRequest {
            val req = YoutubeDLRequest(requestUrl)
                .addOption("--no-playlist")
                .addOption("--newline")
                .addOption("--no-mtime")
                .addOption("-f", selector)
                .addOption("--merge-output-format", "mp4")
                .addOption("-o", template)

            if (includeContinue) {
                req.addOption("--continue")
            }
            if (includeSection) {
                req.addOption("--download-sections", "*" + formatSectionTime(startMs) + "-" + formatSectionTime(endMs))
                req.addOption("--force-keyframes-at-cuts")
            }
            if (includeManualSubtitles || includeAutoSubtitles) {
                if (includeManualSubtitles) req.addOption("--write-subs")
                if (includeAutoSubtitles) req.addOption("--write-auto-subs")
                req.addOption("--sub-langs", languageArg)
                req.addOption("--sub-format", "vtt/best")
                req.addOption("--no-embed-subs")
            }
            if (cookies != null) req.addOption("--cookies", cookies)
            if (client != null) req.addOption("--extractor-args", "youtube:player_client=" + client)
            applyRuntimeOptions(context, req, includeJsRuntime)
            return req
        }

        // The last lines yt-dlp printed. With stderr merged into stdout the exception message can be
        // empty, so the sign-in checks below also look at these lines.
        val recentOutput = ArrayList<String>()
        fun rememberLine(line: String) {
            val clean = line.trim()
            if (clean.isEmpty()) return
            synchronized(recentOutput) {
                recentOutput.add(clean)
                if (recentOutput.size > 40) recentOutput.removeAt(0)
            }
        }
        fun failureText(e: Exception): String {
            val own = e.message.orEmpty()
            if (own.isNotBlank()) return own
            return synchronized(recentOutput) {
                val errors = recentOutput.filter { it.contains("ERROR", ignoreCase = true) }
                (if (errors.isNotEmpty()) errors else recentOutput).takeLast(3).joinToString("\n")
            }
        }

        fun runYtDlp(req: YoutubeDLRequest) {
            synchronized(recentOutput) { recentOutput.clear() }
            synchronized(cookieJarLock) {
                if (processId in cancelledIds) throw YouTubeDownloadCancelledException()
                try {
                    YoutubeDL.getInstance().execute(req, processId, true) { progress, _, line ->
                        rememberLine(line)
                        onProgress(progress, line)
                    }
                } catch (e: YoutubeDL.CanceledException) {
                    throw YouTubeDownloadCancelledException()
                }
            }
        }

        fun executeYtDlp(
            template: String,
            selector: String,
            includeContinue: Boolean,
            includeSection: Boolean
        ) {
            if (processId in cancelledIds) throw YouTubeDownloadCancelledException()
            // Signed in: the account cookies work with the default client only. Signed out: when YouTube
            // shows its bot check, try the other clients one by one.
            val clients: List<String?> =
                if (signedIn) listOf<String?>(null) else listOf<String?>(null, "tv", "web_embedded", "android_vr")
            var includeJsRuntime = true
            var firstWall: String? = null
            var index = 0
            while (index < clients.size) {
                val client = clients[index]
                if (index > 0) onProgress(0f, "YouTube asked for sign-in; retrying with the " + client + " client…")
                log("Download: yt-dlp attempt with client " + (client ?: "default") +
                    (if (includeJsRuntime) " (QuickJS runtime options on)" else " (runtime options off)"))
                try {
                    runYtDlp(buildRequest(template, selector, includeContinue, includeSection, includeJsRuntime, client))
                    return
                } catch (c: YouTubeDownloadCancelledException) {
                    throw c
                } catch (e: Exception) {
                    if (processId in cancelledIds) throw YouTubeDownloadCancelledException()
                    val text = failureText(e)
                    if (includeJsRuntime && text.contains("no such option", ignoreCase = true) &&
                        (text.contains("js-runtimes") || text.contains("remote-components"))
                    ) {
                        // An older yt-dlp without --js-runtimes/--remote-components: retry without them.
                        log("Download: this yt-dlp has no --js-runtimes/--remote-components; retrying without them")
                        includeJsRuntime = false
                        continue
                    }
                    if (isSignInWall(text)) {
                        log("Download: client " + (client ?: "default") + " hit the YouTube sign-in wall")
                        if (firstWall == null) firstWall = summarizeError(text)
                        index++
                        continue
                    }
                    throw if (e.message.isNullOrBlank()) IllegalStateException(summarizeError(text), e) else e
                }
            }
            throw SignInWallException(signInWallMessage(signedIn, firstWall))
        }

        fun findMediaFile(prefix: String): File? =
            jobDirectory.listFiles()?.firstOrNull {
                it.isFile &&
                    it.length() > 0L &&
                    it.name.startsWith(prefix) &&
                    !it.name.endsWith(".part") &&
                    !it.name.endsWith(".ytdl") &&
                    it.extension.lowercase(Locale.US) !in subtitleExtensions &&
                    it.extension.lowercase(Locale.US) !in ignoredExtensions
            }

        try {
            val outputTemplate = File(jobDirectory, "$safeName.%(ext)s").absolutePath
            if (!hasSection) {
                onProgress(0f, "Starting YouTube download…")
                executeYtDlp(
                    template = outputTemplate,
                    selector = formatSelector(maxHeight),
                    includeContinue = true,
                    includeSection = false
                )
            } else {
                // Clean stale .part/.ytdl files from interrupted FFmpeg section attempts so yt-dlp can start cleanly.
                jobDirectory.listFiles()?.forEach { f ->
                    if (f.isFile && f.name.startsWith(safeName) &&
                        (f.name.endsWith(".part") || f.name.endsWith(".ytdl"))
                    ) {
                        f.delete()
                    }
                }
                onProgress(0f, "Starting YouTube section download…")
                val sectionError: Exception? = try {
                    executeYtDlp(
                        template = outputTemplate,
                        selector = formatSelector(maxHeight),
                        includeContinue = false,
                        includeSection = true
                    )
                    null
                } catch (c: YouTubeDownloadCancelledException) {
                    throw c
                } catch (e: Exception) {
                    e
                }

                if (sectionError != null || findMediaFile(safeName) == null) {
                    if (processId in cancelledIds) throw YouTubeDownloadCancelledException()
                    // A full download would hit the same sign-in wall, so report it right away.
                    if (sectionError is SignInWallException) throw sectionError
                    // Remove any incomplete section output before falling back to resumable full download + local trim.
                    jobDirectory.listFiles()?.forEach { f ->
                        if (f.isFile && f.name.startsWith(safeName)) f.delete()
                    }
                    log("Download: the stream section cut failed (" + summarizeError(sectionError?.message) + "); downloading the whole video to trim it locally")
                    onProgress(0f, "Stream section cut failed; downloading video to trim locally…")
                    val fullPrefix = "full_$safeName"
                    val fullTemplate = File(jobDirectory, "$fullPrefix.%(ext)s").absolutePath
                    executeYtDlp(
                        template = fullTemplate,
                        selector = mp4FriendlySelector(maxHeight),
                        includeContinue = true,
                        includeSection = false
                    )
                    val fullMedia = findMediaFile(fullPrefix) ?: throw (sectionError ?: IllegalStateException(
                        "The downloader did not produce a finished video."
                    ))
                    log("Download: trimming locally with Media3 Transformer")
                    onProgress(95f, "Trimming selected section locally…")
                    val trimmedFile = File(jobDirectory, "$safeName.mp4")
                    trimLocalVideoWithTransformer(
                        context = context,
                        inputFile = fullMedia,
                        outputFile = trimmedFile,
                        startMs = startMs,
                        endMs = endMs,
                        processId = processId
                    )
                    fullMedia.delete()
                }
            }

            val generated = jobDirectory.listFiles()?.filter {
                it.isFile && it.length() > 0L && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl")
            }.orEmpty()
            val mediaFile = findMediaFile(safeName) ?: throw IllegalStateException(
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
            log("Download: saved " + displayName + " to Downloads/AF")
            jobDirectory.deleteRecursively()
            DownloadedYouTubeClip(outputUri, displayName, subtitleNames)
        } finally {
            cancelledIds.remove(processId)
            activeTransformers.remove(processId)
        }
    }

    private suspend fun trimLocalVideoWithTransformer(
        context: Context,
        inputFile: File,
        outputFile: File,
        startMs: Long,
        endMs: Long,
        processId: String
    ) {
        if (processId in cancelledIds) throw YouTubeDownloadCancelledException()
        if (outputFile.exists()) outputFile.delete()
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine<Unit> { cont ->
                val clippedItem = MediaItem.Builder()
                    .setUri(Uri.fromFile(inputFile))
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(startMs)
                            .setEndPositionMs(endMs)
                            .build()
                    )
                    .build()
                val edited = EditedMediaItem.Builder(clippedItem).build()
                lateinit var t: Transformer
                val listener = object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, result: ExportResult) {
                        activeTransformers.remove(processId)
                        if (cont.isActive) cont.resume(Unit)
                    }

                    override fun onError(
                        composition: Composition,
                        result: ExportResult,
                        exception: ExportException
                    ) {
                        activeTransformers.remove(processId)
                        outputFile.delete()
                        if (cont.isActive) {
                            if (processId in cancelledIds) {
                                cont.resumeWithException(YouTubeDownloadCancelledException())
                            } else {
                                cont.resumeWithException(exception)
                            }
                        }
                    }
                }
                t = Transformer.Builder(context.applicationContext)
                    .addListener(listener)
                    .build()
                activeTransformers[processId] = t
                cont.invokeOnCancellation {
                    Handler(Looper.getMainLooper()).post {
                        runCatching { t.cancel() }
                    }
                    activeTransformers.remove(processId)
                }
                if (processId in cancelledIds) {
                    activeTransformers.remove(processId)
                    cont.resumeWithException(YouTubeDownloadCancelledException())
                } else {
                    t.start(edited, outputFile.absolutePath)
                }
            }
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

    private fun formatSelector(maxHeight: Int): String {
        if (maxHeight <= 0) return "bv*+ba/best"
        val height = maxHeight.coerceIn(144, 4320)
        return "bv*[height<=" + height + "]+ba/b[height<=" + height +
            "]/best[height<=" + height + "]/best"
    }

    private fun mp4FriendlySelector(maxHeight: Int): String {
        if (maxHeight <= 0) return "bv*[ext=mp4]+ba[ext=m4a]/bv*+ba/best[ext=mp4]/best"
        val height = maxHeight.coerceIn(144, 4320)
        return "bv*[ext=mp4][height<=" + height + "]+ba[ext=m4a]/bv*[height<=" + height +
            "]+ba/b[height<=" + height + "]/best[height<=" + height + "]/best"
    }

    private fun cookiePath(context: Context): String? =
        if (YouTubeCookies.isSignedIn(context)) YouTubeCookies.cookieFile(context).absolutePath else null

    // "Sign in to confirm you're not a bot" and "Sign in to confirm your age" both mean YouTube wants an account.
    private fun isSignInWall(text: String?): Boolean {
        val t = text ?: return false
        return t.contains("not a bot", ignoreCase = true) ||
            t.contains("Sign in to confirm", ignoreCase = true) ||
            t.contains("age verification", ignoreCase = true)
    }

    private fun summarizeError(text: String?): String {
        val clean = (text ?: "").trim()
        if (clean.isEmpty()) return "YouTube refused the request."
        val lines = clean.lines()
        val errorLine = lines.lastOrNull { it.contains("ERROR", ignoreCase = true) }
        return (errorLine ?: lines.lastOrNull { it.isNotBlank() } ?: clean).trim().take(200)
    }

    private fun signInWallMessage(signedIn: Boolean, firstError: String?): String {
        val base = firstError?.takeIf { it.isNotBlank() } ?: "YouTube refused the request."
        return if (signedIn) {
            base + " (AF is signed in, but YouTube still refused. The session may have expired: " +
                "use Sign in again, or import a fresh cookies.txt.)"
        } else {
            base + " (Tried the default, tv, web_embedded and android_vr clients. Use Sign in to YouTube " +
                "or Import cookies.txt, and turn off any VPN or private DNS.)"
        }
    }

    // YouTube applies its bot check differently per client. Signed out, when the default client is
    // blocked, try the clients that do not need a proof-of-origin token, one at a time. Signed in, the
    // account cookies only work with the default client, so there is nothing else to try.
    private fun <T> withClientFallback(signedIn: Boolean, block: (String?) -> T): T {
        val clients: List<String?> =
            if (signedIn) listOf<String?>(null) else listOf<String?>(null, "tv", "web_embedded", "android_vr")
        var firstError: Exception? = null
        for (client in clients) {
            log("Full engine: trying client " + (client ?: "default"))
            try {
                val result = block(client)
                log("Full engine: client " + (client ?: "default") + " worked")
                return result
            } catch (e: Exception) {
                if (!isSignInWall(e.message)) {
                    log("Full engine: client " + (client ?: "default") + " failed: " + summarizeError(e.message))
                    throw e
                }
                if (firstError == null) firstError = e
                log("Full engine: client " + (client ?: "default") + " hit the YouTube sign-in wall")
                Log.w("FrameCutYouTube", "YouTube sign-in wall on client " + (client ?: "default"), e)
            }
        }
        throw SignInWallException(signInWallMessage(signedIn, summarizeError(firstError?.message)), firstError)
    }

    // Reduces tracking parameters and mobile/shorts/embed/live variants to a plain watch URL.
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

    fun cancelDownload(processId: String) {
        cancelledIds.add(processId)
        runCatching { YoutubeDL.getInstance().destroyProcessById(processId) }
        activeTransformers.remove(processId)?.let { t ->
            Handler(Looper.getMainLooper()).post {
                runCatching { t.cancel() }
            }
        }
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
