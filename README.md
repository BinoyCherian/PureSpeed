# Pure Speed

**Pure Speed** is a lightweight, offline GPS speedometer for Android. It focuses on the essentials: a clear live speed display and simple trip statistics, without ads, accounts, analytics, or unnecessary permissions.

## Features

- Live GPS speed in **km/h** or **mph**
- Trip **maximum speed** and **average speed**
- Trip **distance**
- GPS accuracy indicator
- Start, pause, and reset trip controls
- Clean, dark interface with green accents

## Privacy

- Location access is used to calculate live speed and trip statistics.
- The app does not declare the Internet permission.
- Location data is not uploaded or transmitted.
- No advertising, analytics, tracking SDKs, or user accounts.

The app needs location permission while you use GPS features. For reliable readings, use it outdoors with a clear view of the sky. GPS speed and accuracy can vary with reception and device conditions.

## Build the APK with GitHub Actions

You can build a test APK directly from this repository—Android Studio is not required.

1. Open the repository's [Actions page](https://github.com/BinoyCherian/PureSpeed/actions).
2. Select **Build Pure Speed APK**.
3. Choose **Run workflow**, select the `main` branch, and start the workflow.
4. Wait for the run to complete successfully.
5. Open the completed run and download the **PureSpeed-debug-apk** artifact.
6. Extract the downloaded ZIP. The APK is `app-debug.apk`.

### Install on your Android phone

1. Transfer or download `app-debug.apk` to your phone.
2. Open the APK and, if prompted, allow your file manager or browser to install unknown apps.
3. Complete installation and grant location permission when prompted.

This workflow produces a **debug APK for personal testing** and an **unsigned release Android App Bundle (AAB)**. The AAB is a build check, not ready to upload as-is: configure a private upload key / signing in your release process and use Play App Signing.

## Google Play preparation

New apps and app updates submitted to Google Play from 31 August 2026 must target API 36 or higher. Pure Speed now targets API 36 while retaining API 26 as its minimum. Before publishing, complete Play Console app content, Data safety, privacy policy and store listing declarations, and create a properly signed release bundle. Test GPS behaviour and layouts on real devices across supported Android versions; CI compilation is not a substitute for device testing.

## Automated tests

The `testDebugUnitTest` task runs local JVM tests for speed-unit conversion, GPS segment acceptance/rejection (including invalid values and boundary conditions), and average-speed calculations. GitHub Actions runs these tests before building the APK and release AAB.

Android instrumentation tests run on an Android 16 (API 36) emulator in GitHub Actions. The UI-test job runs independently from APK/AAB packaging, so a UI-test failure is visible without preventing the debug APK and release bundle from being produced. Android 17 (API 37) is currently in the preview channel; validate it separately when a stable emulator image is available. They exercise the real Compose screen, unit switching, reset, debug-log navigation and Activity recreation. The JVM suite covers calculation and input-validation edge cases. The tests do not yet automate the system permission dialog or inject mock GPS provider callbacks; GPS reception, permission denial on different Android releases, and accuracy still require physical-device testing.

## Build locally

Open the project in Android Studio, allow Gradle to sync, then select **Build > Build Bundle(s) / APK(s) > Build APK(s)**. The generated debug APK is normally located at:

```
app/build/outputs/apk/debug/app-debug.apk
```

## Project details

- Native Android app
- Kotlin and Jetpack Compose
- Minimum Android version: Android 8.0 (API 26)
- Target Android version: API 36 (Android 16)
- GPS location via Android location services

## Repository

[github.com/BinoyCherian/PureSpeed](https://github.com/BinoyCherian/PureSpeed)
