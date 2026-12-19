# ELMOBDScanner

Phase 1C keeps the Phase 1B Bluetooth Classic identity check separate from optional read-only ECU discovery. The Hyundai Eon and DETACHI labels describe the intended setup. The actual adapter reply appears separately.

## Build a debug APK

Use JDK 17 or 21, Android SDK Platform 35 and Build Tools 34.0.0. Set `ANDROID_HOME` to your SDK directory or put `sdk.dir` in the untracked `local.properties`. The first build downloads Gradle and dependencies.

From the repository root run `./gradlew :app:assembleDebug` (Windows users can use `gradlew.bat`). The debug-signed APK is at `app/build/outputs/apk/debug/app-debug.apk`. Minimum Android version is 8.0 (API 26).

## Check on the Realme

1. Transfer the APK to the phone and open it in Files. If prompted, temporarily allow installation from that source.
2. While parked, power the DETACHI and close other scanner apps on both phones. Pair the adapter in the Realme Bluetooth settings. The engine can remain off.
3. Open Phase 1C and allow Nearby devices. If denied, use App settings to enable that permission. Select the paired scanner by name and address suffix, then tap **Connect and identify**.
4. Record the last ATI reply or the exact error. The reported version alone cannot establish command support. Disconnect and reconnect once. Leaving the app stops this foreground-only session.
5. If pairing succeeds but connection fails, check for another connected phone and retry. BLE-only adapters cannot use this Classic SPP connection.

## Discover the ECU while parked

With the adapter connected, switch the ignition on and tap **Discover ECU and PIDs**. Keep the screen open during protocol search. The app initializes the adapter, reads the protocol and adapter voltage, then follows Mode 01 support bitmaps. It never clears codes. A listed PID is advertised support only. Live sensor validation comes later.

Check **Show raw replies** for timing and responses. The latest finished scan replaces the previous local record, including when the ECU gives no valid bitmap. **View last saved scan** works offline. Hide device identifiers before sharing results. Disconnect when finished.

See the [field checklist](docs/EON_INTEGRATION.md#phase-1-field-checklist) and [roadmap](docs/SRS.md#part-xii--implementation-plan).
