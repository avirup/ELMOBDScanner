# Hyundai Eon field findings through Alpha 26

> **Archived.** Kept for history. Start with the [current documents](README.md).

See the [22 December block map and polling decisions](EON_BLOCKS_AND_POLLING.md) for multi-drive evidence, road timings and retirement recommendations.

**Evidence through 21 December 2026** · 2012 Eon D-Lite+ BS IV, 814 cc MPI petrol, five-speed manual. Results apply to this ECU, adapter and phone combination.

**The most useful polling result was 80 complete three-PID replies in 80 attempts.** Grouping RPM, speed and MAP delivered about 14.8 readings per second in total, or 4.9 updates per second for each signal. Both six-PID attempts timed out. The expanded engine survey found no additional nonblank blocks among 258 new requests.

## Evidence and scope

The Realme 8s 5G (Android 13, Realme UI 4.0) connected over Bluetooth Classic SPP to a DETACHI Mini reporting ELM327 v2.1. The version string alone cannot establish firmware authenticity. The adapter remains powered with the key removed, so an open connection cannot establish that the engine is running.

| Evidence | What it establishes |
|---|---|
| 17–19 December baseline, discovery and road logging | Operating ranges, supported PID maps and transport. See [integration notes](EON_INTEGRATION.md). |
| 20 December idle, accessory, RPM and road tests | Reference comparisons, changing proprietary bytes and fuel hypotheses. See the [parameter catalogue](EON_PARAMETER_CATALOGUE.md) for byte offsets, sample sizes and confidence ranks. |
| 21 December, 03:36 and 03:38 UTC, exports `7.csv` and `6.csv` | Two interrupted polling runs. Each completed the two- and three-PID trials before the first six-PID attempt. |
| 21 December, 03:41 UTC, export `5.zip` | Completed benchmark and survey in about 7 min 28 s. This run omitted grouped trials. The scheduling comparisons used individual requests. |

The export names identify private source files. Raw logs can contain identifiers and location history. The figures below use observations from the files, independent of which APK produced them.

## ECU and standard diagnostics

The adapter selected `A6` (ISO 15765-4 CAN, 11-bit, 500 kbit/s). Functional requests use `7DF`. The engine controller receives physical requests at `7E0` and replies at `7E8`. Calibration `GSHA-CI48FS04500` identifies the tested configuration. These observations do not establish an exact manufacturer diagnostic protocol or session catalogue.

The engine answered **26 of 101** Mode 01 requests from `0100` through `0164`. Three were support maps. The remaining 23 matched the original discovery. The other 75 returned NO DATA.

| Support map and mask | Advertised Mode 01 PID suffixes in hex |
|---|---|
| `0100 BC3EB013` | 01 MIL and DTC count, 03 fuel system, 04 calculated load, 05 coolant, 06 bank 1 short-term trim, 0B MAP, 0C RPM, 0D speed, 0E timing advance, 0F intake temperature, 11 throttle, 13 oxygen sensor locations, 14 upstream oxygen, 1C OBD standard, 1F runtime |
| `0120 8005A001` | 21 distance with MIL on, 2E commanded purge, 30 warm-ups since clear, 31 distance since clear, 33 barometric pressure |
| `0140 68000000` | 42 module voltage, 43 absolute load, 45 relative throttle |

A valid response can be a status, counter or fixed value. No standard MAF (`0110`), direct fuel rate (`015E`) or bank 1 long-term trim (`0107`) was obtained.

The latest scan showed MIL off, zero stored codes and zero pending codes. Permanent codes returned NO DATA, so their status is unknown. The ECU reported complete component, oxygen sensor and oxygen heater readiness. An empty fault list cannot rule out mechanical or electrical problems.

## Extended survey

The app counted **63 data-bearing replies in 598 diagnostic requests**. These include repetitions, experimental fields and raw values. The 258 extra reads are included in that total. They yielded 214 negative responses with code `0x12` and 44 with `0x11`.

| Engine coverage, counting each identifier once | Result |
|---|---|
| All 256 local IDs, `2100–21FF` | Eight nonblank, two blank and 246 rejected with `0x12` |
| 104 distinct service `22` IDs, including all `22E000–22E03F` | All rejected with `0x11` |
| Other targets | No usable replies from the tested cluster, body, climate, steering or brake module requests |

Here `0x12` indicates rejection of the requested local operation and `0x11` indicates an unsupported service in the tested context. A negative reply confirms communication. NO DATA, a blank payload and an adapter timeout have different meanings. An unanswered module may be absent, wired differently or inaccessible through the tested route.

### What the eight blocks tell us

Byte positions start at zero after removing the service and identifier. A confirmed payload does not validate every interpretation.

| Block | Evidence and confidence |
|---|---|
| `2101` | Strong agreement with standard RPM, MAP, throttle, coolant and intake temperature. Earlier median absolute differences included 8.38 rpm and 1 kPa. Idle target and supply voltage remain candidates. |
| `2102` | Bytes 13–14 track load closely. Three little-endian words at 22–23, 24–25 and 26–27 agreed in 277 earlier samples. Injection duration and overrun fuel cut are plausible. Their units and cylinder meaning remain unverified. |
| `2103`, `2104` | Changing bytes and flags. Accessory demand, operating state and gear-related interpretations need time-aligned independent observations. |
| `2110`, `2111`, `2112` | Changing fields suitable for comparison against warm-up, steady load and RPM transitions. No verified engineering units. |
| `2114` | Nonblank but previously invariant. Retain a snapshot pending evidence of change. |

The two blank blocks were `2105` and `2113`. The reduced schedules retired them and `2114` after their initial probes. This decision applies to the observed payloads on this configuration.

### Remaining diagnostic uncertainty

The sweep covers the full local-ID range in the current session. It leaves other service 22 identifiers, documented extended or supplier sessions and periodic transmission unverified. There is no evidence here that this ECU supports any particular alternative session. Hyundai GDS data definitions matching the calibration would help distinguish genuine signals from correlations. No programming, security access or actuator operation is needed for this analysis.

Priority unknowns include injector scaling, fuel cut, AC request versus compressor engagement, fan command, charging load, clutch state and factory shift guidance. A shift indicator on the cluster does not establish that a diagnostic gear signal exists. Lifetime counters, individual misfires and knock data also remain unconfirmed.

## Polling measurements

Rates below count valid PID values per elapsed second from the first request to the last response in each stage. Rows sharing a request timestamp represent one transaction. The two runs were parked and speed remained zero. Moving-speed accuracy and mixed driving throughput remain untested for these groups.

| Request or trial | 7.csv readings/s | 6.csv readings/s | Complete requests across both |
|---|---:|---:|---:|
| Individual requests in rotation | 5.72 | 6.01 | 95/95 |
| RPM + speed, `010C0D` | 11.34 | 11.00 | 90/90 |
| Same pair with response count, `010C0D1` | 10.86 | 11.51 | 91/91 |
| RPM + speed + MAP, `010C0D0B` | 14.71 | 14.85 | 80/80 |
| Add throttle, coolant and IAT, `010C0D0B11050F` | 0 | 0 | 0/2 |

The triple delivered about 2.52 times the individual rotation's aggregate throughput. Both six-PID requests timed out after 10,001 ms without a usable reply. The logs cannot isolate the failing component. Alpha 26 isolates this trial from standard tests. Four- and five-PID groups remain untested.

### Scheduling trade-offs

Each trial ran for about 70 seconds. The benchmark counts successful proprietary blocks as requests and excludes them from standard PID throughput. Stationary checks consume time without earning throughput credit.

| Metric | Weighted baseline | Reduced background | Age and latency |
|---|---:|---:|---:|
| Valid requests/s | 5.24 | 5.34 | 5.58 |
| Standard PID values/s | 4.24 | 4.34 | 4.84 |
| RPM Hz | 1.21 | 1.27 | 1.23 |
| Speed Hz | 0.66 | 0.70 | 0.91 |
| MAP Hz | 1.20 | 1.26 | 0.90 |
| Throttle Hz | 0.27 | 0.29 | 0.44 |
| 2102 Hz | 0.34 | 0.36 | 0.19 |
| 2104 Hz | 0.36 | 0.36 | 0.14 |
| Longest speed gap, seconds | 2.664 | 2.390 | 1.627 |

The age-based schedule raised standard throughput by 14% and shortened speed gaps, but sampled MAP and the injection candidate less often. Reduced background polling preserved those fuel inputs better. The grouping and scheduling gains cannot be multiplied without a combined trial.

Standalone blocks reached 3.58 Hz for `2101`, 3.50 Hz for `2102` and 4.29 Hz for `2110`. Standard RPM reached 6.35 Hz, compared with 5.99 Hz with an expected response count and 6.24 Hz with physical addressing. Adaptive modes 1 and 2 achieved 6.23 and 6.08 Hz. Fixed 100, 60 and 40 ms waits achieved 6.00, 5.71 and 5.96 Hz. The 40 ms trial lost one of 49 requests. These short trials give no reason to shorten the defaults.

## Fuel, charging and road observations

- Warm idle previously measured about 865 rpm and 31 kPa MAP. Closed-loop operation was observed. These are comparison points, not factory limits.
- Speed-density estimates use RPM, MAP, intake temperature, displacement and assumed volumetric efficiency. The second model uses the candidate injection words, provisional 0.8192 ms/count scaling, injector flow and opening delay. Neither establishes actual fuel consumption. Compare integrated distance divided by integrated fuel over matching coverage against full-tank refills with the actual fuel blend. The reported 12 km/L remains an owner baseline.
- Earlier electrical-load observations ranged from 14.03 V during warm-up to 12.73 V at elevated RPM under load. During the latest survey, module voltage ranged from 12.612 to 12.725 V as coolant rose from 79 to 85 °C. After the reported headlight discharge and jump start, battery-terminal voltage and a load test would help assess restart reliability. ECU voltage alone cannot establish charging current, battery health or alternator failure.
- The congested drive included a reported clutch-release stall. The phone was loose on a seat, limiting vibration analysis. Later road observations included bridge climbs and a fifth-to-fourth downshift. Those observations alone cannot diagnose power loss or validate gear, hill gradient or shift recommendation fields.

For other cars, discover support per ECU and adapter. Preserve individual requests as the fallback. Validate complete replies and per-signal timing before adopting any group for driving. The benchmark results describe parked experiments, not a production sampling guarantee.
