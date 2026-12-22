# Sherlock Android

Native Kotlin and Jetpack Compose client for Sherlock's public username lookup. Searches run on-device, use the bundled Sherlock site manifest, and store investigation history only in the local Room database. No Sherlock service receives usernames or reports.

## Build and install

- Open `android/` in Android Studio (Android SDK 35 and JDK 17 required), wait for Gradle sync, then run the `app` configuration on a device running Android 10 or later.
- Or run `./gradlew :app:assembleDebug :app:testDebugUnitTest` from this directory. The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.
- GitHub Actions builds the debug APK, runs JVM and emulator UI tests on changes under `android/`, and uploads APKs and test reports as workflow artifacts.
- A signed release APK is built only when repository secrets `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`, and `ANDROID_KEYSTORE_PASSWORD` are configured. Never commit signing material.

## Use

Enter one username or paste multiple usernames separated by whitespace or commas (up to 50). Searches run as a network-constrained WorkManager job with adjustable timeout, request concurrency, and delay. Results and history stay local. Select TXT, CSV, JSON, or HTML to save a report through Android's document picker.

Only public profile endpoints are queried. The app does not log in, defeat CAPTCHAs, or bypass access controls. A username match does not establish that profiles belong to the same person. Website responses can change and false positives/negatives are possible; obey each site's terms and rate limits.

The bundled `app/src/main/assets/data.json` is a snapshot of Sherlock's supported site manifest. From **Settings → Update site definitions**, the app can download the official upstream manifest at `sherlock-project/sherlock`'s `master` branch. It validates the JSON, URLs, regular expressions, request methods, size, and site count before atomically replacing the on-device copy. The displayed version is a truncated SHA-256 digest; an invalid or unavailable update leaves the previous database intact.

## Current scope

The native client includes the manifest-driven search engine, parallel single/bulk investigations with a shared concurrency limit and request pacing, local Room history, cancellation, per-username progress, result filters, profile details, browser links, validated settings, site-definition updates, and TXT/CSV/JSON/HTML exports. Some public sites may rate-limit or block automated requests; these responses are reported as inconclusive rather than being presented as reliable matches. A signed release APK is built only when the repository owner supplies signing secrets.

## Attribution and license

Sherlock Android is distributed under the MIT License. Sherlock's original MIT notice is included as `app/src/main/assets/sherlock-LICENSE`; site definitions and search behavior are derived from [sherlock-project/sherlock](https://github.com/sherlock-project/sherlock). The bundled database retains upstream site names, public URLs, and detection metadata.
