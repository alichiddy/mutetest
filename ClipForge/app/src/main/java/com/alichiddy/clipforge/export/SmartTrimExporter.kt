package com.alichiddy.clipforge.export

import com.alichiddy.clipforge.DebugReport

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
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
 * MP4 smart trim: Media3 transcodes only the minimum boundary material and transmuxes the rest.
 * Any fallback to a full video transcode is rejected. Output larger than the source is rejected.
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
            "Exact smart trimming currently requires an MP4 source. No full-video re-encode was attempted."
        }

        val sourceBytes = try {
            context.contentResolver.openAssetFileDescriptor(source, "r")?.use { it.length } ?: -1L
        } catch (_: Exception) {
            -1L
        }

        require(sourceBytes > 0L) { "Cannot verify the original file size; refusing a trim whose size guarantee cannot be checked." }
        DebugReport.record("SmartTrim", "Start: mime=$mime, sourceBytes=$sourceBytes, startUs=$startUs, endExclusiveUs=$endExclusiveUs, expectedFrames=$expectedFrameCount")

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
            val transformer = Transformer.Builder(context)
                .experimentalSetTrimOptimizationEnabled(true)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, result: Media3ExportResult) {
                        val optimized = result.optimizationResult == Media3ExportResult.OPTIMIZATION_SUCCEEDED ||
                            result.optimizationResult == Media3ExportResult.OPTIMIZATION_ABANDONED_KEYFRAME_PLACEMENT_OPTIMAL_FOR_TRIM
                        val videoProcess = result.videoConversionProcess
                        // A pure transmux is safe even if Media3 reports a non-success
                        // optimization status. Mixed processing requires confirmed trim optimization.
                        val safeVideoProcess = when (videoProcess) {
                            Media3ExportResult.CONVERSION_PROCESS_TRANSMUXED -> true
                            Media3ExportResult.CONVERSION_PROCESS_TRANSMUXED_AND_TRANSCODED -> optimized
                            else -> false
                        }
                        DebugReport.record(
                            "SmartTrim",
                            "Media3 result: optimizationResult=${result.optimizationResult}, videoConversionProcess=$videoProcess, videoFrameCount=${result.videoFrameCount}, expectedFrameCount=$expectedFrameCount, audioConversionProcess=${result.audioConversionProcess}"
                        )

                        if (!safeVideoProcess) {
                            DebugReport.record("SmartTrim", "Rejected unsafe conversion process=$videoProcess; optimized=$optimized")
                            output.delete()
                            val details = "Smart trim could not preserve the middle video stream. Media3 optimization=${result.optimizationResult}, video process=$videoProcess. A full-video re-encode was prevented."
                            DebugReport.record("SmartTrim", details)
                            if (continuation.isActive) continuation.resumeWithException(IllegalStateException(details))
                            return
                        }
                        if (result.videoFrameCount != expectedFrameCount) {
                            output.delete()
                            val details = "Frame-count verification failed: requested $expectedFrameCount frames, exported ${result.videoFrameCount}. The output was rejected."
                            DebugReport.record("SmartTrim", details)
                            if (continuation.isActive) continuation.resumeWithException(IllegalStateException(details))
                            return
                        }
                        if (sourceBytes > 0L && output.length() > sourceBytes) {
                            val outputBytes = output.length()
                            output.delete()
                            val details = "The smart-trim output ($outputBytes bytes) would be larger than the original ($sourceBytes bytes), so it was rejected."
                            DebugReport.record("SmartTrim", details)
                            if (continuation.isActive) continuation.resumeWithException(IllegalStateException(details))
                            return
                        }

                        val note = if (videoProcess == Media3ExportResult.CONVERSION_PROCESS_TRANSMUXED) {
                            "Exact trim completed with direct compressed-video stream copy; no video re-encoding was needed."
                        } else {
                            "Exact trim completed using boundary-only video processing and direct stream copy for the remaining video. Full-video re-encoding was prevented."
                        }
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

            continuation.invokeOnCancellation { /* Transformer work is allowed to finish; output is discarded by caller. */ }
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
