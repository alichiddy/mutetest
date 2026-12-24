# A B — Blob-capable Android browser

Application ID: `a.br`; app label: **A B**.

A lightweight Android WebView browser with address navigation, back/forward/reload, HTTP(S) downloads, and Blob URL downloads. Blob data is transferred in 32 KiB slices and streamed to Android's Downloads collection (Android 10+) or the app-specific Downloads directory on older versions. The narrow AndroidX WebKit WebMessageListener protocol accepts messages only from the main frame; it does not expose a general-purpose JavaScript interface.

## Build
JDK 17, Android SDK 35, Android Gradle Plugin 8.7.3, Gradle 8.9:
`gradle --no-daemon clean test assembleRelease`

The permanent, app-specific signing key is in `signing/ab-release.jks`. Keep it and signing.properties unchanged for update compatibility. This public source archive includes the key and password for reproducible signing; anyone with it can sign A B APKs. Do not reuse it for another app.

The first release requires real-device verification with Gemini and other Blob-producing sites. CI success alone does not verify site behavior on the target device.
