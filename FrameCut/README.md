# AF — frame-by-frame video editor

## Included in v6 (release build configuration)

- Permanent release-signing configuration: GitHub Actions requires the same four repository secrets on every build, and deliberately fails instead of silently producing a differently signed APK.
- APK version advanced to 1.1 (versionCode 2).
- Local-video Start/End points are saved per video URI and restored when that video is reopened.
- Release variant is non-debuggable and uses R8 code shrinking plus resource shrinking.
- Native libraries are APK-compressed to reduce sideload download size; Android extracts them during installation.

## Included in v5

- Local video picker and direct HTTP(S) video-file preview.
- Clean preview surface with Media3's built-in playback/seek overlays disabled.
- Compact icon toolbar below the preview for previous/next frame, ±10 frames, play/pause, and fullscreen landscape.
- Current-position Start and End capture buttons directly below the preview.
- Editable exact start/end timestamps, preview-boundary actions, timeline seeking, and thumbnails.
- Fullscreen landscape preview with a single compact control row below the video (never over the picture).
- Fullscreen settings for control-row height, auto-hide delay, and which controls appear.
- YouTube preview and section download quality ceiling choices: 720p, 1080p, 1440p, and 2160p. AF requests the best available format up to the selected ceiling; actual formats and bitrate depend on YouTube's response.
- YouTube section download through yt-dlp + FFmpeg, with progress and cancellation.
- Export selected local-video range to Movies/AF, audio option, output name, progress and cancellation.

## YouTube quality behavior

The selected resolution is a maximum-height cap, not a guarantee that YouTube offers that resolution for the chosen video. The downloader chooses the best compatible format at or below the cap. The current UI does not yet display a live format-by-format bitrate table.

## Not included yet

Automated livestream waiting/recording, black-screen keep-awake mode, live bitrate/storage estimates, and the Shizuku unlock/launch automation are not part of this patch. Those need a dedicated foreground recording service and the exact existing Shizuku command/flow so AF can reuse the tested device-unlock sequence rather than guessing it.

## Build

GitHub Actions workflow: `.github/workflows/framecut.yml`

- Java 21
- Android SDK platform 35 / build-tools 35.0.0
- Gradle 8.9
- Android Gradle Plugin 8.7.3
- Media3 1.5.1
- The workflow downloads and SHA-256 verifies the pinned YTDLPDroid AAR and fetches third-party license texts before building.
- Release APK is signed with the permanent AF release key supplied through GitHub Actions repository secrets. Never commit the keystore or its passwords to this public repository.
- Release builds enable R8 and resource shrinking; debug-only Compose tooling is excluded from release dependencies.


### Stable release signing

AF release builds use the bundled `debug.keystore` in this project so every GitHub Actions build uses the same signing certificate without repository secrets. The `release` build type remains non-debuggable and uses code/resource shrinking. Keep this exact keystore for every AF update. Because the repository is public, anyone who can read it can extract this signing key; this mirrors the existing bundled-key workflow but is not suitable for a confidential production signing identity.
