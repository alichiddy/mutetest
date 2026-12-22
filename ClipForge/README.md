# ClipForge — lossless-first video and audio editor

A new Android application written from scratch. It is not based on the retired FrameCut source.

## Architecture map

- `app/src/main/java/com/alichiddy/clipforge/ui/` — screens and user interaction only.
- `.../media/MediaInfo.kt` — frame-rate, duration and track metadata.
- `.../export/StreamCopyExporter.kt` — direct MediaExtractor → MediaMuxer stream-copy pipeline.
- `.../export/ExportCoordinator.kt` — export routing and destination handling.
- `app/build.gradle` — package identity, release signing and size optimization.
- `.github/workflows/clipforge.yml` — build, validation, APK artifact and source ZIP publication.

## Non-negotiable export rules

1. Video cutting must not silently re-encode the video stream.
2. Audio replacement must copy the original video stream unchanged.
3. When volume is untouched, the audio replacement path must not apply gain, normalization, filters or unnecessary processing.
4. Volume processing is a separate, explicitly opted-in path.
5. The app must report when a requested cut cannot be performed exactly by stream copy. MP4 stream-copy cuts generally need a decodable keyframe boundary; arbitrary frame boundaries require a boundary-only re-encode or another codec-aware smart-cut implementation. The app must never claim frame accuracy when it has only performed a keyframe cut.
6. Audio codecs not supported by the MP4 muxer must be rejected or explicitly converted only in an opted-in compatibility path; never silently re-encode.

## Build and signing

- Release APK only; `debuggable false`.
- R8 and resource shrinking enabled.
- Uses the repository's existing persistent AF signing identity via the existing keystore. Credentials are supplied as GitHub Actions secrets, not embedded in source.
- GitHub Actions creates `sources/ClipForge.zip` and publishes it as an artifact alongside the signed APK.

Required repository Actions secrets:
- `CLIPFORGE_STORE_PASSWORD`
- `CLIPFORGE_KEY_PASSWORD`
- `CLIPFORGE_KEY_ALIAS` (optional; defaults to the existing `af-release` alias)

The release workflow verifies the APK signature and rejects debug-signed output.

## Current implementation scope

The initial project establishes the UI, media inspection, frame stepping, lossless stream-copy trim, and audio-track replacement as separate modules. Arbitrary non-keyframe exact cuts and opt-in volume DSP are deliberately isolated follow-up modules; they must not be represented as implemented until their export tests pass.
