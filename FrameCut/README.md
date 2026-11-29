# FrameCut — first build

A standalone Android video trimmer focused on precise frame navigation.

## Included in v1

- Local video picker using Android's document picker (no broad storage permission).
- Video preview with playback controls.
- Previous/next frame and ±10-frame navigation.
- Jump directly to a displayed frame number.
- ±1-second navigation and timeline seeking.
- Source frame-rate estimate and frame counter.
- Ten timeline thumbnails that jump to their timestamps.
- Start/end time fields in `HH:MM:SS.mmm` format.
- Set start/end from the current preview position and jump back to either boundary.
- One-tap preset for the requested 08:20–09:42 test range.
- Export the selected range to `Movies/FrameCut/` as MP4.
- Keep/remove original audio option, output filename, export progress and cancel.
- Direct HTTP(S) video-file URL input where supported by Media3.

## Important source limitation

A YouTube watch URL is a web page, not a direct video file. This first build deliberately does not scrape YouTube or bypass its delivery/DRM restrictions. To test the supplied 08:20–09:42 section, import a video file that you own or are authorized to edit. Set Start to `00:08:20.000` and End to `00:09:42.000`, then export.

## Frame precision notes

Frame stepping uses the source frame-rate metadata when available and falls back to 30 fps. Media3 ExoPlayer is configured for exact timestamp seeking, and Media3 Transformer performs the trim/export. Variable-frame-rate videos can have non-uniform frame timestamps, so the displayed frame number is an estimate for VFR sources. This is an initial functional build, not a claim of frame-index-perfect VFR decoding.

## Build

GitHub Actions workflow: `.github/workflows/framecut.yml`

- Java 21
- Android SDK platform 35 / build-tools 35.0.0
- Gradle 8.9
- Android Gradle Plugin 8.7.3
- Media3 1.5.1
- Release APK is signed with the runner's standard debug key for easy sideload testing.

Extract this ZIP into the root of a GitHub repository, preserving the `FrameCut/` and `.github/` folders, then run **Actions → Build FrameCut → Run workflow**. The APK is also uploaded as an Actions artifact and published to the `framecut` GitHub Release.
