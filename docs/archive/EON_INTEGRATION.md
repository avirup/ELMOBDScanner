# Hyundai Eon vehicle integration and test plan

> **Archived.** Kept for history. Start with the [current documents](README.md).

Companion to the [SRS](SRS.md). The 17 December 2026 observations came from prior Car Scanner sessions. See the [19 December results](SRS.md#13-release-01--scanner-and-ecu-capability-analyzer) for Phase 1E. Use the readings for comparison, never as factory limits or hard-coded capabilities.

## Stationary baseline

Hyundai Eon D-Lite+, October 2012, BS IV, 814 cc naturally aspirated inline three-cylinder petrol, five-speed manual, E20 reported, about 41,000 km and 12 km/L. The ₹299 DETACHI Mini connected to the engine ECU through the Samsung Galaxy S23 and sustained live monitoring under different loads. The aftermarket head unit could not discover it. The Realme subsequently connected via Classic SPP to ECU 7E8 on CAN protocol A6.

| Signal | Candidate request | Warm-up | Warm idle |
|---|---|---:|---:|
| RPM | 010C | 1,063 | 865 |
| Coolant | 0105 | 46 °C | 87 °C |
| Intake air | 010F | 22 °C | 29 °C |
| MAP | 010B | 32 kPa | 31 kPa |
| Calculated load | 0104 | 33.73% | 30.98% |
| Ignition advance | 010E | 10.5° | 5° |
| Absolute throttle | 0111 | 7.84% | 7.84% |
| Relative throttle | 0145 | 0% | 0% |
| Short-term trim, bank 1 | 0106 | +10.16% | +0.78% |
| Oxygen voltage, sensor identity pending | 0114 tentative | 0.13 V | 0.60 V |
| ECU voltage | 0142 | 14.03 V | 13.23 V |
| DTC count | 0101 | 0 | 0 |

Other observations included MIL off, closed-loop status (0103), barometric pressure of 99 kPa (0133), absolute load of 34.51% during warm-up (0143) and peak coolant of 101 °C. Warm-ups (0130) and distance since code clearing (0131) were displayed without recorded values. The displayed 1.5 L/h during warm-up has unknown provenance. It does not establish support for 015E or provide an independent calibration reference.

| Condition | Source | Voltage |
|---|---|---:|
| Warm idle | Adapter (ATRV) | 13.1 V |
| 2,185 rpm | ECU | 13.10 V |
| AC on | ECU | 12.91 V |
| 2,170 rpm, headlights and blower on | ECU | 12.73 V |

Repeat [the charging matrix](SRS.md#22-charging-system-investigation) with synchronized ATRV, 0142 and battery-terminal readings. Record RPM, loads and time. Prioritize the loaded 2,170 rpm condition. Avoid inferring a voltage drop from unsynchronized displays.

## Discovery sequence

Park safely with the parking brake applied. Run the engine only in a well-ventilated outdoor location. Disconnect other scanner clients. Record phone, OS, adapter, ignition state, engine temperature and accessories. Confirm Classic SPP or BLE from actual connection behaviour.

| Order | Request | Check |
|---|---|---|
| 1 | ATZ | Capture reset banner and wait for prompt |
| 2 | ATI | Record reported identity without assuming genuine firmware |
| 3–5 | ATE0, ATL0, ATS0 | Send separately and verify echo, line breaks and spaces on later responses |
| 6 | ATH0 | Begin without headers |
| 7 | ATSP0 | Select automatic protocol detection |
| 8 | 0100 | Allow time for protocol search and validate the first ECU support bitmap |
| 9–10 | ATDP, ATDPN | Record protocol description and number after ECU communication succeeds |
| 11 | ATRV | Store the adapter measurement separately |

Allow one pending command. Preserve the original reply before normalization. Wait for a prompt or record a timeout and resynchronize before sending another request. A clone may acknowledge a setting without applying it.

Repeat 0100 with ATH1 where available. If headers cannot identify sources, retain separate raw replies and mark attribution unknown. Never assign merged support to a specific ECU.

For each identifiable source validate the positive service byte 41, matching PID and four bitmap bytes after transport framing. The high bit represents the first PID after the requested base. The low bit indicates the next range. Follow **0100 → 0120 → 0140 → 0160 → 0180 → 01A0**, continuing to 01C0 if advertised. Stop each chain at a clear continuation bit. Mark unreadable ranges unresolved. Preserve earlier evidence on retries.

## Runtime verification

Recheck all 18 previously displayed signals above, including the two since-clear counters and ATRV. Verify oxygen sensor presence and bank/sensor mapping before assigning 0114. Test advertised PIDs individually, checking service, PID, payload length, units and plausible behaviour. Keep advertisement and successful decoding separate.

| Priority check | Request | Evidence to collect |
|---|---|---|
| Vehicle speed | 010D | Confirm zero while parked and changing readings during a logged drive. Earlier speed reports lack confirmed ECU attribution |
| Long-term trim, bank 1 | 0107 | Record with fuel status and STFT at warm idle and cruise |
| Mass airflow | 0110 | Verify g/s response to load before using the MAF model |
| Engine runtime | 011F | Check elapsed seconds and behaviour across restart |
| Fuel pressure | 010A | Verify gauge pressure in kPa and avoid substituting other rail pressure definitions |
| Tank level | 012F | Compare readings across a refuelling event |
| Commanded equivalence ratio | 0144 | Preserve commanded value separately from actual mixture |
| Accelerator pedal D | 0149 | Distinguish pedal from throttle position |
| Fuel type | 0151 | Decode enumeration without inferring ethanol fraction |
| Ethanol fraction | 0152 | Record reported percentage separately from fuel purchased |
| Engine oil temperature | 015C | Observe warm-up separately from coolant |
| Direct fuel rate | 015E | Require valid raw responses and compare integrated litres against fills |

## Phase 1 field checklist

Use the [lean roadmap](SRS.md#47-phase-1-work-packages). Work through each check manually when its feature is available. The tables above guide interpretation. Leave unsupported or unobserved readings explicitly marked. No simulator, automated suite or second phone is required.

- [ ] **1A** Install the debug APK on the Realme and launch it offline in portrait.
- [ ] **1B** While parked, check Bluetooth permission handling, select the paired adapter, connect, capture ATI, disconnect and reconnect manually.
- [ ] **1C** Inspect the outgoing read-only requests. With ignition on, follow the initialization sequence, record ATDP and ATDPN and manually check the first support bitmap and continuation bit.
- [ ] **1D** At idle, compare RPM, coolant and MAP against the raw responses. Check ECU and adapter voltage separately. Record support for speed, MAF, fuel rate and trims. Inspect zero versus unavailable values. Open the exported CSV offline and check timestamps, original replies, units and errors. Keep identifiers private.
- [ ] **1E** Use B03 and B04 from [the benchmark matrix](SRS.md#13-release-01--scanner-and-ecu-capability-analyzer). Compare RPM alone with RPM plus speed, or another verified PID if speed is unavailable. Over equal timed windows, divide valid results per signal by elapsed seconds. Record delays, failed requests and the actual PID set. Add B05 only if needed to size dashboard polling.
- [ ] **1F** Export the saved scan offline. Rediscover and check A6, 7E8 and the 23 advertised PIDs. Compare 0113 sensor positions, 011C standard, 0121 distance and 012E purge against raw replies. Verify readiness against 0101 and check that 0114 byte B of FF leaves trim blank.
- [ ] Record separate 90-second Driving and Electrical sessions. Count valid transactions per PID from CSV and compare to displayed Hz. Expect faster RPM in Driving and faster voltage sampling in Electrical. Check static readings occur once and unreliable PIDs back off if errors occur.
- [ ] Stop polling and disconnect. With the key removed, check that a powered adapter alone does not produce live engine readings.

Record the build, phone, conditions, outcome and any unresolved issue in brief notes. For a failure, keep just enough redacted evidence to reproduce it. Use the S23 or Car Scanner for a sequential comparison only when needed.

## Later manual checks

| Phase | Check when implemented |
|---|---|
| 2 | Confirm dashboard rotation, portrait data screens, sample age and RPM/speed priority. Configure before driving and review results after parking |
| 3 | Check ignition cycling, interrupted Bluetooth, automatic reconnect, grace period, screen-off recording, offline persistence and CSV continuity |
| 4 | Hand-check the selected [fuel method](SRS.md#part-v--fuel-consumption), units, stationary L/h, integrated totals, speed fallback, missing data and calibration against full tanks |
| 5 | Verify Modes 01, 02, 03, 06, 07, 09 and 0A as supported. Distinguish empty results from no response. Compare loaded voltage with a meter |
| 6 | Compare historical summaries and maintenance trends with the original trip data |

Keep diagnostics read-only throughout. Never clear codes during verification. ABS, airbags, EPS, BCM, individual misfire counters and proprietary access remain outside the initial scope.


## Alpha 19 · Parked reliability checks

Park outdoors in neutral with the parking brake set. Use a charged phone and avoid prolonged accessory loads. Keep all interaction with the phone and scanner stationary.

- [ ] Start a Driving recording, allow notifications and verify the recording notification. Lock the phone for two minutes, then check that RPM timestamps continue through the lock interval.
- [ ] Enable GPS with precise access and repeat outdoors. Inspect the GPS companion CSV separately for gaps.
- [ ] While parked, briefly disable and restore phone Bluetooth. Confirm the same recording continues after discovery, the event CSV marks the gap and no readings are invented during the outage.
- [ ] With the scanner unavailable, check that retries end and the partial session is available. Confirm no indefinite search after unplugging.
- [ ] Verify notification Stop and save, manual restart and preservation of older recordings. Test optional auto-start on a fresh connection. Avoid deliberately stalling the engine.
- [ ] If the ECU remains awake after engine shutdown, check the selected stationary grace period. If the ECU goes silent, expect the interruption path instead.
- [ ] Enable optional motion compression. Check both single and combined exports. Review background activity and battery restrictions on Realme UI if screen-off logging stops.


## Alpha 20 · Dashboard and 2104

- [ ] While parked, check each style in portrait and landscape. Resize one widget and check that the other orientation is unchanged. Reopen the app and confirm persistence.
- [ ] Start a Fuel analysis recording with Hyundai comparison and raw storage. Open Dashboard, rotate, then return to Live data. Confirm the same elapsed time and one saved recording. Verify that stale signals clear and editing is unavailable during recording.
- [ ] Log blower-only and AC-on/off intervals with markers. Compare 2104 b4 against MAP, RPM and controls. Compare the observed interval with the older 16.2 s median and check coverage of the other nine blocks.
- [ ] Use a passenger or a saved drive to validate stable gear ratios. Do not adjust settings while moving. Check the provisional fifth ratio of 32 rpm per km/h at multiple steady speeds.


### Phase 3B validation

The December 20 drive had the cabin blower on speed 1 with an uncertain switch-off near the end. Low beams were on with occasional high beams. Do not label the final section as a known unloaded baseline.

- [ ] Compare 2104 byte index 4 against observed radiator fan and compressor cycles while parked. The current hypotheses are 00 for neither, 20 for fan only and 27 for both (hex). Keep the blower fixed while changing AC and record switch times separately from actual compressor cycling.
- [ ] Check that unknown states display a dash and that gaps do not add activity time. Compare duty against covered time.
- [ ] Review the traffic recording for near-stall markers at 536 and 494 rpm and eight voltage dip events. Use saved data to check these thresholds without inducing stalls.
