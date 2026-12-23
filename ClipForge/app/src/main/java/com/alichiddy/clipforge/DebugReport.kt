package com.alichiddy.clipforge

import android.util.Log
import java.io.PrintWriter
import java.io.StringWriter
import java.time.Instant
import java.util.ArrayDeque

/** In-memory ring buffer of the latest 200 app-owned diagnostic lines. */
object DebugReport {
    private const val MAX_LINES = 200
    private val lines = ArrayDeque<String>()

    @Synchronized
    fun record(tag: String, message: String, error: Throwable? = null) {
        append("${Instant.now()} I/$tag: $message")
        Log.i("ClipForge/$tag", message, error)
        if (error != null) {
            val writer = StringWriter()
            error.printStackTrace(PrintWriter(writer))
            writer.toString().lineSequence().forEach { line ->
                if (line.isNotBlank()) append("${Instant.now()} E/$tag: $line")
            }
        }
    }

    @Synchronized
    private fun append(line: String) {
        lines.addLast(line)
        while (lines.size > MAX_LINES) lines.removeFirst()
    }

    @Synchronized
    fun snapshot(): String =
        if (lines.isEmpty()) "No ClipForge diagnostics have been recorded yet."
        else lines.joinToString(separator = "\n")
}
