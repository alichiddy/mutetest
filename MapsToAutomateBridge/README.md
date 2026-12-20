# Maps to Automate Bridge

WhatsApp shared Google Maps link -> Maps to Automate -> Android share chooser -> Automate **Content shared** flow.

The bridge forwards the original shared text unchanged. Automate remains responsible for expanding the Maps URL, extracting coordinates, mocking GPS, and launching Miqat (`com.geospatialtechnology.visualqiblah`).

## Build
Built by the repository workflow `.github/workflows/maps-to-automate.yml`. It produces a debug APK as a GitHub Actions artifact.

## Use
1. Install the APK.
2. Start the Automate flow with a **Content shared** receiving block accepting `text/plain`.
3. In WhatsApp, share the Google Maps message/link and choose **Maps to Automate**.
4. Tap **Forward to Automate**, then choose the running Automate flow.

This helper does not itself mock location or launch Miqat.
