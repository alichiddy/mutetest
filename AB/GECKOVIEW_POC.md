# A B GeckoView isolation proof-of-concept

This is a disposable engine test module. It does not replace the current A B app and does not change the main browser APK.

## What this proves

- GeckoView sessions can be created with the default shared context or a custom per-tab context ID.
- The POC stores a stable UUID for every tab independently of the selected Shared/Separate mode.
- Switching Shared/Separate changes only the context supplied to the newly created GeckoSession. The stable UUID is retained while Shared is active.
- Switching the Helper/VPN label does not recreate a session or change its context ID.
- The tab metadata and stable profile IDs are saved across Activity/process restarts.

Use Write Cookie in one tab, switch to another tab, then press Read Cookies. Tabs in Shared mode should see the same cookie jar. A Separate tab should not see that cookie. Repeat after force-stopping and reopening the POC to check persistence.

## Important limits

- This POC does not implement Helper or VPN routing. The route toggle is intentionally a metadata-only control so it can test that routing state is stored independently from storage context.
- It does not implement a WebExtension proxy handler, SOCKS UDP, DNS policy, WebRTC routing, or leak prevention.
- The test website is https://httpbin.org; network access is required.
- The module currently targets ARM64 because the target Vivo Y21 is ARM64. It is not a universal APK.
- A successful CI build proves compilation and unit tests only. Cookie separation, persistence, performance, and Android 12 behavior still require real-device testing.

## Engine dependency

The POC uses Mozilla's official GeckoView ARM64 artifact from https://maven.mozilla.org/maven2/, version 162.0.20261218144139 (MPL-2.0). The GeckoView contextId API documents that sessions with the same ID share cookie/localStorage data, distinct IDs partition it, and context data persists until explicitly cleared.

## Production gate

Do not migrate the main A B UI or publish this as a browser release until real-device storage tests pass and per-request routing has been independently proven for foreground requests, redirects, WebSockets, service workers/background requests, DNS, downloads, and WebRTC/UDP. Unknown or unclassified requests must fail closed rather than silently bypass the selected route.
