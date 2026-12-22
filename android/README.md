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

The bundled `app/src/main/assets/data.json` is copied from Sherlock's upstream site manifest at the time of this release. Refreshing site definitions from the app is not yet available; update the asset from the upstream project and review the manifest before distributing a new build.

## Current scope

This initial Android phase includes the native search dashboard, bulk username input, bounded parallel probes, local history, cancellation, filters, settings, browser links, SAF report export, and JVM/emulator UI tests. Site-definition self-updates and detailed per-site response views remain follow-up work. A signed release APK is produced only when the repository owner supplies signing secrets. Some manifest targets may reject automated requests, rate-limit, or change detection behavior at any time.

## Attribution and license

Sherlock Android is distributed under the MIT License. Sherlock's original MIT notice is included as `app/src/main/assets/sherlock-LICENSE`; site definitions and search behavior are derived from [sherlock-project/sherlock](https://github.com/sherlock-project/sherlock). The bundled database retains upstream site names, public URLs, and detection metadata.
