package com.alichiddy.clipforge.export

import com.alichiddy.clipforge.DebugReport
import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.InAppMp4Muxer
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult as Media3ExportResult
import androidx.media3.transformer.Transformer
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * MP4 edit-list trim. Media3 1.8 adds a trim-only path that transmuxes existing samples
 * and uses an MP4 edit list for frame-level pre-roll instead of encoding a replacement GOP.
 */
@UnstableApi
object SmartTrimExporter {
    suspend fun export(
        context: Context,
        source: Uri,
        output: File,
        startUs: Long,
        endExclusiveUs: Long,
        expectedFrameCount: Int
    ): ExportResult {
        require(startUs >= 0L && endExclusiveUs > startUs) { "Invalid frame range." }
        val mime = context.contentResolver.getType(source).orEmpty()
        require(mime == "video/mp4" || mime == "application/mp4") {
            "Frame-accurate edit-list trimming currently requires an MP4 source. No full-video re-encode was attempted."
        }
        val sourceBytes = try {
            context.contentResolver.openAssetFileDescriptor(source, "r")?.use { it.length } ?: -1L
        } catch (_: Exception) { -1L }
        require(sourceBytes > 0L) { "Cannot verify the original file size; refusing a trim whose size guarantee cannot be checked." }
        DebugReport.record("SmartTrim", "Edit-list trim start: Media3=1.9.4, mime=$mime, sourceBytes=$sourceBytes, startUs=$startUs, endExclusiveUs=$endExclusiveUs, expectedFrames=$expectedFrameCount")

        val startMs = (startUs / 1000.0).toLong()
        val endMs = (endExclusiveUs / 1000L).coerceAtLeast(startMs + 1L)
        val mediaItem = MediaItem.Builder()
            .setUri(source)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(startMs)
                    .setEndPositionMs(endMs)
                    .build()
            )
            .build()
        val editedItem = EditedMediaItem.Builder(mediaItem).build()

        return withContext(Dispatchers.Main.immediate) {
            suspendCancellableCoroutine { continuation ->
                val muxerFactory = InAppMp4Muxer.Factory()
                val supportsEditList = muxerFactory.supportsWritingNegativeTimestampsInEditList()
                DebugReport.record("SmartTrim", "Muxer=${muxerFactory.javaClass.name}, supportsNegativeEditListTimestamps=$supportsEditList")
                check(supportsEditList) { "The selected MP4 muxer does not support negative edit-list timestamps." }
                val transformer = Transformer.Builder(context)
                    .setMuxerFactory(muxerFactory)
                    .experimentalSetMp4EditListTrimEnabled(true)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, result: Media3ExportResult) {
                            val videoProcess = result.videoConversionProcess
                            DebugReport.record(
                                "SmartTrim",
                                "Media3 edit-list result: optimization=${result.optimizationResult}, videoProcess=$videoProcess, frames=${result.videoFrameCount}, expected=$expectedFrameCount, audioProcess=${result.audioConversionProcess}, encoder=${result.videoEncoderName}, mime=${result.videoMimeType}, outputBytes=${output.length()}"
                            )
                            if (videoProcess != Media3ExportResult.CONVERSION_PROCESS_TRANSMUXED) {
                                output.delete()
                                val details = "Edit-list trim did not produce a direct video stream copy (video process=$videoProcess). Export rejected; no full-video re-encode is accepted."
                                DebugReport.record("SmartTrim", details)
                                if (continuation.isActive) continuation.resumeWithException(IllegalStateException(details))
                                return
                            }
                            if (result.videoFrameCount != expectedFrameCount) {
                                output.delete()
                                val details = "Frame-count verification failed: requested $expectedFrameCount frames, Media3 reported ${result.videoFrameCount}. Export rejected."
                                DebugReport.record("SmartTrim", details)
                                if (continuation.isActive) continuation.resumeWithException(IllegalStateException(details))
                                return
                            }
                            if (output.length() <= 0L || output.length() > sourceBytes) {
                                val outputBytes = output.length()
                                output.delete()
                                val details = "Trim output size check failed: output=$outputBytes bytes, original=$sourceBytes bytes. Export rejected."
                                DebugReport.record("SmartTrim", details)
                                if (continuation.isActive) continuation.resumeWithException(IllegalStateException(details))
                                return
                            }
                            val note = "MP4 edit-list trim completed using direct compressed-video stream copy. No video re-encoding was used. The MP4 may retain a short pre-roll keyframe needed for frame-accurate playback."
                            DebugReport.record("SmartTrim", note)
                            if (continuation.isActive) continuation.resume(
                                ExportResult(output, true, true, startUs, endExclusiveUs, note)
                            )
                        }
                        override fun onError(
                            composition: Composition,
                            result: Media3ExportResult,
                            exportException: ExportException
                        ) {
                            output.delete()
                            DebugReport.record("SmartTrim", "Media3 onError: code=${exportException.errorCodeName}, message=${exportException.message}", exportException)
                            if (continuation.isActive) continuation.resumeWithException(exportException)
                        }
                    })
                    .build()
                continuation.invokeOnCancellation { }
                try {
                    transformer.start(editedItem, output.absolutePath)
                } catch (e: Exception) {
                    output.delete()
                    if (continuation.isActive) continuation.resumeWithException(e)
                }
            }
        }
    }
}
