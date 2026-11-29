# AF third-party notices

AF includes the following third-party components:

- **youtubedl-android 0.18.1** and its FFmpeg module — GPL-3.0.
  Source: https://github.com/yausername/youtubedl-android
- **YTDLPDroid 1.0.0** — MIT.
  Source: https://github.com/HLahwani/yt-dlp-android
- YTDLPDroid embeds **QuickJS**, also distributed under the MIT License.

The GitHub Actions workflow downloads the pinned YTDLPDroid AAR and verifies its SHA-256 before building. It also embeds the corresponding GPL-3.0 and MIT license texts in the APK assets.

AF's full downloader integration is distributed under GPL-3.0. The project source is available in this public repository.
