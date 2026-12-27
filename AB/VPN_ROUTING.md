# A B tab VPN routing

## Current implementation: safe domain-based routing

AndroidX WebView's proxy override is shared by every WebView in the A B app process. It cannot assign a different proxy to each tab independently.

A B therefore uses a separate companion app, **A B VPN Helper** (package a.br.helper), with a loopback SOCKS5 TCP proxy. The helper must be excluded from the user's VPN app's per-app VPN list, while A B (a.br) remains included.

Each tab stores its own VPN setting:
- **VPN**: the tab is treated as VPN-routed.
- **LOCAL**: the tab's known, non-conflicting hostnames may use the helper.

The routing policy is deliberately fail-safe:
1. Only hostnames learned from Local tabs are eligible for the helper.
2. Any hostname learned from any VPN tab always wins and stays on the VPN, even when a Local tab uses the same hostname.
3. Claude and Anthropic hostnames are seeded as VPN-only.
4. Unknown hostnames stay on the VPN until learned. The first request to a newly discovered hostname may therefore use the VPN; later requests can use the helper after the allow-list is updated.
5. If the helper is missing, unavailable, outdated, or still routed through the VPN, A B does not enable the proxy. The tab remains on the normal VPN route.
6. If the VPN is not active for A B, all tabs use the normal device network; there is no separate route to select.

The helper APK is built and signed with the same permanent A B release key as the browser. Install it, open it once, exclude package a.br.helper in the VPN app, and keep a.br included.

## Known limitations

This is **not true per-tab network isolation**. Two tabs using the same hostname cannot be sent through different networks. The VPN-priority rule intentionally sends that shared hostname through the VPN for both tabs.

The helper is a SOCKS5 TCP CONNECT proxy. It does not provide generic UDP routing, and WebView requests that are not observed by WebViewClient.shouldInterceptRequest remain on the default VPN route. This is another reason unknown or unobserved traffic is never treated as safely bypassed.

## Future goal: true per-tab isolation

Keep true per-tab isolation as a separate engineering objective rather than describing the current domain policy as if it achieved it.

A viable future design must provide an independent network-routing context per tab or per isolated browser instance, and must explicitly handle:
- ordinary HTTP(S), redirects, POST bodies, WebSockets, UDP/WebRTC, DNS, and service-worker traffic;
- tab switching and simultaneous background activity;
- cookies, local storage, IndexedDB, cache, service workers, and PWA state;
- login continuity and safe transfer or separation of site data;
- lifecycle, process death, VPN changes, and fail-closed behavior.

Separate WebView processes can have separate process-level proxy settings, but they also require separate WebView data directories and do not provide a simple way to embed a remote-process WebView into the existing single-Activity tab strip. A future implementation must test the storage and UX trade-offs rather than silently sacrificing session continuity.
