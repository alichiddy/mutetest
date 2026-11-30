# AF — frame-by-frame video editor

## v7 upgrade (release)

- Resumable YouTube section downloads: each URL/range/quality/subtitle configuration maps to a stable private job folder. yt-dlp partial files are retained after cancellation, app closure, or a failed attempt; retrying the same job asks yt-dlp to continue the existing partial file.
- Fresh extraction on every retry: AF passes the original YouTube page URL back to yt-dlp so expired signed media URLs are re-extracted before the saved partial is resumed. Resume depends on the source server and selected format supporting continuation.
- Quality selector: Best (highest available) plus 144p, 240p, 360p, 420p, 480p, 720p, 1080p, 1440p, 2160p and 4320p ceilings.
- Subtitle sidecars: choose language codes (comma-separated or `all`) and enable manual subtitles, automatic captions, or both. Available captions are saved separately in Downloads/AF.
- Expanded YouTube metadata: uploader, upload date, duration, views, likes, resolution, format, approximate size, categories, tags and description when provided by the extractor.
- YouTube trim timestamps are remembered per link and restored when that link is loaded again. Local-video trim timestamps remain remembered per URI.
- Fullscreen no longer requests a forced landscape orientation while Android is in split-screen/multi-window mode.
- Version 1.2 (versionCode 3).

## Release size and signing

- Release builds remain non-debuggable and use R8 code shrinking plus resource shrinking.
- The project is ARM64-only for the Vivo Y21 target; debug-only Compose tooling is excluded from release dependencies.
- Native libraries remain APK-compressed to reduce sideload download size.
- Release signing continues to use the same bundled AF signing keystore. Do not replace or regenerate it. Because this repository is public, the key is extractable by repository readers; this is convenient for continuity but not a confidential production-signing arrangement.

## Included editor features

- Local video picker and direct HTTP(S) video-file preview.
- Media3 playback and frame stepping, exact Start/End timestamps, thumbnails and local clip export.
- YouTube preview with lightweight and full yt-dlp engines.
- YouTube section download through yt-dlp + FFmpeg with progress and cancellation.
- Output to Downloads/AF and local clip export to Movies/AF.

## Build

GitHub Actions workflow: `.github/workflows/framecut.yml`

- Java 21, Android SDK platform 35 / build-tools 35.0.0, Gradle 8.9 and Android Gradle Plugin 8.7.3.
- Media3 1.5.1.
- Pinned YTDLPDroid AAR is SHA-256 verified by the workflow.
- Release APK is signed with the persistent AF keystore and the workflow checks its certificate fingerprint.

## Limitations

- Resume is best-effort. Some media servers/formats do not support byte-range continuation, and a server may reject an old partial. In that case yt-dlp may need to restart that particular stream.
- The current download runs in the app process, not a dedicated foreground service. Force-stopping AF or Android killing its process interrupts the attempt; the saved partial remains available for a later manual retry, but AF does not yet run downloads independently in the background.
- Subtitles are separate files, not burned into the video or embedded into the MP4.
- Livestream waiting/recording, automated Shizuku unlock/launch, and scheduled downloads are not included in this release.
