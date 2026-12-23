package com.alichiddy.clipforge.media

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri

data class MediaInfo(
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val frameRate: Double,
    val rotation: Int
) {
    val frameDurationMs: Double
        get() = if (frameRate > 0.0) 1000.0 / frameRate else 1000.0 / 30.0
}

object MediaInspector {
    fun inspect(context: Context, uri: Uri): MediaInfo {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            fun value(key: Int, fallback: Long = 0L): Long =
                retriever.extractMetadata(key)?.toLongOrNull() ?: fallback

            val fps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)
                ?.toDoubleOrNull()?.takeIf { it > 0.0 } ?: 30.0

            return MediaInfo(
                durationMs = value(MediaMetadataRetriever.METADATA_KEY_DURATION),
                width = value(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt(),
                height = value(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt(),
                frameRate = fps,
                rotation = value(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION).toInt()
            )
        } finally {
            retriever.release()
        }
    }
}
