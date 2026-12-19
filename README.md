# ELMOBDScanner

Phase 1F adds adaptive polling, decoding for all 23 Mode 01 data requests advertised by the Eon, and offline discovery report export.

## Build a debug APK

Use JDK 17 or 21, Android SDK Platform 35 and Build Tools 34.0.0. Set `ANDROID_HOME` to your SDK directory or put `sdk.dir` in the untracked `local.properties`. The first build downloads Gradle and dependencies.

From the repository root run `./gradlew :app:assembleDebug` (Windows users can use `gradlew.bat`). The debug-signed APK is at `app/build/outputs/apk/debug/app-debug.apk`. Minimum Android version is 8.0 (API 26).

## Check on the Realme

1. Transfer the APK to the phone and open it in Files. If prompted, temporarily allow installation from that source.
2. While parked, power the DETACHI and close other scanner apps on both phones. Pair the adapter in the Realme Bluetooth settings. The engine can remain off.
3. Open Phase 1F and allow Nearby devices. If denied, use App settings to enable that permission. Select the paired scanner by name and address suffix, then tap **Connect and identify**.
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
