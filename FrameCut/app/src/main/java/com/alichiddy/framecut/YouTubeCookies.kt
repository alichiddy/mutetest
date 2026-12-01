package a.f

import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import java.io.File

/**
 * Holds the signed-in YouTube session as a Netscape cookies.txt file that yt-dlp can read.
 * The file lives in the app's no-backup folder so it is never copied into cloud backups.
 */
object YouTubeCookies {
    private const val FILE_NAME = "youtube_cookies.txt"
    private val LOGIN_COOKIE_NAMES = setOf("SAPISID", "__Secure-3PAPISID", "SID", "__Secure-3PSID")

    fun cookieFile(context: Context): File = File(context.noBackupFilesDir, FILE_NAME)

    fun isSignedIn(context: Context): Boolean {
        val file = cookieFile(context)
        return file.isFile && file.length() > 0L
    }

    fun clear(context: Context) {
        cookieFile(context).delete()
        val manager = CookieManager.getInstance()
        manager.removeAllCookies(null)
        manager.flush()
    }

    /** Reads the cookies the sign-in page stored and writes them for yt-dlp. False if not signed in. */
    fun saveFromWebView(context: Context): Boolean {
        val manager = CookieManager.getInstance()
        manager.flush()
        val expiry = System.currentTimeMillis() / 1000L + 365L * 24L * 3600L
        val lines = ArrayList<String>()
        lines.add("# Netscape HTTP Cookie File")
        var signedIn = false
        val sources = listOf(
            "https://www.youtube.com" to ".youtube.com",
            "https://www.google.com" to ".google.com"
        )
        for ((url, domain) in sources) {
            val raw = manager.getCookie(url) ?: continue
            for (part in raw.split(";")) {
                val pair = part.trim()
                val eq = pair.indexOf('=')
                if (eq <= 0) continue
                val name = pair.substring(0, eq).trim()
                val value = pair.substring(eq + 1).trim()
                if (name.isEmpty()) continue
                if (domain == ".youtube.com" && name in LOGIN_COOKIE_NAMES) signedIn = true
                lines.add(domain + "\tTRUE\t/\tTRUE\t" + expiry + "\t" + name + "\t" + value)
            }
        }
        if (!signedIn) return false
        cookieFile(context).writeText(lines.joinToString("\n") + "\n")
        return true
    }

    /** Imports a cookies.txt exported from a browser. False if it does not look like a YouTube login. */
    fun importFromUri(context: Context, uri: Uri): Boolean {
        return try {
            val text = context.contentResolver.openInputStream(uri)?.use {
                it.readBytes().toString(Charsets.UTF_8)
            } ?: return false
            val looksValid = text.contains("youtube.com") &&
                LOGIN_COOKIE_NAMES.any { name -> text.contains(name) }
            if (!looksValid) return false
            cookieFile(context).writeText(text)
            true
        } catch (_: Exception) {
            false
        }
    }
}
