# ELMOBDScanner project context

**Read this first when resuming development.** This snapshot covers the Phase 4E acquisition changes and the Phase 4F plan. Update the status section as work lands. Keep field observations separate from implementation claims and performance targets.

## Product and purpose

Build an offline Android dashboard, data logger and diagnostic scanner that adapts to an unfamiliar vehicle and an inexpensive Bluetooth adapter. A driver should be able to connect, see trustworthy readings and record a trip immediately. Optional diagnostic discovery should improve future drives by saving verified capabilities for that vehicle and scanner.

The Hyundai Eon is our first development and validation vehicle. Keep the acquisition engine, measurement processing, UI and recording system usable on other vehicles. Put model-specific formulas, assumptions and experimental requests in definition packages with explicit applicability checks.

The project began with a spare smartphone and a ₹299 scanner. The owner wanted to monitor engine health, investigate low mileage, weak acceleration and hill climbing, AC-related vibration, occasional stalling and possible charging problems. A second goal was to establish a baseline before mechanical refurbishment and compare it with later recordings under similar conditions. Useful comparisons include idle stability, load, fuel trims, fuel use, acceleration, temperature, charging voltage and accessory effects. Preserve evidence for Python and MATLAB analysis. Leave mechanical conclusions that the available signals cannot establish to a service centre.

## Where to find the evidence

| Reference | Use |
|---|---|
| [README](../README.md) | Current operation, build instructions and phase notes |
| [Original SRS and technical design](SRS.md) | Initial personal-use requirements and development rationale |
| [Eon integration notes](EON_INTEGRATION.md) | Initial vehicle, transport and measurement evidence |
| [Field findings through Alpha 26](EON_FINDINGS.md) | Survey results, operating ranges and polling benchmarks |
| [Eon parameter catalogue](EON_PARAMETER_CATALOGUE.md) | Candidate fields, confidence, byte offsets and validation needs |
| [Hyundai research](HYUNDAI.md) | Manufacturer-specific investigation and sources |

Earlier documents describe the scope at the time they were written. The current product direction is multi-vehicle operation. Consult the implementation for actual behaviour, original recordings for measured claims and saved designs for exact dashboard appearance.

## Development history and current status

1. **Acquisition and research.** Establish Bluetooth communication, protocol, reported capabilities, useful PIDs, achievable sampling rates and CSV export. Add stationary diagnostics, phone sensors and proprietary research tools.
2. **Daily-use application.** Replace the initial engineering interface with Home, Live Data, Vehicle, Diagnostics, Recordings, analysis and storage management. Improve recording reliability.
3. **Dashboard and measurement development.** Retain three dashboard designs, introduce configurable widgets and orientation-specific layouts, and investigate gear and fuel calculations at higher sampling rates.
4. **Stabilization and generalization.** Make the application reliable for extended daily use across vehicle and adapter combinations. Earlier batches delivered core stabilization, guided diagnostics and UI/history work across several later milestones. Inspect these implementations before building replacements.

| Phase | Scope | Status at this snapshot |
|---|---|---|
| 4A | Measurement catalogue and confidence | Implemented in the initial stabilization work |
| 4B | Adaptive polling and pairing-specific plans | Implemented |
| 4C | Dashboard and Live Data integration | Implemented |
| 4D | Unified recording, session storage and fuel replay | Implemented |
| 4E | Connection and recording reliability | Implemented with focused checks. Realme and scanner validation pending |
| 4F | Consolidated diagnostics | About 65% by qualitative code review |
| 4G | Recording history, analysis and export | Partial implementation from earlier batches |
| 4H | UI consistency and performance | Partial implementation from earlier batches |
| 4I | Real-world validation and stabilization | Pending |

The delivery sequence on GitHub was `22c02fb` (catalogue, capabilities, guided diagnostics and history), `aa2fb40` (4B), `58d89a9` (4C) and `be0ac5c` (4D). The last delivered test APK retained the Alpha 26 version number and signing certificate. Identify builds by phase and commit. Avoid unrequested version changes.

**Implementation and acceptance are separate.** Phase 4D compiled and passed focused checks for CSV deduplication, numeric export, fuel gaps, grouped replay, SQLite recovery selection and legacy recordings. Realme background operation, dashboard appearance and prolonged in-vehicle use still require field verification.

## Reference hardware and operating constraints

| Component | Reference configuration |
|---|---|
| Vehicle | Hyundai Eon D-Lite+, October 2012, BS IV, 814 cc three-cylinder naturally aspirated four-stroke MPI petrol, five-speed manual |
| Usage at project start | E20 petrol, about 41,000 km, 12 km/L, 1,000 km/month, intended ownership for another five years |
| Battery | Conventional Exide, roughly two years old at the time of testing |
| Adapter | DETACHI Mini ELM327, ₹299, reports v2.1, Bluetooth Classic SPP. Firmware authenticity unverified |
| Transport | ELM A6, ISO 15765-4 CAN, 11-bit, 500 kbps. Engine request 7E0, response 7E8 |
| Matched ECU calibration | GSHA-CI48FS04500 |
| Dedicated phone | Realme 8s 5G, Android 13, Realme UI 4.0, Dimensity 810, 6 GB RAM, about 20 GB free |
| Installation | Dashboard phone holder, cigarette lighter socket, charger pending at project start |

A Samsung Galaxy S23 also connected successfully. The aftermarket Android head unit could not discover the adapter. Wireless Android Auto through Headunit Reloaded operates independently.

**The adapter stays powered after key removal and the owner may unplug it.** A live Bluetooth link does not prove that the engine is running. Distinguish zero RPM, missing replies, ignition changes, Bluetooth failure and physical adapter removal. Support operation without a permanently installed scanner.

## Field evidence and its limits

### Standard measurements

The initial support maps were `0100 → 4100BC3EB013`, `0120 → 41208005A001` and `0140 → 414068000000`. Excluding continuation bits, these advertised 23 measurements.

| Requests | Measurements in request order |
|---|---|
| 0101, 0103, 0104, 0105, 0106 | MIL/DTC count and readiness, fuel system status, calculated load, coolant temperature, STFT |
| 010B, 010C, 010D, 010E, 010F | MAP, RPM, speed, ignition advance, intake air temperature |
| 0111, 0113, 0114, 011C, 011F | Throttle, oxygen sensor presence, upstream oxygen voltage and associated trim, OBD standard, runtime |
| 0121, 012E, 0130, 0131, 0133 | Distance with MIL on, purge command, warm-ups since clear, distance since clear, barometric pressure |
| 0142, 0143, 0145 | ECU voltage, absolute load, relative throttle |

Advertised support, a successfully decoded reply and a useful live sample are distinct. The Eon did not advertise MAF (0110), direct fuel rate (015E), long-term fuel trim (0107) or tank level (012F). Other vehicles may supply these.

### Proprietary research

The investigation covered Hyundai and legacy services, identification, engine blocks, cluster, body, EPS and other modules. Research sources included service documentation, wiring information, related vehicles, forums and open-source definitions. Module access remains dependent on vehicle equipment, wiring, addressing and protocol. Access to every module has not been established.

- **2101** contains reference-matched equivalents for RPM, MAP, coolant, intake temperature and throttle on the matched Eon. Use verified equivalents as alternate sources.
- **2102** contains candidate injection-related words. Their meaning and scaling remain experimental.
- **2104** contains candidate accessory and cooling states. Keep AC and fan indications identified as inferences.
- **2105, 2113 and 2114** were unproductive in routine comparison. Keep them available for explicit parked research.
- Preserve undecoded data for later analysis. A successful reply establishes that a request returned bytes. Assigning a physical meaning requires separate evidence.

### Test history

| Experiment | Observations and interpretation |
|---|---|
| Early warm idle | 865 rpm, MAP 31 kPa, coolant 87–101 °C, STFT −5.47% to +0.78%, oxygen voltage 0.13–0.75 V. Closed loop observed, no reported DTCs in those observations |
| Electrical readings | 14.03 V warming up, 13.23 V at warm idle, 12.91 V with AC, 12.73 V at 2,170 rpm under electrical load. These are observations for comparison |
| Stationary load sequence | Approximate runtime in seconds. Headlights at 700, full blower added at 750, AC at 800, all loads at about 2,000 rpm from 882, unloaded idle from 958, RPM exercises from 1,049 |
| Urban traffic | Driver alone, AC and blower off, mostly low beams with occasional high beams. One stall while releasing the clutch. Phone loose on a seat, so motion data cannot reliably represent vehicle vibration |
| Battery discharge | Headlights left on, jump start followed by about an hour at idle, AC switched on partway through. ECU voltage alone cannot establish battery state of charge, alternator output current or net battery charging current |
| Faster road test | Belepole to Khidderpore Tram Depot via Second Hooghly Bridge and Khidderpore flyover. Mostly free-flowing traffic, climbs and descents, fifth gear followed by fourth when sluggish, reversing and parking at the end. AC off, blower on speed one after departure, mixed beams, slightly harder cranking. Fan state unobserved |
| Parked communication tests | Grouping, expected replies, addressing, timing, scheduling and extended surveys. All 80 tested RPM/speed/MAP triples completed. Both six-PID trials timed out |

## Shared acquisition architecture

Use native Android, Kotlin, Jetpack Compose, a foreground recording service and local storage. Keep normal operation offline. A single connection manager owns communication. Protocol handling and identity feed capability discovery and the measurement catalogue. One adaptive scheduler acquires samples and one processor supplies Dashboard, Live Data and the recorder. Recordings and Diagnostics use the same local evidence.

Opening another screen must preserve the active recording and avoid starting a second polling loop. Widgets declare their inputs. Deduplicate shared dependencies and update priorities when layouts, selections or graphs change. Removing a widget must preserve essential background logging. Smooth needles during rendering only. Never add interpolated samples to recordings.

### Measurement trust

| Class | Meaning | Visibility |
|---|---|---|
| A | Confirmed standard measurement | Dashboard, Live Data and Diagnostics |
| B | Validated manufacturer measurement | Same, on applicable vehicles |
| C | Validated calculation | Same, with all required inputs and calibration |
| D | Experimental interpretation | Diagnostics |
| E | Undecoded bytes | Advanced diagnostics |
| X | Unsupported or unusable | Survey results |

Check definition confidence, vehicle applicability, actual support, source, sample validity, age and calibration separately. Mark stale or unavailable signals clearly. Retain manifold vacuum and trip distance when inputs permit. Display gear only after calibration and sufficient confidence. Hide shift advice until validated. Uncalibrated mileage, possible injector duration, inferred accessories and proprietary bytes stay out of ordinary instruments.

Keep generic OBD, calculated definitions and matched manufacturer packages separate. Populate generic OBD and the current Eon package first. Future candidates include other Hyundai models, Kia, Suzuki and Honda. Public or manufacturer databases may suggest commands. Verify applicability on the actual vehicle before using them. Online integration is deferred.

### Adaptive polling

Use conservative groups of up to three standard PIDs on eligible connections. Fall back to pairs and then singles after repeated failures. Recover transport after a timeout before sending another request. Distinguish a failed group from unsupported member PIDs. Preserve genuine zero values. Read static data once where appropriate, poll slow values less frequently, back off transient failures and retire unproductive requests.

Prioritize deadlines, time since last success, visible widgets, selected Live Data, recording needs, calculated dependencies, measured latency, failures and available capacity. This replaces the old Driving, Fuel, Electrical and Engine recording profiles.

Explicit parked optimization can test group combinations including four to six PIDs, expected response counts, physical addressing, adaptive timing and shorter timeouts. Judge success by sustained throughput, error rate and critical gaps. Only reuse verified settings for the matching vehicle, ECU, support map, bus, adapter and firmware. A replacement adapter may perform differently. Avoid persistent tuning when identity cannot be verified. Everyday drives must work without an optimization survey.

| Metric | Earlier evidence | Target on reference hardware |
|---|---|---|
| Individual standard throughput | 5.87 readings/s | Reliable fallback |
| Grouped throughput | 14.78 readings/s in a focused test | Sustain 12–15/s where possible |
| Mixed throughput | 4.24 readings/s | 9–13/s |
| RPM, speed and MAP | 1.21, 0.66 and 1.20 Hz respectively | 3–4 Hz each |
| Longest critical gap | Up to 2.66 s | Below 1 s in normal conditions |

These are reference targets. The focused triple benchmark does not establish sustained performance under a mixed recording workload.

## Fuel consumption and calibration

The preferred source order is direct ECU fuel rate, MAF-based calculation, validated manufacturer data, speed-density and finally a validated injector model. This is a design preference. The current app includes the direct 015E path and two experimental Eon models.

| Model | Inputs and limitations |
|---|---|
| Speed-density | RPM, MAP, intake temperature, displacement, volumetric efficiency, air-fuel ratio, fuel density and correction factor. Initial Eon assumptions are 814 cc, 80% VE, E20 AFR 13.5 and 0.75 kg/L. VE varies with operating conditions |
| Injector duration | Candidate 2102 words, tentative 0.8192 ms/count, opening delay, injector flow, RPM, three cylinders and correction factor. Both field meaning and scaling need validation |

For tank calibration, fill consistently, note the odometer, log every journey until the next full refill, record actual litres and distance, compare both predictions against the refill, calculate corrections and verify them on subsequent tanks. No completed tank-to-tank calibration was established at this snapshot.

- Average km/L equals accumulated kilometres divided by accumulated litres over matched intervals. Never average instantaneous mileage values.
- Show L/h at idle when supported. Exclude engine-off time, invalidate failed inputs, avoid bridging gaps and integrate grouped values once per interval.
- Track coverage with and without paired speed. Preserve the recorded configuration and original results. Allow a separate recalculation using current settings. A correction factor alone does not establish accuracy.

## User experience

**Home** launches Dashboard, Live Data, Recordings, Diagnostics, Vehicle and Settings. Keep Bluetooth selection and connection controls in one place. Distinguish unavailable Bluetooth, missing permission, Bluetooth off, no paired device selected, disconnected, connecting, adapter connected, discovering, ECU available or unavailable, interruption, reconnecting, failure, recording and saving.

**Dashboard** retains all three designs. Every measurement element should be a movable, configurable, replaceable and resizable widget. Save layouts independently by design and orientation. Dashboard supports portrait and landscape. Other main screens remain portrait. Preserve large readable values, restrained automotive styling, consistent typography and deliberate spacing. Use the configured car name and registration on one line, vertically centred, without redundant manufacturer branding. Render needles above gauge numbers. Avoid repetitive estimate badges. Enforce trust through measurement eligibility.

The Eon instrument cluster inspired the request for up/down chevrons beside the gear. Estimate gear from calibrated RPM/speed ratios. Shift advice remains deferred until independently validated.

**Live Data** combines monitoring and logging. Support pinning, custom ordering, selected readings, graphs, current/minimum/maximum/average values, freshness and recording state. Give visible and selected measurements priority. Preserve a single acquisition session across screen changes.

## Recording and export

| Group | Intended default for new settings |
|---|---|
| Recording | Vehicle on, GPS with precise location permission, accelerometer and gyroscope off |
| Automation | Start with engine, stop with engine and reconnect automatically enabled |
| Advanced | Preserve raw ECU responses enabled. Configure experiments in Diagnostics |

Respect saved preferences. Engine start detection operates when Dashboard or Live Data is open. Allow a sustained zero-RPM grace period for stalls and restarts. Phone-only capture is available without the adapter. Phase 4D disconnects the scanner when starting phone-only capture. A diagnostic drive uses the scanner.

Use the primary CSV name as a session identifier. Associate vehicle, ECU and adapter identity when known, start and end times, ECU transactions, decoded and calculated measurements, GPS, motion, markers, interruptions, diagnostic snapshots, definition versions and fuel configuration. Keep recoverable CSV files and a lightweight local SQLite index. **No new binary recording format during stabilization.**

- Retain full-resolution ECU samples. Store each raw grouped reply once. In Phase 4D continuation rows share request/response elapsed times with the first row, which carries UTC and latency.
- Allow 10, 25, 50 or 100 Hz motion capture. Compress completed motion files when useful and verify recovery before replacing the CSV. Avoid collecting phone battery and temperature data.
- Export one file directly and multiple selected files as a ZIP. Offer a flat numeric measurements CSV. Let users select GPS, motion, reports and raw data independently. Protect identifying details when sharing, including VIN, location and filenames.
- Retain legacy recordings and make interruptions visible. A recovered recording may have an unknown end time.

## Consolidated diagnostics

Follow the [Phase 4F implementation plan](PHASE_4F_IMPLEMENTATION_PLAN.md) for the expanded scope. It adds reviewed offline definition updates, evidence across independent drives, personal approval for every new dashboard measurement and mixed-workload polling optimization. Approved sources can fill compatible widgets without moving tiles. The 65% estimate above describes the earlier consolidation audit only. The expanded plan is pending implementation.

The desired landing screen offers Quick fault scan, New diagnostic session, Vehicle capabilities, Previous sessions and Advanced tools. Advanced tools include adapter benchmarks, manufacturer diagnostics, experimental measurements, recording with markers and raw response inspection.

The six-step workflow below is the **target**. Each step should use previous evidence and tell the driver what is still needed.

| Step | Expected behaviour |
|---|---|
| 1. Identification | Identify vehicle, ECU, calibration, protocol, adapter and firmware. Look up existing evidence |
| 2. Capability discovery | Validate advertised readings, check applicable definitions, optionally test additional candidates and polling strategies, and save results locally |
| 3. Before drive | Read stored, pending and permanent faults, MIL, readiness, freeze frames, monitor results, engine and electrical conditions, plus applicable additional measurements and optional stationary assessments |
| 4. Drive | Keep the normal dashboard available. Record adaptively with selected diagnostic readings, optional experimental capture, reliable events, markers, interruptions and enabled phone sensors |
| 5. After drive | Repeat comparable measurements. Identify new and disappeared faults, readiness changes and final engine and electrical conditions. Keep missing responses distinct from zero codes |
| 6. Report | Combine identity, support, polling performance, faults, before/after changes, trip statistics, reliability, events and coverage. Separate experimental findings and unavailable evidence. Update local capability knowledge |

**Discovery frequency.** Verify identity quickly on each connection. Refresh full standard capabilities on first use or relevant changes. Recommend polling verification for a new pairing. Run full manufacturer and extended research surveys only on explicit request. A lightweight support-map check can help prevent accidental reuse of incompatible settings.

**Current implementation.** Diagnostics already contains Before drive, Record drive and After drive, plus standalone Fault scan, Scanner tools and ECU research. Recordings links the three steps and exports them together. Without verified identity, keep the same connection throughout. Stationary scans require a usable speed reading. The before scan can verify extra PIDs for drive capture. Automatic events include possible stalls, restarts, low idle, RPM recovery, voltage dips and scanner gaps. Accessory inferences remain experimental.

**Remaining gaps from the 4F audit.** Standard discovery repeats on connection. Polling tests are largely manual. Capabilities and previous sessions are in different screens. Additional diagnostic PID selection is limited. Hyundai comparison currently uses individual requests. Automatic comparison covers 03, 07, 0A, 0101, 0142 and ATRV. Expand comparison to operating conditions and additional measurements. Explicitly classify changed faults and produce a consolidated report with export. The existing ZIP collects files but does not provide that report.

## Commercial direction and development discipline

Keep every implemented capability open in the demo. No payments, subscription system, login, licensing restrictions or required online account during stabilization. Future commercial packaging is provisional. Standard connectivity, discovery, Dashboard, Live Data, recording and conservative adaptive polling should work independently of advanced diagnostics. Prepare separate boundaries for guided sessions, optimized polling, manufacturer tools, advanced reporting and developer research. The current broad diagnostics build switch is only a starting point.

Continue from the existing repository. Keep verification proportionate to the change. Prefer focused checks, replay of actual recordings, APK builds and real-device trials. Avoid extensive test infrastructure or a simulator unless a concrete need arises. Commit, push and supply installable builds when requested. Preserve old recording compatibility and avoid parallel application versions.

### Priorities for the next development sessions

1. Verify [Phase 4E acquisition](../README.md#phase-4e--reliable-acquisition) on the Realme. Exercise Bluetooth loss, adapter removal, ignition cycles, background and screen-off capture, Android process termination and partial-file recovery. Check for duplicate loops, corrupted logs and invented samples.
2. Validate sustained adaptive performance. Reuse pairing evidence safely and measure gaps during mixed recording.
3. Complete the six-step workflow and reporting. Build on the three existing steps and keep ordinary trips independent of research.
4. Review history, export and storage on long journeys. Confirm that historical settings and measurements remain accessible.
5. Verify the UI on the mounted Realme, including all dashboard designs, both orientations, connection states and transitions between screens.
6. Run extended field trials, complete tank calibration and eventually test different adapters and vehicles. Record the build, operating conditions, observed limitations and acceptance results.

Defer speculative ECU decoding, further module research, additional dashboard designs, unnecessary Eon-specific tuning, binary storage migration, cloud services and monetization until daily use is stable.
