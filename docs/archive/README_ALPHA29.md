# ELMOBDScanner

> **Archived.** Kept for history. Start with the [current documents](README.md). Alpha 30G moved everything that was under **Scanner tools**. See the [new locations](alpha-30/DIAGNOSTICS_UI.md#30g-implementation).

Start with [development status](DEVELOPMENT_STATUS.md), [project context](PROJECT_CONTEXT.md) and the [requirements index](REQUIREMENTS.md). See [repository guidance](../../AGENTS.md) for handoffs and the [Alpha 30 plan](alpha-30/README.md) for independent Diagnostics.

**Alpha 30C intermediate build** — The app still displays Alpha 29. In Diagnostics, choose a guided or research drive while parked. GPS, accelerometer and gyroscope default off for each drive. GPS requires precise location. Selected motion streams target 100 Hz and use compressed sidecars. Raw replies are saved locally. Stop from the test screen or notification. Connection loss ends the run and retains partial evidence. Start a new run explicitly after reconnecting.

Standalone comparison drives use the selected references and blocks after protocol, calibration and RPM checks. Guided drives include supported readings, adapter voltage and verified additional readings. Sampling benchmarks periodically recheck stationary speed. These checks consume time but do not count toward measured throughput. Missing or nonzero speed stops a parked test.

**Alpha 29** — Start a standalone diagnostic drive in **Diagnostics → ECU research → Record research drive**. Start a guided drive from Diagnostics after Before drive. Both use a dedicated text view. Ordinary Record and auto-start ignore research selections. Earlier release notes below describe their respective builds.

See the [Phase 4F implementation plan](PHASE_4F_IMPLEMENTATION_PLAN.md) for updatable vehicle definitions, multi-drive validation, dashboard approvals and polling optimization.

See the [Eon field findings through Alpha 26](EON_FINDINGS.md) for measured polling rates, survey coverage and unresolved signals.

## Milestone 4 · Research feedback loop

Open **Diagnostics → Research review** to select recordings, replay a versioned interpretation, inspect missing evidence, approve or reject an interpretation and prepare a privacy-filtered research ZIP. The [workflow guide](VEHICLE_KNOWLEDGE.md#milestone-4--research-review) explains validation rides and the [Eon example update](eon-research-v2.json).

## Milestone 3 · Research acquisition

**Diagnostics → Polling optimization** shows the last live preview, parked verification and optimization. Keep the vehicle parked outdoors with the engine idling. Optimization checks complete replies, alternate PID order, adapter settings and grouped reads. It compares 30 seconds of the current mixed schedule with 30 seconds of the candidate. A failed candidate, increased critical gap, throughput drop over 2% or interruption leaves the previous settings in place. Long groups are separate, progressive trials. Skip them on scanners that stalled in prior tests.

**Targeted experiments** requires the matching Eon engine calibration. Pick one or more existing engine blocks and optional standard references. Start with 2101 alone and automatic references for a comparable five-signal workload. Individual controls, grouped responses and block time are reported separately. Setup and restore are charged once to the block comparison. Other blocks are research observations only. The benchmark keeps raw replies. In the CSV, each trial ID links the before, block and after stages. The larger of the two reference time differences must be within one second for a synchronized set. A parked trial's critical gaps reflect the chosen workload.

For comparison drives in Alpha 29, select **Compare Hyundai readings on diagnostic drives** in **Diagnostics → ECU research** and choose **Record research drive**. Leave raw retention enabled for replay. Standard reads use independent groups of up to three PIDs with fallback under the physical engine address. The scheduler rotates references, budgets time for blocks using measured latency and critical freshness, backs off failures and retires a block after three consecutive unusable responses for that connection. On a slow adapter, a block may receive no slots. No imported package can request extra traffic.

Drive exports include a performance summary. The valid PID rate counts standard values once per successful wire request, excluding secondary fields. Critical deadlines use background catalogue targets. Drive reference skew uses the nearest preceding selected reference. The parked test uses the widest separation across both reference sets. Timing checks do not validate a field's physical meaning.

## Phase 4E · Reliable acquisition

A live trip keeps one foreground service and one writer during scanner recovery. The notification Stop action belongs to that trip. With automatic reconnection enabled and a verified pairing, the writer retries after delays of 1, 3, 6 and 10 seconds within a 60-second recovery window. It repeats discovery and requires the same vehicle–adapter key before accepting ECU data. With an unknown identity, changed pairing, disabled recovery or exhausted retries, it saves the partial trip. A powered adapter or a lost reply does not establish engine state.

- Each socket accepts one outstanding request. Its reader timestamps the prompt. A timeout retires the connection. A valid zero and consecutive identical values from separate requests remain legitimate observations.
- ECU, sensor and event UTC timestamps use a single session anchor and Android elapsed realtime. Use elapsed time to calculate intervals. Grouped fields share one request and response time. GPS and motion samples must advance their own channel clock.
- Phone sensors can continue during scanner gaps. The recorder marks interruptions and resets ECU integration and comparison references. Historical ECU distance and fuel calculations exclude marked gaps. GPS coverage may differ.
- After Android kills the process, reopen the app to check the interrupted trip. It retains complete CSV rows, including quoted multiline replies, and removes torn tails before exposing the trip. It never appends a new ride to the interrupted file. Samples still in memory at termination may be lost.

**Parked acceptance check on the Realme** — Record with GPS and motion enabled, lock the screen, then reopen the app. While parked, cycle Bluetooth off and on and confirm one recording with a gap and no extra polling loop. Check the notification stop action during retry, repeat with automatic reconnection disabled, and verify a partial recording after adapter removal. Test forced process termination on a disposable recording. Reopen twice and check that export, timestamps and row counts remain stable. Repeat a phone-only run with Bluetooth off.

## Phase 4D · Unified recording and storage

Open **Live data → Recording settings** or the recording controls in Settings. Vehicle measurements, GPS, accelerometer and gyroscope are independent. To record without an adapter, turn off Vehicle measurements and select at least one phone source. Starting phone-only capture disconnects any scanner. A diagnostic drive always uses the scanner. Use **Mark** in Live data to timestamp an event while parked.

- Saved preferences carry over. New installations enable engine start, engine stop, reconnection, raw replies and motion compression by default. GPS requires precise location permission. Both motion sensors start off and support 10, 25, 50 or 100 Hz. Motion-only background capture uses the special-use foreground service type on Android 14 and later.
- Engine start checks for two running RPM samples when Dashboard or Live data is open. Engine stop waits for sustained zero RPM and a stationary vehicle when speed is supported. A scanner outage is handled separately. Disabling reconnection saves the partial trip at the first interruption. Automation requires vehicle recording.
- The primary CSV filename identifies a session. GPS, motion and event files share its stem. SQLite indexes new recordings, including available vehicle and adapter identifiers, diagnostic links, catalogue versions, recording times, gaps and fuel settings. Unknown identities stay unknown. Existing files remain readable without an index. Recovery retains interrupted files and leaves the end time unknown after process death.
- In the main CSV, the first row of each transaction carries UTC, latency and the optional raw reply. Continuation rows repeat the request and response elapsed times. For analysis, carry UTC and latency forward within the same elapsed-time pair. Use **Measurements** for a flat numeric CSV. Phone-only export initially selects all files. Compression applies to completed motion files and export restores their CSVs.
- **Diagnostics → ECU research** offers Eon fuel review. Recorded settings are used when present, including the older six-row configuration. An explicit switch allows recalculation with current settings. Recalculation uses the current algorithm and leaves the recorded results untouched. Corrections and injector flow settings do not establish accuracy. Both estimates remain experimental. Direct ECU fuel integration requires recent positive RPM from the same ECU.
- Verify on the phone while parked. Try a short phone-only session with the screen locked, inspect its exported sensor timestamps, then restart with vehicle recording enabled. Check a marker, a scanner interruption with reconnection off and on, and a replay after changing the fuel settings.

## Phase 4C · Dashboard and Live Data

- Dashboard layouts remain independent for each design and orientation. A widget requests the inputs it needs from the shared schedule. Removing it removes its priority boost. Background recording continues. Dial needles and segmented bars interpolate only while drawing. Numeric labels, graphs and ECU rows use the received samples.
- Live Data prioritizes the visible rows, pins and explicitly enabled values. The Graphs tab prioritizes selected graphs. Current values show when the input is fresh. Gaps, stale inputs and failed reads have distinct states. A graph covers the last 60 seconds. Min, average and max use valid numeric samples since preview or recording started, resetting on a source change or reconnection. The average is the arithmetic mean of samples. Gear is categorical.
- Set verified ratios under **Dashboard → Gear calibration**. Both screens require two consistent same-source speed and RPM pairs. An uncertain gear is hidden. Switching between the two screens preserves history. Starting a recording resets trip statistics while keeping fresh values visible.
- On vehicles that report direct fuel rate (015E), instant mileage uses speed divided by L/h. At rest or zero flow the result is unavailable. Recorded fuel volume integrates consecutive readings up to four seconds apart. Trip mileage divides accumulated distance by accumulated fuel over matching intervals, including idle. Speed must come from the same responder within 1.5 seconds of each fuel reading. A disconnect breaks integration. The Eon has not advertised 015E. Its experimental models stay in diagnostic analysis.
- For a device check, compare Dashboard before and during recording, switch designs and open Live Data, then check that one continuous trip was saved. Check both orientations and confirm that disconnected gauges clear immediately.

## Phase 4B · Adaptive polling

All scanner tools are available in the demo. A single CAN responder with headers enables automatic groups of up to three standard PIDs. No benchmark or VIN is required for this. Other connections use individual requests. Group selection uses advertised measurements, dashboard and graph demand, elapsed time, observed latency and recent failures.

The scheduler reserves sampling opportunities for RPM, speed and MAP while allowing background work. A malformed, incomplete or wrong-source group falls back to smaller eligible groups and then individual requests. A stalled transport needs a fresh connection before another request. Recording attempts recovery automatically. A preview timeout requires reconnecting from Home.

Use **Diagnostics → Scanner tools** while parked outdoors with the parking brake set, in neutral and the engine idling.

1. **Verify polling** measures the current standard schedule for 30 seconds with RPM, speed and MAP prioritized. Review PID values per second, per-signal frequency, longest gaps, failed requests and group counts. The test stops on movement. Separate safety checks consume time without adding to throughput.
2. **Optimize polling** checks groups and timing strategies. Repeat **Verify polling** to compare the results.
3. **Test longer groups** is optional. Only exact four-to-six-PID combinations validated by the parked optimizer can enter ordinary polling. Skip this test on the original Eon scanner because six-PID requests previously stalled it twice.

Preview and recording share connection-level static readings and rejected requests. Cached rows in a new log use the connection-snapshot stage and do not represent fresh samples. The Eon comparison drive omits 2105, 2113 and 2114. Parked research retains them. Actual rates depend on the vehicle, scanner and workload.

## Phase 4A · Measurement definitions and capabilities

Open **Diagnostics → Scanner tools → Capabilities** after connecting. The report shows advertised PIDs, the selected definition package, validated readings, grouped requests and the latest outcome, check count, mean request latency and verification time. An advertised PID is a claim from the ECU. Validation requires a decoded response. Three consecutive NO DATA replies hide a command from normal selection until it succeeds again. A group failure applies only to that group.

The versioned catalogue keeps stable measurement IDs separate from the wire commands stored in older files. Measurement confidence controls eligibility. Each reading must also be valid, fresh and from an unambiguous source.

| Class | Meaning | Use |
| --- | --- | --- |
| A | Standard or adapter reading | Dashboard and Live data |
| B | Verified manufacturer equivalent | Fallback during matching Eon comparison recording |
| C | Validated calculation | Manifold vacuum, sampled trip distance and calibrated gear |
| D | Experimental interpretation | Diagnostics and recorded analysis |
| E | Undecoded data | Advanced diagnostics |
| X | Unusable mapping | Survey only |

- Generic trips use the OBD prefix. Older Eon CSV files and saved widget positions remain readable. Unsupported tiles show unavailable. The logger writes vacuum and distance as calculated-v1 rows. Distance uses ECU speed and skips gaps over ten seconds or a disconnect. A historical summary may choose GPS when it has better coverage.
- The Eon package requires CAN protocol 6, ECU 7E8 and calibration GSHA-CI48FS04500. When comparison is enabled, a complete 2101 reply can supply RPM, MAP, coolant, intake temperature or throttle if its standard reading is missing or stale. Comparison adds no new requests for these alternatives. Uncalibrated fuel models, accessory inferences and injection candidates stay out of normal instruments. Shift advice remains hidden.
- With Diagnostics enabled, a single identified CAN ECU can use local capability history. SQLite stores separate vehicle, ECU, adapter, pairing and request records. SQLite also stores validated polling plans under the pairing key. Existing optimizer preferences migrate on first use. Vehicle and Bluetooth identifiers are hashed in this database. Original logs can contain identifiers.
- A missing or unusable VIN prevents reuse of vehicle-specific results across connections. Unsupported or ambiguous identification falls back to generic discovery. Disabling Diagnostics skips pairing and tuning. A recognized calibration can select definitions without establishing a vehicle identity.

## Batch 3 · User experience (4F–4H, unreleased, Alpha 26 base)

- **4F · Diagnostics.** The next guided step is highlighted. Use **Fault scan** for a standalone read without advancing the sequence. Completed steps open directly in Recordings. A saved diagnostic drive offers a shortcut back from Live data. Polling optimization stays under **Scanner tools**. Experimental surveys, marked tests and the Hyundai comparison switch are under **ECU research**.
- **4G · Recording history.** Filter by All, Drives or Diagnostics. A completed diagnostic drive has Before, Drive and After tabs. History reads explicit links from the saved comparison report. A missing step leaves the other files individually accessible. Drives also lists the drive itself. Search includes the names and notes of linked steps. Manage still operates on individual recordings. Ending an active sequence keeps completed history.
- **4H · Export.** Export one step or the whole sequence. Choose reports, exclude phone files, select all files or pick individual files. One file saves directly and multiple files produce a ZIP. Excluding phone data removes GPS and motion files. Original ECU logs and reports may still contain identifiers.
- For a trip, **Measurements** produces a separate numeric CSV from valid standard catalogue readings, including adapter voltage. Time is relative to the first included request. It excludes raw replies, dates, VIN, GPS, motion and estimates. Speed and timing can still reveal driving patterns. Legacy oxygen B1S1 trim rows mislabeled V are exported as percent. Original files remain unchanged.

## Batch 2 · Guided diagnostics (unreleased, Alpha 26 base)

**Diagnostics** now includes the old Experimental tools under **ECU research**. The guided steps use standard read services. Hyundai surveys and polling optimization remain separate, optional parked tests.

1. Connect from Home and select **Diagnostics → Before drive**. Stay parked outdoors with the parking brake set. The scan reads adapter and vehicle information, codes, readiness, supported freeze frames, monitors and advertised Mode 01 readings. It checks for one zero-speed reply at the start, after each six requests and at the end. A stopped or interrupted scan cannot replace a completed baseline.
2. Optionally check unadvertised Mode 01 parameters through hexadecimal 64 during the baseline. The report separates decoded, unscaled and missing replies. Eligible additional readings require two decoded replies from the same CAN ECU as speed. These remain diagnostic data. The optional parked optimizer manages the adapter and vehicle polling plan independently.
3. Choose **Record drive** from Diagnostics while parked. Alpha 29 keeps the running test in Diagnostics. Additional readings rotate one at a time at least three seconds apart. A failed extra reading drops out for the rest of that connection’s drive schedule. Ordinary Dashboard and Live data recordings stay independent.
4. Stop and save when parked, then select **Diagnostics → After drive**. Review stored, pending and permanent codes, readiness and voltage side by side by ECU. A missing reading means unavailable. The after-drive report includes the linked filenames. **Export diagnostic drive** opens the shared file selector. A full ZIP can include VIN, location and motion logs.

The active sequence uses the optimizer’s local pairing key. Without a verified key keep the same connection throughout. A new completed baseline replaces the active links. Unlinking retains individual recordings. Launching with Diagnostics disabled hides the workflow and uses default polling.

## Batch 1 · Core stabilization (unreleased, Alpha 26 base)

Dashboard preview, Live data and trip recording share one automatic schedule. Visible dashboard widgets, visible pins on Values and selected Graphs increase demand. A layout or tab change updates priorities while recording. Slow readings such as barometric pressure retain their limits. Static readings are sampled once per connection during routine polling. Initially unproductive noncritical commands back off and can be suppressed for the schedule after three failures ending in NO DATA. RPM and speed remain eligible for retries.

The measurement catalogue defines standard PID widths, units, intervals and expiry. Live screens show a dash for stale, invalid and ambiguous readings. Experimental Hyundai signals and fuel models remain available for analysis. Old widgets keep their positions and can be replaced. Gear requires verified ratios for the identified vehicle or saved registration under **Dashboard → Gear calibration** and consistent RPM and speed samples. Shift advice is withheld.

Old recordings remain readable. New trips retain the Driving filename suffix. Live data retains the last selected profile’s display preferences. The old Fuel weighting survives only in the manual lab benchmark. **Diagnostics → Scanner tools** contains recent raw replies. The opt-in Hyundai comparison switch is under **ECU research**. Comparison starts off after migration and requires matching ECU calibration.

### Adaptive polling

Use **Diagnostics → Scanner tools → Optimize polling** while parked outdoors, in neutral with the parking brake on and the engine idling. Keep the app open. This is separate from the manual polling tests below. Only the optimizer saves settings. The idle check and repeated zero-speed checks require RPM and speed.

- The standard trial measures supported singles and specific two- and three-PID combinations. Each retained group must return complete ordered data from the same ECU on all eight attempts and beat its separate requests by over 10%. The optimizer tests one-response hints, physical addressing on 11-bit CAN, adaptive timing 2 and fixed waits of 100, 60 and 40 ms. It selects one strategy. A candidate must improve total measured request time by over 10% twice, with no tested request regressing by more than 15%. These thresholds are engineering choices. Fast waits affect ELM response collection only. The host still waits for the prompt.
- **Test longer groups** is optional. It tries four through six in order using the saved strategy and a validated three-PID base. Each step needs 12 complete responses and over 5% more values per second than its predecessor. Each successful step is saved before the next. A missing prompt interrupts the run and requires reconnection. The previous Eon adapter stalled twice on six, so skip this trial on that pairing.
- The diagnostics build reads Mode 09 identity during eligible discovery. The local pairing key hashes the Bluetooth address, firmware response, protocol, support maps, ECU, VIN and available calibration ID. These identity queries stay out of the discovery transcript. Missing or unusable VIN limits tuning to the connection. No cloud lookup. A new pairing starts with default polling. Re-run the optimizer after hardware changes. **Restore default polling** removes the current pairing's plan.
- Adaptive polling uses fresh demand from dashboard widgets and Live Data pins or graphs, age and observed latency. Trips use the same schedule unless **Compare Hyundai readings** is on. Switch comparison off under **Diagnostics → ECU research** to use optimization during trips. Comparison retains its original reference sampling and physical addressing. Group members share timestamps and carry their individual commands in the CSV. The stage includes the wire request, for example `live-010C0D0B`. Count a timestamped group once for throughput. Fuel calculations process the grouped inputs together.
- A malformed group falls back to smaller tested requests or singles. A failed group is removed independently. A single PID failure under custom timing, addressing or count settings restores defaults. This version requires one identifiable ISO 15765-4 responder with headers (ELM protocols 6–9). Ambiguous or other protocols retain default polling. A successful test is specific to its measured PID combinations.

Diagnostics is enabled by default. Building with `-Pdiagnostics=false` removes Diagnostics and Experimental from navigation, skips tuning identity reads and ignores saved tuning. Automatic groups of up to three remain available in this test configuration. The demo has no billing or subscription checks.

## Release history

The following notes describe earlier versions. Batch 1 supersedes their profile and display instructions.

## Alpha 26 · Parked polling tests and ECU survey

Open **Diagnostics → Scanner tools → Polling tests**. The older Sampling benchmark remains available. This test version leaves normal logging and dashboard polling unchanged. **Standard tests** includes the survey and two- and three-PID trials. **Six PIDs only** runs separately because the adapter timed out on `010C0D0B11050F`. Reconnect from Home after a timeout. Baseline only clears the options. Requires fresh discovery, advertised RPM and speed, 11-bit CAN (6 or 8), headers and a single standard responder. Hyundai tests also require protocol 6, 7E8 and the matching Eon calibration.

Park outdoors away from traffic, set the parking brake and select neutral or Park. Keep the engine idling, accessory loads steady and the app in front. Remain parked until the result appears. Allow about six minutes for the benchmark and several more for the survey. Speed is checked before each trial and periodically during it. Stop and save ends the test after the current transaction and any required restoration. After a disconnection or a failed restore, reconnect from Home to reset and rediscover the adapter.

| Stage | What changes |
|---|---|
| RPM / COUNT | Normal 010C and single-response 010C1 |
| SINGLE / GROUP2 / GROUP3 | Sequential supported PIDs versus 010C0D and 010C0D0B. Only complete, ordered responses count. Unsupported groups are skipped. |
| PAIR1 | 010C0D1 combines the two options after successful single-response and two-PID trials |
| PHYSICAL / H2101 / H2102 / H2110 | Compare RPM addressed to 7E0 with functional RPM, then measure complete Hyundai payloads |
| WEIGHT | Fuel profile weights on available standard PIDs. If matched Hyundai testing is enabled, every fifth slot uses the block rotation. The benchmark excludes reference pairs, GPS and live fuel calculations. |
| SLOW | Same weights with background intervals, including at least 60 seconds between barometer samples, 30 seconds for runtime, 10 seconds for intake temperature and 5 seconds for coolant. Snapshots are read once. |
| DUE | Reduced background plus a priority based on time since last sample, target period and measured transaction latency. |
| WAIT / RESTORED | RPM under ATAT1, ATAT2 and ATAT0 with ATST19, ATST0F and ATST0A. Verify RPM again after restoring ATST00 and ATAT1. |

With **Extended ECU survey** selected, the app saves the polling results before starting the full experimental scan. On the matching Eon it supplements existing engine reads to cover `2100–21FF` and `22E000–22E03F`. Other service 22 reads use the existing list. Speed is checked between batches. The report lists new nonblank replies separately from rejections, blank blocks and missing data. Raw payloads have no verified physical interpretation. A stopped or interrupted scan may cover only part of the range.

The two reduced schedules retire known blank 2105 and 2113 replies and the previously observed fixed 2114 payload after the initial matching probe. Three consecutive unsuccessful attempts can retire other noncritical commands within the trial. A valid zero reading stays eligible. Nothing is permanently blacklisted.

Command trials last eight seconds and mixed trials last 70 seconds each. Guards use wall time but earn no throughput credit. Check valid reply fraction, complete standard PIDs per second, per-signal Hz, longest gaps and latency together. Acknowledged AT commands alone do not prove an adapter implements their behaviour. The standalone Hyundai blocks report payload rates only. No setting is promoted automatically.

Open **Recordings → Tests → Combined-tests → Export → Select all**. The ZIP contains the summary and raw CSV. Group requests write one row per PID with the same request timestamp. Count each transaction once. Guard, setup and restore rows have separate stage labels. With the survey deselected, look for Polling-tests instead. Keep raw exports private because they can include VIN, serial numbers and calibration IDs.

## Alpha 23 · Parallel fuel estimates

1. Open **Vehicle → Fuel → Fuel estimates**. Speed-density (SD) starts with an assumed 80% volumetric efficiency, 814 cc, E20 AFR 13.5 and density 0.75 kg/L. Cold enrichment, fuel cut and VE variation can bias this estimate.
2. Select **Live data → Fuel analysis** and enable **Compare Hyundai readings**. Start recording while parked. The matching Eon gets one 2102 and one 2104 every three scheduled Hyundai slots, with the remaining eight blocks rotating. Half of the 2102 reference slots request RPM. Standard polling still gets four regular slots before each Hyundai pair. Actual spacing depends on the adapter. The marked parked test also uses the new rotation.
3. In **Dashboard → Edit widgets**, search for SD, Inj or Pulse. Live estimates require recording. Instant economy is blank at rest. The injector model assumes one pulse per cylinder per engine cycle, 0.8192 ms per count and zero opening delay by default. The signal and scale remain unverified. Without flow it reports candidate timing and cumulative opening seconds per injector. Supply flow in cc/min only if known or calibrated.
4. Open **Recordings → select a drive → Compare fuel estimates**. Recalculate older drives from original inputs and save a separate CSV. New main logs preserve original replies according to the raw setting and include FUEL rows with configuration and estimated values under fuel-v1. Use **Graphs → Unverified signals** for recorded estimates. Existing trip diagnostics retain their separate manual settings.

Average economy divides accumulated distance by accumulated litres over intervals with speed at both ends. Idle fuel requires both endpoints at zero speed. Each model integrates its own samples using elapsed time. SD requires RPM within 2 s, MAP within 3 s and IAT within 60 s. Injector estimates require three matching positive 2102 words and RPM within 2 s. Zeros occur at idle and are excluded. Intervals longer than 4 s (SD) or 7 s (injector) and scanner gaps break integration. Review coverage before comparing totals.

Use full-to-full litres including intermediate fills only with complete matching logs. For each model set correction to actual litres divided by uncorrected model litres. The existing tank factor can be copied for compatible SD entries. To derive effective injector flow without a part rating, divide 20,000 times actual litres by summed opening seconds per injector at a fixed delay and scale. This fits the entire model, including sampling error. Check against another tank before relying on it.

## Alpha 22 · Phase 3C

- **Dashboard → Edit widgets** shows grid points and a snapped outline. Red indicates a blocked placement. Drag the striped corner to resize. Search by name, unit or command when choosing a reading. Additions save on Apply. Undo restores up to 25 changes during the current edit session and orientation.
- **Recordings** shows sampled distance, duration and peak speed on a trip. Expand Trip measurements for coverage and full details. In Graphs, drag the cursor before zooming or search Events to focus on up to 30 seconds around a marker. Full span resets the visible range.
- **Export** offers Main only and Select all. No motion excludes both accelerometer and gyroscope files but keeps GPS if available. Single-file recordings without filtering options offer Save CSV directly.
- **Diagnostics** puts before and after scans first. Discovery and sampling benchmarks are under Scanner tools. **Experimental → Run full survey** is for parked ECU research.
- **Settings → Arrange shortcuts** changes the Home order.

## Alpha 21 · Phase 3B

While parked, choose **Dashboard → Edit widgets** to add AC and radiator fan status, active time or duty. Enable **Compare Hyundai readings** in Live data and start recording to collect 2104. These widgets infer activity from the Eon's 2104 replies. They cannot tell whether the cabin blower switch is on. Duty uses only covered time. Unknown replies and long gaps are excluded.

Open **Recordings**, select a drive and expand **Events and statistics** for voltage, RPM events and activity totals. Graphs support previous and next event navigation. Older recordings can be analysed when they contain the relevant replies. A drop below 600 rpm after running flags a possible near-stall. A zero can also mean an intentional shutdown. Voltage dips below 12.6 V while running are grouped until recovery to 12.8 V. These thresholds flag moments to review and cannot establish battery condition.

## Alpha 20 · Dashboard and 2104 sampling

Open **Dashboard** on Home. Tap the vehicle name or sliders to switch between Modern Digital, Motorsport and OEM Classic. Select Portrait, Landscape or Automatic. The six layouts save independently. Leaving the dashboard restores portrait. A dash means an unavailable, invalid or stale reading. Use **Record** to log with the profile and options selected in Live data. A running Live data recording can also be viewed from Home → Dashboard. The dashboard shares the scanner, recording service and opt-in auto-start settings with Live data. Preview favours visible signals, speed and RPM. Recording preserves profile priorities.

**Edit widgets** works offline or with fresh zero speed and recording off. Park before editing. Tap a widget to change its signal, appearance or accent. Drag to move, drag the lower right corner to resize, or swap equal-sized widgets by dragging one over another. Make space before adding. Changes save immediately. Reset restores only the current layout. The navigation and recording controls stay fixed. The phone clock, recording duration, vehicle identity and gear are also available as widgets.

**Gear calibration** uses provisional ratios of 165, 90, 56 and 39 RPM per km/h from the December 19 drive. Alpha 21 adds a provisional fifth value of 32 and preserves custom calibration. Confirm with steady clutch-engaged driving before relying on them. Gear stays blank at low speed, during mismatches and for uncalibrated ratios. The chevrons are RPM and MAP suggestions, independent of the factory shift indicator. They do not detect clutch position, gradients or road conditions.

On the matching Eon, enable **Compare Hyundai readings** in Live data. During live recording and Experimental → Record with markers, one in every three scheduled Hyundai blocks is 2104, paired with MAP when available. The other nine share the remaining slots. Live data shows the latest fifth payload byte and time between 2104 requests. The dashboard can show this byte via **2104 b4**. Its relationship to AC and fan operation is unconfirmed. Keep raw replies on for the block CSV. Standalone Dashboard preview does not initiate proprietary requests.

## Alpha 19 · Live recording reliability

Start a Live data recording while the app is visible. Android runs a foreground service during recording and finalisation. Allow notifications on Android 13 to see **Stop and save** in the notification shade. If notifications are disabled, stop from Live data. The service holds a partial wake lock and uses location only when GPS is selected with permission. Expect increased battery use. Parked tests, discovery and unrecorded preview still require the app to stay open.

- **Start when engine runs** is opt-in for Driving and Fuel analysis. Opening Live data or Dashboard attempts the selected paired scanner once, when available. Two valid RPM samples at or above 450 start recording. Manual stop suppresses another automatic start until a new connection. The app does not monitor for a scanner while closed.
- **Stop after sustained zero RPM** defaults to two minutes for these two profiles. Choose one, two or five minutes or disable the option. It requires prior running RPM and fresh stationary speed when supported. Missing RPM resets the timer. A brief stall stays in the same recording.
- A lost prompt, socket failure or three missing RPM replies starts bounded recovery. Up to four attempts within a minute use the selected scanner and repeat discovery. Success resumes the existing session. Phone logging can continue through the gap. After exhausted retries the app saves the partial session. For a normal departure from the vehicle, stop and save before unplugging the scanner.
- The live status counts standard OBD requests per second, missing valid responses and gaps. The event CSV marks interruptions and restarts when present. A 32 MiB free-space threshold triggers finalisation. On relaunch after process termination, check Recordings for the interrupted file. Flushed data may survive, but incomplete writes and unsaved samples cannot be reconstructed.
- **Compress motion files after saving** is optional. New accelerometer and gyroscope files are compressed after capture and checked against the original bytes before replacement. If compression cannot finish or offers no savings, the CSV stays. Export still produces a CSV or a ZIP containing CSVs.

## Alpha 18 · Graphs, comparisons and storage · Phase 2F.4–2F.6

Open **Recordings** and choose a saved recording.

- **Graphs** plots numeric readings from the primary ECU CSV. Use **Change** to search by parameter or command. Tap or drag to inspect the nearest actual sample and its timestamp. The range and count refer to the selected interval. Gaps over ten seconds break the line. Recorded driver markers appear as vertical lines. Switch to **Unverified signals** for experimental and legacy readings.
- **Compare** starts with the first and second halves of one recording. Change B to another recording to compare full sessions. Adjust each interval with its slider or tap the times for precise bounds. Times are seconds from the first request, independent of ECU runtime. The graph aligns interval starts and shows the full length of each segment. The table gives sample medians over each selected segment, with a dash for missing data. Channels must match by command, source, signal, unit and quality.
- **Recordings → Manage** lists the largest recordings first. Select sessions individually or together for export or confirmed deletion. Full exports include original files, which can contain GPS and identifiers. Use individual export for filtered surveys. **Motion files only** limits both actions to accelerometer and gyroscope files. Local storage totals include filtered copies where present.
- **Live data → Recording settings** offers 10, 25, 50 and 100 Hz when motion recording is enabled. Try 10 Hz for ordinary drives to reduce storage. Retain 100 Hz for higher-frequency vibration studies with a securely mounted phone. These settings leave GPS and ECU polling unchanged.

## Alpha 17 · Recordings · Phase 2F.1–2F.3

Open **Recordings** from Home or use the files icon in Live data, Diagnostics or Experimental. The list groups sessions by local date. **Drives** covers Driving and Fuel analysis, **Logs** covers Engine diagnostics, Electrical and older unlabelled recordings, and **Tests** covers diagnostic sessions and discovery. These categories reflect the profile, regardless of actual movement. Search by date, name, filename or notes.

Tap a recording for details. Use **Edit** or long-press the row to rename it or add driver notes. These are local labels and never change the raw files. Deleting a session after confirmation removes its local files and notes, including any filtered copy. Discovery remains a separate latest-scan snapshot.

**Export** starts with the main CSV. Select individual files or **Select all**. A single CSV or text report saves directly. Two or more files produce a ZIP with the selected originals. The displayed size is before compression. For applicable full surveys, switch on the option to omit dedicated identification requests before selecting files. This resets the selection to the filtered CSV. Other replies, filenames and GPS may still identify you. Opening the Android file picker disconnects the scanner.

## Alpha 16 · Driving comparison

In Live data choose **Fuel analysis**, enable **Compare Hyundai readings** and **Save raw replies**, and start recording while parked. The comparison loop retains the original five blocks and repeatedly samples 2103, 2104, 2110, 2111 and 2112 on the matching Eon. The indicator counts distinct new blocks with a positive response this session. Check it before departure. These bytes have no verified physical units.

The main CSV includes the ECU responses. Choose ZIP for additional files such as GPS or comparison tables. The button lists the file count and only appears for multiple files.

## History and vehicle · Phase 2E

Recordings, Vehicle and Settings work offline. The dashboard is available from Alpha 20.

- **Recordings** lists saved Live data sessions by local start time and profile, including parked sessions. Search by date or profile. Open a recording for distance, speed coverage, engine peaks, optional analysis and CSV or ZIP export. Distance and movement times cover sampled intervals only. The source with greater coverage wins, preferring ECU on ties. ECU speed gaps over 10 seconds and GPS gaps over 3 seconds are excluded. GPS requires reported accuracy within 25 m and speeds below 1 km/h count as zero.
- **Tests** in Recordings lists standard and experimental sessions. It includes the latest saved discovery, diagnostic summaries when available, raw previews and exports. Treat files as private. Opening the system file picker closes the Bluetooth connection.
- **Vehicle** stores the vehicle name, registration, manual odometer, refuelling and maintenance records on this phone. Enter whole kilometres, dates as YYYY-MM-DD and decimal values with a point. A later service or fill advances the odometer. Correct the manual value separately after deleting a mistaken reading. Reminders appear in Vehicle when the date or mileage is reached. They do not schedule system notifications.
- **Fuel** calculates total distance divided by total litres across completed full-to-full intervals. Include every partial fill. The first full tank sets a baseline. On a closing full fill, optionally enter the total uncorrected model litres for that interval only if all trips were logged consistently. The correction is summed actual litres divided by summed model litres over those intervals. Apply it explicitly in Recordings with matching model settings. Raw logs remain unchanged.
- **Settings** selects the opening screen, Live data screen wake behaviour, polling profile, recorder options and tile order. Scanner setup stays on Home. Android app data removal also removes local history.

## Parked tests · Phase 2D

**Diagnostics** offers read-only before and after drive scans, the latest fault results, readiness, freeze-frame and monitor information, ECU identification, discovery and the sampling benchmark. Before drive includes vehicle identification. After drive skips that stage. An unavailable result leaves the fault status unknown.

**Experimental** offers a full survey, individual engine and module tests and **Record with markers**. Remain parked outdoors in neutral with the parking brake set. Keep the app in the foreground. Use **View** on Home to return to an active test. Scanner operations run one at a time.

1. Connect from Home and wait for ECU discovery. Open Experimental → Record with markers, enter an optional condition and confirm that the car is parked.
2. The recorder checks protocol 6, the expected Eon calibration and zero speed from 7E8. It rechecks speed between batches and stops if speed is missing or nonzero. The parked loop remains separate from the driving schedule.
3. Tap the matching AC, headlight, blower, clutch or brake state at each change. Use a custom marker for RPM holds, fan cycles or other events. These are manual annotations.
4. Stop and save. Open **Recordings** in the same section, choose the session, then **Export** and **Select all**. Keep the archive private. The Android file picker disconnects Bluetooth.
5. With markers present, the archive includes an events CSV. Join its elapsed_ms column to response_elapsed_ms in the main log. session_ms measures time from recording start, independently of ECU runtime. The parked test retains raw replies and block and reference tables even when raw storage is disabled for driving.

The parked loop retains 2101, 2102, 2105, 2113 and 2114 and adds continuous reads of 2103, 2104, 2110, 2111 and 2112. Their changing bytes remain experimental. The standard reference stream includes speed, RPM, voltage, MAP, load, throttle, trim, temperature, oxygen voltage, timing, fuel status, runtime and purge. See [parameter confidence and validation](EON_PARAMETER_CATALOGUE.md).

## Live data · Phase 2C

Use the Home connection panel for Bluetooth, scanner selection and ECU discovery. Settings controls the launcher order. **Live data** combines on-screen monitoring with optional recording.

- Opening Live data starts a memory-only preview when the ECU is ready. The four profile choices use the same polling weights as recording. Values start in priority order. Arrange controls pinning, visibility and manual order per profile. Restore profile priorities to undo display changes.
- Graphs shows the last 60 seconds for selected signals. Min and max cover the current preview or recording. Changing profile, starting or stopping recording, or reopening a preview resets the preview window. Raw retains up to 100 recent replies in memory.
- Use the sliders icon for Hyundai comparison, raw reply storage, GPS, accelerometer and gyroscope. Phone capture and Hyundai comparison operate during recording. With raw storage off the CSV retains its columns with an empty raw reply field and skips the block and pair exports.
- **Start recording** locks the profile and capture settings. Switching tabs, changing visible parameters and navigating inside the app leave the recording running. Size is approximate and excludes buffered writes. During Live recording the screen can be locked. Stop and save before unplugging the adapter.
- The files icon opens saved drive recordings for CSV and ZIP export, including older compatible logs. Android's file picker disconnects the scanner. Recordings also offers offline export.

## Connection and launcher

1. Allow Nearby devices, enable Bluetooth and pair the adapter in Android if needed. Choose the scanner by name and address suffix. The app remembers the choice.
2. While parked, plug in the scanner, turn on the ignition and tap **Connect**. The app reads the adapter identity and runs ECU discovery. Tap the row below the connection panel for details.
3. On ECUs advertising RPM, the foreground launcher checks engine state about every three seconds. A valid zero means stopped. An absent response leaves engine state unknown. If the scanner remains linked with no ECU reply, check ignition and tap **Retry ECU**.
4. The scanner is normally removed between uses. Disconnect before unplugging when practical. After unexpected removal, allow Bluetooth to detect the loss. Reinsert and tap **Reconnect**. There is no automatic connection loop. Leaving the app closes the socket.
5. Use **Settings** to reorder tiles. After disconnecting, tap **Connection details** on Home to change the scanner. Check that both preferences survive closing and reopening the app.

The launcher uses Barlow fonts and Lucide icons. See [bundled licenses](../../app/src/main/assets/licenses).

## Earlier builds · Alpha 11 and Phase 1

The instructions below describe the previous recording interface.

See [experimental Hyundai diagnostics](HYUNDAI.md) for Alpha 11. **Compare Hyundai and standard OBD** is enabled by default on the matching Eon. Switch it off for the original live polling schedule. Export the session ZIP for paired readings and a byte table. Choose **Run full survey** while parked, then export the **hyundai-All** session as one diagnostic ZIP containing a CSV and text report. Use the filtered ZIP to omit dedicated VIN, serial and tester requests.

Phase 1G adds parked diagnostic snapshots and optional GPS and motion logs to the adaptive Mode 01 recorder. The app stays offline.

## Drive capture

1. While parked, connect and discover with ignition on. Tap **Before drive** and wait for **Snapshot saved**. This requests adapter information, VIN and other supported Mode 09 identification, plus the diagnostic checks below.
2. Switch on **GPS route and speed**, grant precise location while using the app and enable phone location. Leave **Accelerometer and gyro** on. Select **Fuel analysis** and tap **Start live recording**. Check for a GPS fix outdoors and the available sensors before moving. GPS is optional and defaults off on launch.
3. Keep the mounted app visible. Do not operate the phone while driving. Leaving the app or losing Bluetooth ends the session. While parked at the destination, **Stop and save**, then tap **After drive** with ignition still on.
4. Export after both snapshots. Select the drive recording in **Recordings** and tap **Export**, then **Select all** for OBD and matching phone CSVs. Select the separate **before** and **after** files and export each as CSV. The file picker disconnects Bluetooth. Treat routes and VIN as private.

Both snapshots request stored (03), pending (07) and permanent (0A) codes, supported freeze-frame 0 data (02), and advertised CAN monitor results (06). Monitor IDs, scale IDs and raw hexadecimal value/limit words require ECU-specific interpretation. No response does not imply a passing test. Unsupported services, incomplete messages and adapter errors retain their raw replies. If a timeout ends a snapshot, reconnect and rediscover. Live recording does not require a successful snapshot.

Use phone **elapsed_ms** with OBD **response_elapsed_ms** on the same boot clock. Motion defaults to 100 Hz per available sensor in device axes (acceleration including gravity in m/s² and angular velocity in rad/s). GPS requests 1 Hz with coordinates, speed in km/h, bearing, altitude and accuracy fields where available. Missing values are blank. Check actual sample intervals before analysis. No phone battery or temperature is logged.

## Build a debug APK

Use JDK 17 or 21, Android SDK Platform 35 and Build Tools 34.0.0. Set `ANDROID_HOME` to your SDK directory or put `sdk.dir` in the untracked `local.properties`. The first build downloads Gradle and dependencies.

From the repository root run `./gradlew :app:assembleDebug` (Windows users can use `gradlew.bat`). The debug-signed APK is at `app/build/outputs/apk/debug/app-debug.apk`. Minimum Android version is 8.0 (API 26).

## Check on the Realme

1. Transfer the APK to the phone and open it in Files. If prompted, temporarily allow installation from that source.
2. While parked, power the DETACHI and close other scanner apps on both phones. Pair the adapter in the Realme Bluetooth settings. The engine can remain off.
3. Open Phase 1G and allow Nearby devices. If denied, use App settings to enable that permission. Select the paired scanner by name and address suffix, then tap **Connect and identify**.
4. Record the last ATI reply or the exact error. The reported version alone cannot establish command support. Disconnect and reconnect once. Leaving the app stops this foreground-only session.
5. If pairing succeeds but connection fails, check for another connected phone and retry. BLE-only adapters cannot use this Classic SPP connection.

## Discover the ECU while parked

With the adapter connected, switch the ignition on and tap **Discover ECU and PIDs**. Keep the screen open during protocol search. The app initializes the adapter, reads the protocol and adapter voltage, then follows Mode 01 support bitmaps. It never clears codes. A listed PID is advertised support only.

Use **Export saved discovery report** to save a text file with the adapter label, protocol, support maps, commands, timings and raw replies. An empty scan preserves the last nonempty map. An existing Phase 1E report remains exportable. Run discovery again to refresh PID names. Hide identifiers before sharing.

## Choose an acquisition profile

After discovery, tap **Profile** and choose Driving, Fuel analysis, Electrical or Engine diagnostics. The selection persists between sessions. Stop recording to change it. The live list shows measurement age and valid command frequency averaged over the session. Static entries are marked as snapshots. A failed reading delays that command while others continue. A missing prompt ends the session.

CSV columns are unchanged. Filenames include the profile. Readiness and B1S1 trim appear as additional rows sharing their parent request timestamps. A trim byte of FF is unavailable. Count distinct transactions for throughput. Fuel analysis prioritizes inputs for later calculations.

## Benchmark sampling

Park outdoors with the parking brake applied and the engine idling. After discovery, tap **Benchmark sampling** and keep the app visible. The button requires advertised RPM support. A short probe checks RPM and speed (zero speed is valid), then tries other advertised sensors if speed fails. Without a second valid sensor only B03 runs.

| Stage | Window | Requests |
|---|---|---|
| B03 | 15 seconds | RPM only |
| B04 | 15 seconds | Alternate RPM and the second verified PID |

Each valid transaction counts once even if several ECUs reply. Divide valid counts by 15 for requests/s or per-sensor Hz. Latency statistics cover valid requests, and max gap measures the longest interval between successive valid replies for that PID. Invalid replies count as failures. A request still in flight at the deadline can extend the wait but is excluded from rates. Timeouts end the run to avoid misaligned replies.

Benchmarks use their own fixed sequence regardless of profile. Use B04 as a starting point for dashboard planning. Actual rates with more sensors will vary. The latest finished summary shows its filename. Export the matching **-benchmark.csv** under **Saved recordings**. The stage column distinguishes probe, B03, B04, late replies (suffix -late) and ordinary live samples. Interrupted runs can leave partial CSV files. Do not interpret partial windows as completed runs.

## Record and export

1. Once discovery finds recognized PIDs, tap **Start live recording**. The app cycles through those PIDs and ATRV. Keep the screen open and stay parked. Run the engine only outdoors in a well-ventilated area.
2. Check RPM, MAP, coolant and both voltage sources where available. Check that zero speed differs from missing speed.
3. Tap **Stop and save**. Wait for the last request to finish. Select a timestamped session under **Saved recordings** and tap **Export CSV**. The file picker disconnects Bluetooth. Private recordings remain available after restart. Export important files before clearing app data or uninstalling.
4. Open the UTF-8 CSV with a reader supporting quoted multiline fields. Import command and source as text to preserve leading zeros. Rows include UTC response time, request and response milliseconds since boot, latency, command, source, signal, value, unit, quality and raw response. Multiple replies share a transaction timestamp and raw response. Unknown source numbers indicate reply order only. Failed readings have blank values.

See the [field checklist](EON_INTEGRATION.md#phase-1-field-checklist) and [roadmap](SRS.md#part-xii--implementation-plan).

[Vehicle knowledge and JSON import guide](VEHICLE_KNOWLEDGE.md)
