# ClipForge — frame-indexed video editor

ClipForge is a new Android application written from scratch. It is independent of the retired FrameCut project.

## Architecture map

- `app/src/main/java/com/alichiddy/clipforge/MainActivity.kt` — screen composition, pickers and user interaction only.
- `app/src/main/java/com/alichiddy/clipforge/DebugReport.kt` — in-app rolling diagnostic buffer; the Copy debug report button copies its latest 200 lines.
- `media/MediaInfo.kt` — source dimensions, duration, rotation and nominal frame rate.
- `media/FrameIndex.kt` — scans actual presentation timestamps so frame selection is indexed by frames, including variable-frame-rate sources.
- `export/SmartTrimExporter.kt` — MP4 smart trim; rejects full-video transcode fallback, checks the exact exported frame count, and rejects an output larger than the original source.
- `export/StreamCopyExporter.kt` — direct compressed-packet copy and audio replacement muxing.
- `audio/PcmGainProcessor.kt` — opt-in PCM gain stage; never instantiated by the untouched-volume path.
- `audio/AudioGainTranscoder.kt` — separate audio-only processing path when the user explicitly changes volume.
- `app/build.gradle` — package identity, persistent release signing and R8/resource optimization.
- `.github/workflows/clipforge.yml` — signed release build, signature verification, source ZIP creation/commit, artifacts and GitHub release assets.

## Export guarantees and limits

### Video cutting
- The UI indexes actual video-frame timestamps and selects inclusive start/end frames.
- MP4 smart trim uses Media3 trim optimization: it attempts to process only the minimum boundary material and transmux the rest.
- A full-video re-encode fallback is rejected. A pure direct transmux is accepted based on the actual video conversion process even if Media3 reports a non-success optimization status; mixed transcode/transmux is accepted only when Media3 confirms trim optimization.
- The output is rejected if its frame count differs from the selected frame count.
- The output is rejected if it is larger than the original source file.
- Exact smart trim is currently restricted to MP4 inputs. Other containers are not silently re-encoded.

Some codecs require boundary processing for arbitrary non-keyframe cuts. Therefore, exact frame cuts may process a small boundary section; the remaining compressed video is copied. A strict promise of zero re-encoding for arbitrary frames is not technically possible for inter-frame codecs.

### Audio replacement
- At the default 100% setting, audio replacement uses direct packet copying. No volume processor, normalization, filters or audio re-encoding is invoked.
- The original video packets are copied directly into the output MP4.
- The optional volume control is disabled by default. Only when the user enables it and moves away from 100% is the replacement audio processed and re-encoded; the video stream remains direct-copy.
- The output file size can vary with the replacement audio's bitrate and duration. The original video stream is not re-encoded during audio replacement.

## Signing and release

- Release APK only; `debuggable false`.
- R8 and resource shrinking enabled.
- Uses the repository's existing persistent AF signing identity. The workflow copies the existing keystore into the project before building and uses the existing credentials, so updates keep the same signing identity.
- Workflow produces `sources/ClipForge.zip` and commits it to the repository after a successful signed build.
- The same source ZIP and signed APK are uploaded as GitHub Actions artifacts and attached to the `clipforge` GitHub release.

## Build

Open the repository's **Actions → Build ClipForge** workflow. A successful run publishes:
- `ClipForge.apk`
- `ClipForge-source.zip`
- `sources/ClipForge.zip` in the repository


## Diagnostics

The in-app **Copy debug report (last 200 lines)** button copies the latest 200 app-owned diagnostic lines, including indexing/export events, Media3 optimization and conversion-process results, and exception stack traces. This is an app diagnostic report, not unrestricted Android system logcat.
