package com.alichiddy.clipforge.export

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
                        val safeVideoProcess =
                            videoProcess == Media3ExportResult.CONVERSION_PROCESS_TRANSMUXED ||
                            videoProcess == Media3ExportResult.CONVERSION_PROCESS_TRANSMUXED_AND_TRANSCODED

                        if (!optimized || !safeVideoProcess) {
                            output.delete()
                            if (continuation.isActive) continuation.resumeWithException(
                                IllegalStateException("Smart trim could not preserve the middle video stream. A full-video re-encode was prevented.")
                            )
                            return
                        }
                        if (result.videoFrameCount != expectedFrameCount) {
                            output.delete()
                            if (continuation.isActive) continuation.resumeWithException(
                                IllegalStateException("Frame-count verification failed: requested $expectedFrameCount frames, exported ${result.videoFrameCount}. The output was rejected.")
                            )
                            return
                        }
                        if (sourceBytes > 0L && output.length() > sourceBytes) {
                            output.delete()
                            if (continuation.isActive) continuation.resumeWithException(
                                IllegalStateException("The smart-trim output would be larger than the original file, so it was rejected.")
                            )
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
