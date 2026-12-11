# PhotoHunter

Android application for searching and viewing photos (no video results).

## Version 0.4.0

- Search providers: Wikimedia Commons, Openverse (falls back to Commons when access is denied), combined search.
- Google Images opens inside the app's WebView.
- 3-column photo grid, full-size preview, pinch-to-zoom (up to 6×), download to Pictures/PhotoHunter.
- Image loading retries the original image if the thumbnail cannot be displayed.
- Launcher icon included.

## Build

Open this project in Android Studio and run the `:app:assembleDebug` task.

Every push to `main` starts the GitHub Actions workflow. The debug APK is attached to the workflow run as an artifact and published as a GitHub Release.

Note: social networks such as Facebook and VK do not provide unrestricted public image search APIs. This app does not bypass logins, private profiles, or platform access controls.
