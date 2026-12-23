# A CF — frame-indexed Android video editor

A CF is a fresh Android video editor project. Its installed application ID is `a.cf`; its source namespace remains `com.alichiddy.clipforge` to keep the Kotlin source layout straightforward.

## Architecture map

- `app/src/main/java/com/alichiddy/clipforge/MainActivity.kt` — screen composition, pickers and user interaction.
- `DebugReport.kt` — rolling diagnostic buffer; the Copy debug report button copies its latest 200 lines.
- `media/MediaInfo.kt` — source dimensions, duration, rotation and nominal frame rate.
- `media/FrameIndex.kt` — scans actual presentation timestamps for frame selection.
- `export/SmartTrimExporter.kt` — Media3 MP4 edit-list trim, direct-stream-copy validation, frame-count check and source-size ceiling.
- `export/StreamCopyExporter.kt` — direct compressed-packet copy and audio replacement muxing.
- `audio/PcmGainProcessor.kt` and `audio/AudioGainTranscoder.kt` — opt-in audio-only gain processing.
- `app/build.gradle` — application ID, persistent release signing and R8/resource optimization.
- `.github/workflows/clipforge.yml` — signed release build, signature verification, source ZIP creation/commit and release assets.

## Video trimming

The supplied diagnostic report identified the previous failure precisely:

- `optimizationResult=6` means Media3's smart-trim stitching failed because the encoded formats did not match.
- `videoConversionProcess=1` means Media3 then performed a video transcode for the fallback export.
- The previous app correctly rejected that fallback.

A CF now uses Media3 1.8.0's MP4 edit-list trim path instead of trying to stitch a newly encoded boundary GOP to the original stream. This path is designed for trim-only exports and uses existing compressed samples. The app rejects any result that reports video transcoding, checks the reported frame count, and rejects output larger than the original.

**Edit-list limitation:** a small keyframe pre-roll may remain in the MP4 so players can decode the selected first frame. Some third-party players ignore edit-list pre-roll and may display a few frames before the chosen start. This is not a secure erase of every pre-roll frame; do not use this mode as a privacy-redaction tool. Actual behavior still needs confirmation on the target Vivo device with the user's sample.

## Audio replacement

- At default 100%, replacement audio is copied directly. No gain, normalization, filter or audio re-encoding runs.
- Original video packets are copied directly.
- Optional gain is disabled by default; only a non-100% gain invokes the separate audio-only processing path.

## Identity, signing and release

- App label: **A CF**
- Application ID: `a.cf`
- Version: 1.2 (code 3)
- Release APK is signed with the same persistent repository signing identity, is non-debuggable, and uses R8/resource shrinking.
- The package ID change means A CF installs as a separate app beside the earlier `com.alichiddy.clipforge` ClipForge install. Once A CF is installed, future updates to `a.cf` use the same signing identity.

The workflow publishes `sources/ACF.zip`, `A-CF.apk`, and `A-CF-source.zip`.

## Diagnostics

The in-app **Copy debug report (last 200 lines)** button copies the latest 200 app-owned diagnostic lines, including export events, Media3 conversion results, and exception stack traces. This is the app's own diagnostic buffer, not unrestricted Android system logcat.
