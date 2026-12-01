package a.f

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private const val SIGN_IN_URL =
    "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fwww.youtube.com%2F"

// Google rejects sign-in from a default Android WebView ("wv" in the user agent), so present
// as ordinary mobile Chrome.
private const val SIGN_IN_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Chrome/142.0.0.0 Mobile Safari/537.36"

/** Full-screen YouTube sign-in. Calls onFinished(true) once cookies were saved, otherwise false. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YouTubeSignInDialog(onFinished: (Boolean) -> Unit) {
    val context = LocalContext.current
    Dialog(
        onDismissRequest = { onFinished(false) },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            Text(
                "Sign in to YouTube below, then tap Done.",
                modifier = Modifier.padding(12.dp)
            )
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.userAgentString = SIGN_IN_USER_AGENT
                        val manager = CookieManager.getInstance()
                        manager.setAcceptCookie(true)
                        manager.setAcceptThirdPartyCookies(this, true)
                        webViewClient = WebViewClient()
                        loadUrl(SIGN_IN_URL)
                    }
                },
                onRelease = { webView ->
                    webView.stopLoading()
                    webView.destroy()
                },
                modifier = Modifier.fillMaxWidth().weight(1f)
            )
            Row(
                Modifier.fillMaxWidth().padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(onClick = { onFinished(false) }, modifier = Modifier.weight(1f)) {
                    Text("Cancel")
                }
                Button(
                    onClick = { onFinished(YouTubeCookies.saveFromWebView(context)) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Done")
                }
            }
        }
    }
}
