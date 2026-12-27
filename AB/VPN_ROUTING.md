# A B tab VPN routing

## Current implementation: best-effort domain-based routing

AndroidX WebView's proxy override is shared by every WebView in the A B app process. It cannot assign a different proxy to each tab independently.

A B therefore uses a separate companion app, **A B VPN Helper** (package a.br.helper), with a loopback SOCKS5 TCP proxy. The helper must be excluded from the user's VPN app's per-app VPN list, while A B (a.br) remains included.

Each tab stores its own VPN setting:
- **VPN**: the tab is treated as VPN-routed.
- **LOCAL**: known, non-conflicting hostnames may use the helper.

The routing policy is conservative for traffic A B can observe:
1. Only hostnames learned from Local tabs are eligible for the helper.
2. Any hostname learned from any VPN tab always wins and stays on the VPN, even when a Local tab uses the same hostname.
3. Claude and Anthropic hostnames are seeded as VPN-only.
4. Unknown hostnames stay on the VPN until learned. The first request to a newly discovered hostname may therefore use the VPN; later requests can use the helper after the allow-list is updated.
5. If the helper is missing, unavailable, outdated, or still routed through the VPN, A B does not enable the proxy. The tab remains on the normal VPN route.
6. If the VPN is not active for A B, all tabs use the normal device network; there is no separate route to select.

**Important limitation:** this is not leak-proof and must not be treated as a security boundary. Android WebView does not expose complete per-tab attribution for every background, service-worker, or otherwise unobserved request. A VPN tab could use a hostname already allowed for a Local tab without that request being attributed to the VPN tab. The policy catches observed shared-host conflicts, but it cannot prove that every request from every tab is isolated. For strict privacy, keep VPN ON for every tab until true per-tab isolation is available.

The helper APK is built and signed with the same permanent A B release key as the browser. Install it, open it once, exclude package a.br.helper in the VPN app, and keep a.br included.

## Known limitations

This is **not true per-tab network isolation**. Two tabs using the same hostname cannot be sent through different networks. The VPN-priority rule intentionally sends that shared hostname through the VPN when the overlap has been observed.

The helper is a SOCKS5 TCP CONNECT proxy. It does not provide generic UDP routing. Requests not observed by WebViewClient.shouldInterceptRequest are not learned; if their hostname is not already in the Local allow-list, they remain on the default VPN route. If the hostname is already in that allow-list, the global proxy can still apply, regardless of which tab initiated the request.

## Future goal: true per-tab isolation

Keep true per-tab isolation as a separate engineering objective rather than describing the current domain policy as if it achieved it.

A viable future design must provide an independent network-routing context per tab or per isolated browser instance, and must explicitly handle:
- ordinary HTTP(S), redirects, POST bodies, WebSockets, UDP/WebRTC, DNS, and service-worker traffic;
- tab switching and simultaneous background activity;
- cookies, local storage, IndexedDB, cache, service workers, and PWA state;
- login continuity and safe transfer or separation of site data;
- lifecycle, process death, VPN changes, and fail-closed behavior.

Separate WebView processes can have separate process-level proxy settings, but they also require separate WebView data directories and do not provide a simple way to embed a remote-process WebView into the existing single-Activity tab strip. A future implementation must test the storage and UX trade-offs rather than silently sacrificing session continuity.
