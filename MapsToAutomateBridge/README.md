# A L — WhatsApp location bridge for Automate

**Application label:** A L  
**Package/application ID:** `a.l`

A L receives supported WhatsApp/Google Maps location shares and Android `geo:` intents, extracts coordinates, stores unique locations in local history, and can send a location payload directly to the selected Automate flow. Each saved location also has a Share action that opens Android's share chooser so Automate or another app can receive the original location text.

## Configure Automate once

1. Import `WhatsApp Location to Miqat - A L Payload.flo` into Automate.
2. Open that flow's **Flow beginning** block and copy its **Flow URI** from Current values.
3. Open A L, tap **Choose / change Automate flow**, and paste the Flow URI.
4. Open/share a supported location with A L. It will save the location and start the chosen flow.

The included payload flow was built from the original `WhatsApp Location to Miqat.flo`. It keeps both original `Location mock` blocks (GPS and network) and the original Hail launch intent. The Flow beginning block reads `sharedText`, `latitude`, and `longitude` from the incoming intent extras through its Payload dictionary.

A L sends an explicit broadcast to Automate's `StartServiceReceiver` using action `com.llamalab.automate.intent.action.START_FLOW`, the selected Flow URI, and payload extras. This is Automate's external flow-start mechanism.

## History

Each recognized location is stored on the device. Coordinates within 8 metres of a saved location update that existing entry instead of creating a duplicate. You can rename it, favorite/unfavorite it, open it in an external map app, send it again to the selected flow, or share its text through Android's share chooser. A L excludes itself when resolving Open map and reports when no external map app is installed. The selected Flow URI can be changed at any time.

Coordinate patterns include `geo:lat,lon`, common Google Maps `q=`, `query=`, `ll=`, and `center=` parameters, and `@lat,lon` map URLs. When a shared link does not expose coordinates directly, A L attempts to resolve its HTTP redirect and inspect the resulting map URL/page. Not every short-link format is guaranteed to reveal coordinates.

## Signing

This source includes a permanent keystore at `app/a-l-release.jks` and `signing.properties`. Only the **release** APK is built; it is signed with this same key and uses R8 code shrinking and Android resource shrinking. Keep the keystore and properties together unchanged for future builds. Losing/replacing this key prevents updates to the installed `a.l` app.

This repository is public, and the user explicitly authorized publishing the keystore and signing properties here. Anyone with repository access can retrieve the key and sign an APK as `a.l`; do not reuse it for another app.

Alias: `alrelease`

## Build

GitHub Actions runs `clean assembleRelease` only, verifies the APK signature and application ID, and uploads a single release APK artifact.

Release workflow note: this source builds the signed release variant only; it does not produce a debug APK.

The release workflow uses the Android SDK command-line tools installed on the GitHub runner and resolves `sdkmanager` from its SDK directory.
