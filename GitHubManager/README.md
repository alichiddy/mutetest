A GM for Android

Native Android GitHub client. Features: encrypted fine-grained PAT storage; latest Actions run; auto refresh when opened; filtering and multi-select deletion of workflow runs; run/job/artifact inspection; artifact ZIP downloads and APK installation handoff with live byte progress, transfer-rate/ETA, and Downloads destination; latest A B downloads are matched against the newest successful A B workflow run and blocked if the published APK is stale or a newer build is still running; confirmation shows build number, commit, file size and publication time; repository file browsing with per-file size and direct download, plus multi-file deletion in the current folder; workflow dispatch/enable/disable; release listing.

Token permissions: Metadata read, Actions read/write, Contents read/write. Restrict the token to the target repository. The token is encrypted with Android Keystore AES-GCM and is not logged.

Build with JDK 17, Android SDK 35 and Gradle 8.9 using gradle clean test assembleRelease.

The permanent signing keystore and signing.properties are included in the source archive to preserve update compatibility. Keep them unchanged. This repository is public, so anyone who downloads the archive can sign APKs as this application. Do not reuse this key for another app. Android still requires user confirmation when installing an APK.

First-release limits: latest 100 workflow runs; multiple file deletion in the currently open directory only; no recursive folder deletion, release asset download, file editing/creation, advanced filters or complete job-log viewer yet.

Application ID: `a.gm`. Launcher and in-app name: `A GM`. Workflow timestamps are displayed in the device's local time zone and locale.


## GitHub link opening

A GM can receive GitHub HTTPS links and route repository Actions, individual workflow runs, workflows, releases, and repository folder links to the corresponding in-app screen. Because GitHub controls github.com, Android may require selecting A GM from the Open with chooser and setting it as the preferred app; verified automatic App Links require GitHub to host this app's domain-association file.
