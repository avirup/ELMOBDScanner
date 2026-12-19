# Hyundai Eon vehicle integration and test plan

Companion to the [SRS](SRS.md). The 17 December 2026 observations came from prior Car Scanner sessions. The test steps below remain pending for ELMOBDScanner. Use the readings for comparison, never as factory limits or hard-coded capabilities.

## Stationary baseline

Hyundai Eon D-Lite+, October 2012, BS IV, 814 cc naturally aspirated inline three-cylinder petrol, five-speed manual, E20 reported, about 41,000 km and 12 km/L. The ₹299 DETACHI Mini connected to the engine ECU through the Samsung Galaxy S23 and sustained live monitoring under different loads. The aftermarket head unit could not discover it. Verify the Realme 8s 5G separately. Transport, firmware, active protocol and sustained rate remain unknown.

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

## Field acceptance checklist

- [ ] Exercise read-only Modes 01 (live), 02 (freeze frame), 03 (stored), 06 (monitor results), 07 (pending), 09 (vehicle and ECU information) and 0A (permanent). Distinguish valid empty results from no reply. Do not clear codes or assume ABS, airbags, EPS, BCM, individual misfire counters or proprietary access.
- [ ] Run [benchmarks B01–B12](SRS.md#13-release-01--scanner-and-ecu-capability-analyzer). Compare achieved RPM and speed rates under mixed load. Verify adaptive polling reduces lower priorities first. Start logging before driving and inspect results after parking.
- [ ] Test Bluetooth interruption and ignition cycling while parked. Verify automatic reconnect, source and protocol revalidation, gap recording and offline persistence after restart.
- [ ] In replay, exercise NO DATA, STOPPED, ERROR, timeouts and truncated replies. Preserve errors and sample age. Confirm valid zero readings survive and missing data never becomes zero.
- [ ] Verify direct rate → MAF → configurable speed-density fallback, E20 assumptions, enrichment, possible fuel cut, full-tank calibration and integrated trip economy using [the fuel model specification](SRS.md#part-v--fuel-consumption). Test L/h at rest, GPS fallback and loss of both speed sources.
- [ ] Compare tachometer, speedometer, coolant, both voltages, fuel, distance, health trends and fault displays against timestamped logs. Verify CSV round-trip and measured versus estimated labels.
- [ ] Save the profile locally and export raw replies, adapter ID, protocol, per-source bitmaps, individual statuses, request and response timestamps, latency distributions, error counts and recommended polling rates. Redact identifiers before sharing.

For each run retain the date, phone, test ID, conditions, expected behaviour, observed outcome, evidence file and pass, fail or untested status. Separate scanner limitations from app defects and list unresolved questions.
