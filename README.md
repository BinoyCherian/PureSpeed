# PureSpeed

**PureSpeed** (15 languages) is a lightweight GPS speedometer and trip recorder for Android. It focuses on the essentials: a clear live speed display and simple trip statistics, without ads, accounts, analytics, or unnecessary permissions.

## Features

- Dark (default) or light appearance, switched under About
- Live GPS speed in **km/h** or **mph**
- Trip **maximum speed** and **average speed**
- Trip **distance**
- GPS accuracy indicator
- Route on a map (MapLibre, OpenFreeMap, OpenStreetMap data)
- Stop saves the trip, with a summary and the option to continue it; a trip left without movement for 30 minutes is saved automatically
- Past trips stored on the phone, with GPX export, export all as ZIP, and delete
- Optional recording with the screen off
- One Start / Stop button; portrait and landscape layouts
- Clean, dark interface with green accents

## Privacy

- Location access is used to calculate live speed and trip statistics on your device.
- Trips and routes are stored only on the phone and are never uploaded.
- The internet is used only to download the map; the map provider sees the IP address and map area requested.
- No advertising, analytics, tracking SDKs, or user accounts.
- Diagnostic logs are limited to 400 entries in memory and are only copied when you explicitly choose Copy Logs.

The app needs location permission while you use GPS features. For reliable readings, use it outdoors with a clear view of the sky. GPS speed and accuracy can vary with reception and device conditions.

## Build the APK with GitHub Actions

1. Open the repository's [Actions page](https://github.com/BinoyCherian/PureSpeed/actions).
2. Select **Build PureSpeed APK**.
3. Choose **Run workflow**, select the `main` branch, and start the workflow.
4. Wait for the run to complete successfully.
5. Open the completed run and download the **PureSpeed-debug-apk** artifact.
6. Extract the downloaded ZIP. The APK is `app-debug.apk`.

This workflow also builds a release Android App Bundle (AAB). Until release-signing secrets are configured, the AAB is explicitly labelled **unsigned** and is not ready for Play Console upload.

## Play release signing

The release build is ready to use a dedicated Play upload keystore supplied through GitHub Actions secrets. Never commit the keystore or put its passwords in source code.

Configure all four repository secrets together under **Settings → Secrets and variables → Actions**:

- `ANDROID_KEYSTORE_BASE64`: Base64-encoded upload keystore file.
- `ANDROID_KEYSTORE_PASSWORD`: keystore password.
- `ANDROID_KEY_ALIAS`: key alias.
- `ANDROID_KEY_PASSWORD`: key password.

When all four secrets are present, GitHub Actions signs the release AAB. If none are present, CI continues to build an unsigned AAB for verification. A partial set of signing secrets fails clearly rather than silently producing a misleading release.

For a new Google Play app, use Play App Signing and register the upload certificate with Play Console. Keep a secure offline backup of the upload keystore and its passwords. Do not reuse the debug signing key as the Play upload key.

## Privacy policy

The privacy policy is published in the [privacy-policies repository](https://github.com/BinoyCherian/privacy-policies/blob/main/purespeed/privacy-policy.md). Enter that public URL in Play Console. Review the policy and Play Console Data safety answers against the final app behaviour.

## Google Play preparation

PureSpeed targets API 37 and supports Android API 26 and later. Before publishing, complete Play Console app content, Data safety, privacy policy and store listing declarations, and upload a properly signed release bundle. Test GPS behaviour and layouts on real devices across supported Android versions; CI compilation is not a substitute for device testing.

## Automated tests

The `testDebugUnitTest` task runs local JVM tests for speed-unit conversion, GPS segment acceptance/rejection (including invalid values and boundary conditions), and average-speed calculations. GitHub Actions runs these tests before building the APK and release AAB.

Android instrumentation tests run on Android 14 to 17 (API 34 to 37) emulators in GitHub Actions. They exercise the real Compose screen, unit switching, reset, debug-log navigation and Activity recreation. The JVM suite covers calculation and input-validation edge cases. The tests do not automate the system permission dialog or inject mock GPS provider callbacks; GPS reception, permission denial on different Android releases, and accuracy still require physical-device testing.

## Project details

- Native Android app
- Kotlin and Jetpack Compose
- Minimum Android version: Android 8.0 (API 26)
- Target Android version: API 37 (Android 17)
- GPS location via Android location services

## Repository

[github.com/BinoyCherian/PureSpeed](https://github.com/BinoyCherian/PureSpeed)

## Documentation

See [docs](docs/README.md) for the Terms of Use and privacy policy.

## Licence

Copyright (c) 2026 Binoy Cherian. All rights reserved. See [LICENSE](LICENSE).
