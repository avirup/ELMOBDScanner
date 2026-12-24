# Hyundai Eon experimental engine diagnostics

> **Archived.** Kept for history. Start with the [current documents](README.md).

Historical test notes. For Alpha 29 use [current launch instructions](README_ALPHA29.md) and the [field evidence](EON_BLOCKS_AND_POLLING.md). Earlier profile and comparison controls below apply to their original builds.

The December 19 capture identifies calibration `GSHA-CI48FS04500`, CVN `4169623C`, protocol A6, engine reply 7E8. Its 23 advertised Mode 01 parameters remain the baseline. No Eon-specific factory byte map was located. The 139 engine candidate fields overlap across layouts and include reference values. Five of the 30 blocks returned positive replies on this car. Most field meanings remain unconfirmed.

## Alpha 11 · Eon comparison recording

**Live drive.** Discover as usual. Leave **Compare Hyundai and standard OBD** enabled and choose any existing profile. The app checks CAN protocol 6, the 7E8 calibration ID, physical addressing and a standard RPM reply. All standard profile commands, one-time readings and ATRV remain in the schedule. The logger interleaves a rotating standard reference and Hyundai request after four regular polling slots. Extra requests consume bandwidth. Turn the switch off for the previous schedule. Consecutive missing blocks are suspended for this recording after three failures. Failure of both main blocks restores functional addressing. A stalled link or failed restore requires reconnection. The comparison data never enters mileage calculations.

**Parked.** The **Eon comparison** test repeats all five observed engine blocks three times, each with the relevant standard references. **Run all diagnostics** includes this and the **Older Hyundai and additional reads** test alongside the Alpha 10 catalogue. Use the condition field to label separate recordings. Comparing stable readings reduces timing error. The complete survey can take several minutes. No session change, actuation, writes or diagnostic unlocking.

| Engine response | Treatment |
|---|---|
| 2101 | Retain RPM, idle target, voltage and pressure/temperature candidates. Data byte 4 × 17.37 / 255 is an experimental ECU voltage. Keep the old voltage offsets and placeholder oil temperature in CSV only. |
| 2102 | Retain the three original duration estimates and little-endian words at offsets 22, 24, 26. The conversion of 0.8192 ms per count is unverified. The FF downstream oxygen value stays in the raw and legacy fields. |
| 2105 and 2113 | Blank on both original captures. Recheck at low frequency. |
| 2114 | Preserve payload and previous field interpretations marked legacy-unverified. Exclude from displayed metrics. |

The legacy survey adds 80 reads. It covers the remaining local IDs through 2127 plus 21A0, additional related-model 22 identifiers, 17FF00, 18 status selectors 00, 02, 04 and E0 for group FF00, and 1A80 through 1A9B. These are bounded candidates. The 18 format is based on [OpenGK connection.py](https://github.com/OpenGK-org/gds4all/blob/HEAD/connection.py) and [gkbus 0.4.85](https://pypi.org/project/gkbus/0.4.85/). Additional Hyundai/Kia block IDs come from the OBDb reference family. Some local IDs and legacy identification options are hypotheses only. Positive responses do not establish sensor availability. No arbitrary memory reads or unknown module addresses are attempted.

### Export and later analysis

Choose the recording and **Export session ZIP** for driving or **Export diagnostic ZIP** for parked tests. The primary CSV retains raw replies, source, command, timing and quality. Completed comparison ZIPs also contain the following files.

- **commands.csv** counts each transaction once per stage and command. Filter decoded, raw-only, blank, rejected, NO DATA and other results separately. Quality includes response codes. A decoded candidate still needs validation.
- **blocks.csv** contains complete 7E8 Service 21 data payloads as hex and offsets b0–b63 as decimal bytes. The first byte follows the positive response and local identifier. The full hex field retains longer replies. Rejected and incomplete frames remain in the main CSV.
- **pairs.csv** matches compatible fields to the last preceding valid 7E8 standard reading with the same unit. Age is the gap between response times in milliseconds. Delta is candidate minus reference. Missing or older-than-two-second references have no delta. These are sequential samples. The injector words have no confirmed standard counterpart and remain in the main CSV and byte table.

The filtered full-scan ZIP also omits all Service 1A identification requests. Raw data elsewhere may still contain identifying information. Previously recorded files are left untouched.

## Alpha 10 · one parked capture

1. Park outdoors in neutral with the parking brake set. Use a stable electrical supply. Leave the engine at stable idle if you want running readings. Keep the phone visible, stay stationary and leave the ignition on throughout.
2. Connect and discover. Open **Hyundai experimental diagnostics**, enter an optional condition such as “warm idle AC off”, select **Run all diagnostics** and confirm once. This can take several minutes depending on unsupported commands. No phone sensors are recorded by this operation.
3. **View last diagnostic snapshot** gives a summary by test and address, unexpected PID responses and per-command results. Counts include raw and experimental replies. Adapter setup, safety checks and repeated engine references are excluded. A successful reply only establishes communication. A single sequential scan cannot establish behaviour under other loads.
4. In **Saved recordings**, select the newest **hyundai-All** file. **Export diagnostic ZIP** includes one full CSV and a UTF-8 text report. **Export ZIP without VIN and serial requests** omits 0902, 22F190, 22F18C, 22F198 and 22F19A rows, including raw replies. The report masks these values in either export. Neither export guarantees anonymity. Labels and other raw records can identify the vehicle. Keep the complete archive private.
5. Stop and save can finish early. A timeout, disconnect or reset failure can leave only the flushed partial CSV. Reconnect and rediscover before retrying. Repeating the same test compares eligible blocks with the previous completed capture of that type. Individual tests are still available.

### Combined coverage

| Group | Requests |
|---|---|
| Standard survey | Mode 01 hexadecimal 00–64 inclusive, then any later advertised IDs. Unadvertised responses within a known support page are marked separately. The live poller is unchanged. |
| Faults | 03, 07, 0A, Mode 02 frame zero with advertised PIDs. UDS 19 counts, status flags, snapshot index, severity, first and latest failed or confirmed codes, detection counters and permanent codes. For up to eight reported engine DTCs, request snapshots, extended data and severity. Extended record bytes require manufacturer definitions for occurrence and ageing counters. |
| Emissions | Mode 06 supported pages plus selected oxygen, heater, catalyst, EGR, EVAP, fuel and misfire monitors. Includes the standalone oxygen test once. Mode 09 tracking records and readiness since clear and this drive cycle. Raw tests require scale IDs and ECU context. |
| Identification | 0902, 0904, 0906, 090A and 24 candidate UDS identifiers F180–F18C, F190–F195 and F197–F19B, including application and boot fingerprints, programming and calibration data. |
| Climate | 7B3 → 7BB, 220100, 220101 and 220102 for candidate speed, vent and coolant values. |
| Engine and other modules | All prior blocks below. A non-engine module that answers a matching data request also gets read-only 1901FF, 1902FF, 22F187, 22F189 and 22F191 requests. |

The app never changes diagnostic sessions, unlocks functions, actuates equipment or clears codes. The catalogue excludes arbitrary identifier sweeps and unverified immobiliser and airbag addresses. Internal counters such as ECU reset, overheating, low-voltage and lifetime fuel totals have no confirmed Eon definitions. They remain research targets. Preserve the raw replies.

### Analysis

Read the CSV with a quoted multiline CSV reader. Group by stage, command and request_elapsed_ms. Multiple fields from one reply repeat its raw text. Stage includes the target address, while source is the responder. Do not sum repeated rows as additional requests. Check the quality column first. Unscaled data retains raw counts or hex. NO DATA, a negative response, and an incomplete frame have different meanings and none establishes a zero. Only standard live queries are used in the driving profiles.

## Evidence and limits

- GitHub searches covered the full calibration, CI48FS04500, G3HA, Eon, Hyundai/Kia enhanced PIDs and GDS. General web search and the Hyundai TechInfo portal were inaccessible from this environment. [OpenGK gds4all](https://github.com/OpenGK-org/gds4all) describes coverage through 2010. No public OBDb Eon signal set was found at the expected path.
- [OBDb Hyundai i10 engine definitions](https://github.com/OBDb/Hyundai-i10/blob/cb7ebfa2e88551e5f3132cec029974026e9283b1/signalsets/v3/default.json) and related Hyundai/Kia models contain shared layouts. Repeated entries across cars are weak evidence. Some source layouts target diesel, newer hardware or different injection systems.
- [2012 Picanto](https://github.com/OBDb/Kia-Picanto/blob/main/tests/test_cases/2012/commands/7E0.7E8.2101.yaml) and [2015 Accent](https://github.com/OBDb/Hyundai-Accent/blob/main/tests/test_cases/2015/commands/7E0.7E8.2101.yaml) show the 6101 format. Compare RPM, MAP, coolant and IAT against nearby standard readings. Voltage bytes labelled as volts in this layout can exceed 200 and are retained as raw.
- [2013 Picanto](https://github.com/OBDb/Kia-Picanto/blob/main/tests/test_cases/2013/commands/7E0.7E8.2102.yaml) and [2021 i20](https://github.com/OBDb/Hyundai-i20/blob/main/tests/test_cases/2021/commands/7E0.7E8.22E002.yaml) use different candidate injector scales at the same relative byte offsets. For cylinder 1 the little-endian word at byte 22 is multiplied by 0.8192 for 2102 and divided by 1220.7 for 22E002. Verify units and actual pulse width independently before any fuel calculations.
- An Indian-market Hyundai workshop with GDS or another tool covering the exact Eon ECM may be able to export an engine **Current Data** report. Ask for ECU identification, parameter names, units and simultaneous readings at the same operating points. A screen label alone cannot establish byte offsets.

## Read catalogue

| Requests | Candidate values |
|---|---|
| 2100, 2101, 2102 | Fuel cut, idle mode, fans, knock, RPM and idle target, pressure, temperatures, oxygen and injector timing |
| 2105, 210E, 2113, 2114, 2115 | Torque, accumulated runtime, timing, barometer, throttle, fan, pedal and short-term trims |
| 2108, 210D, 211D, 22E00D, 22E01D | Current and cumulative misfires, emissions and catalyst counters |
| 210A, 2116, 2119, 22E00A, 22E019 | Cylinder knock retard and learning |
| 2127, 22E001, 22ED27 | Battery sensor readings, charging flags and temperature candidates |
| 22E002, 22E004, 22E007 | Injection duration, fuel cut, knock, fuel level and corrections |
| 22E00E, 22E010, 22E011, 22E014 | Total runtime, raw airflow byte, calculated oil temperature, fan PWM and AC pressure |
| 22ED01, 22ED05 | AC relay, fan states, fuel temperature, gear and torque |

No suitable 7E0 mapping was located for clutch/brake switches, alternator duty, long-term adaptation, direct idle valve position or cam/crank sync. The brake switch is tested separately at 7A0. The other signals remain research targets. Battery charge status cannot establish alternator duty. A relay command cannot establish compressor engagement.

## Parked verification

1. Outdoors, parking brake set, neutral, ignition on, engine off. Connect and discover. Open **Hyundai experimental diagnostics**, label the condition, select **Engine** and confirm. Stay parked. Keep the app visible. Open **View last diagnostic snapshot** and export the corresponding **-hyundai-Engine*.csv** in Saved recordings. Exporting disconnects the adapter, so you can also export all files later.
2. Repeat at stable warm idle with AC off. Repeat with AC and blower on once idle stabilises. Record each file's conditions. Do not force knock, misfires or overheating. If the car behaves unusually, stop the test.
3. The app checks protocol 6, calibration and stationary speed, addresses 7E0, checks speed before each five-block group and samples standard references. It restores 7DF on exit. On timeout or reset failure reconnect and rediscover. No write, code clearing, actuator, security or session change services are used.
4. CSV quality **experimental** indicates an interpretation of matching response bytes. Check raw replies, block lengths, reference agreement, repeated changes and possible padding. A negative response or NO DATA is inconclusive. Zero can be an unused field. No candidate enters normal polling, alerts or mileage. A matching RPM field alone cannot validate other offsets.

## Alpha 09 additional parked tests

These original Alpha 09 groups remain individually selectable. Alpha 10 also includes the groups above. Test stationary outdoors, keep neutral and the parking brake applied, and avoid testing when the battery is weak. Start with **Oxygen monitor** as a known response. Next try **Instrument cluster** and compare the display to the actual odometer. For **Body electronics**, try headlights off then low beam. Keep the vehicle stationary for **Steering** and **Brakes and wheels**. Wheel speeds may read zero.

| Test | Request → reply | Commands and interpretation |
|---|---|---|
| Engine | 7E0 → 7E8 | 30 blocks above, plus repeated standard references |
| ECU identification | 7E0 → 7E8 | See the expanded identification list above. Printable bytes or hex. The CSV can contain a VIN and serial number even when masked on screen. Keep it private. |
| Instrument cluster | 7E0 → 7E8 and 7C6 → 7CE | 21B3 total distance and 22B002 volume, voltage, metric and imperial distance |
| Body electronics | 770 → 778 and 7A0 → 7A8 | 22BC03–22BC09, 22BC10 and 22B008 for switches, lamps, locks and belts |
| Steering | 7D4 → 7DC | 2101 angle, 220101 assist current |
| Brakes and wheels | 7D1 → 7D9 | 2101, 220104, 224000, 22C101. Pressure proxy in percent, no hydraulic unit inferred |
| Oxygen monitor | 7E0 → 7E8 | 0601 per-test raw value, minimum and maximum. Test 80 scale 0A was 3872 before and 6674 after the recorded drive. No pass/fail inferred. |

The address is part of each definition. All module layouts are speculative on this car. A clone adapter may refuse receive filtering or flow control. If setup fails, reconnect and rediscover. The app resets modified receive and flow settings and restores the functional header on normal exit.

**Comparison.** Repeat a test after changing one condition. For each matching reply, zero-based offsets count from the first byte after the service and identifier. For example, 4 00→40 means the fifth data byte changed from hex 00 to 40. A length mismatch is reported separately. Comparison uses the last completed capture with data for that test, excludes identification, and is available in the summary and CSV. A stopped test does not replace the baseline. Standard engine reference changes use the previous capture's last sample. They are useful for comparing AC load and voltage under similar idle conditions. Unknown signals are listed under **Unmapped engine signals** for investigation. Paired observations cannot establish their meaning without validation.

## Saved trip diagnostics

Choose an existing Driving, Engine, Electrical or Fuel recording under **Saved recordings** and tap **Experimental trip diagnostics** then **Calculate report**. This local analysis accepts numeric 7E8 samples, ignores RPM gaps above 3 s and only counts revolutions for retained logs. It cannot reconstruct lifetime driving outside the logger. A zero after running counts as an engine stop regardless of cause. Stationary idle uses 500–1100 rpm. Recovery tracks a drop from 1100 rpm or higher to the 800–950 rpm band while stationary. Cooling drops are a proxy for cycling, not a direct fan observation. Grade requires matching GPS elevations with reported vertical accuracy within 5 m over continuous 500 m windows.

Blank model inputs leave estimates disabled. For fuel, use a calibrated VE percentage. The constant-VE E20 estimate ignores cold enrichment, fuel cut and variations in mixture and filling. Output includes coverage. Optional fuel price and tailpipe mass factor provide idle cost and CO₂. MAF-based VE needs an independently measured 0110. Five calibrated RPM per km/h values enable approximate gear occupancy, shifts and ratio flare. A flare is ambiguous during a gear change. Level rolling force uses loaded mass × gravity × assumed rolling coefficient. The optional efficiency model assumes 39 MJ/kg fuel and reports mean power and torque by RPM at observed MAP ≥50 kPa. These depend on user assumptions and cannot establish a mechanical fault or measured engine output.

## Attribution

[HyundaiFields.kt](../../app/src/main/java/com/avirup/elmobdscanner/HyundaiFields.kt) and [ModuleFields.kt](../../app/src/main/java/com/avirup/elmobdscanner/ModuleFields.kt) are adaptations of the linked OBDb Hyundai-i10 dataset by OBDb contributors under [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/). The adapted data retains that license. Changes include selected engine blocks, three-cylinder filtering, Kotlin conversion, simplified labels and raw units for uncertain scales. OBDb asks product developers to contact obdb@clutch.engineering and [join Pelican Discord](https://discord.gg/AdJNJqF5vC) before launch.
