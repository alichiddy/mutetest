package com.alichiddy.clipforge.export

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer

data class ExportResult(
    val output: File,
    val videoCodecCopied: Boolean,
    val audioCodecCopied: Boolean,
    val actualStartUs: Long,
    val endUs: Long,
    val note: String
)

/**
 * Lossless-first remux operations. No decoder, encoder, gain stage or audio filter is used here.
 * Compressed video and audio packets are copied into a new MP4 container.
 */
object StreamCopyExporter {
    private const val MAX_SAMPLE_BYTES = 16 * 1024 * 1024

    fun trimVideo(
        context: Context,
        source: Uri,
        output: File,
        requestedStartMs: Long,
        requestedEndMs: Long
    ): ExportResult {
        require(requestedStartMs >= 0L) { "Start time cannot be negative." }
        require(requestedEndMs > requestedStartMs) { "End must be after start." }

        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        try {
            extractor.setDataSource(context, source, null)
            val inputs = mutableListOf<Pair<Int, MediaFormat>>()
            var hasVideo = false
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                    inputs += i to format
                    if (mime.startsWith("video/")) hasVideo = true
                }
            }
            check(hasVideo) { "The selected file does not contain a video track." }
            check(inputs.isNotEmpty()) { "No supported audio/video tracks were found." }

            val activeMuxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = activeMuxer
            val outputTracks = mutableMapOf<Int, Int>()
            inputs.forEach { (inputTrack, format) ->
                outputTracks[inputTrack] = activeMuxer.addTrack(format)
                extractor.selectTrack(inputTrack)
            }

            val requestedStartUs = requestedStartMs * 1000L
            val endUs = requestedEndMs * 1000L
            extractor.seekTo(requestedStartUs, MediaExtractor.SEEK_TO_NEXT_SYNC)
            val buffer = ByteBuffer.allocateDirect(MAX_SAMPLE_BYTES)
            val info = MediaCodec.BufferInfo()
            var firstVideoUs = -1L
            activeMuxer.start()
            muxerStarted = true

            while (true) {
                val track = extractor.sampleTrackIndex
                if (track < 0) break
                val timeUs = extractor.sampleTime
                if (timeUs < 0L || timeUs >= endUs) break
                val outputTrack = outputTracks[track]
                if (outputTrack != null && timeUs >= requestedStartUs) {
                    buffer.clear()
                    val size = extractor.readSampleData(buffer, 0)
                    if (size > 0) {
                        val mime = extractor.getTrackFormat(track).getString(MediaFormat.KEY_MIME).orEmpty()
                        if (mime.startsWith("video/") && firstVideoUs < 0L) firstVideoUs = timeUs
                        info.set(0, size, (timeUs - requestedStartUs).coerceAtLeast(0L), extractor.sampleFlags)
                        activeMuxer.writeSampleData(outputTrack, buffer, info)
                    }
                }
                if (!extractor.advance()) break
            }
            check(firstVideoUs >= 0L) { "No video samples were found in the selected range." }
            val note = if (firstVideoUs == requestedStartUs) {
                "Compressed video and audio streams were copied without re-encoding."
            } else {
                "Compressed streams were copied without re-encoding. The actual start is the next keyframe at ${firstVideoUs / 1000} ms, not the requested frame. This export is not an arbitrary-frame-accurate cut."
            }
            return ExportResult(output, true, true, firstVideoUs, endUs, note)
        } finally {
            if (muxerStarted) try { muxer?.stop() } catch (_: Exception) { }
            muxer?.release()
            extractor.release()
        }
    }

    fun replaceAudio(
        context: Context,
        videoUri: Uri,
        audioUri: Uri,
        output: File
    ): ExportResult {
        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        try {
            videoExtractor.setDataSource(context, videoUri, null)
            audioExtractor.setDataSource(context, audioUri, null)

            val videoTrack = findTrack(videoExtractor, "video/")
                ?: error("The selected video has no video stream.")
            val audioTrack = findTrack(audioExtractor, "audio/")
                ?: error("The selected audio file has no audio stream.")

            val activeMuxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = activeMuxer
            val outVideo = activeMuxer.addTrack(videoExtractor.getTrackFormat(videoTrack))
            val outAudio = activeMuxer.addTrack(audioExtractor.getTrackFormat(audioTrack))
            videoExtractor.selectTrack(videoTrack)
            audioExtractor.selectTrack(audioTrack)
            activeMuxer.start()
            muxerStarted = true

            copyTrack(videoExtractor, activeMuxer, outVideo)
            copyTrack(audioExtractor, activeMuxer, outAudio)

            return ExportResult(
                output, true, true, 0L, 0L,
                "Original video packets and replacement audio packets were copied directly. No volume adjustment, normalization, filters or re-encoding were applied."
            )
        } finally {
            if (muxerStarted) try { muxer?.stop() } catch (_: Exception) { }
            muxer?.release()
            videoExtractor.release()
            audioExtractor.release()
        }
    }

    private fun findTrack(extractor: MediaExtractor, prefix: String): Int? {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime.startsWith(prefix)) return i
        }
        return null
    }

    private fun copyTrack(extractor: MediaExtractor, muxer: MediaMuxer, outTrack: Int) {
        val buffer = ByteBuffer.allocateDirect(MAX_SAMPLE_BYTES)
        val info = MediaCodec.BufferInfo()
        while (true) {
            val timeUs = extractor.sampleTime
            if (timeUs < 0L) break
            buffer.clear()
            val size = extractor.readSampleData(buffer, 0)
            if (size > 0) {
                info.set(0, size, timeUs, extractor.sampleFlags)
                muxer.writeSampleData(outTrack, buffer, info)
            }
            if (!extractor.advance()) break
        }
    }
}
