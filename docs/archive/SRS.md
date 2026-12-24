# ELMOBDScanner for the Hyundai Eon

> **Archived.** Kept for history. Start with the [current documents](README.md).

**Software requirements specification and technical design · Version 0.5 · December 2026**

**Current scope — build one debug APK for the Realme and verify it manually on the Eon.** Follow [the implementation plan](#part-xii--implementation-plan) for delivery order. P0–P3 express product priorities across phases. The full catalogue, architecture and experimental designs describe longer-term goals. Start with one Android app module, one vehicle, one adapter and a single portrait scanner screen.

The 19 December 2026 field session establishes the hardware baseline in section 13. Earlier observations came from Car Scanner. Advertised support and verified readings are tracked separately.

[Requirements](#part-i--scope) · [Features](#part-ii--functional-requirements) · [Parameters](#part-iii--parameter-catalogue) · [Hardware](#part-iv--hardware-characterization) · [Fuel](#part-v--fuel-consumption) · [Health](#part-vi--vehicle-health) · [Architecture](#part-vii--technical-architecture) · [Polling](#part-viii--acquisition-scheduler) · [Storage](#part-ix--logging-and-storage) · [Android](#part-x--dedicated-device) · [Testing](#part-xi--testing) · [Roadmap](#part-xii--implementation-plan) · [Coverage](#part-xiii--commercial-scanner-coverage) · [Risks](#part-xiv--risks) · [Documentation](#part-xv--documentation) · [Open questions](#part-xvi--open-questions)

## Part I — Scope

### 1. Project definition

| Property | Working baseline |
|---|---|
| Vehicle | Hyundai Eon D-Lite+, October 2012, BS IV |
| Engine | 814 cc, naturally aspirated, inline three-cylinder four-stroke MPI petrol |
| Transmission | Five-speed manual |
| Fuel | E20 reported, actual blend unknown |
| Usage | About 41,000 km on the odometer, 12 km/L and 1,000 km/month |
| Ownership horizon | Another five years, potentially 60,000 km of observations |
| Dashboard | Realme 8s 5G in a removable phone holder, Android 13 (API 33), Realme UI 4.0 |
| Hardware | MediaTek Dimensity 810 octa-core, 6 GB RAM, approximately 20 GB free storage |
| Power | Phone battery during driving. Cigarette lighter socket available, no USB charger installed. ELM327 stays powered after key removal |
| Reference phone | Samsung Galaxy S23, successful Car Scanner connection |
| Adapter | [DETACHI Mini ELM327](https://amzn.in/d/0imc58FQ), ₹299, advertised V2.1, Bluetooth Classic/SPP verified |
| Platform | Native Kotlin Android, offline local storage, no subscription, personal use first with possible distribution |

The aftermarket head unit cannot discover the scanner. The dedicated phone should coexist with wireless Android Auto through Headunit Reloaded. Capture a baseline before mechanical refurbishment to investigate weak acceleration, hill climbing, low mileage, AC vibration and possible charging issues.

### 2. Objectives

| ID | Objective | Outcome |
|---|---|---|
| OBJ-01 | Instrumentation | Supplement the factory cluster |
| OBJ-02 | Diagnostics | Identify ECU faults and abnormal conditions |
| OBJ-03 | Acquisition | Preserve repeatable measurements for Python and MATLAB |
| OBJ-04 | Fuel analysis | Estimate, calibrate and evaluate consumption |
| OBJ-05 | Condition monitoring | Track changes with age and use |
| OBJ-06 | Experiments | Measure the effects of servicing and repairs |

### 3. Design principles

1. Discover capabilities experimentally.
2. Preserve raw measurements for later recalculation.
3. Identify the source of every displayed value.
4. Operate offline without accounts.
5. Keep routine vehicle diagnostics read-only.
6. Handle invalid data, missing sensors and connection loss explicitly.
7. Minimize interaction during daily use.
8. Display uncertainty and avoid false precision.
9. Keep the adapter replaceable.
10. Version models and calibrations for historical comparisons.

## Part II — Functional requirements

P0 covers foundations, P1 essential app functions, P2 advanced features and P3 future expansion.

### 4. Communication and adapter management

| ID | Requirement | Priority |
|---|---|---|
| COM-01 | Discover compatible Bluetooth devices | P0 |
| COM-02 | Connect to a paired device | P0 |
| COM-03 | Capture reported firmware | P0 |
| COM-04 | Test actual adapter command behaviour | P0 |
| COM-05 | Identify the vehicle protocol | P0 |
| COM-06 | Measure latency and throughput | P0 |
| COM-07 | Detect malformed, partial and delayed replies | P0 |
| COM-08 | Recover from communication failures | P0 |
| COM-09 | Reconnect automatically | P1 |
| COM-10 | Store multiple adapter profiles | P2 |
| COM-11 | Export raw communication transcripts | P0 |
| COM-12 | Support alternative BLE adapters | P3 |
| COM-13 | Support Wi-Fi adapters | P3 |

Test behaviour even after an OK response. Clones can misidentify firmware, truncate long or multi-ECU replies, mishandle timeouts or disconnect under sustained load.

### 5. Vehicle discovery and profiling

| ID | Requirement | Priority |
|---|---|---|
| VEH-01 | Determine active protocol | P0 |
| VEH-02 | Identify responding ECU addresses where possible | P0 |
| VEH-03 | Read standard PID support bitmaps | P0 |
| VEH-04 | Validate individual advertised PIDs | P0 |
| VEH-05 | Identify available diagnostic services through safe read requests | P0 |
| VEH-06 | Retrieve VIN when available | P1 |
| VEH-07 | Persist vehicle capability profiles | P0 |
| VEH-08 | Compare subsequent scans | P1 |
| VEH-09 | Allow manual vehicle details | P1 |
| VEH-10 | Support documented manufacturer-specific parameters | P2 |
| VEH-11 | Maintain a manual odometer reference | P1 |

| Status | Evidence |
|---|---|
| Verified | Successfully read and decoded |
| Advertised | Support bit set, validation pending |
| Conditional | Valid under specific conditions |
| Unreliable | Intermittent or inconsistent |
| Unsupported | Explicit evidence of lack of support |
| Adapter-limited | Adapter prevents reliable retrieval |
| Unknown | Insufficient evidence, including an isolated timeout |
| Derived | Computed from available data |
| External | Phone sensor or user input |

### 6. Real-time instrumentation

| ID | Requirement | Priority |
|---|---|---|
| DASH-01 | Digital tachometer | P1 |
| DASH-02 | Digital speedometer | P1 |
| DASH-03 | Coolant gauge | P1 |
| DASH-04 | Voltage gauge | P1 |
| DASH-05 | Instantaneous consumption | P1 |
| DASH-06 | Average trip economy | P1 |
| DASH-07 | Engine load | P1 |
| DASH-08 | Trip distance and time | P1 |
| DASH-09 | Configurable warnings | P1 |
| DASH-10 | Custom layouts | P2 |
| DASH-11 | Day and night themes | P1 |
| DASH-12 | Estimated gear | P2 |
| DASH-13 | Data age and connection state | P0 |
| DASH-14 | Historical graphs | P1 |
| DASH-15 | Default to portrait. Only dashboard screens may use landscape | P1 |
| DASH-16 | Offer automatic rotation, portrait lock and landscape lock. Remember the dashboard preference and last dashboard orientation | P1 |
| DASH-17 | Preserve the Bluetooth session, recording, trip ID, elapsed time and accumulated distance and fuel across rotation | P1 |
| DASH-18 | Show phone battery percentage separately from ECU and adapter voltages | P1 |

Driving, engine health, economy and electrical dashboards must support both layouts. Keep raw data, engineering plots, sensor lists, diagnostics, scanner setup, trip history, analysis, exports and settings in portrait. Opening a portrait screen must preserve the saved dashboard setting. When returning in automatic mode, follow the current device orientation where available.

**Driving view** with illustrative values. An asterisk marks estimates or calculations.

```text
┌────────────────────────────────────────────────────┐
│ EON                CONNECTED                 18:42 │
│       2,170 RPM                 52 km/h    Gear 4* │
│       ███████████░░░░░░░░░░                        │
├─────────────────┬─────────────────┬────────────────┤
│ Instant*        │ Trip average*   │ Coolant        │
│ 16.8 km/L       │ 12.4 km/L       │ 94 °C          │
│ Voltage         │ Load            │ Distance       │
│ 13.6 V          │ 42%             │ 18.2 km        │
├─────────────────┴─────────────────┴────────────────┤
│ REC   00:32:15                Fuel used*  1.47 L   │
└────────────────────────────────────────────────────┘
```

| Additional view | Instruments |
|---|---|
| Engine health | RPM, coolant, IAT, MAP, load, STFT, LTFT, oxygen voltage, fuel status, ignition timing, ECU voltage |
| Economy | Instant and average km/L, L/h, total and idle litres, cost, history, distance, moving versus stationary fuel |
| Electrical | ECU and adapter voltage, trend, RPM correlation, extrema, load annotations and baseline |
| Engineering | Multi-axis graphs, raw hex, rates, latency, reliability, ECU identity, correlations and annotations for parked or passenger use |

Navigation should include home and connection status, scanner, dashboard, sensor list, graphs, diagnostics, recorder, trips, analytics, vehicle garage, troubleshooting terminal and settings for units, thresholds and sampling.

## Part III — Parameter catalogue

### 7. Catalogue structure

Version each definition with a stable ID, display name, service, PID or vendor ID, ECU, response length, decoder, unit, physical range, priority, support status, source, validation rules, dependencies and model version. Requests below include the service byte. A and B are unsigned data bytes. Actual availability must be established on the car.

### 8. Engine and operating parameters

| Request | Parameter | Unit | Evidence | Priority | Decode where specified |
|---|---|---|---|---|---|
| 010C | RPM | rpm | Observed | P0 | (256A + B)/4 |
| 010D | Speed | km/h | Observed stationary | P0 | A |
| 0105 | Coolant | °C | Observed | P0 | A − 40 |
| 010F | Intake air temperature (IAT) | °C | Observed | P0 | A − 40 |
| 010B | Manifold absolute pressure (MAP) | kPa | Observed | P0 | A |
| 0104 | Calculated load | % | Observed | P0 | 100A/255 |
| 0111 | Absolute throttle | % | Observed | P0 | 100A/255 |
| 010E | Ignition advance | ° | Observed | P1 | A/2 − 64 |
| 0110 | Mass airflow (MAF) | g/s | Not advertised | P0 | (256A + B)/100 |
| 011F | Runtime since start | s | Observed | P1 | 256A + B |
| 0133 | Barometric pressure | kPa | Observed | P1 | — |
| 0142 | Module voltage | V | Observed | P0 | (256A + B)/1000 |
| 0143 | Absolute load | % | Observed | P2 | — |
| 0145 | Relative throttle | % | Observed | P2 | — |
| 0149 | Accelerator pedal position D | % | Not advertised | P2 | 100A/255 |
| 0146 | Ambient temperature | °C | Not advertised | P2 | — |
| 015C | Oil temperature | °C | Not advertised | P2 | — |

### 9. Fuel and combustion

| Request | Parameter | Unit | Evidence | Priority |
|---|---|---|---|---|
| 0103 | Fuel system status | State | Observed | P0 |
| 0106 | Short-term trim (STFT), bank 1 | % | Observed | P0 |
| 0107 | Long-term trim (LTFT), bank 1 | % | Not advertised | P0 |
| 010A | Fuel pressure | kPa | Not advertised | P2 |
| 0113 | Oxygen sensors present | Bitmap | Advertised | P1 |
| 012E | Commanded evaporative purge | % | Advertised | P1 |
| 0114 | Bank 1 sensor 1 oxygen voltage and trim | V, % | Voltage observed, trim pending | P0 |
| 0115 | Bank 1 sensor 2 oxygen voltage and trim | V, % | Not advertised | P1 |
| 012F | Tank level | % | Not advertised | P1 |
| 0144 | Commanded equivalence ratio | Ratio | Not advertised | P1 |
| 0151 | Fuel type | Enum | Not advertised | P2 |
| 0152 | Ethanol content | % | Not advertised | P2 |
| 015E | Fuel rate | L/h | Not advertised | P0 |
| Hyundai | Injector pulse width | ms | Research | P1 |
| Hyundai | Fuel cut | State | Research | P1 |
| Hyundai | Knock retard | ° | Research | P2 |
| Hyundai | AC compressor request | State | Research | P2 |

### 10. Diagnostic requests

| Request | Function | Priority |
|---|---|---|
| 0101 | Malfunction indicator lamp (MIL), DTC count, readiness | P0 |
| 011C | OBD compliance | P0 |
| 0121 | Distance with MIL on | P1 |
| 0130 | Warm-ups since clear | P1 |
| 0131 | Distance since clear | P1 |
| 0141 | Current cycle readiness | P1 |
| 014D | Time with MIL on | P2 |
| 014E | Time since clear | P2 |
| Mode 02 | Freeze frame | P1 |
| Mode 03 | Stored emissions trouble codes | P1 |
| Mode 05 | Oxygen monitoring where applicable | P2 |
| Mode 06 | Onboard monitoring tests | P2 |
| Mode 07 | Pending codes | P1 |
| Mode 09 | Vehicle and calibration information | P1 |
| Mode 0A | Permanent codes where supported | P1 |
| Mode 04 | Clear eligible diagnostic information | P2 protected |

Keep all vehicle requests read-only. Exclude Mode 04 from the lean plan. Any later proposal to clear codes must address consent and the loss of diagnostic evidence and readiness history.

### 11. Adapter-level commands

| Command | Purpose |
|---|---|
| ATI | Reported identity |
| AT@1 | Description if supported |
| ATDP / ATDPN | Active protocol description and number |
| ATRV | Adapter supply voltage |
| ATIGN | Ignition if implemented and wired |
| ATZ | Adapter reset |
| ATE0 / ATL0 / ATS0 | Disable echo, linefeeds and spaces respectively |
| ATH0 / ATH1 | Hide headers initially, then show them for source attribution |
| ATSP0 | Automatic protocol selection |

Preserve every response. Distinguish ATRV from ECU-reported 0142 and independent terminal voltage measured with a multimeter.

### 12. Derived and external measurements

| Output | Inputs | Expected confidence |
|---|---|---|
| Trip distance | Integrated speed | High after validation |
| GNSS distance | Phone position | High with good reception |
| Instant economy | Speed and fuel rate | Model-dependent |
| Average economy | Total distance and fuel | Model-dependent |
| Fuel used and cost | Integrated flow and unit price | Calibration-dependent |
| Acceleration | Speed and time | Moderate |
| Gear | Learned RPM/speed ratios | High with clutch engaged |
| Manifold vacuum | Barometric pressure minus MAP | High with valid inputs |
| Airflow | MAP, IAT, RPM, VE | Moderate after calibration |
| Idle duration | RPM and speed | High |
| Warm-up time | Coolant and time | High |
| Engine revolutions | Integrated RPM | High |
| Moving average speed | Distance and moving time | High |
| Power and torque | Airflow or dynamics | Defer until validated |
| Gradient | GNSS elevation and filtered motion | Variable |
| Vibration | Accelerometer | Mount-dependent |

## Part IV — Hardware characterization

### 13. Release 0.1 — Scanner and ECU capability analyzer

Deliver a read-only scanner with a local capability summary and timestamped CSV export. Establish transport, adapter behaviour, protocol, ECU sources where available, live signals and basic throughput. Use the [Phase 1 field checklist](EON_INTEGRATION.md#phase-1-field-checklist). The complete benchmark matrix below is a reference for later investigation.

**Discovery sequence**

1. Select the paired device and identify Classic SPP or BLE. Connect and capture adapter identity and raw replies.
2. Follow the [Eon initialization and discovery test plan](EON_INTEGRATION.md#discovery-sequence). Start with headers off, then repeat discovery with headers on where supported.
3. Identify distinct sources. Follow each ECU's continuation bits independently.
4. Validate advertised live parameters individually. Record engine state, timeouts, negative replies and changing validity.
5. Benchmark single and mixed polling, test recovery and stability, save the profile and export evidence.

| ELM number | Protocol |
|---|---|
| 1, 2 | SAE J1850 PWM, VPW respectively |
| 3 | ISO 9141-2 |
| 4, 5 | ISO 14230-4 KWP2000 slow and fast initialization |
| 6, 7 | ISO 15765-4 CAN 500 kbit/s, 11-bit and 29-bit respectively |
| 8, 9 | ISO 15765-4 CAN 250 kbit/s, 11-bit and 29-bit respectively |

The Eon used CAN. Keep auto-selection for subsequent connections.

| Bitmap request | Hexadecimal PID range |
|---|---|
| 0100 | 01–20 |
| 0120 | 21–40 |
| 0140 | 41–60 |
| 0160 | 61–80 |
| 0180 | 81–A0 |
| 01A0 | A1–C0 |
| 01C0 | C1–E0 |

| Test | Condition | Measurement |
|---|---|---|
| B01 | Ignition off | Adapter availability |
| B02 | Ignition on, engine off | ECU discovery |
| B03 | Idle | RPM-only throughput |
| B04 | Idle | RPM and speed |
| B05 | Idle | Five parameters |
| B06 | Idle | Ten parameters |
| B07 | Normal trip | Adaptive scheduler performance |
| B08 | Screen off | Background continuity |
| B09 | Ignition cycle | Recovery time |
| B10 | Bluetooth interruption | Reconnect behaviour |
| B11 | Extended normal drive | Sustained stability |
| B12 | Repeat on S23 | Phone-dependent differences |

Record successful requests/s, achieved Hz per PID, mean, median, p95 and p99 response latency, timeout and invalid response rates, reconnection time, longest gap and timestamp uncertainty. Include duration, sample count and requested PID set with each benchmark.

**Illustrative throughput** assumes equal scheduling and one PID per successful transaction.

| Requests/s | 2 PIDs | 5 PIDs | 10 PIDs | 20 PIDs |
|---|---|---|---|---|
| 4 | 2 Hz | 0.8 Hz | 0.4 Hz | 0.2 Hz |
| 8 | 4 Hz | 1.6 Hz | 0.8 Hz | 0.4 Hz |
| 15 | 7.5 Hz | 3 Hz | 1.5 Hz | 0.75 Hz |
| 25 | 12.5 Hz | 5 Hz | 2.5 Hz | 1.25 Hz |

At four requests/s, polling twenty parameters equally gives a five-second tachometer interval. Use measured capacity to recommend a profile.

**Eon reference profile · 19 December 2026** — DETACHI Mini over Bluetooth Classic SPP. ATI reported ELM327 v2.1. ATDP returned an incomplete AUTO description. ATDPN returned A6, identifying automatic ISO 15765-4 CAN, 11-bit, 500 kbit/s. ECU 7E8 returned these Mode 01 support maps.

| Request | Bitmap | Advertised data requests excluding continuation bits |
|---|---|---|
| 0100 | BC3EB013 | 0101, 0103, 0104, 0105, 0106, 010B, 010C, 010D, 010E, 010F, 0111, 0113, 0114, 011C, 011F |
| 0120 | 8005A001 | 0121, 012E, 0130, 0131, 0133 |
| 0140 | 68000000 | 0142, 0143, 0145 |

Phase 1E recorded 3,963 valid observations across 19 ECU requests and ATRV. Speed was zero throughout the stationary run. Check nonzero speed separately. The four additions 0113, 011C, 0121 and 012E await individual vehicle validation. LTFT, MAF and direct fuel rate were absent from these maps. Use speed-density for the Eon's future fuel model and calibrate against fills.

B03 achieved 98 valid RPM requests in 15 s (6.53 Hz). B04 achieved 49 RPM and 48 speed requests in 15 s (6.47 requests/s combined). The previous all-signal recorder averaged 4.79 requests/s and 4.18 s between RPM samples. Treat these as comparison data for 1F.

## Part V — Fuel consumption

### 14. Model selection

Prefer validated direct ECU rate (015E), then measured MAF (0110) with an AFR model, then speed-density using observed MAP, RPM and IAT. Keep injector pulse width experimental. Compare models on the same trips. Store selected method, model version, calibration and uncertainty with results.

### 15. Direct rate

For 015E, **Q = (256A + B) / 20** L/h. Instantaneous km/L = speed in km/h divided by Q for positive flow while moving. Use L/h at idle. Validate even ECU calculations against fill records.

Use fresh ECU speed first, then valid GPS speed when ECU speed is unavailable. Record the source and changes in source. If neither is usable, mark speed, affected distance and mileage unavailable. Never infer a stop from missing speed.

### 16. Measured airflow

**Q = 3600 × MAF / (AFR × ρ)** for MAF in g/s, fuel density ρ in g/L and actual air/fuel mass ratio AFR. Near stoichiometric closed-loop operation use AFR ≈ stoichiometric AFR × λ where justified.

| Property | Preliminary assumption |
|---|---|
| Petrol stoichiometric AFR | 14.7 |
| Ethanol stoichiometric AFR | 9.0 |
| E20 stoichiometric AFR | About 13.5 |
| E20 density | 740–780 g/L |
| Actual ethanol fraction | Unknown unless independently established |

Make these configurable and retain history. Base petrol, blend and temperature matter. Independently check Hyundai guidance for the specific 2012 Eon before drawing conclusions about E20 material compatibility.

### 17. Speed-density model

For a four-stroke engine, airflow in kg/s is

$$
\dot m_{air}=\frac{P_{MAP} V_d N \eta_v}{120 R T}
$$

Use absolute MAP in Pa, total displacement 0.000814 m³, N in rpm, effective volumetric efficiency ηᵥ as a fraction, R = 287.05 J/(kg·K), and T = IAT in °C + 273.15. Displacement includes all three cylinders. Convert kg/s to g/s before applying section 16.

At observed 865 rpm and 31 kPa, assume 40 °C IAT, 75% effective VE, 755 g/L fuel, stoichiometric AFR 13.5 and λ = 1. This gives about **1.52 g/s air and 0.54 L/h fuel**. These are illustrative estimates.

Start with fixed VE and global calibration. Next fit a few regional corrections. Only develop a full lookup table with adequate independent reference data. Tank totals alone cannot identify every cell.

| Candidate VE map axis | Breakpoints |
|---|---|
| MAP in kPa | 25, 35, 45, 55, 65, 75, 85, 95 |
| RPM | 850, 1500, 2000, 2500, 3000, 4000, 5000 |

All 56 cells begin uncalibrated. Account for cold starts, warm-up, open-loop acceleration, closed-loop cruising, deceleration fuel cut, engine braking, AC idle, heat soak, throttle transients and stale inputs. Narrowband oxygen voltage cannot quantify continuous AFR. Applying fuel trims without understanding the model can double-count corrections.

### 18. Injector pulse width

For one sequential injection per cylinder per four-stroke cycle,

$$
Q=\frac{q_{inj}\,n_{cyl}\,N\,PW_{effective}}{2{,}000{,}000}
$$

Q is L/h, injector rating is cc/min per injector, cylinder count is three, N is rpm and effective pulse width is ms. Verify part number, flow, pressure differential, injection strategy, multiple events, voltage-dependent dead time and whether the ECU pulse includes it. Voltage variation matters here.

### 19. Integrating distance and fuel

For adjacent valid samples spaced Δt seconds apart, independently integrate rate and speed on their respective timelines.

$$
F=\sum_i\frac{Q_i+Q_{i-1}}{2}\frac{\Delta t_i}{3600}
\qquad
D=\sum_j\frac{v_j+v_{j-1}}{2}\frac{\Delta t_j}{3600}
$$

**Trip km/L = D / F** over matched coverage with positive accumulated fuel. Never average instantaneous ratios. Include idle fuel. Distinguish zero flow, cut-off, engine off and missing readings. Flag gaps and trip interruptions, avoid integrating across long gaps and suppress undefined ratios.

### 20. Refuelling and calibration

Record date, odometer, quantity, price per litre, blend, full-tank flag, optional station and notes, estimated consumption and logging coverage. Example entry — 41,350 km, 25.60 L, E20, full tank.

For complete fill-to-fill intervals, K = actual litres / estimated litres. Corrected rate = K × model rate. Preserve both series. Include intervening partial fills, flag missed trips and inconsistent fill levels, calibrate across several tanks and validate on separate intervals.

| Metric | Initial target | Mature target |
|---|---|---|
| Trip distance | Within 5% | Within 2% |
| Multi-tank consumption | Within 15% | Within 5% |
| Individual tank | Within 15% | Within 8% |
| Instantaneous flow | Characterize uncertainty | Validate against independent reference if available |

These are objectives subject to sensor availability and reference quality.

## Part VI — Vehicle health

### 21. Initial observations

See the [17 December 2026 baseline](EON_INTEGRATION.md#stationary-baseline) for the paired measurements, voltage sources and test conditions.

| Prior reading | Interpretation and follow-up |
|---|---|
| 865 rpm warm idle | Plausible, compare stability across loads |
| 87–101 °C coolant | Check fan cycling and recovery |
| 31 kPa idle MAP | Compare with local atmospheric pressure |
| STFT −5.47% to +0.78% | Modest observed correction, examine LTFT across operating regions |
| Oxygen 0.13–0.75 V | Activity observed, verify sensor identity, switching and fuel state |
| 14.03 V warm-up | Charging indicated at that moment, measure duration |
| 13.23 V warm idle | Compare ECU and terminals |
| 12.91 V with AC | Check load response |
| 12.73 V at 2,170 rpm loaded | Prioritize independent battery-terminal measurement |
| No reported DTCs | Mechanical faults remain possible |
| Closed loop observed | Check across driving conditions |

These samples alone cannot diagnose a component. Verify loaded voltage independently with a suitable multimeter before waiting for app development.

### 22. Charging system investigation

Record RPM, ATRV, 0142, coolant, runtime, AC, headlights, blower, cooling fan and battery-terminal references. Annotate manually where necessary. Plot voltage against RPM, elapsed time and load.

| Test | State | Load |
|---|---|---|
| E01 | Rested, off | Accessories off |
| E02 | Ignition on | Engine off |
| E03 | Cold idle | Minimal |
| E04 | Warm idle | Minimal |
| E05 | Warm idle | AC |
| E06 | Warm idle | Headlights and blower |
| E07 | About 2,000 rpm | Minimal |
| E08 | About 2,000 rpm | Combined normal load |
| E09 | Driving | Typical |
| E10 | Driving | AC and headlights |

Use independent instruments for alternator ripple and minimum cranking voltage. OBD polling can miss both.

### 23. Condition indicators

Track trends before considering any aggregate score. Compare warm idle RPM variance, idle and matched-load MAP, LTFT trends, STFT distribution, coolant warm-up and cycling, oxygen switching, ignition advance, idle fuel, voltage, matched-route economy and DTC history. Recommend investigation when a baseline shifts. Avoid inferring component failure from one indirect signal.

### 24. AC vibration experiment

Synchronize three-axis acceleration with RPM, MAP, load, throttle, voltage, coolant, trims and AC state. Analyze RMS, peaks, spectra, dominant frequencies, vibration versus RPM, compressor engagement, idle recovery and engine mount changes in MATLAB.

Four-stroke three-cylinder firing frequency = RPM × 3 / 120 Hz.

| Order at 865 rpm | Hz |
|---|---|
| Half | 7.21 |
| Crankshaft | 14.42 |
| Firing | 21.63 |
| Second | 28.83 |
| Third | 43.25 |

Target 100–200 Hz measured accelerometer sampling for stationary idle experiments if supported. Control orientation, mount stiffness, aliasing, filtering and cabin resonance. Check actual timestamps and Android sensor limits.

### 25. Refurbishment comparisons

Name baseline, intervention and follow-up periods. Record time and odometer for charging inspection, ignition, intake and fuel service, mount replacement, clutch inspection and other work. Capture intermediate data between repairs when practical.

For each metric retain before, after and change. Compare idle RPM variance, MAP, fuel rate, vibration RMS, AC voltage, mean LTFT, matched-route economy, acceleration over a defined interval, hill speed and warm-up time. Control route, gradient, payload, AC, traffic, fuel blend, tyre pressure, gear, engine temperature and weather. Run performance tests only in lawful, suitable conditions with no phone interaction while driving.

## Part VII — Technical architecture

### 26. Stack

| Responsibility | Proposed technology |
|---|---|
| Language and build | Kotlin, Gradle Kotlin DSL, GitHub |
| Presentation | Jetpack Compose, Material 3, automotive styling, Compose Canvas graphs |
| Architecture | Layered design, MVVM presentation, manual constructor injection initially |
| Concurrency | Coroutines, StateFlow for current state and SharedFlow for events |
| Communication | Native Android Bluetooth and foreground acquisition service |
| Persistence | Room/SQLite, batched telemetry or segmented files, DataStore preferences |
| Verification | Compile debug APKs and check behaviour manually on the Realme and Eon |
| Interchange | CSV, JSON, JSON Lines for Python and MATLAB |

Use API 33 as the primary device test level. Consider minimum API 26 for broader distribution. Select compatible SDK, Gradle, Kotlin and JDK versions together at initialization.

### 27. Layers and ownership

```text
Dashboard · diagnostics · trips · charts · settings
                         ↓
Connection · trips · alerts · exports · profiles · experiments
                         ↓
PID definitions · fuel · gear · health · statistics · units
                         ↓
Scheduler · decoder · validator · timing · queue · recovery
             ↙                              ↘
Bluetooth adapter                    Room / files / calibration
             ↓
        ELM327 → ECU
```

The foreground acquisition service owns the sole adapter connection. Dashboard, logger, charts and diagnostics share its measurements and request queue. Keep decoding, fuel calculations and mathematical analysis in pure Kotlin where practical for hardware-independent tests.

### 28. Logical components

| Component | Responsibility |
|---|---|
| transport | Physical communication abstraction |
| elm327 | Framing, commands and initialization |
| obd | Service requests and response parsing |
| discovery | Protocol and capabilities |
| acquisition | Scheduling and sampling |
| catalogue | PID definitions and units |
| telemetry | Timestamped measurements and quality |
| fuel | Models and calibration |
| diagnostics | Codes and readiness |
| trips | Automatic journey management |
| storage | Persistence and retention |
| export | Analysis packages |
| vehicle | Profiles and maintenance |
| sensors | GNSS and motion |
| analytics | Statistics and comparisons |
| ui | Android screens |

These boundaries can initially share Gradle modules.

### 29. Connection lifecycle

Disconnected → connecting → adapter initialization → ECU discovery → capability validation → ready → streaming. On degraded communication or ECU sleep, enter recovery and reconnect as appropriate.

Distinguish Bluetooth disconnection, unresponsive adapter, unavailable ECU, ignition off, protocol failure, unsupported PID, ECU timeout, invalid response, temporary corruption and degraded streaming. A disconnect alone does not establish engine shutdown.

## Part VIII — Acquisition scheduler

### 30. Profiles

Phase 1F uses relative weights scaled by available throughput. Missing signals consume no slots. The remaining periodic signals share a combined weight of 0.2.

| Profile | Priority weights |
|---|---|
| Driving | RPM 2.5, speed 1.5, MAP 1, ECU voltage 0.33, coolant 0.2, load 0.2, IAT 0.1 |
| Fuel analysis | RPM and MAP 1.8 each, speed 1, fuel status and throttle 0.4 each, IAT and STFT 0.2 each |
| Electrical | ECU and adapter voltage 2.4 each, RPM 0.8, load 0.2 |
| Engine diagnostics | RPM 1.3, oxygen 1, MAP and STFT 0.9 each, timing 0.6, throttle and purge 0.4 each, load 0.3 |

Performance, thermal, vibration and custom profiles remain future options.

### 31. Scheduling rules

Serialize requests. Interleave initial reads, then use weighted scheduling without the old fixed 50 ms pause. Collect 0113, 011C, 0121, 0130 and 0131 once per recording after a valid response. Back off invalid completed requests from 2 s to 60 s, clearing the penalty on success. Stop on missing prompt to avoid misattribution. Display age and valid transactions per elapsed recording second. Multiple rows from one request count once. Keep the benchmark independent.

Render independently of polling. A 60 fps gauge can smooth 2 Hz updates visually. Log original samples unchanged.

## Part IX — Logging and storage

### 32. Data layers

Keep raw transactions with timing, decoded engineering values and versioned derived estimates separately identifiable. Support automatic and manual recording, optional GNSS, screen-off operation, connection interruption markers, historical playback and reprocessing old trips with new fuel models.

### 33. Entities

| Group | Entities and purpose |
|---|---|
| Identity | Vehicle specifications, Adapter characteristics, CapabilityProfile, ECU addresses, ParameterDefinition |
| Collection | Session connection lifecycle, Trip journey, Measurement samples, RawTransaction, DerivedMeasurement |
| Diagnostics | DiagnosticSnapshot for codes and readiness, DiagnosticEvent for appearances and disappearances |
| History | Refuelling, Calibration, MaintenanceEvent, Experiment, Annotation, Alert |
| Export | ExportRecord for package history |

### 34. Measurement records

Retain session, trip, ECU and parameter IDs, sequence number, UTC and monotonic timestamps, request send and response receive times, raw bytes or transaction reference, decoded value, unit, quality, latency, source and model version. ECU acquisition time is generally unknown. Preserve the observation interval so downstream analysis can assess alignment.

### 35. CSV formats

Prefer long form for analysis. Illustrative independent sample times follow.

| Elapsed ms | Parameter | Value | Unit | Source | Quality |
|---|---|---|---|---|---|
| 100 | RPM | 865 | rpm | ECU | Valid |
| 188 | MAP | 31 | kPa | ECU | Valid |
| 279 | IAT | 40 | °C | ECU | Valid |
| 361 | RPM | 871 | rpm | ECU | Valid |
| 459 | Voltage | 13.23 | V | ECU | Valid |

Offer a separate wide export for plotting. This independent example illustrates the layout.

| Time s | RPM | MAP kPa | IAT °C | Voltage V | Fuel L/h |
|---|---|---|---|---|---|
| 0.0 | 865 | 31 | 40 | 13.23 | 0.54 |
| 0.5 | 871 | 32 | 40 | 13.21 | 0.56 |
| 1.0 | 862 | 31 | 40 | 13.25 | 0.54 |

Record resampling frequency, interpolation, maximum age, missing-data policy and calculation version. Never silently substitute zeros for missing data.

### 36. Export package

```text
EON_Trip_YYYYMMDD_HHMMSS/
├── metadata.json
├── vehicle.json
├── adapter.json
├── capabilities.json
├── parameter_catalogue.json
├── raw_transactions.jsonl
├── measurements.csv
├── measurements_resampled.csv
├── derived_parameters.csv
├── gps.csv
├── accelerometer.csv
├── diagnostics.json
├── events.csv
├── calibration.json
└── summary.json
```

Export by trip, date range, experiment or entire history. Offer redaction of GPS, VIN and identifying details including data embedded in raw responses.

### 37. Capacity planning

At 1,000 km/month and 25 km/h average, 40 hours at ten observations/s yields 1,440,000 observations/month.

| Bytes per observation | Monthly | Five years |
|---|---|---|
| 32 | 46 MB | 2.76 GB |
| 64 | 92 MB | 5.53 GB |
| 128 | 184 MB | 11.06 GB |

Allow extra space for raw transcripts, indexes, backups, GNSS and motion. Append in batches, segment and compress completed sessions, configure retention, offer manual archives, warn on low space and recover after crashes. Reserve 200 Hz motion recording for experiments.

For the reported 20 GB free, provisionally budget 0.5 GB for app overhead, 2 GB for active telemetry, 7 GB for compressed history, 2 GB for raw logs, 1 GB for GNSS and motion experiments, 0.5 GB for temporary exports and 7 GB of free space. Revisit these estimates after measuring actual recording rates. Check available space at runtime.

## Part X — Dedicated device

### 38. Automatic trips

On launch or manual monitoring start, automatically connect to the known adapter and check ECU availability. If only the adapter responds, back off to bounded, low-frequency retries. Start automatic trip recording on sustained fresh running RPM. Allow manual start and stop for stationary tests. Keep manual stop in effect until monitoring is rearmed.

| State | Condition |
|---|---|
| Parked | No active session |
| Connecting | Adapter connection in progress |
| ECU awake | ECU available, valid zero RPM, engine stationary |
| Running | Engine operation confirmed |
| Moving | Above configured speed threshold |
| Idling | Engine running, vehicle stationary |
| Interrupted | Temporary loss of data |
| Stopped | Engine stop confirmed |
| Finalizing | Flush and compute summary |

Bluetooth indicates adapter availability only. Use fresh RPM as the primary engine signal, supported by ECU responsiveness, runtime progression where available, speed and voltage trends. The ECU reported 12.73 V at 2,170 rpm under load, so voltage alone cannot determine engine state. Zero speed with running RPM means idle. Missing RPM remains unknown.

Start a configurable stop grace period on repeated valid zero RPM while stationary. On lost telemetry, mark a gap and attempt automatic reconnection within a bounded recovery window. Resume the same trip if running data returns in time. On confirmed stop after the grace period, or prolonged loss after recovery expires, save the summary with the appropriate end reason, flush records, stop polling, disconnect and release wake resources. Mark prolonged loss as interrupted with an uncertain end time. Avoid reconnecting indefinitely to the powered adapter while parked.

### 39. Android constraints

On Android 13 request BLUETOOTH_CONNECT for paired-device access and BLUETOOTH_SCAN when discovering devices. Request location for GPS features only as needed. Explain POST_NOTIFICATIONS for visible recording status and maintain the required foreground service notification. Handle denial with a clear recovery action and keep offline history accessible.

Verify Bluetooth and GNSS permissions, foreground service types, notification visibility, background launch and reboot restrictions, Realme UI battery optimization, process termination, autostart settings, wake locks, screen-off behaviour, reconnects, charging heat and thermal throttling. A persistent notification, one-time setup or manual launch after reboot may be necessary.

### 40. Battery and mounting

Support operation without external power. Keep the display awake only while the dashboard is visible and active. Allow intentional screen-off logging. Offer adaptive brightness, a reduced refresh option and configurable low-battery warnings. Monitor reported battery temperature where available. Activate GPS only when needed and the accelerometer only during selected experiments.

Use the removable holder clear of sight lines, controls, pedals and airbags. Account for direct sunlight and charging heat. A future cigarette lighter USB adapter is optional. Retain factory instruments as the primary safety reference.

The owner normally removes the adapter between uses. Remember the paired scanner independently of the current connection. Treat unplugging as a normal disconnect, clear current engine state and offer manual reconnection without repeated idle retries. If left plugged in, the ELM327 remains powered after key removal. Disconnecting Bluetooth cannot guarantee adapter sleep. Measure standby current separately. An illustrative 30 mA draw consumes 0.72 Ah/day or 5.04 Ah/week. Recommend unplugging for extended parking until standby draw is known.

## Part XI — Testing

### 41. Manual verification

Implement one capability at a time. Compile after meaningful changes and fix build errors before handing over an APK. Install on the Realme and manually check the changed feature plus the connection and export paths already available. Commit stable milestones. Record the build, symptom and a short redacted log excerpt only when useful.

### 42. What to defer

Skip the ELM327 simulator, replay harness, automated unit, integration and UI suites, emulator matrix and GitHub Actions builds and tests. Reconsider a small targeted test if a specific defect recurs. Use the S23 only to isolate phone-specific behaviour. Preserve raw recordings locally for diagnosis without routinely reviewing full logs.

### 43. Manual checks that matter

Review outgoing requests against the read-only list before connecting. Compare a support bitmap and representative raw PID replies with the catalogue by hand. For example, 41 0C 0D 84 gives (13 × 256 + 132) / 4 = 865 rpm. Inspect NO DATA, STOPPED, ERROR, partial replies and timeouts when encountered. Missing readings must remain distinct from zero. Record unobserved cases as untested.

When fuel calculations arrive, independently check units, elapsed time, stationary consumption, gaps and aggregate mileage. At 2 L/h for 30 minutes, consumption is 1 L. Covering 15 km in that interval yields 15 km/L. Then compare with actual fills.

### 44. Manual acceptance reference

Use the applicable rows as features arrive. Phase 1 completion follows section 48.

| ID | Check | Pass condition |
|---|---|---|
| T01 | RPM | Exact known vectors |
| T02 | Temperature | Exact known vectors |
| T03 | Bitmap | All set bits decoded correctly |
| T04 | Duplicate responses | Separate sources when headers permit |
| T05 | Unsupported PID | No false valid measurement |
| T06 | Invalid response | Logged and rejected |
| T07 | Disconnect | Recovery without crash |
| T08 | Timestamps | Correct monotonic ordering |
| T09 | Fuel integration | Agrees with independent hand calculation over known intervals |
| T10 | Mileage | Correct aggregate ratio |
| T11 | Missing samples | Visible gaps |
| T12 | Storage interruption | Committed records recoverable |
| T13 | CSV round trip | Original timestamps and values recoverable |
| T14 | Raw capture | Manually decoded samples agree with displayed and exported values |
| T15 | Screen off | Continuous controlled recording |
| T16 | Monitoring | No unintended state-changing ECU requests |
| T17 | Rotate during recording and open settings | Dashboard supports both orientations, settings stays portrait, one continuous session with no duplicate or reset totals |
| T18 | Key removed with adapter still reachable | No false trip start or continuous polling after finalization |
| T19 | Review loaded running RPM at low voltage, idle and brief signal loss | No false shutdown, explicit gap and same trip on recovery |
| T20 | Stop and restart within grace, then stop beyond grace | First restart resumes the trip, second stop saves one summary and disconnects |
| T21 | Realme on battery with screen off | Logging continues, battery warnings work and wake resources release at session end |

### 45. Real-world validation

Compare RPM, MAP, coolant, IAT, trims, oxygen voltage, voltage source, codes, readiness and supported sensors with Car Scanner. Use sequential tests under stable conditions for single-client adapters.

Cross-check voltage with a multimeter, fuel with repeated fills, distance with odometer and GNSS, steady speed with GNSS, RPM with an independent tachometer if available, temperature with suitable external instrumentation and vibration with repeatable mounting. Agreement through one adapter cannot prove sensor accuracy.

## Part XII — Implementation plan

### 46. Roadmap

| Phase | Deliverable | Keep for later |
|---|---|---|
| 1 (release 0.1) | Installable scanner, live readings, raw export and basic rates | Additional vehicles, transports and rich reports |
| 2 | Driving dashboard in both orientations, prioritize RPM and speed | Layout editor, extra themes and specialized dashboards |
| 3 | Trip detection, reconnect, screen-off logging, local persistence and CSV | Archive compression, resampled exports and bulk analysis |
| 4 | Fuel consumption, mileage, speed fallback and full-tank calibration | Detailed VE maps and injector research |
| 5 | Read-only diagnostics, readiness, charging and engine health | Proprietary diagnostics and additional modules |
| 6 | History, charts and maintenance comparisons | Vibration experiments and advanced analytics |

Choose the simplest validated fuel method in section 14. Add fallback models only as needed. Retain raw data so later calculations remain possible.

### 47. Phase 1 work packages

| Step | Deliverable | Manual milestone |
|---|---|---|
| 1A | Kotlin Android project and debug APK | Install and launch on Android 13 |
| 1B | Bluetooth permission, paired device selection, connect and disconnect | Establish communication with DETACHI and capture identity |
| 1C | Adapter initialization, protocol identification and bitmap discovery | Inspect raw replies and per-source support where distinguishable |
| 1D | Live sensor list and timestamped raw CSV export | Check known values, errors and offline export |
| 1E | Single and mixed sampling benchmark | Report achieved rates, delays and failures for dashboard planning |
| 1F | Adaptive acquisition and all 23 advertised data decoders | Compare profile rates and export saved discovery report |

Keep Bluetooth ownership separate from rendering. Use straightforward local files until trip history requires a database. Add dependencies, background services and additional modules when the relevant feature needs them.

### 48. First-release screen and exit criteria

Use one portrait screen with a paired-device picker, connection status, discovery controls, live values with units and age, sampling summary, stop and export actions. No dashboard design work is needed for the scanner APK.

- [ ] Build, install and launch the debug APK.
- [ ] Connect to the actual adapter and record identity and active protocol.
- [ ] Capture support maps and record verified, unavailable and unresolved signals.
- [ ] Check representative raw and decoded readings manually, including distinct voltage sources where available.
- [ ] Open the exported CSV offline and confirm timestamps, original replies, errors and values.
- [ ] Record RPM-only and mixed throughput and choose initial dashboard rates.
- [ ] Stop the session and confirm polling ends even though the adapter remains powered.

Record any blocking incompatibility with evidence. Keep unperformed hardware checks open.

## Part XIII — Commercial scanner coverage

### 49. Feature targets

| Feature | Release | Feasibility |
|---|---|---|
| Live readings and raw CSV | Phase 1 | High |
| Driving dashboard and tachometer | Phase 2 | High |
| Trip computer and continuous logging | Phase 3 | High |
| Fuel economy | Phase 4 | Calibration-dependent |
| Codes, readiness, charging and health | Phase 5 | Standard emissions likely, verify support |
| Freeze frames, pending and permanent codes | Phase 5 | ECU-dependent |
| Charts, maintenance and refurbishment comparisons | Phase 6 | High |
| Custom layouts, reports and PID editor | Deferred | Revisit with actual use |
| Vibration | Deferred | Phone-dependent |
| Hyundai injector data and enhanced diagnostics | Research | Unknown |
| ABS, airbags and transmission | Research | Module and vehicle-dependent |
| ECU programming and actuator control | Outside scope | Actuation requires separate safety assessment |

Benchmark Torque Pro for layouts and extended PIDs, Car Scanner for profiles and diagnostics, OBD Auto Doctor for standard diagnostics, OBDLink for logging and FORScan for manufacturer-specific workflows. Use an independent implementation. Dealer-level access may require proprietary documentation or another interface.

## Part XIV — Risks

### 50. Risk register

| Risk | Impact | Mitigation |
|---|---|---|
| Incomplete clone | High | Test behaviour and keep transport replaceable |
| Slow K-line | High | Adaptive scheduling |
| Missing fuel rate | High | Alternative models |
| Missing MAF | Medium | Speed-density |
| Unknown VE | High | Staged calibration |
| No injector information | Medium | Retain alternatives |
| Bluetooth instability | High | Recovery state machine |
| Realme background limits | High | Early endurance tests |
| E20 variability | Medium | Configurable properties |
| Voltage error | High | Independent terminal measurements |
| Vehicle battery drain | High | Standby measurement |
| Phone overheating | High | Mounting and thermal management |
| Incomplete trips | High | Coverage metrics and recovery |
| Corruption | High | Transactional storage and backups |
| Storage growth | Medium | Segmentation and retention |
| Unavailable enhanced diagnostics | Medium | Optional modules |
| Misleading diagnosis | High | Matched trends and independent validation |
| Driver distraction | High | Minimal driving view and stationary configuration |

## Part XV — Documentation

### 51. Repository layout

Keep this SRS and the [vehicle field plan](EON_INTEGRATION.md) as the two working documents. Use Git history for progress. Add the Android app and build files in 1A. Defer separate design documents, fixture libraries and analysis projects until they serve a concrete need. Preserve GPLv3 and keep raw trips, identifiers and locations private.

## Part XVI — Open questions

### Device and reference evidence

Measure Realme battery endurance and temperature during dashboard and screen-off logging. Preserve Car Scanner screenshots or exports with connection profile, identity, protocol, ECU information, sensor list, supported PIDs, exact voltage label and response statistics.

### Installation and development workflow

Verify holder placement in both orientations, parked adapter current and ECU sleep behaviour. If adding a USB charger, check whether the cigarette lighter socket switches off with ignition.

Use Codex Cloud for development and APK compilation, GitHub for stable milestones and the Realme with the Eon for manual checks. Defer additional analysis tooling until an exported recording raises a specific question.

### Immediate priorities

1. Preserve a pre-refurbishment baseline including existing Car Scanner data.
2. Characterize the ₹299 adapter before considering replacement. Keep its limitations as regression cases.
3. Independently investigate loaded charging voltage.
4. Give durable logging equal priority to the dashboard.
5. Compare multiple transparent fuel models against the same trips and actual purchases.

Release 0.1 should establish what the Eon, DETACHI and Realme can measure and sustain, with enough evidence to guide the remaining releases.
