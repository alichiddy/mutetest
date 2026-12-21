# A L — saved-location bridge for Automate

**Application label:** A L  
**Package/application ID:** `a.l`

A L receives supported WhatsApp/Google Maps location shares and Android `geo:` intents, extracts coordinates, and stores unique locations in local history. Each saved location can be sent directly to an Automate flow, shared through Android's share chooser, or opened in a map app.

## Connect the saved-location Send button

1. Import `MOCK GPS V.1.00 - A L Payload.flo` into Automate.
2. Open that flow's **Flow beginning** block and copy its **Flow URI** from Current values.
3. In A L, tap the gear icon, paste that Flow URI, and save it.
4. Tap the **Send** arrow on any saved location card.

A L starts the configured flow using Automate's `com.llamalab.automate.intent.action.START_FLOW` broadcast. It sends the selected card's exact `latitude` and `longitude` values both as top-level extras and inside a payload Bundle. The flow reads those values from the Flow beginning block's Payload dictionary. The Send button therefore starts the flow with the location belonging to the card you pressed.

The A L-compatible MOCK GPS flow:
- Checks that the incoming payload contains latitude and longitude.
- Checks whether GPS is enabled.
- Sends a `high-accuracy` mock fix, then sends 300 GPS mock updates with a one-second delay per update (approximately five minutes).
- Does not ask you to enter coordinates, confirm them, or choose a duration.

The five-minute cycle ends after the 300 update passes. The Automate `Location mock` block sends mock location fixes; this flow does not include a separate provider-reset/restore-real-location action. The flow was generated and round-trip decoded against Automate 1.54.0, but its runtime behavior still needs verification on the phone.

The older `WhatsApp Location to Miqat - A L Payload.flo` is retained as a separate example flow and is not the flow to select for this MOCK GPS integration.

## History

Each recognized location is stored on the device. Coordinates within 8 metres of a saved location update that existing entry instead of creating a duplicate. You can rename it, favorite/unfavorite it, open it in an external map app, send it again to the selected flow, or share its text through Android's share chooser. A L excludes itself when resolving Open map and reports when no external map app is installed. The selected Flow URI can be changed at any time.

Coordinate patterns include `geo:lat,lon`, common Google Maps `q=`, `query=`, `ll=`, and `center=` parameters, and `@lat,lon` map URLs. When a shared link does not expose coordinates directly, A L attempts to resolve its HTTP redirect and inspect the resulting map URL/page. Not every short-link format is guaranteed to reveal coordinates.

## Signing

This source includes a permanent keystore at `app/a-l-release.jks` and `signing.properties`. Only the **release** APK is built; it is signed with this same key and uses R8 code shrinking and Android resource shrinking. Keep the keystore and properties together unchanged for future builds. Losing/replacing this key prevents updates to the installed `a.l` app.

This repository is public, and the user explicitly authorized publishing the keystore and signing properties here. Anyone with repository access can retrieve the key and sign an APK as `a.l`; do not reuse it for another app.

Alias: `alrelease`

## Build

GitHub Actions runs `clean assembleRelease` only, verifies the APK signature and application ID, and uploads the release APK and source ZIP artifacts.

Release workflow note: this source builds the signed release variant only; it does not produce a debug APK.

The release workflow uses the Android SDK command-line tools installed on the GitHub runner and resolves `sdkmanager` from its SDK directory.
