# A B GeckoView isolation proof-of-concept

This is a disposable engine test app in the separate AB-GeckoPOC project. It does not replace the current A B app or change its build toolchain.

## What it tests

- GeckoView sessions use the default shared context or a custom per-tab context ID.
- Every tab keeps a stable UUID independently of the selected Shared/Separate mode.
- Switching Shared/Separate changes only the context supplied to a newly created GeckoSession. The stable UUID remains saved while Shared is active.
- Switching the Helper/VPN label does not recreate a session or change its context ID.
- Tab metadata and stable profile IDs are saved across Activity/process restarts.

Use Write Cookie in one tab, switch to another tab, then press Read Cookies. Tabs in Shared mode should see the same cookie jar. A Separate tab should not see that cookie. Repeat after force-stopping and reopening the POC to check persistence.

## Important limits

- This POC does not implement Helper or VPN routing. The route toggle is intentionally metadata-only so storage and routing state can be checked as independent dimensions.
- It does not implement a WebExtension proxy handler, SOCKS UDP, DNS policy, WebRTC routing, or leak prevention.
- The test website is https://httpbin.org; network access is required.
- The app targets ARM64 because the target Vivo Y21 is ARM64. It is not a universal APK.
- CI success proves compilation and unit tests only. Cookie separation, persistence, performance, and Android 12 behavior still require real-device testing.

## Engine dependency

The POC uses Mozilla's official GeckoView ARM64 artifact version 162.0.20261218144139 from https://maven.mozilla.org/maven2/ (MPL-2.0). This GeckoView artifact requires Android SDK Platform 37.0 (compileSdk API 37, minor API 0) and AGP 9.1.1 or newer, so the POC has an independent Gradle project and does not change the existing A B build configuration.

GeckoView documents that sessions with the same context ID share cookies and localStorage, distinct IDs partition them, and context data persists until explicitly cleared.

## Production gate

Do not migrate the main A B UI or publish this as a browser release until real-device storage tests pass and per-request routing has been independently proven for foreground requests, redirects, WebSockets, service workers/background requests, DNS, downloads, and WebRTC/UDP. Unknown or unclassified requests must fail closed rather than silently bypass the selected route.
