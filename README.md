# ELMOBDScanner

Phase 1A is an offline installation build for the Hyundai Eon. The portrait screen shows the configured car and adapter, the phone model, Android version and installed app version. Bluetooth and live data start in later phases.

## Build a debug APK

Use JDK 17 or 21, Android SDK Platform 35 and Build Tools 34.0.0. Set `ANDROID_HOME` to your SDK directory or put `sdk.dir` in the untracked `local.properties`. The first build downloads Gradle and dependencies.

From the repository root run `./gradlew :app:assembleDebug` (Windows users can use `gradlew.bat`). The debug-signed APK is at `app/build/outputs/apk/debug/app-debug.apk`. Minimum Android version is 8.0 (API 26).

## Check on the Realme

1. Transfer the APK to the phone and open it in Files. If prompted, temporarily allow installation from that source.
2. With the phone offline, launch ELMOBDScanner. No car or adapter connection is needed.
3. Confirm the Hyundai Eon profile, Offline status, Android 13 / API 33 and Phase 1A version appear. Rotate the phone and confirm the scanner stays in portrait.

See the [field checklist](docs/EON_INTEGRATION.md#phase-1-field-checklist) and [roadmap](docs/SRS.md#part-xii--implementation-plan).
