# A B Browser ad-blocking implementation

## Current implementation

- Native ABP-compatible network-rule matching, built from the pinned C++ source in this project.
- EasyList and EasyPrivacy are installed on first use.
- Subscriptions are stored locally, downloaded on a background executor, and refreshed when missing or older than seven days.
- Users can add HTTP/HTTPS filter URLs, update, enable/disable, rename, and remove subscriptions.
- Standard element-hiding selectors and CSS rules are applied to pages.
- First-party request context is tracked per WebView, so isolated tabs do not borrow another tab's current URL.\n- A per-site Website settings switch disables both subscription and manually marked ad blocking for that host.
- The global subscription-filter switch does not disable manually marked rules.

## Reference comparison\n\nThe Via 7.7.0 APK bundles a separate `simple.txt` containing 3,144 active rules. A B does not redistribute that bundled asset; its first-run defaults are EasyList and EasyPrivacy, and its preset catalog reproduces the downloadable list choices observed in Via. The exact default-rule set is therefore not yet rule-for-rule identical. The reference's preset catalog did not expose a Persian-specific list; users can add other HTTP/HTTPS filter URLs manually.\n\n## Known limitations

This is not yet complete Via 7.7.0 filter-engine parity. The current integration does not execute AdGuard/uBlock scriptlets or extended-CSS selectors. The native engine exposes those results, but no compatible injection runtime is included. Such rules must not be reported as supported until the injection code and licensing are verified.

Filter subscriptions require network access to download. If a download fails, the last successfully stored list is retained; the subscription screen shows the update error. No filter rule is silently represented as active when its list has not downloaded.
