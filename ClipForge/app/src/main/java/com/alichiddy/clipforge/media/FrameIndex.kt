package com.alichiddy.clipforge.media

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri

data class FrameIndex(val presentationTimesUs: List<Long>) {
    val frameCount: Int get() = presentationTimesUs.size

    fun timeUs(frame: Int): Long = presentationTimesUs[frame.coerceIn(0, presentationTimesUs.lastIndex)]

    fun boundaryAfter(frameInclusive: Int, durationUs: Long): Long {
        val next = frameInclusive + 1
        return if (next < presentationTimesUs.size) presentationTimesUs[next] else durationUs
    }

    fun nearestFrame(timeUs: Long): Int {
        var low = 0
        var high = presentationTimesUs.lastIndex
        while (low < high) {
            val mid = (low + high) ushr 1
            if (presentationTimesUs[mid] < timeUs) low = mid + 1 else high = mid
        }
        if (low == 0) return 0
        val before = low - 1
        return if (timeUs - presentationTimesUs[before] <= presentationTimesUs[low] - timeUs) before else low
    }
}

object FrameIndexReader {
    fun read(context: Context, uri: Uri): FrameIndex {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            var videoTrack = -1
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/")) {
                    videoTrack = i
                    break
                }
            }
            check(videoTrack >= 0) { "No video track was found." }
            extractor.selectTrack(videoTrack)

            val times = ArrayList<Long>()
            while (true) {
                if (extractor.sampleTrackIndex < 0) break
                val timeUs = extractor.sampleTime
                if (timeUs >= 0L) times += timeUs
                if (!extractor.advance()) break
            }
            check(times.isNotEmpty()) { "No video frames could be indexed." }
            return FrameIndex(times)
        } finally {
            extractor.release()
        }
    }
}
