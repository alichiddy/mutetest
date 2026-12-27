# A B Session Test — GeckoView storage isolation

This is a separate, signed ARM64 test app. It does not replace or modify the installed A B Browser 1.5. The production browser and its working VPN helper remain untouched.

## What this test is for

- Shared tabs use GeckoView's default storage context.
- Separate tabs use their own stable context ID.
- Cookies and localStorage should be isolated between different Separate tabs and from Shared tabs.
- Returning from Shared to Separate reuses the same saved context ID.
- Context storage should survive force-stop and relaunch.
- The route label is stored independently from session mode. The route toggle in this test app is metadata-only; this app does not connect to the A B VPN helper or route network traffic.

## Test procedure on the Vivo

1. Open A B Session Test. The first tab is Shared.
2. Tap **Write Cookie**. It sets a tab-specific cookie on httpbin.org.
3. Create another Shared tab and tap **Read Cookies**. It should see the cookie written by the first Shared tab.
4. Create a Separate tab and tap **Read Cookies**. It should not see the Shared cookie.
5. In that Separate tab, tap **Write Cookie**. Create a second Separate tab and tap **Read Cookies**. It should not see the first Separate tab's cookie.
6. In the first Separate tab, switch to Shared, read cookies, then switch back to Separate and read again. Its original Separate cookie should return.
7. Force-stop A B Session Test, reopen it, and read cookies again in each tab. The Separate context should still be isolated and persistent.

The cookie test uses https://httpbin.org and requires internet access. If that service is unavailable, the test result is inconclusive rather than a failure of session isolation.

## Engine and compatibility

- GeckoView ARM64 `162.0.20261218144139`.
- Android 8.0+ minimum; intended device test target includes Android 12.
- API 37 compile SDK / AGP 9.1.1 / Gradle 9.3.1.
- Signed release APK uses the same signing certificate as A B Browser so it can be installed alongside it under a separate application ID.

## Important limits

This is an engine/storage validation app, not the next production browser release. It does not implement the A B browser's address bar, history UI, downloads, PWA install, immersive reading controls, or VPN/helper routing. Do not uninstall A B Browser 1.5 to install this test app.

A passing CI build proves compilation and unit tests only. Cookie isolation, persistence, performance, memory use, and Android 12 rendering need real-device testing before any migration into the main browser.
