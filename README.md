# Pure Speed

Minimal, offline Android GPS speedometer. No ads, analytics, tracking SDK, internet permission, or account.

## Features
- Large live GPS speed readout (KM/H / MPH)
- Trip max and average speed
- Trip distance
- GPS accuracy indicator
- Reset trip / pause GPS
- Minimal dark dashboard UI

## Build
Open this folder in Android Studio (Hedgehog or newer), let Gradle sync, then Build > Build APK(s).

A local Android SDK/Gradle installation is required. This project was generated in an environment without Android SDK or Gradle, so an APK could not be compiled or device-tested here.

## Privacy
Location permission is used for live speed and trip metrics only. No Internet permission is declared. Location data is not stored or transmitted.

## Build an APK in GitHub Actions (no Android Studio needed)
1. Create a new GitHub repository and upload the contents of this `PureSpeed` folder.
2. Open the repository's **Actions** tab and select **Build Pure Speed APK**.
3. Choose **Run workflow** (or push to `main`/`master`) and wait for the build to finish.
4. Open the completed workflow run. Under **Artifacts**, download `PureSpeed-debug-apk`.
5. Extract the ZIP and install `app-debug.apk` on your Android phone. Android may ask you to allow installation from the app you used to open the APK.

The workflow builds a debug APK for testing. It is not a Play Store release build.
