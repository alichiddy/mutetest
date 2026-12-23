package com.alichiddy.clipforge.audio

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

@UnstableApi
object AudioGainTranscoder {
    /**
     * Called only when the user explicitly changes the volume away from 100%.
     * Produces an audio-only MP4; the original video is copied separately by StreamCopyExporter.
     */
    suspend fun export(
        context: Context,
        sourceAudio: Uri,
        output: File,
        volumePercent: Int
    ): File {
        require(volumePercent in 0..200)
        require(volumePercent != 100) { "Untouched volume must use the direct-copy path." }

        val processor = PcmGainProcessor(volumePercent / 100f)
        val effects = Effects(listOf(processor), emptyList())
        val edited = EditedMediaItem.Builder(MediaItem.fromUri(sourceAudio))
            .setEffects(effects)
            .build()

        return withContext(Dispatchers.Main.immediate) {
            suspendCancellableCoroutine { continuation ->
            val transformer = Transformer.Builder(context)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, result: ExportResult) {
                        if (result.audioConversionProcess == ExportResult.CONVERSION_PROCESS_NA ||
                            result.audioConversionProcess == ExportResult.CONVERSION_PROCESS_TRANSMUXED
                        ) {
                            output.delete()
                            if (continuation.isActive) continuation.resumeWithException(
                                IllegalStateException("Audio gain was not applied by the encoder; refusing to save unchanged audio as adjusted.")
                            )
                            return
                        }
                        if (!output.isFile || output.length() <= 0L) {
                            if (continuation.isActive) continuation.resumeWithException(
                                IllegalStateException("The processed audio output is empty.")
                            )
                            return
                        }
                        if (continuation.isActive) continuation.resume(output)
                    }

                    override fun onError(
                        composition: Composition,
                        result: ExportResult,
                        exportException: ExportException
                    ) {
                        output.delete()
                        if (continuation.isActive) continuation.resumeWithException(exportException)
                    }
                })
                .build()

            continuation.invokeOnCancellation { /* Output is removed by the export coordinator. */ }
            try {
                transformer.start(edited, output.absolutePath)
            } catch (e: Exception) {
                output.delete()
                if (continuation.isActive) continuation.resumeWithException(e)
            }
            }
        }
    }
}
