# ELMOBDScanner

See [experimental Hyundai diagnostics](docs/HYUNDAI.md) for Alpha 11. **Compare Hyundai and standard OBD** is enabled by default on the matching Eon. Switch it off for the original live polling schedule. Export the session ZIP for paired readings and a byte table. Choose **Run all diagnostics** while parked, then export the **hyundai-All** session as one diagnostic ZIP containing a CSV and text report. Use the filtered ZIP to omit dedicated VIN, serial and tester requests.

Phase 1G adds parked diagnostic snapshots and optional GPS and motion logs to the adaptive Mode 01 recorder. The app stays offline.

## Drive capture

1. While parked, connect and discover with ignition on. Tap **Before drive** and wait for **Snapshot saved**. This requests adapter information, VIN and other supported Mode 09 identification, plus the diagnostic checks below.
2. Switch on **GPS route and speed**, grant precise location while using the app and enable phone location. Leave **Accelerometer and gyro** on. Select **Fuel analysis** and tap **Start live recording**. Check for a GPS fix outdoors and the available sensors before moving. GPS is optional and defaults off on launch.
3. Keep the mounted app visible. Do not operate the phone while driving. Leaving the app or losing Bluetooth ends the session. While parked at the destination, **Stop and save**, then tap **After drive** with ignition still on.
4. Export after both snapshots. Select the drive recording in **Saved recordings** and tap **Export session ZIP** for OBD and matching phone CSVs. Select the separate **before** and **after** files and export each as CSV. The file picker disconnects Bluetooth. Treat routes and VIN as private.

Both snapshots request stored (03), pending (07) and permanent (0A) codes, supported freeze-frame 0 data (02), and advertised CAN monitor results (06). Monitor IDs, scale IDs and raw hexadecimal value/limit words require ECU-specific interpretation. No response does not imply a passing test. Unsupported services, incomplete messages and adapter errors retain their raw replies. If a timeout ends a snapshot, reconnect and rediscover. Live recording does not require a successful snapshot.

Use phone **elapsed_ms** with OBD **response_elapsed_ms** on the same boot clock. Motion targets 100 Hz per available sensor in device axes (acceleration including gravity in m/s² and angular velocity in rad/s). GPS requests 1 Hz with coordinates, speed in km/h, bearing, altitude and accuracy fields where available. Missing values are blank. Check actual sample intervals before analysis. No phone battery or temperature is logged.

## Build a debug APK

Use JDK 17 or 21, Android SDK Platform 35 and Build Tools 34.0.0. Set `ANDROID_HOME` to your SDK directory or put `sdk.dir` in the untracked `local.properties`. The first build downloads Gradle and dependencies.

From the repository root run `./gradlew :app:assembleDebug` (Windows users can use `gradlew.bat`). The debug-signed APK is at `app/build/outputs/apk/debug/app-debug.apk`. Minimum Android version is 8.0 (API 26).

## Check on the Realme

1. Transfer the APK to the phone and open it in Files. If prompted, temporarily allow installation from that source.
2. While parked, power the DETACHI and close other scanner apps on both phones. Pair the adapter in the Realme Bluetooth settings. The engine can remain off.
3. Open Phase 1G and allow Nearby devices. If denied, use App settings to enable that permission. Select the paired scanner by name and address suffix, then tap **Connect and identify**.
4. Record the last ATI reply or the exact error. The reported version alone cannot establish command support. Disconnect and reconnect once. Leaving the app stops this foreground-only session.
5. If pairing succeeds but connection fails, check for another connected phone and retry. BLE-only adapters cannot use this Classic SPP connection.

## Discover the ECU while parked

With the adapter connected, switch the ignition on and tap **Discover ECU and PIDs**. Keep the screen open during protocol search. The app initializes the adapter, reads the protocol and adapter voltage, then follows Mode 01 support bitmaps. It never clears codes. A listed PID is advertised support only.

Use **Export saved discovery report** to save a text file with the adapter label, protocol, support maps, commands, timings and raw replies. An empty scan preserves the last nonempty map. An existing Phase 1E report remains exportable. Run discovery again to refresh PID names. Hide identifiers before sharing.

## Choose an acquisition profile

After discovery, tap **Profile** and choose Driving, Fuel analysis, Electrical or Engine diagnostics. The selection persists between sessions. Stop recording to change it. The live list shows measurement age and valid command frequency averaged over the session. Static entries are marked as snapshots. A failed reading delays that command while others continue. A missing prompt ends the session.

CSV columns are unchanged. Filenames include the profile. Readiness and B1S1 trim appear as additional rows sharing their parent request timestamps. A trim byte of FF is unavailable. Count distinct transactions for throughput. Fuel analysis prioritizes inputs for later calculations.

## Benchmark sampling

Park outdoors with the parking brake applied and the engine idling. After discovery, tap **Benchmark sampling** and keep the app visible. The button requires advertised RPM support. A short probe checks RPM and speed (zero speed is valid), then tries other advertised sensors if speed fails. Without a second valid sensor only B03 runs.

| Stage | Window | Requests |
|---|---|---|
| B03 | 15 seconds | RPM only |
| B04 | 15 seconds | Alternate RPM and the second verified PID |

Each valid transaction counts once even if several ECUs reply. Divide valid counts by 15 for requests/s or per-sensor Hz. Latency statistics cover valid requests, and max gap measures the longest interval between successive valid replies for that PID. Invalid replies count as failures. A request still in flight at the deadline can extend the wait but is excluded from rates. Timeouts end the run to avoid misaligned replies.

Benchmarks use their own fixed sequence regardless of profile. Use B04 as a starting point for dashboard planning. Actual rates with more sensors will vary. The latest finished summary shows its filename. Export the matching **-benchmark.csv** under **Saved recordings**. The stage column distinguishes probe, B03, B04, late replies (suffix -late) and ordinary live samples. Interrupted runs can leave partial CSV files. Do not interpret partial windows as completed runs.

## Record and export

1. Once discovery finds recognized PIDs, tap **Start live recording**. The app cycles through those PIDs and ATRV. Keep the screen open and stay parked. Run the engine only outdoors in a well-ventilated area.
2. Check RPM, MAP, coolant and both voltage sources where available. Check that zero speed differs from missing speed.
3. Tap **Stop and save**. Wait for the last request to finish. Select a timestamped session under **Saved recordings** and tap **Export CSV**. The file picker disconnects Bluetooth. Private recordings remain available after restart. Export important files before clearing app data or uninstalling.
4. Open the UTF-8 CSV with a reader supporting quoted multiline fields. Import command and source as text to preserve leading zeros. Rows include UTC response time, request and response milliseconds since boot, latency, command, source, signal, value, unit, quality and raw response. Multiple replies share a transaction timestamp and raw response. Unknown source numbers indicate reply order only. Failed readings have blank values.

See the [field checklist](docs/EON_INTEGRATION.md#phase-1-field-checklist) and [roadmap](docs/SRS.md#part-xii--implementation-plan).
