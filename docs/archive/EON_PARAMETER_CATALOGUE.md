# Hyundai Eon parameter catalogue and confidence rankings

> **Archived.** Kept for history. Start with the [current documents](README.md).

**Vehicle tested** — October 2012 Eon D-Lite+, BS IV, 814 cc three-cylinder MPI petrol, five-speed manual. DETACHI Mini ELM327, CAN protocol 6 (automatic selection A6), engine response 7E8, calibration `GSHA-CI48FS04500`. Evidence through 20 December 2026. Other calibrations may differ.

**Use the 23 standard PIDs as the dashboard baseline.** The best additional leads are an idle target, a throttle reading, a load-related word and three possible injector commands. Five more blocks changed between scans. None yet establishes measured fuel flow, a factory gear recommendation or individual cylinder balance.

| Rank | Confidence in the stated interpretation | How to use it |
|---|---|---|
| A | Confirmed response with a standard meaning, or a directly observed capability | Use within the stated limits |
| B | Strong agreement with a reference or repeatable evidence | Compare alongside a reference while testing |
| C | Plausible interpretation, unresolved scale, identity or behaviour | Log experimentally |
| D | Hypothesis, no reliable mapping | Collect labelled data or obtain documentation |
| X | Unavailable, blank or implausible in these tests | Keep raw history, suppress this interpretation |

Ranks apply to individual claims. A supported PID can report a constant value. A strong correlation can identify a relationship while leaving the units unknown. Calculated and phone measurements have separate sources below. This catalogue includes research targets beyond the currently implemented features.

## 1. Standard engine readings

All 23 Mode 01 data PIDs below rank **A for support**. The three support masks returned by `0100`, `0120` and `0140` were `BC3EB013`, `8005A001` and `68000000`. Ranges describe the continuous parked recording only. They are neither operating limits nor diagnostic thresholds.

| PID | Parameter | Observation or limitation |
|---|---|---|
| `0101` | Malfunction indicator lamp (MIL), DTC count and readiness since clear | MIL off, zero codes. Component and oxygen sensor monitors complete. Other listed monitors reported unsupported |
| `0103` | Fuel system status | Open and closed loop observed |
| `0104` | Calculated engine load | 21.96–52.16% |
| `0105` | Coolant temperature | 82–98 °C |
| `0106` | Bank 1 short-term fuel trim (STFT) | −10.94 to +7.03% |
| `010B` | Manifold absolute pressure (MAP) | 21–55 kPa |
| `010C` | Engine speed | 611.5–2,887.5 rpm |
| `010D` | Vehicle speed | 0 km/h throughout parked test. Compare against GPS on road |
| `010E` | Ignition advance | −2 to +47.5 crankshaft degrees |
| `010F` | Intake air temperature (IAT) | 30–45 °C |
| `0111` | Throttle position | 7.84–16.86%. A closed throttle can have a nonzero reading |
| `0113` | Oxygen sensors present | Bank 1 sensor 1 (B1S1) only |
| `0114` | B1S1 oxygen voltage and associated trim | 0.02–0.90 V and −12.5 to +6.25%. Narrowband voltage cannot quantify air/fuel ratio |
| `011C` | ECU-reported OBD compliance | 0x04, OBD I label. Keep separate from BS IV certification and CAN transport |
| `011F` | Runtime since engine start | Use to align test events, checking for restarts |
| `0121` | Distance with MIL on | 0 km |
| `012E` | Commanded evaporative purge | 240 valid zero readings, one missing reply. Nonzero operation untested |
| `0130` | Warm-ups since codes cleared | 102 |
| `0131` | Distance since codes cleared | 1,381 km. Cannot substitute for the odometer |
| `0133` | Barometric pressure | 100 kPa |
| `0142` | ECU supply voltage | 12.905–13.364 V at the module |
| `0143` | Absolute load | 24.71–37.25%, sampled less often than calculated load |
| `0145` | Relative throttle position | 0–6.27% |

## 2. Diagnostic, identification and adapter data

| Rank | Request | What is available | What more data can resolve |
|---|---|---|---|
| A | `03`, `07` | Stored and pending trouble code queries both returned zero codes | Check decoding against a naturally occurring fault |
| A / D | `020000`, `022000`, `024000`, `020200` | Freeze-frame support maps returned. No triggering DTC | Capture the snapshot before clearing a future fault. Actual frozen values remain untested |
| A / D | `0600`, `0601` | Monitor 01 responds. Tests 06, 05 and 0A returned zeros. Test 80 changed from 6,674 to 6,494 raw | Verify scale, test definition and limits before reporting a component assessment |
| A | `0902`, `0904`, `0906` | VIN response, calibration ID and calibration verification number | Compare VIN with vehicle records. Redact identifiers from shared logs |
| B | `1800FF00` | Legacy DTC count agrees at zero | Compare with a known nonzero fault list |
| B / D | `1A80`, `1A84`, `1A86`, `1A8A`, `1A8B`, `1A90`, `1A92`, `1A94`, `1A98`, `1A99` | Identification replies. Hardware, software, build and calibration labels remain provisional | Compare with known ECU labels, VIN and factory identification report. More RPM sweeps cannot label fixed IDs |
| A | `ATI`, `ATDP`, `ATDPN`, `ATRV` | Adapter reports ELM327 v2.1, protocol selection and adapter supply voltage | Firmware string alone cannot verify capabilities. Compare voltage with a meter and 0142 under the same loads |
| X | `0A` | No permanent DTC response | Unknown permanent fault status |

## 3. Hyundai engine payloads

Offsets start at **byte 0 after 61 and the echoed local ID**, with CAN framing removed. LE means unsigned little-endian. Where given, formulas are candidates for this calibration. The existing experimental decoder draws on [OBDb Hyundai i10](https://github.com/OBDb/Hyundai-i10/tree/cb7ebfa) under [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/). Related-model mappings require Eon validation.

The 20 December comparison paired each experimental reading to its nearest standard reference less than one second away. Requests were sequential. Median absolute differences describe this session, including timing error. Correlations are Pearson coefficients. Shared operating conditions can produce similar trends in unrelated signals.

### 2101 — 278 live responses

| Rank | Byte(s) | Interpretation and evidence | Next check |
|---|---|---|---|
| B | 7–8 | RPM, LE / 4. Median difference 8.38 rpm in 278 pairs | Repeat under driving load and rapid transitions |
| B | 16–17 | MAP, LE / 256. Median difference 1.00 kPa in 276 pairs | Compare with barometer at key-on, then under road load |
| B | 25, 33 | Coolant and IAT respectively, raw × 0.75 − 48 °C. Both median differences 0.25 °C in 63 and 61 pairs | Cold soak through full warm-up |
| B | 20 | Throttle, raw × 100 / 255. Correlation 0.984 with 0111 across 150 pairs, median difference below 0.001 percentage points | Wider throttle range at different RPM and loads |
| C | 18–19 | Possible finer throttle signal, LE. Correlation 0.984 with 0111 | Establish low-bit meaning and scale during slow pedal changes |
| B | 9 | Possible idle target, raw × 10 rpm. 930–960 warming up and 840 warm | Repeat cold starts and accessory cycles, compare target with actual idle |
| C | 4 | Supply voltage candidate, raw × 17.37 / 255. Median difference 0.071 V in 63 pairs, occasional low values | Synchronized meter and 0142 readings through load changes |
| C | 14–15, 23–24, 31–32 | MAP, coolant and IAT sensor voltage candidates respectively, LE × 0.0048828125 V | Verify against sensor curves or independent readings. Pressure and temperature trends alone cannot establish volts |
| X | 5, 6, 34 | Two legacy voltage fields fixed at zero and oil temperature fixed at −48 °C | Revisit only with a better mapping |

### 2102 — 277 live responses

| Rank | Byte(s) | Interpretation and evidence | Next check |
|---|---|---|---|
| B relationship / D units | 13–14 | LE word tracks calculated load (0.991, 110 pairs) and MAP (0.983). Median rose from 1,300 at idle to 2,205 with headlights, blower and AC | Compare equal RPM at varying load and equal load at varying RPM. Air mass, airflow and load scaling remain competing explanations |
| C | 15–16 | LE word rose from 22,529 at idle to 29,503 with accessories and 29,802 at elevated RPM. Load correlation 0.757 | Separate speed, temperature and load effects on a second drive |
| C | 22–23, 24–25, 26–27 | Three identical LE words. Correlation 0.914 with load. Possible injection command, unverified 0.8192 ms/count | Compare with a known pulse-width reference or factory definition. No evidence for independent cylinder balance |
| C | Same three words | Three zero samples near RPM sweep ends suggest possible fuel cut | Repeat in-gear overrun and recovery with fuel status, throttle and RPM. A zero alone cannot confirm fuel cut |
| C | 4 | Possible upstream oxygen voltage, raw × 0.00521 − 0.2 V. Switching observed, large individual differences | Poll rapidly alongside 0114. Compare switching patterns over time |
| D | 12 | Speed candidate, raw × 1.25 km/h. Only zero observed | Compare several moving speeds with 010D and GPS |
| D | 20 | Purge candidate, raw × 0.390625%. Only zero observed | Wait for nonzero 012E during warm driving |
| X | 6 | Downstream oxygen candidate fixed at FF, decoded as 1.12855 V | 0113 lists only B1S1. Suppress |

The three injection words agreed in all 277 samples. Counts of 0, 2, 3, 4, 5 and 6 occurred 3, 89, 134, 21, 29 and 1 times respectively. The coarse steps and uncertain scale preclude using these readings as measured fuel flow.

### Other responding blocks

| Rank | Block | Evidence and decoding prospects |
|---|---|---|
| D | `2103` | Byte 5 changed 06 → 16 hex. Test individual bits against repeated switch events |
| D | `2104` | Bytes 6–7 changed. Compare flags and counters against runtime and accessory state |
| D | `2110` | Bytes 4–6 and 12 changed. Compare with thermal and load references |
| D | `2111` | Changes include bytes 4–6, 10–11 and 25–26. Record continuously during ramps and steady holds |
| D | `2112` | Byte 4 changed 1D → 0E hex. Compare with operating state and warm-up |
| X | `2105`, `2113` | Blank across 55 live samples each. Low priority unless another operating state changes them |
| X | `2114` | Identical across 55 samples. Legacy actuator 71.09%, two throttle values 1.22 and 4.22, sensor voltage 40.16 V and fan value 128 are unusable under the current mapping |

The five changing blocks above were sampled in the two surveys only. Their differences cannot yet be attributed to specific events. The suggested comparisons are experiments, not assignments of meaning.

## 4. Plausible signals without a verified Eon mapping

**D for direct ECU access** throughout this table. Some signals may be hardwired, absent from this trim or available only through another module. No reliable cluster, body, climate, steering or brake data source was established in these surveys.

| Targets | Can more recording help? | Evidence needed |
|---|---|---|
| AC request, compressor engagement, cooling fan state and low/high speeds | Yes, if exposed | Label AC button changes, actual compressor cycles and naturally occurring fan cycles separately |
| Clutch, brake, neutral, closed throttle, wide-open throttle, idle mode, starting, accelerating and overrun flags | Yes, if exposed | Repeated labelled transitions and an unchanged control period. Validate under ordinary driving without forcing extreme conditions |
| Idle air control position or duty, idle compensation, learned idle correction, electrical load compensation | Partly | Cold starts and repeated load steps can reveal responses. Verify commanded versus actual position independently |
| Alternator field duty, charging demand, battery warning | Partly | Compare isolated electrical loads with a reference charging-system reading. Voltage alone cannot determine current or battery health |
| Air charge per cylinder, calculated airflow, internal volumetric efficiency, fuel enrichment and recovery after cut-off | Partly | Matched road-load runs plus known airflow or fuelling reference for units |
| Higher-resolution injection duration, injector duty, cylinder corrections, long-term adaptation | Partly | Seek finer changing fields, then verify with known injector timing, operating strategy or factory scan values |
| Knock detection and retard, ignition coil dwell, misfire counters, cylinder roughness | Limited | Require verified definitions or independent reference under naturally observed conditions. Avoid inducing faults |
| Actual odometer, fuel level, sender resistance and low-fuel warning | Only with a responding source | Compare distance and refuelling against the cluster and fill records |
| Selected gear and factory up/down recommendation | Only with a responding source | Label actual gears and cluster indications. Compare repeated passes at similar speeds and different loads |
| Headlight state and beam, blower speed, door, parking brake, seat belt, oil pressure warning | Only with a responding source | Observe normal state changes while stationary. A change in engine load cannot identify a specific switch |
| Steering angle, individual wheel speeds, brake status, cabin and climate sensor data | Only with a responding source | First confirm module presence, addressing and documented readouts for this trim |

### Standard routes that returned no data — rank X

| Request | Parameter | Alternative |
|---|---|---|
| `0107` | Long-term fuel trim | Seek documented adaptation data. Averaging STFT cannot recover LTFT |
| `0110` | Mass airflow | Investigate 2102 and calibrated speed-density estimates |
| `012F` | Fuel tank level | Manual fill ledger or verified cluster data |
| `0146` | Ambient air temperature | Independent ambient reading. IAT can be heat-soaked |
| `0152` | Ethanol percentage | Treat E20 as a fuel assumption |
| `015C` | Oil temperature | Seek a documented sensor source |
| `015E` | Direct engine fuel rate | Calibrated model or verified injector measurements |

Repeating these standard requests alone is unlikely to add information. A missing response is different from a measured zero.

## 5. Calculated and phone-sourced measurements

Ranks below describe confidence in the **method with the stated inputs**. They do not establish that the feature is implemented or calibrated. Preserve the source, units, timestamps and gaps alongside each result.

| Rank | Output | Method and validation |
|---|---|---|
| A | Manifold vacuum, pressure ratio | Barometer minus MAP, MAP divided by barometer. Use fresh absolute pressures in matching units |
| A | Nominal firing frequency, engine revolutions, theoretical swept volume rate | Three-cylinder four-stroke firing opportunities = RPM / 40 Hz. Integrate RPM over minutes for revolutions. Swept volume = 0.814 × RPM / 2 L/min before efficiency correction |
| B | Manifold air density | MAP in Pa divided by 287.05 × absolute intake temperature in kelvin, with the denominator grouped. Assumes representative air temperature |
| B | Trip distance, elapsed, idle and moving time, average and moving average speed, peak speed and RPM | Integrate timestamped speed, classify stops using RPM and speed. Check against GPS and odometer, exclude gaps |
| B | RPM rate, idle fluctuation, RPM/load bands, closed-loop time, fuel-trim statistics, oxygen cross-counts | Use time-weighted samples. Slow polling misses fast oxygen transitions and peak values |
| B | Warm-up duration, coolant heating rate, voltage drop, accessory load difference, before/after trends | Compare equivalent starting temperatures, RPM and accessory states |
| B / C | Recorded starts and suspected stalls | Use runtime resets and RPM transitions. Reject disconnects and distinguish key-off using event notes |
| B | GPS position, speed, altitude, accuracy and time, accelerometer and gyroscope readings | Phone sources. Check fix quality, clock alignment, axis orientation and a secure mount |
| B / C | Acceleration, braking, vibration, road gradient and hill performance | Synchronize GPS and motion with vehicle speed. Grade needs smoothed elevation over distance. Loose-phone motion cannot establish engine vibration |
| C | Inferred gear, up/down shift advice | Learn RPM/speed bands for all five gears. Suppress during stops, clutch slip and ambiguous ratios. Advice uses a calibrated load/RPM rule |
| C | Airflow, cylinder air mass and volumetric efficiency | Model airflow from MAP, IAT, displacement, RPM and an efficiency map. Independent airflow is needed to validate efficiency |
| C | Fuel rate (L/h), total fuel, idle fuel, AC-related consumption | Model E20 properties, mixture and airflow or validated injector flow, pressure and dead time. Integrate over time and compare matched AC runs |
| C | Instantaneous and average km/L, fuel cost per km and estimated CO₂ | Speed divided by valid positive fuel rate while moving. Trip average = accumulated distance / accumulated fuel. Validate across multiple full tanks, record price and fuel composition |
| C | Fuel remaining and distance to empty | Start from known fuel quantity, subtract calibrated usage and account for refills and reserve uncertainty |
| D | Engine torque and power | Load percentage alone is insufficient. Require a validated engine map or independent dynamometer measurements |

## 6. Recording plan for unresolved fields

**Existing evidence.** The 20 December exports were the warming-up survey (03:41 UTC), continuous Engine recording (03:46 UTC) and post-RPM survey (04:00 UTC). Both surveys covered 570 requests. The live session spanned approximately 478–1,237 s of engine runtime. Driver annotations put headlights at 700 s, full blower at 750 s, AC at 800 s, elevated RPM with all loads at 882 s, accessories off and idle at 958 s, and RPM tests from 1,049 s. These are approximate event markers.

1. **Add continuous coverage first.** Rotate 2103, 2104, 2110, 2111 and 2112 alongside 2101, 2102 and selected standard references. Split passes if polling becomes too slow. Save raw payloads, response times, missing replies and event labels.
2. **Isolate switches and warm-up.** In a safe outdoor location with the vehicle secured in neutral, record key-on, cold start, warm idle and one change at a time. Repeat each on/off cycle. Distinguish commanded AC from compressor engagement and fan operation.
3. **Separate RPM from load.** Record ordinary driving at multiple steady speeds and gears, gentle acceleration, in-gear deceleration and recovery. Use automatic logging or a passenger for labels. Keep the driver focused on the road.
4. **Validate on an independent session.** Check proposed byte order, scale, offset, invalid values and timing against a reference. Confirm the signal stays unchanged when unrelated conditions vary. Retain raw values whenever two explanations still fit.
5. **Use external evidence where needed.** Additional logs can reveal correlations and switching bits. Absolute injector timing, sensor calibration, fixed identification labels and proprietary units need independent references. Tank calibration validates aggregate consumption only.

For setup and manual checks see the [vehicle integration and test plan](EON_INTEGRATION.md). Keep raw logs, VINs, registration details and location traces out of public examples.
