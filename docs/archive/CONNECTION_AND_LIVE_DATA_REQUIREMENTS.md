# Initial connection, Dashboard and Live Data

> **Detailed reference, still in use.** The [current documents](README.md) win if they disagree with this one.
>
> **Revised plan:** the vehicle name in the Home header also becomes a [vehicle list](alpha-30/VEHICLE_SELECTION.md) in 30H4. The rest of the Home design stays.

**Revision 5 · 24 December 2026 · Frozen requirements**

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

**Target five seconds for basic capability discovery. End automatic discovery at ten seconds.** Older protocols and slow adapters may need extra time for identification and support maps. A driver should be able to see validated readings while these requests finish. Apply the same rules to all makes and adapters.

#### When ordinary operation starts

1. Request response headers where supported. For a known scanner, the last successful protocol is a hint. Try it first where appropriate and fall back to automatic selection within the same negotiation budget. A scanner may have moved to another car.
2. Use a valid Mode 01 `0100` response to confirm ECU communication and obtain the first support bitmap. Keep each responder's address and maps separate. If Bluetooth is healthy but no valid ECU response arrives, show **Scanner linked · ECU not responding** and offer **Retry ECU** without requiring a new pairing.
3. As soon as a valid map identifies a usable source, show **Connected** and enable Dashboard, Live Data and ordinary recording. Request the visible, advertised measurements immediately using conservative settings. Show **Waiting** until the first valid sample for each measurement. An advertised bit alone cannot supply a value. If the first map contains no usable measurement, continue through advertised ranges within the budget and show availability honestly.
4. Read protocol information and request VIN (`0902`) and calibration ID (`0904`) where available. Allow missing optional identity fields. Keep the Home design and identity rules in section 1. No scan popup, vehicle form, benchmark or second validation pass is required.
5. As more information arrives, update eligible measurements and compatible widgets in place. Keep user ordering, graph history, recording identifiers and timestamps intact. Never restart a recording to apply discovery results.

#### First connection and returning combinations

| Situation | Required behaviour |
|---|---|
| New, changed or uncertain combination | Follow advertised continuation bits for each responder through `0120`, `0140`, `0160` and subsequent standard ranges. Stop each chain when its continuation bit clears or the budget expires. Save verified results with their source. |
| Reliably matched combination | Verify scanner identity and firmware, vehicle identity, protocol, ECU address, available calibration and current support information. Reuse consistent cached maps and compatible previously validated polling settings. Refresh missing or inconsistent ranges within the remaining budget. |
| Different scanner or firmware | Retain independently verified vehicle information. Start with conservative polling until the new combination has its own verified settings. |
| Missing VIN or conflicting evidence | Keep pairing-specific tuning session-only without a reliable VIN. Withhold unverified names, plates, history and saved tuning. A Bluetooth name, shared calibration or ECU address alone cannot identify a car. |

Load verified manufacturer definitions only when their applicability is established. Recheck live readings on every connection. Cached support never supplies a current value. For a known combination, aim for the first requested live measurement within 2–4 seconds of opening Bluetooth where hardware permits.

#### Timing and recovery

| Stage | Normal target | Limit and fallback |
|---|---|---|
| Bluetooth connection | 1–3 s | 15 s per open attempt. Follow the bounded recovery in section 2.1. |
| Scanner identification | 1–2 s | 5 s per identification attempt. Skip unfinished optional fields on a responsive scanner. Use section 2.1 for communication failure. |
| Protocol negotiation | 1–3 s | 30 s including fallback to automatic selection. Offer **Retry ECU** if the scanner remains responsive. |
| Basic capability discovery | Within 5 s | 10 s total after negotiation, including identity, cache lookup and continuation reads. |
| Local capability lookup | Under 100 ms | After 500 ms proceed with conservative defaults. |
| First requested live measurement | Under 1 s from readiness | At 3 s indicate a pending or failed reading according to the actual response. Keep other valid readings available. |

Measure elapsed time with a monotonic clock. Start the discovery budget when protocol negotiation completes. If `0100` triggers automatic protocol selection, the first valid reply completes negotiation and supplies the first map. Reuse that reply. If the protocol is already established, include the initial map read in discovery. Stage limits overlap and do not define a total connection guarantee.

| Elapsed discovery time | Scheduling rule |
|---|---|
| 0–2 s | Prioritize the first map, responder identification and requested live readings. Start the local lookup as identity evidence becomes available. |
| 2–5 s | Interleave remaining basic identity and advertised map reads with live polling. Finish immediately if all required work is complete. |
| 5–10 s | Continue only unfinished basic requests that fit the remaining time. Yield to essential monitoring, live deadlines and recording. Crossing five seconds alone causes no warning, reset or disconnect. |
| At 10 s | Cancel queued discovery work and finalize partial results. Keep healthy polling and recording running. Leave unqueried or unresolved ranges **unknown**. Never count them as failures or overwrite verified maps with empty results. |

Use one deadline across all responders, requests and retries. Scrolling, changing screens and starting a recording cannot extend it. After the deadline, learn from ordinary requests and revisit missing ranges on a later connection. Do not start a second automatic sweep.

Distinguish a discovery deadline from a transport timeout. Bound each discovery request by the remaining budget. If a command is outstanding at expiry, close the discovery window on time and isolate any late reply. Wait for a verified clean prompt or recover the transport before sending another command. Never attribute a late reply to a live measurement. Mark actual communication gaps and preserve the session and eligible phone recording during recovery.

### 2.3 Learn during use

- Read measurements when required by visible widgets, configured Live Data rows at the priorities in section 5.6, calculations, engine status or active logging. Validate each response as it arrives. Do not query every advertised PID at startup.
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

### 5.1 Dashboard

Preserve Modern Digital, Motorsport and OEM Classic. Each design keeps independent portrait and landscape layouts. Users can add, remove, move, resize and restyle widgets while parked. Keep editing controls out of the driving view. Retain the clock, connection status and shared Record/Stop control.

Keep every default and customized widget in place when a measurement becomes unavailable, including after a vehicle change. Preserve its dimensions, colours, label and unit. Show **—** in the value field and hide the analogue needle. Never substitute another measurement, remove the widget or reflow the layout automatically. Resume in place when a valid reading returns.

Render smooth gauge movement independently of ECU acquisition. Draw needles above the gauge numerals. Never record animated or interpolated positions as observations.

### 5.2 Live Data

Use one vertically scrolling portrait list in the user's chosen order. Remove the Values and Graphs tabs, separate graph picker, pinning and All/Pinned/Selected filters.

- A compact numeric row shows the name, current value, unit and a small rolling graph. Keep the graph visible when the row is collapsed.
- Tap a row to expand it inline. Tap again to collapse it. Several rows can stay expanded for comparison.
- Show a larger 60-second graph, minimum, average and maximum where meaningful. Include source, parameter identifier where applicable, observed update rate and time since the last valid sample. Show gaps in the trace when samples are missing.
- For non-numeric measurements, show the current state and expand to recent state changes and source details.

### 5.3 Customize Live Data

**Edit** lets users add or remove measurements and drag rows into any order across categories. Save the list and order across sessions. **Restore default order** sorts the current rows without adding or removing any. **Restore default measurements** restores the original list and order.

Use categories and search in **Add measurements**. Hide unavailable measurements and categories with no available entries by default. **Show unavailable measurements** reveals those categories and their known ordinary definitions, even when the connected vehicle lacks support. Users can add such a row. It shows **Unavailable** and stays in place after the picker option is turned off. Update the row automatically when its source becomes available.

The option never exposes experimental or unverified definitions, authorizes probing unknown identifiers or overrides sensor permissions. Adding a placeholder does not enable data collection.

### 5.4 Reading states

Apply each state to the affected source. For example, losing the ECU connection does not disable the phone clock.

| State | Live Data | Dashboard |
|---|---|---|
| Advertised, awaiting first reading | Waiting | — |
| Fresh reading, including a genuine zero | Value | Value |
| Temporarily stale | Dimmed last value | Dimmed last value |
| Unsupported or unavailable | Unavailable | — |
| Sensor disabled | Disabled | — |
| Permission missing | Permission required | — |
| Source disconnected | Disconnected | — |

Exclude stale and missing values from current calculations. Clear the previous value on disconnection or vehicle change. Never substitute zero for missing data.

### 5.5 Shared polling and recording

The ordinary scheduler combines four sources of demand across all vehicles and adapters. Everyday use requires no polling profile, frequency control or performance mode.

| Source | When it contributes |
|---|---|
| Essential monitoring | Minimal connection and engine-state checks while connected, including on Home, Settings and recording history |
| Dashboard | Visible widgets on the active layout. Recalculate on layout or orientation changes. During editing, keep demand stable until edits are applied |
| Live Data | Only while the list is active, using the priorities in section 5.6 |
| Recording | Independent sampling requirements for enabled measurements throughout the session, including during navigation and with the screen off |

During the connection window, the same scheduler interleaves basic discovery requests under section 2.2. Keep one outstanding scanner command at a time. Defer optional discovery whenever it would delay required sampling.

Resolve calculations into their required inputs before combining requests. Trip distance reuses speed history. Manifold vacuum needs frequent MAP and occasional barometric pressure readings. Clock, elapsed time and phone sensors consume no ECU requests.

For each input, use the highest requested rate across consumers. For example, a 4 Hz tachometer and a 2 Hz recording target require 4 Hz of RPM acquisition. Save every genuine acquired RPM sample once with its actual timestamp. Removing the tachometer leaves the 2 Hz recording target in effect unless another consumer needs more. Treat the recording target as a minimum independent of visibility, subject to available capacity.

When the screen turns off, release display demand. Keep essential monitoring and active recording. Without recording, minimize or suspend idle polling. On ECU loss, suspend ECU polling until communication recovers. Preserve the recording session, mark gaps and continue eligible phone sampling.

Both screens control the same recording through **Record/Stop**. Keep recording preferences in Settings and research capture in Diagnostics. Ordinary recording accepts the four source classes in section 3. Record actual samples with timestamps, units, source and validity. Removing a row or widget, changing layouts, expanding graphs or navigating between screens must preserve recording selections and required background sampling.

### 5.6 Live Data priorities

| Priority | Row position | Sampling rule |
|---|---|---|
| P1 | Expanded and visible | Highest appropriate rate for that measurement |
| P2 | Visible and collapsed | Normal display rate |
| P3 | Immediately above or below the visible area | Reduced rate between visible and background targets |
| P4 | Other configured rows | Low background rate to retain some graph history |
| None | Absent from the list | No Live Data demand |

Wait approximately 300 ms after scrolling settles before reallocating requests. An expanded row scrolled out of view keeps its expanded state but takes the priority of its new position. Reuse acquired history when expanding a graph. Preserve sparse intervals and gaps without manufacturing samples. Skip known unsupported requests even when a placeholder is visible.

### 5.7 Initial refresh targets

These proposed rates are in Hz. They guide scheduling under available capacity. Use the visible column as a starting point for Dashboard widgets. A tachometer or speedometer can request 4–5 Hz. The background column applies to P4 rows while Live Data is open. Recording has its own targets.

| Measurement | Expanded | Visible | Background |
|---|---:|---:|---:|
| RPM | 6 | 4 | 1 |
| Speed | 5 | 4 | 1 |
| MAP, throttle | 5 | 3 | 0.5 |
| Engine load, ignition timing | 4 | 2 | 0.5 |
| Oxygen voltage | 5 | 2 | 0.5 |
| Short-term fuel trim, direct fuel rate | 4 | 2 | 0.5 |
| ECU voltage | 3 | 1 | 0.2 |
| Coolant and intake temperatures | 1 | 0.5 | 0.1 |
| Fuel level | 0.5 | 0.1 | 0.03 |
| Barometric pressure | 0.2 | 0.05 | 0.02 |
| Engine runtime | 0.2 | 0.1 | 0.03 |

Read static information once as needed and reuse it while the connection and identity remain valid. Display the observed update rate in row details. Expanding a slowly changing measurement should respect its own target.

### 5.8 Scheduling, grouping and capacity

Calculate each next deadline from the last successful sample and effective target interval using monotonic time. Allow for observed request latency. Prefer due or nearly due inputs from the same compatible ECU when grouping reduces transaction cost. Avoid forcing slow inputs to run at the fastest member's rate.

| Candidate request | Measurements |
|---|---|
| `010C0D0B` | RPM, speed, MAP |
| `0111040E` | Throttle, load, ignition timing |
| `01061403` | Short-term fuel trim, oxygen sensor, fuel status |
| `01050F42` | Coolant, intake temperature, ECU voltage |
| `0143452E` | Absolute load, relative throttle, purge |
| `011F33` | Runtime, barometric pressure |

These examples are conditional on support, response compatibility and demand. Build groups dynamically. Validate each returned measurement. After repeated group failures, fall back from three PIDs to two and then individual requests. Recover transport timeouts before sending another request. Back off temporary failures and retire confirmed unsupported inputs for the matching configuration. A failed group alone cannot establish that its members are unsupported.

Use larger groups, expected-response counts or aggressive timing only with compatible results previously verified in Diagnostics for the matched scanner and ECU. Revert to conservative operation if performance deteriorates. Learn passively from ordinary traffic without adding a benchmark to connection.

Track successful request latency, valid measurements per transaction, timeouts, invalid replies, sample ages and maximum gaps against current demand. If the scanner cannot keep up, reduce rates in this order, protecting essential checks and avoiding indefinite starvation of supported readings.

1. Background rows (P4).
2. Nearby rows (P3).
3. Slowly changing visible measurements.
4. Non-critical recording targets.
5. Fast visible and expanded measurements when unavoidable.

Recompute shared targets after reductions so a lower display priority cannot cancel an independent recording requirement. Restore rates as capacity recovers. Preserve actual timestamps and gaps whenever targets cannot be met.

## 6. Diagnostics boundary

An active diagnostic operation takes exclusive scanner ownership after the current preview exchange finishes. Refuse admission during a pending or active ordinary recording. Suspend all ordinary demand, including automatic starts and discovery. Guided and research drives have their own schedule, text results and evidence. They can share the connection, decoders and recording infrastructure. Keep diagnostic samples out of ordinary history, calculations and display. A saved research selection applies only to a drive explicitly started in Diagnostics.

On interruption, save partial diagnostic evidence and wait for an explicit restart. On completion, restore verified adapter settings or require reconnection. Resume ordinary monitoring with fresh samples. Browsing previous results requires no scanner ownership.

Keep active capability benchmarking, aggressive timing trials, extended grouping tests, unadvertised PID searches, proprietary discovery, module scans, fault details, freeze frames, emissions monitor investigations, raw responses and experimental interpretations in Diagnostics. A basic MIL indicator and reported code count can still come from standard PID `01`. No diagnostic session is required for everyday use.

## 7. Acceptance checks

1. A new vehicle can reach Dashboard and Live Data without a scan popup, a vehicle form or a separate test. Measure negotiation, first valid reading and discovery completion separately. Aim for five seconds after negotiation and stop automatic discovery by ten seconds.
2. An unidentified but responsive scanner can proceed. A silent ECU can be retried independently. An unplugged scanner cannot leave live readings marked fresh.
3. Changing cars on one scanner never carries over an unrelated plate or tuning. Changing scanners on one car preserves verified vehicle identity and separates polling settings.
4. A vehicle with limited PID support retains its layout and displays only reliable values. An experimental definition cannot appear in the ordinary picker or recording.
5. A fresh installation with location permission records GPS during recording, with motion sensors off. Without permission, the clock and ECU recording still work. Revoking permission stops GPS collection. Explicitly disabling GPS survives restart.
6. Switching screens preserves one recording and one polling loop. Gaps, stopped engines and stationary running are distinguishable in recorded data.
7. Expand two Live Data rows together, collapse one and confirm its small graph remains visible. Both graphs use the shared stream and preserve gaps.
8. Reorder rows across categories and reopen the app. Restore default order and verify the same rows remain. Restore default measurements separately.
9. Reveal an otherwise empty category, add an unsupported measurement and turn the picker option off. The row stays visible as **Unavailable** without repeated polling. Experimental definitions remain hidden.
10. Check each dashboard design in both orientations with an unavailable source. Its widget keeps its layout, shows **—** and hides its needle. A fresh zero displays as zero. Restoring support repopulates the widget and Live Data row automatically.
11. Remove a displayed measurement during recording. Confirm required logging continues without duplicate samples or a second polling loop.
12. Scroll rapidly through Live Data and stop. Check that priorities settle after approximately 300 ms, expanded rows lose their boost off screen and existing graph history survives.
13. Request RPM at 4 Hz on Dashboard and 2 Hz for recording. Verify a single 4 Hz target, then 2 Hz after leaving Dashboard with no other RPM demand. Turn off the screen and verify recording continues.
14. With a slow adapter, verify background rates fall first, supported readings continue receiving service and rates recover with capacity. Compare displayed rates with actual sample timestamps.
15. Simulate a rejected triple and pair. Verify individual requests still work, a timeout requires recovery first and changing adapters prevents reuse of unverified larger groups.

16. Delay an optional identity reply until second seven. Confirm a supported live reading appears before discovery finishes, the five-second mark causes no reset and the delayed result updates the same session.
17. Leave a continuation range unresolved at ten seconds. Verify queued discovery stops, earlier results remain usable and the missing range stays unknown. A late reply cannot satisfy the next request. Verify transport recovery before polling resumes after a timeout.
18. Reconnect a known combination and verify consistent cached ranges are reused. Change the vehicle, firmware or responding ECU and confirm conservative fallback. A slow cache lookup must not block ordinary operation.
19. Start recording during discovery and change screens. Verify a single command stream, unchanged deadline, continuous session and no duplicate samples. Repeat with a silent ECU and confirm **Retry ECU** remains available when Bluetooth is healthy.

20. With a saved research mode enabled, start an ordinary trip and confirm that only ordinary demand runs. Stop and save. Start a diagnostic drive explicitly and verify that ordinary controls and sampling pause, that results stay separate, and that cancellation or loss preserves evidence without automatic restart.

## Revision history

| Revision | Date | Decision |
|---|---|---|
| 1 | 22 December 2026 | Freeze the automatic connection flow, existing Home design, eligible measurements, phone defaults and Diagnostics boundary. Future planning updates belong in this file. |
| 2 | 23 December 2026 | Simplify Live Data to one ordered list with inline graphs, preserve unavailable dashboard widgets and separate display choices from recording. Updated sections 2.3, 5 and 7. |
| 3 | 23 December 2026 | Define shared polling demand, Live Data priorities, refresh targets, adaptive grouping and capacity limits. Updated sections 2.3, 5.5–5.8 and 7. |
| 4 | 23 December 2026 | Adopt progressive discovery with a five-second target and ten-second maximum after negotiation. Clarify readiness, cache reuse, timing, recovery and shared polling. Updated sections 2.2, 5.5 and 7. |
| 5 | 24 December 2026 | Separate ordinary polling and live Diagnostics, including guided and research drives. Updated sections 5.5, 6 and 7. |
