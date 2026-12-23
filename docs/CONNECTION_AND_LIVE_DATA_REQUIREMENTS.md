# Initial connection, Dashboard and Live Data

**Revision 1 · 22 December 2026 · Frozen requirements**

This document defines the agreed behaviour for everyday operation across vehicles and adapters. It is a planning baseline. Implementation status is tracked separately. In later planning discussions, revise this file in place and append the date, decision and affected sections to the revision history. Preserve the baseline until a change is explicitly agreed.

## 1. Everyday use

Select a paired scanner, tap **Connect**, then open Dashboard or Live Data. A first-time user can view and record supported measurements offline without a capability popup, a benchmark, a diagnostic session or manual vehicle setup.

- Preserve the existing Home screen. Keep the header, settings control, connection card, typography, colours, action button and Bluetooth → Scanner → ECU indicators. Use the existing status area for progress and recovery.
- Show **Vehicle** until the app can reliably identify the make, model or saved vehicle name. Use only the level of detail supported by the evidence. A VIN or ECU name alone may be insufficient to identify the commercial model.
- Show a registration number only after manual entry for the matched vehicle. Never use a default vehicle, infer a plate or carry the last vehicle's name or plate to an unidentified connection.
- A powered scanner, a responding ECU and a running engine are separate states. Report engine state only with fresh supporting data. Scanner power or an ignition input alone cannot prove the engine is running.

## 2. Automatic connection sequence

### 2.1 Establish scanner communication

1. Handle missing Nearby devices access, unavailable or disabled Bluetooth, no paired devices and no selected device through the existing Home card. Remember the selected paired device by Bluetooth address.
2. Open the Bluetooth connection and request `ATI`. If communication fails, reconnect once and retry. If still unsuccessful, attempt `ATZ` on an open link, wait for the reset to finish and retry identification. Bound recovery and offer **Retry** if the scanner remains silent.
3. On first identification, collect the available information below. Skip unsupported optional commands. An explicit rejection shows communication is possible. Do not repeatedly reset a responsive adapter because an optional field is unavailable.
4. Store the scanner identity and successful responses locally. For a known scanner, recheck basic identity and refresh missing or changed information as needed. Treat firmware strings as self-reported.

| Information | Source | When to read |
|---|---|---|
| Device name and address | Android paired device | Each connection |
| Reported adapter and firmware | `ATI` | Each connection |
| Description and configured identifier | `AT@1`, `AT@2` | First identification, if supported |
| STN identity, device information and manufacturer | `STI`, `STDI`, `STMFR` | First identification, if supported |
| Adapter supply and ignition input | `ATRV`, `ATIGN` | When available, treat as changing status |
| Protocol name, protocol number and CAN status | `ATDP`, `ATDPN`, `ATCS` | After ECU communication, CAN status only where applicable |

If communication works but identification fails, show **Scanner connected** with **Unknown ELM-compatible adapter** and continue. If communication fails entirely, show **Scanner connection failed**. Do not run performance or PID tests during scanner identification.

### 2.2 Establish ECU communication and match local records

1. Establish the vehicle protocol with automatic selection when needed. Request response headers where supported. Use `0100` to confirm a valid ECU response and obtain the first standard Mode 01 support bitmap. Keep different responders separate.
2. Read the protocol and available ECU addresses. Request VIN (`0902`) and calibration ID (`0904`) where available. Missing optional identity fields must not block basic operation. If the ECU is silent but Bluetooth is healthy, show **Scanner linked · ECU not responding** and offer **Retry ECU**.
3. Consult local records for the vehicle, ECU and adapter. Match the scanner identity and firmware, vehicle identity, responding ECU, protocol, calibration and available support maps. A changed scanner gets its own polling history. Never assign vehicle-specific history or registration from a Bluetooth name, shared calibration or ECU address alone.
4. On a new, changed or uncertain match, follow advertised continuation bits through `0120`, `0140`, `0160` and subsequent standard ranges only as indicated. Stop at the end of the chain. Reuse cached maps for a reliably matched, unchanged combination. Refresh inconsistent maps. Without a reliable VIN, keep pairing-specific tuning session-only.
5. Load compatible local definitions and any previously validated polling settings. Otherwise use conservative defaults. Show **Connected** as soon as basic operation is ready. The same process applies to every make and model.

**Time limit.** The automatic basic capability check after scanner connection and protocol negotiation has a five-second ceiling. Include optional identity and map reads in this budget. Stop scheduling requests before the deadline. Retain valid partial results, leave unfinished items unknown and recover an outstanding transport operation separately. Do not promise a five-second end-to-end Bluetooth connection. No separate scan prompt or second validation pass.

### 2.3 Learn during use

- Read measurements when required by visible widgets, selected Live Data items, calculations, engine status or active logging. Validate each response as it arrives. Do not query every advertised PID at startup.
- Share one connection, scheduler and measurement stream. Reuse a sample across consumers. Group supported requests conservatively where appropriate, falling back from three to two to individual PIDs. Use larger groups only when previously validated for this combination in Diagnostics.
- Record timing and failures from normal requests. Treat a failed group separately from its members. Back off repeated misses, preserve legitimate zeroes and recover communication after a timeout. Navigation must not restart recording or create another polling loop.

## 3. Eligible measurements

Dashboard, Live Data and ordinary recordings share the same eligibility rules. Availability varies by vehicle, installed definitions, phone hardware, settings and permissions. Eligibility does not mean polling every value continuously.

| Source | Eligibility |
|---|---|
| Standard ECU | Supported standard definition, valid response, correct ECU and units |
| Calculated | Reliable inputs already available, no extra calibration, assumed vehicle constants or user data entry |
| Manufacturer-published | Verified manufacturer documentation, matching vehicle and ECU applicability, validated response layout and units |
| Smartphone | Mandatory clock, permission-aware GPS and explicitly enabled optional sensors as detailed in section 4 |

### 3.1 Standard ECU catalogue

Examples below identify standard Mode 01 PID suffixes in hexadecimal. Expose only measurements the app can decode correctly for the connected ECU. These examples do not prescribe a universal set of widgets.

| Category | Eligible examples when supported |
|---|---|
| Driving and engine | RPM `0C`, speed `0D`, calculated load `04`, absolute load `43`, ignition timing `0E`, runtime `1F`, actual transmission gear `A4` |
| Driver input and torque | Throttle `11`, relative throttle `45`, pedal positions `49–4B`, commanded throttle `4C`, driver demand, actual torque percentage and reference torque `61–63` |
| Temperature | Coolant `05`, intake `0F`, ambient `46`, oil `5C`, catalyst `3C–3F` |
| Air and pressure | Manifold absolute pressure `0B`, barometer `33`, mass airflow `10`, fuel pressure `0A`, rail pressure `22`, `23`, `59` |
| Fuel and combustion | Fuel system status `03`, short- and long-term trims `06–09`, oxygen readings `14–1B`, `24–2B`, `34–3B`, commanded equivalence ratio `44`, EGR `2C–2D`, purge `2E` |
| Fuel supply | Tank level `2F`, fuel type `51`, ethanol percentage `52`, direct engine fuel rate `5E` |
| Electrical and status | ECU supply voltage `42`, MIL and reported fault count `01`, distance with MIL on `21`, warm-ups `30`, distance since clear `31`, MIL time `4D`, time since clear `4E` |

Keep static metadata such as oxygen sensor locations and OBD compliance out of fast polling. Adapter supply voltage (`ATRV`) is a separate scanner status reading. Do not label it as ECU voltage, battery current or state of charge.

### 3.2 Calculations without setup

| Available inputs | Eligible results |
|---|---|
| Clock and session boundaries | Trip duration and elapsed time |
| Valid speed history and elapsed time | Trip distance, moving and stationary time, average speed, moving average speed and sampled maximum speed |
| Valid RPM history and elapsed time | Engine running time, average and sampled maximum RPM, integrated engine revolutions |
| RPM and speed history | Stationary engine-running duration, idle time under defined conditions and RPM per unit road speed when moving |
| Barometric pressure and MAP | Manifold vacuum or boost relative to atmospheric pressure |
| Temperature and voltage history | Temperature change, minimum and maximum voltage |
| Direct, verified fuel rate and time | Fuel used, plus idle fuel with valid idle detection |
| Direct, verified fuel rate and speed | Instantaneous and average economy over matched coverage. Average economy uses accumulated distance divided by accumulated fuel |

Use consistent units and valid denominators. At standstill show fuel rate when available. Suppress undefined mileage. Integrate each interval once, exclude missing coverage and never bridge disconnects with assumed values. A stopped vehicle may still have its engine running.

Exclude gear inferred from calibrated ratios, unvalidated shift advice, speed-density or injector-based mileage requiring calibration, costs requiring fuel prices and other results requiring manual inputs. A directly reported, verified value remains eligible even if an estimate of the same quantity would require setup.

### 3.3 Manufacturer definitions

Use matching verified manufacturer-published definitions on demand. Do not probe unknown identifiers on Home. Combine equivalent sources into one picker entry and expose the source in details. Keep distinct physical quantities separate. A promising correlation, a related model's definition or an imported research file alone does not qualify. Keep unpublished interpretations and owner review in Diagnostics. This revision grants no new dashboard approvals.

## 4. Phone data and recording defaults

**GPS is the only optional phone sensor enabled for recording by default, and only with location permission.** The clock is mandatory. These defaults concern phone data during a recording. Connecting alone does not start a GPS track.

| Source | Default | Behaviour |
|---|---|---|
| Clock | Always available and required | Use wall time for timestamps and monotonic elapsed time for intervals, duration and ordering. No disable switch |
| GPS | On when permission is granted, unless explicitly switched off | Record available position, speed, distance or track, bearing, altitude and accuracy. Respect an explicit opt-out across reconnects |
| Accelerometer | Off | Enable independently in Settings before collecting samples |
| Gyroscope | Off | Enable independently in Settings before collecting samples |
| Other eligible phone sensors | Off | Require explicit enablement in Settings and applicable permissions |
| Phone battery and temperature | Excluded | Do not record or offer as vehicle measurements |

A denied or revoked location permission, disabled location services or missing fix must not block ECU connection, display or recording. Stop collecting unavailable data and show its status. Never substitute a zero coordinate or speed. Use heading only with reliable motion and report GPS and ECU sources distinctly. Raw phone motion can be recorded when enabled. Do not label phone-axis readings as vehicle acceleration or cornering force without reliable orientation.

## 5. Display and recording behaviour

- **Dashboard** preserves all three widget designs, customizable portrait and landscape layouts and saved widget positions. Refresh the display independently of ECU acquisition. Never write animated or interpolated needle positions as observations.
- **Live Data** remains portrait. Offer all eligible readings, selection, pinning, ordering, graphs, current/minimum/maximum/average values where meaningful, freshness, source and observed update rate. Prioritize selected readings.
- **Ordinary recording** accepts the four source classes in section 3. Record actual samples with timestamps, units, source and validity. Keep user recording selections independent of screen navigation. A hidden widget must not stop required logging.

| State | User experience |
|---|---|
| Advertised, awaiting first sample | Allow selection and request on demand. Show a waiting state |
| Valid and fresh | Show the measurement, including a genuine zero |
| Stale or temporarily missing | Indicate the gap and exclude it from current calculations |
| Unsupported or ineligible | Hide from normal selection. Preserve any existing widget with an unavailable indication |

## 6. Diagnostics boundary

Keep active capability benchmarking, aggressive timing trials, extended grouping tests, unadvertised PID searches, proprietary discovery, module scans, fault details, freeze frames, emissions monitor investigations, raw responses and experimental interpretations in Diagnostics. A basic MIL indicator and reported code count can still come from standard PID `01`. No diagnostic session is required for everyday use.

## 7. Acceptance checks

1. A new vehicle can reach Dashboard and Live Data without a scan popup, a vehicle form or a separate test. A slow ECU cannot extend the basic capability check past five seconds.
2. An unidentified but responsive scanner can proceed. A silent ECU can be retried independently. An unplugged scanner cannot leave live readings marked fresh.
3. Changing cars on one scanner never carries over an unrelated plate or tuning. Changing scanners on one car preserves verified vehicle identity and separates polling settings.
4. A vehicle with limited PID support retains its layout and displays only reliable values. An experimental definition cannot appear in the ordinary picker or recording.
5. A fresh installation with location permission records GPS during recording, with motion sensors off. Without permission, the clock and ECU recording still work. Revoking permission stops GPS collection. Explicitly disabling GPS survives restart.
6. Switching screens preserves one recording and one polling loop. Gaps, stopped engines and stationary running are distinguishable in recorded data.

## Revision history

| Revision | Date | Decision |
|---|---|---|
| 1 | 22 December 2026 | Freeze the automatic connection flow, existing Home design, eligible measurements, phone defaults and Diagnostics boundary. Future planning updates belong in this file. |
