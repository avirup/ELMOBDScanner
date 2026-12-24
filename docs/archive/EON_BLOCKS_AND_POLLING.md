# Hyundai Eon ECU blocks and polling decisions

> **Detailed reference, still in use.** The [current documents](README.md) win if they disagree with this one.

**Evidence through 22 December 2026 · Pre-refurbishment baseline**

Use grouped standard OBD for everyday driving. Keep seven changing Hyundai blocks available for research. Read `2114` once per connection and leave `2105` and `2113` out of routine polling. **Keep all ten in explicit full-capture tests** so later evidence can overturn those decisions. This document records observations and recommendations. It does not change the app, authorize dashboard fields or alter earlier recordings.

Applies to the October 2012 Eon D-Lite+ BS IV, 814 cc MPI petrol, five-speed manual, engine calibration `GSHA-CI48FS04500`, CVN `4169623C`. The Realme 8s 5G used Bluetooth Classic SPP and a DETACHI Mini reporting ELM327 v2.1. Protocol `A6` is automatic selection of 11-bit CAN at 500 kbit/s. Functional address `7DF`, engine request `7E0`, response `7E8`. Recheck identity on connection. Keep meanings scoped to the ECU calibration and timing results scoped to the vehicle, adapter and protocol combination.

## How to read the evidence

- **Confirmed** means a standard definition with valid responses or a directly observed property such as payload length. **Strong** means repeatable agreement with an independent reference field. **Candidate** means a plausible relationship with unverified meaning, scaling or conditions. **Unknown** means preserve the bytes. **Retire** means remove from routine polling or suppress a particular decoder while retaining historical data.
- A successful block read establishes availability only. Each new proprietary dashboard measurement needs owner approval. Keep candidates in Diagnostics and check freshness and validity separately for each sample.
- Counts pool complete payload rows from six captures, the 20 December parked engine and extended idle tests, road exports `1.zip`, `2.zip`, `3.zip` and the 22 December `Eon-Full-Scan.zip`. Earlier captures sampled fewer blocks. The parked speed trials are separate. No GPS tracks, VINs or raw trip files are included here.
- Latency is request to response in milliseconds. Sustained rate includes work between requests. A request returning three PIDs gives three readings but only one update per signal. Repeated identical data can reflect a stable vehicle state. We have no independent measure of internal ECU refresh rates.

## Hyundai service 21 inventory

Mean latency and final usable/attempt counts come from the 39 min 52 s full drive. Pooled rows and distinct payloads cover all six captures. Sizes exclude the service and local ID. Blank probes returned complete all-zero payloads.

| Request | Bytes | Pooled rows | Distinct | Mean ms | Final usable/attempts | Purpose and recommendation |
|---|---:|---:|---:|---:|---:|---|
| `2101` | 38 | 1,772 | 1,771 | 265 | 332/332 | Strong engine equivalents. Consider a bundle when several fields are needed |
| `2102` | 38 | 2,101 | 2,101 | 258 | 332/332 | Strong speed equivalent. Prioritize for injector research |
| `2103` | 8 | 623 | 8 | 180 | 331/331 | Candidate switches. Record during labelled state changes |
| `2104` | 8 | 1,092 | 51 | 178 | 329/331 | Candidate accessory flags. Record with load references |
| `2105` | 5 | 382 | 1 | 151 | 0/40 | Blank. Discovery and full tests only |
| `2110` | 25 | 621 | 615 | 220 | 330/331 | Strong gear candidate. Pair with RPM and speed |
| `2111` | 27 | 619 | 558 | 247 | 331/331 | Unknown internal variables. Research only |
| `2112` | 25 | 620 | 335 | 222 | 331/331 | Unknown grouped values. Research only |
| `2113` | 56 | 383 | 1 | 333 | 0/40 | Blank and expensive. Discovery and full tests only |
| `2114` | 13 | 674 | 1 | 201 | 330/331 | Constant nonzero snapshot. Compare on connection |

The final drive returned **2,646 of 2,650 nonblank requests (99.85%)** across eight IDs, including constant `2114`. Four NO DATA replies affected `2104` twice, `2110` and `2114` once each. Each nonblank ID averaged about one update every 7.2 s in full capture. The two blank probes each returned 40 blank replies. Retiring them from routine polling saves time without interpreting a legitimate zero measurement as a failure.

## Field map and confidence

Offsets start at zero after removing CAN framing, `61` and the echoed local ID. `B5` means the sixth payload byte. `LE(i) = Bi + 256 × B(i+1)`. Hexadecimal masks use least significant bit 0. There is no verified factory byte map. Related-model decoding references and attribution are in the [original catalogue](EON_PARAMETER_CATALOGUE.md#3-hyundai-engine-payloads).

### 2101 and 2102 compared with standard OBD

For each payload use the nearest valid standard response in the same recording within one second. Differences include sampling skew. A pair can share a reference with another pair. The speed row excludes stationary reference readings. The app's exported pairs use preceding readings and a different age limit, so their counts can differ.

| Signal | Candidate formula | Reference | Pairs | Median absolute difference | Confidence |
|---|---|---|---:|---:|---|
| RPM | `2101 LE(7) / 4` | `010C` | 1,770 | 12.75 rpm | Strong |
| MAP | `2101 LE(16) / 256` | `010B` | 1,767 | 1.27 kPa | Strong |
| Coolant | `2101 B25 × 0.75 − 48` | `0105` | 550 | 0.25 °C | Strong |
| Intake air | `2101 B33 × 0.75 − 48` | `010F` | 586 | 0.25 °C | Strong |
| Throttle | `2101 B20 × 100 / 255` | `0111` | 763 | <0.001 percentage points | Strong |
| Supply voltage | `2101 B4 × 17.37 / 255` | `0142` | 573 | 0.076 V | Candidate, maximum difference 1.18 V |
| Moving speed | `2102 B12 × 1.25` | `010D` | 1,022 | 0.50 km/h | Strong, maximum difference 4.75 km/h |

Use standard RPM, speed and MAP for fast changes. The 90th percentile RPM difference was 170 rpm. GPS provides a separate road-speed check. Compare ECU voltage, adapter socket voltage (`ATRV`) and battery-post measurements under the same load. None directly measures charging current.

**Other 2101 fields**

- `B9 × 10` is a plausible commanded idle speed, around 840 rpm warm. Verify during cold starts and accessory changes. `LE(18)` tracks throttle, but the extra resolution is unverified.
- `LE(14)`, `LE(23)` and `LE(31)` multiplied by 0.0048828125 may represent MAP, coolant and intake sensor volts. Check sensor curves before assigning units. Retire the zero legacy voltage fields B5/B6 and fixed −48 °C oil interpretation at B34.

**Other 2102 fields**

- `LE(22)`, `LE(24)` and `LE(26)` agreed in **2,101/2,101** payloads. Common values are confirmed. Injection command is a candidate. The proposed `0.8192 ms/count` scale, separate cylinder identity and zero as deceleration fuel cut remain unverified. Validate against an independent pulse-width reference and labelled overrun. Do not infer cylinder balance or litres directly.
- `LE(13)` tracked calculated load closely when parked (r = 0.991), less closely across the longer road recordings (about 0.69–0.82). `LE(15)` also changed with load. No verified air mass, flow or load units. Retain `0104`.
- `B4 × 0.00521 − 0.2` may track upstream oxygen voltage. Switching and sequential sampling limit comparisons. Prefer `0114`. `B20 × 0.390625` as purge is untested beyond zero. Suppress B6 as downstream oxygen because it stayed FF and `0113` reported B1S1 only.
- For injection research, standalone `2102` reached 3.50 Hz. To interpret changes, interleave `010C0D0B`, throttle/load/timing and fuel status. The maximum attainable rate remains unknown. Speed-density and injection-based fuel totals are estimates requiring separate calibration.

### 2103 and 2104 switch candidates

Only B4–B7 varied in `2103`. B4 was `0B` in six engine-off observations and `0E` during running. B6 and B7 remain unresolved. B7 occasionally reached `07` with the engine off or moving. No reliable brake, clutch or fuel-cut flag has been established.

| 2103 B5 hex | Observations | Throttle median among matches | Bit 2 | Bit 4 |
|---|---:|---:|---:|---:|
| `02` | 140 | 15.29% | 0 | 0 |
| `06` | 378 | 7.84% | 1 | 0 |
| `12` | 44 | 20.78% | 0 | 1 |
| `16` | 61 | 7.84% | 1 | 1 |

- **Bit 2, mask `0x04`** is a closed-throttle candidate. Across 516 matches within three seconds, median throttle was 7.84% with it set and 15.29% with it clear. An idle switch remains possible.
- **Bit 4, mask `0x10`** is a high-beam candidate with moderate confidence. It was set in 70/134 and 35/47 samples on two night drives, including the final 33 consecutive observations of the second drive. The driver recalled high beam for those final 17 minutes. It was clear in all 331 daytime and 106 stationary charging samples. Night sampling gaps of roughly 17–32 s can hide transitions. Low beam, general lighting and electrical-load compensation still need separation.
- **`2104` B4** took `00`, `03`, `07`, `20`, `24` and `27`. At zero speed and 750–1,000 rpm on the final drive, median MAP was 30 kPa at `00` and 42 kPa at `27`. AC was selected for most of the trip with blower at 1. A load association is plausible. Earlier hypotheses of `20` for fan only and `27` for compressor plus fan remain provisional. Switch position, ECU command and physical engagement can differ. B5–B7 remain unresolved.

To separate these flags, record timestamped changes while safely parked after the charging system is checked. Repeat lights off, parking, low, high, low and off. Change blower independently with lights off. Separately label clutch, brake, throttle, AC request and observed fan/compressor transitions. Use repeated holds longer than the sampling interval and keep other loads stable.

### 2110 gear candidate

B17 tracked five forward ratios. Using nearest RPM and speed within one second and speeds of at least 7 km/h gave these pooled results.

| B17 | Samples | Median rpm per km/h | Interpretation |
|---:|---:|---:|---|
| 0 | 9 | 26.0 | Also seen moving. Do not label neutral |
| 1 | 63 | 145.8 | First candidate, sensitive to clutch use |
| 2 | 108 | 88.8 | Second candidate |
| 3 | 53 | 57.6 | Third candidate |
| 4 | 18 | 40.6 | Fourth candidate |
| 5 | 6 | 34.5 | Fifth candidate, sparse with outliers |

At 17–23 km/h in the final drive, states 2 and 3 separated at median engine speeds of 1,719 and 1,187 rpm. The driver recalled first and fourth on that trip and fifth on an earlier trip. All six state-5 samples came from earlier drives. Strong evidence for a gear-related field, weaker for exact engagement during shifts. Check labelled shifts including reverse, neutral and clutch transitions. No verified factory shift arrow. B4–B6 and B12–B13 change with operating conditions but have no established units.

### 2111, 2112 and retired payloads

| ID | Evidence | Interpretation and next check |
|---|---|---|
| `2111` | B4–B13, B22–B23 and B25–B26 varied. B14–B21 often read repeated `00 80` | Unknown. Several fields moved with intake temperature. Compare steady load across warm-up and hot restarts before inferring learned corrections or long-term trim |
| `2112` | B4–B5 changed with load inconsistently. B8–B10 and B16–B18 form triplets near 128 | Unknown. Midpoint offsets and cylinder corrections are hypotheses. Three adjacent values do not establish knock, misfire or fuel balance |
| `2105`, `2113` | Five and 56 zero bytes respectively in every pooled reply | Retire from recurring schedules. Recheck on explicit survey or changed ECU configuration |
| `2114` | Always `00 00 00 00 3E B6 32 00 AD 00 80 80 80` | Fields unknown. Compare snapshots across calibrations before treating this as configuration |

## Standard OBD and adapter polling

All 23 advertised Mode 01 data PIDs responded. Masks were `0100 BC3EB013`, `0120 8005A001` and `0140 68000000`. The table gives successful wire transactions over attempts and mean successful response latency during the final drive. Suggested intervals are dashboard starting targets subject to demand and capacity.

| Request | Measurements in request order | Complete | Mean ms | Suggested interval |
|---|---|---:|---:|---|
| `010C0D0B` | RPM, speed, MAP | 522/523 | 180 | 330–400 ms |
| `010C0D` | RPM, speed fallback | 1,280/1,281 | 159 | Same priority, schedule MAP separately |
| `0111040E` | Throttle, calculated load, ignition advance | 921/921 | 157 | 1–1.3 s |
| `01061403` | Bank 1 STFT, upstream O₂ voltage with trim, fuel status | 329/329 | 178 | 2–3 s |
| `01050F42` | Coolant, intake temperature, ECU voltage | 76/77 | 183 | 2–3 s |
| `0143452E` | Absolute load, relative throttle, commanded EVAP purge | 96/96 | 180 | 10–20 s |
| `011F33` | Runtime and barometric pressure | 5/6 | 149 | 30–60 s, limited evidence |
| `01213101` | Distance with MIL on, distance since clear, MIL/DTC count and readiness | 68/68 | 178 | 30–60 s |
| `0113`, `011C`, `0130` individually | Oxygen sensor locations, OBD compliance, warm-ups since clear | 1 each | 146, 211, 135 | Once per connection |
| `ATRV` | Adapter supply | 67/67 | 70 | Every 30 s or electrical investigation |

Use `0106` for trim and `0114` for narrowband oxygen. Absolute and calculated load have distinct definitions, as do relative and absolute throttle. Preserve a valid zero such as `012E`. Compare barometric pressure with key-on engine-off MAP. Integrate speed once per interval for distance, cross-check GPS and exclude gaps. Check runtime against the phone clock for restarts.

### Speed ranking and trade-offs

| Parked method | Sustained result | Decision |
|---|---|---|
| `010C0D0B` | 14.78 PID values/s, 4.93 Hz each, 80/80 | First choice for these three signals |
| `010C0D1` with expected count | 11.19 values/s, 91/91 | No material gain over ordinary pair |
| `010C0D` | 11.17 values/s, 90/90 | Validated fallback |
| RPM alone | 6.35 Hz | Fastest measured single RPM stream |
| Rotating individual PIDs | 5.87 values/s, 95/95 | Generic fallback |
| `010C0D0B11050F` | 0/2, both timed out at 10 s | Disable for this pairing. Four and five remain unverified |

Standalone Hyundai rates were `2110` 4.29 Hz, `2101` 3.58 Hz and `2102` 3.50 Hz. If all five strong `2101` equivalents are needed and approved, that is potentially 17.9 field updates/s, each at 3.58 Hz. It lacks speed. Avoid double polling overlapping sources except during validation.

The full drive averaged 6.47 standard PID values/s alongside proprietary capture. RPM, speed and MAP ran at 1.29, 1.25 and 1.19 Hz with a longest critical gap of 3.685 s. Parked rates cannot be promised under this workload. Prior age-based scheduling improved mixed standard throughput from 4.24 to 4.84 values/s but reduced injector sampling.

Retain default timing. RPM with physical addressing reached 6.24 Hz, expected count 5.99 Hz, adaptive modes 1/2 reached 6.23/6.08 Hz and fixed 100/60/40 ms waits reached 6.00/5.71/5.96 Hz. The shortest lost one of 49 requests. Rebenchmark a different adapter independently.

### Discovery and retirement boundaries

- Read identity and protocol with `ATI`, `ATDP`, `ATDPN`, `0902`, `0904` and `0906` where available. Keep VIN private. Legacy `1A` suffixes `80, 84, 86, 8A, 8B, 90, 92, 94, 98, 99` returned identification data with unconfirmed labels. Use snapshots only.
- Read `03` stored and `07` pending faults before and after a drive or on demand. Both returned zero in the previous survey. Legacy `1800FF00` agreed at zero. `0A` gave no response, so permanent fault status is unknown. Mode 02 maps and `020200` responded without a triggering fault. Mode 06 monitor 01 responded with unverified test scaling. Reserve these for diagnostics.
- Of 101 Mode 01 queries through `0164`, 75 gave NO DATA. No standard MAF `0110`, fuel rate `015E` or long-term trim `0107`. Skip unproductive requests in normal operation. No verified charging current, clutch position, oil temperature, lifetime odometer or cylinder misfire readings.
- Of 256 local service 21 IDs, 246 returned negative code `12`. All 104 tested service 22 IDs returned `11`. Other surveyed cluster, body, steering, climate and brake targets yielded no usable data. Retire those attempts for this tested session. Other sessions and untested identifiers remain unresolved.
- On repeated group failure, fall back from three to two to single requests. Verify all members and lengths. Recover transport after a timeout before issuing another request. Back off transient misses. Preserve raw failures and unknown fields. Recheck when the vehicle, calibration, adapter or protocol changes.

## Earlier evidence

See the [parked parameter catalogue](EON_PARAMETER_CATALOGUE.md), [benchmark and survey results](EON_FINDINGS.md), [Hyundai experiment notes](HYUNDAI.md) and [Phase 4F implementation plan](PHASE_4F_IMPLEMENTATION_PLAN.md). The pooled evidence here updates earlier stationary-only conclusions, especially for vehicle speed, gear and grouped polling on the road.
