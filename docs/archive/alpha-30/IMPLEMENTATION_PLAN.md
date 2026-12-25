# Alpha 30 implementation ledger

> **Detailed reference, still in use.** The [current documents](../../archive/README.md) win if they disagree with this one.

Baseline Alpha 29. **30A reviewed and 30B–30G and 30H1–30H4 implemented. 30I is next.** 30I–30K remain pending. 30H was [revised](#30h--vehicle-files-and-experiment-engine) to remove all vehicle-specific code. Follow [repository guidance](../../../AGENTS.md). Use [acceptance IDs](ACCEPTANCE_CRITERIA.md) below. Paths refer to the [Kotlin package](../../../app/src/main/java/com/avirup/elmobdscanner) unless indicated otherwise.

| Batch | Depends on | Scope and completion evidence | Status |
|---|---|---|---|
| 30A | Alpha 29 | [Journeys and T01 walkthrough](DIAGNOSTICS_UI.md#t01-walkthrough), [feature boundaries and defaults](REQUIREMENTS.md) | Complete · design only |
| 30B | A | Controller and admission at b0237ce. [T02 and T04 evidence](ACCEPTANCE_CRITERIA.md#30b-verification) | Implemented · device checks open |
| 30C | B | Independent execution and options at 1755b6c. [T03–T05 evidence](ACCEPTANCE_CRITERIA.md#30c-verification) | Implemented · device checks open |
| 30D | C | Research database foundation. T06 | Implemented, device checks open |
| 30E | D | Matching and safe shortlist. [T07](ACCEPTANCE_CRITERIA.md#30e-verification) | Implemented, device checks open |
| 30F | E | Response classification and ranking. [T08](ACCEPTANCE_CRITERIA.md#30f-verification) | Implemented, device checks open |
| 30G | B–F | Consolidated workspace and guided flow. [T01, T04 and T09](ACCEPTANCE_CRITERIA.md#30g-verification) | Implemented, device checks open |
| 30H1 | F, G | Vehicle file format 2, the Eon file and a Nexon petrol draft. [T12 and T17](ACCEPTANCE_CRITERIA.md#30h1-verification) | Implemented, device checks open |
| 30H1b | 30H1 | Finish the AdapterLink refactor, with no change in behaviour. [T02, T04, T05, T15, T16, T22](ACCEPTANCE_CRITERIA.md#30h1b-verification) | Implemented, device checks open |
| 30H2 | 30H1b | One test runner and block browser. [T03, T05, T10, T14, T18](ACCEPTANCE_CRITERIA.md#30h2-verification) | Implemented, device checks open |
| 30H3 | 30H2 | Remove vehicle knowledge and start clean. [T15, T19 and T20](ACCEPTANCE_CRITERIA.md#30h3-verification) | Implemented, device checks open |
| 30H4 | 30H1, 30H3 | Choose a vehicle on Home and warn about a mismatch. [T02, T07, T15, T21](ACCEPTANCE_CRITERIA.md#30h4-verification) | Implemented, device checks open |
| 30I | D, H | Persistent investigations and evidence. T06, T11, T13 | Pending |
| 30J | I | Definition updates and replay. T11–T13 | Pending |
| 30K | A–J | Integration, field validation and release decision. T01–T22 | Pending |

## 30A · Review before implementation

Reviewed Alpha 29 at 00af46c against 273c8ee. Mapped Launcher, DiagnosticWorkspace, History, KnowledgePanel and ResearchReview for first use, returning research and offline fault review. Recorded decisions 012–013 and R9–R13. Updated development status, decisions, roadmap and the Alpha 30 index, requirements, journeys, acceptance matrix and ledger. No application changes or pricing decisions. Repeat T01 in 30G and 30K and validate the parked discovery budget on hardware. The review established the scope for 30B.

## 30B · DiagnosticsController

Implemented in b0237ce. DiagnosticsController.kt owns diagnostic actions, selection, cycle restoration and updates, progress and saved results. OperationDispatcher.kt and CaptureOperation.kt share one reservation for capture and explicit rediscovery. AdapterLink.kt supplies current prerequisites, drains preview and starts admitted work. DiagnosticWorkspace.kt, Launcher.kt and LiveData.kt use the controller with existing layouts. Busy and unavailable starts now report reasons.

Both debug builds and focused JVM checks passed. See [verification limits](ACCEPTANCE_CRITERIA.md#30b-verification). Transport, scripts, session finalization, files and product decisions are unchanged. Hardware checks remain open.

## 30C · Independent diagnostic acquisition

Implemented in 1755b6c. CaptureOperation.kt, DiagnosticsController.kt, OperationDispatcher.kt and DiagnosticWorkspace.kt snapshot the drive mode, selected research and optional phone streams. AdapterLink.kt supplies vehicle capabilities and the existing lease. CaptureExecution.kt and CapturePipeline.kt separate ordinary recovery and diagnostic execution. DiagnosticDrive.kt, FullCapture.kt, EonComparison.kt and Research.kt separate the request schedules. Benchmark.kt accounts for periodic stationary checks.

Reviewed RecordingSession, RecordingWriter, PhoneRecorder and ScannerConnection. Their token, file, sensor and lease lifecycles remain shared. No schema or product decision changed. Both builds and [focused checks](ACCEPTANCE_CRITERIA.md#30c-verification) passed. Keep device checks open and continue with 30D.

## 30D · Local storage

First document actual keys and migration fixtures for CapabilityStore, SessionStore and knowledge and review storage. Then add [research records](RESEARCH_DATABASE.md), scoped indexes and restartable linking using the [migration gates](MIGRATION.md). Prove existing history, exports and rollback before new discovery writes. No binary conversion.

See the [inventory and T06 evidence](STORAGE_INVENTORY.md). Sessions v4 and capabilities v3 are additive. B2 and the persistence part of B1 are addressed. Keep discovery writes gated on device recovery, export and rollback checks.

## 30E · Vehicle matching

[Vehicle matching](VEHICLE_MATCHING.md) now consumes the existing discovery exchange. VehicleMatching.kt owns Pairing, target scope and the deterministic shortlist. PairingStore restores exact scanner performance after lease release. The existing Capabilities report explains exclusions and the research confirmation shows the runner’s block read limits. No new discovery writes. Keep T06 and T07 device checks open.

## 30F · Outcomes and ranking

Diagnostic captures classify wire transactions and retain attempts and latency. Parked comparisons record exclusions and missing coverage and run in the [displayed order](VEHICLE_MATCHING.md#30f-implementation). Ordinary adaptive scheduling is unchanged. T06 still gates new discovery writes.

## 30G · Consolidated UI

DiagnosticPages.kt replaces text routes with typed pages, a Back path and one TestSetup for each confirmed test. DiagnosticsController turns that setup into one operation and records how it ended. [Each old entry has one new location](DIAGNOSTICS_UI.md#30g-implementation). ScanReport.kt compares saved scans for each ECU and keeps missing replies apart from cleared codes. Diagnostic history includes diagnostic drives, which also stay under Drives. Home, Dashboard, Live data and Recordings keep their designs.

Two faults that would have made the new report wrong are fixed here. A second ECU no longer discards readiness and warning light replies in a fault scan. Partial tests now repair their own CSV files.

## 30H · Vehicle files and experiment engine

Revised on 24 December 2026. The app must hold nothing specific to one vehicle, and older data does not need to be kept ([decisions 022 to 032](../../TECHNICAL_DECISIONS.md#decisions-made-on-24-december-2026)). Read [vehicle files](VEHICLE_FILES.md) first. The format must suit any car, not only the Eon. The five steps are separate deliveries. Each one builds, works and is pushed before the next begins.

### 30H1 · Vehicle file format

1. Keep generic pairing as the first step for every car, with the vehicle file as an [optional second step](VEHICLE_FILES.md#from-pairing-to-extra-readings). The [matching levels](VEHICLE_FILES.md#matching-a-car) and [request limits](VEHICLE_FILES.md#what-a-file-may-ask-the-app-to-send) are approved, and AGENTS.md allows them.
2. Build the format 2 parser, checks, storage, matching and import screen. Nothing sends a request from a file yet.
3. Keep the parser and checks free of Android code, and provide them as a small desktop checker as well.
4. Write the [first two files](VEHICLE_FILES.md#first-two-files): the complete Eon file from the code tables and a Nexon petrol draft. Compare both decoders on the same Eon replies. Finishing the Nexon file needs a real car and does not hold up this step.
5. Copy every file in `vehicles` into the app when it is built, after checking it. Add the short list used for searching. See [files that come with the app](VEHICLE_SELECTION.md#files-that-come-with-the-app).
6. Write four made-up cars: another CAN address, 29-bit CAN, an older protocol and an electric car. If one needs a change to the format, make it now.

The built-in Eon tables stay in use during this step. Checks: T12, T17.

**Implemented on 24 December 2026.**

| Part | Where |
|---|---|
| Parser, checks, decoder, matching, update rules and desktop checker, with no Android code | [`vehicle-files`](../../../vehicle-files/src/main/kotlin/com/avirup/elmobdscanner/vehicles) |
| Eon file and Nexon draft | [`vehicles`](../../../vehicles) |
| Four made-up cars, not packed in the app | [`vehicle-files/examples`](../../../vehicle-files/examples) |
| Check, copy and search list at build time | `bundleVehicles` in [`app/build.gradle.kts`](../../../app/build.gradle.kts) |
| Imported files, in their own `vehicle-files.db` | [`VehicleFileStore.kt`](../../../app/src/main/java/com/avirup/elmobdscanner/VehicleFileStore.kt) |
| Diagnostics → ECU research → Vehicle files | [`VehicleFilesPanel.kt`](../../../app/src/main/java/com/avirup/elmobdscanner/VehicleFilesPanel.kt) |

Left for later batches:

- **30H2, now done:** the driver's choice between files, the parked check for a confirmed match, and every request. Cars with an older protocol can also be matched.
- **30H3, now done:** remove format 1 and its Vehicle knowledge page.
- **30H4, now done:** the vehicle list on Home, and the source and licence list in Settings.

### 30H1b · Finish the AdapterLink refactor

`AdapterLink.kt` went from 1,707 lines at Alpha 26 to 841 at 30G. Recordings, scanner access, admission, recording sessions and vehicle matching have already moved out. Move the remaining four parts now, because 30H2 to 30H4 all change this file. This step changes structure only. The app must behave exactly as before.

One commit for each part, in this order. Class names are proposals.

| Order | Part | What moves | New owner |
|---|---|---|---|
| 1 | Discovery and the connected vehicle | `scan()`, the match, supported readings, evidence, exclusions, polling restore, saved report and capability report | `DiscoveryController` |
| 2 | Live preview and engine check | `pollOnce()`, `resetPreview()`, the heartbeat, preview statistics, `updateEngine()` and the automatic start trigger | `LivePreview` |
| 3 | Starting and finishing a recording | `beginCapture()`, `completeCapture()`, `cancelCapture()` and the recording options | `CaptureController` |
| 4 | Connecting and reconnecting | `connect()`, `select()`, `recover()`, `linkFailed()`, `dropTransport()`, `disconnect()` and Bluetooth state | `ConnectionController` |

`AdapterLink` stays as the single entry point for screens and the recording service. It passes calls on and exposes state. It holds no thread, scanner request or schedule.

**Rules**

- Each value has one owner that changes it, on the main thread. Bluetooth, database and file work stay off it.
- Keep every check that ignores late replies from an old connection. Keep one scanner owner and one outstanding request.
- Keep the timings: the 60-second reconnect window and its delays, the request timeouts, and the three-second limit when stopping.
- Move the remaining Eon code unchanged. 30H3 deletes it.
- Do not fix B1, B7 or B10 here. Do not merge the two polling schedules or show readings during discovery. Those change behaviour and stay in their own batches.

**Checks: T02, T04, T05, T15, T16, T22.** Record the simulated adapter's requests before the first commit and compare after each one. Build both variants each time. Reconnection also needs a real drive before 30H3 starts. If a part fails, revert only its commit.

### 30H2 · One test runner

1. Build one runner that takes a [frozen test plan](EXPERIMENT_ENGINE.md) made from the matched file and the driver's choices.
2. Provide the modes once, compare, markers and drive. Include reference selection, timing summaries, skip reasons, stop rules and safe fallback.
3. Show the block browser with details, earlier replies and references. Move every research screen from 30G to the new runner.
4. Check that the requests sent match the plan. Run the four made-up cars and the Eon file through every mode. Include the confirmed path for a car without a calibration.

No typed commands. No automatic use of a faster source. Checks: T03, T05, T10, T14, T18.

**Built in this batch**

| Part | Where |
|---|---|
| Fixed plan, app limits and skip reasons | [`VehicleTestPlan.kt`](../../../app/src/main/java/com/avirup/elmobdscanner/VehicleTestPlan.kt) |
| The runner, with all four modes and the parked check | [`VehicleTestRunner.kt`](../../../app/src/main/java/com/avirup/elmobdscanner/VehicleTestRunner.kt) |
| Addresses and message framing for each protocol | [`EcuMessages.kt`](../../../app/src/main/java/com/avirup/elmobdscanner/EcuMessages.kt) |
| Reply checks and the block and pair tables | [`BlockReplies.kt`](../../../app/src/main/java/com/avirup/elmobdscanner/BlockReplies.kt) |
| File choice, passed checks and earlier replies, in `vehicle-files.db` v2 | [`VehicleTests.kt`](../../../app/src/main/java/com/avirup/elmobdscanner/VehicleTests.kt) |
| Block browser and tests for the connected car | [`VehicleTestPages.kt`](../../../app/src/main/java/com/avirup/elmobdscanner/VehicleTestPages.kt) |

**How the limits work**

| Situation | What the app does |
|---|---|
| Any command outside the confirmed plan | The runner refuses to send it |
| Read once | One pass, up to 30 reads or 60 seconds, no retries |
| Compare and Record with markers | Up to 10 minutes. A block is dropped after three failures in a row, or at once if the ECU does not support it |
| Drive | Standard readings first. After one pass over the blocks, at most one request in three and about a third of the time |
| The fresh check does not match | A parked test does not start. A drive keeps recording standard readings only, and says why |
| The car moves or its speed is missing | A parked test stops and keeps what it has |
| The scanner disconnects | The test or drive ends, keeps its data and does not restart |
| A standard reading is more than one second from the block | The pair is counted but not used |

**Not covered**

- Extended addresses, J1850 (protocols 1 and 2) and separate modules on ISO 9141 (protocol 3). Blocks there are skipped with a reason. On KWP (protocols 4 and 5) only the main ECU can be read.
- The earlier Eon tests stayed only for comparison. 30H3 deleted them, along with the Eon timing options in Polling tests. Commit `fc2e16e` still has them.
- The marker buttons have fixed labels. A custom marker covers everything else.

### 30H3 · Remove vehicle knowledge and start clean

1. Delete the old runners and tables listed in [vehicle files](VEHICLE_FILES.md#where-each-piece-of-code-goes). Remove format 1.
2. Move engine size, cylinders and fuel values to the vehicle profile. They start empty. Fuel estimates stay off until they are entered. This closes B6 and B9.
3. Use neutral names for files, screens and code. Recordings start with `Trip`, `Test` or `Phone`.
4. Start new databases and a new recordings folder. Give every new record a local profile ID, ready for 30H4. Do not include any reader for the old ones.
5. On first start, say that older recordings and research cannot be opened. Offer to save the old files as one ZIP or delete them. Delete nothing until the driver chooses.
6. Keep settings, dashboard layouts, the vehicle profile, fuel log and service records, because their format does not change. Drop dashboard items that no longer exist.
7. Run the search in [Done when](VEHICLE_FILES.md#done-when) and explain every remaining line.

The change in step 4 replaces the preservation rule in AGENTS.md for this one release. Restore it afterwards for data in the new format. Checks: T15, T19, T20.

**Built in this batch**

| Part | Where |
|---|---|
| Notice at first start, one ZIP, deletion, and the same choices under Recordings → Manage | [`OldFiles.kt`](../../../app/src/main/java/com/avirup/elmobdscanner/OldFiles.kt), [`OldFilesNotice.kt`](../../../app/src/main/java/com/avirup/elmobdscanner/OldFilesNotice.kt) |
| Engine details in the vehicle profile, and one air-based fuel estimate | [`Vehicle.kt`](../../../app/src/main/java/com/avirup/elmobdscanner/Vehicle.kt), [`FuelModels.kt`](../../../app/src/main/java/com/avirup/elmobdscanner/FuelModels.kt) |
| Surveys of standard readings, emissions and identification for any car | [`StandardSurvey.kt`](../../../app/src/main/java/com/avirup/elmobdscanner/StandardSurvey.kt) |
| Shared decoder for older-style records | [`OlderRecords.kt`](../../../app/src/main/java/com/avirup/elmobdscanner/OlderRecords.kt) |
| Block timing from the matched file | [`PollingLab.kt`](../../../app/src/main/java/com/avirup/elmobdscanner/PollingLab.kt) |
| New storage: `recordings/`, `reports/`, `recordings.db`, `readings.db` | [`RecordingRepository.kt`](../../../app/src/main/java/com/avirup/elmobdscanner/RecordingRepository.kt), [`SessionStore.kt`](../../../app/src/main/java/com/avirup/elmobdscanner/SessionStore.kt), [`CapabilityStore.kt`](../../../app/src/main/java/com/avirup/elmobdscanner/CapabilityStore.kt) |

Eleven source files were deleted: `Hyundai`, `HyundaiFields`, `ModuleFields`, `EonComparison`, `FullCapture`, `Research`, `ResearchRanking`, `Legacy`, `VehicleKnowledge`, `KnowledgePanel` and `KnowledgeStore`.

**The search leaves one line**

| Line | Why it stays |
|---|---|
| `Discovery.kt:31`, the range `0x7E8..0x7EF` | The reply addresses that the OBD standard gives to every car with 11-bit CAN |

**What the driver will notice**

- Saved polling settings are not carried over. Run **Optimize polling** once for each car and scanner.
- Fuel estimates stay off until engine size, cylinders, air-fuel ratio and fuel density are entered on the Vehicle screen. A matching vehicle file can suggest values, and nothing is used until it is saved.
- Imported vehicle files, chosen files and passed checks stay, because `vehicle-files.db` keeps its format. Earlier block replies from old recordings go when the old files are deleted.
- **Approval is not available yet.** The app compares vehicle-file readings with standard ones and shows the differences. Format 2 has no agreed tolerance or driving conditions, so nothing can pass. This needs a [decision](../../TECHNICAL_DECISIONS.md#details-still-to-be-settled).

The preservation rule applies again from this batch on, to everything in the new storage.

### 30H4 · Choose a vehicle on Home

Follow [choosing a vehicle](VEHICLE_SELECTION.md). This brings the several-cars work forward from Alpha 32.

1. Split the present vehicle profile into a global vehicle file and a local profile that points to it. Allow several local profiles.
2. Add the dropdown to the vehicle name on Home. It is one searchable list of all vehicle files, with the driver's own first. Picking one uses it at once.
3. Let the driver add the vehicle number and other details on the Vehicle screen.
4. Remember the real car's identity in the local profile. Move identity out of the Diagnostics switch so both builds have it (B10).
5. Compare every connection with the chosen vehicle, and show the mismatch warning.
6. Save trips as unassigned while a mismatch is open, and allow them to be assigned later.

No new requests to the car. No warning over the screen while moving. Checks: T02, T07, T15, T21.

**Built in this batch**

| Part | Where |
|---|---|
| Local profiles, the chosen vehicle and the question about the connected car | [`Garages.kt`](../../../app/src/main/java/com/avirup/elmobdscanner/Garages.kt), [`Vehicle.kt`](../../../app/src/main/java/com/avirup/elmobdscanner/Vehicle.kt) |
| What a profile remembers about the real car, and the mismatch table | [`CarCheck.kt`](../../../app/src/main/java/com/avirup/elmobdscanner/CarCheck.kt) |
| Vehicle list, warning and **Not confirmed** mark | [`VehiclePicker.kt`](../../../app/src/main/java/com/avirup/elmobdscanner/VehiclePicker.kt), [`Launcher.kt`](../../../app/src/main/java/com/avirup/elmobdscanner/Launcher.kt) |
| Identity in both builds, and handling a mismatched car as unknown | [`DiscoveryController.kt`](../../../app/src/main/java/com/avirup/elmobdscanner/DiscoveryController.kt), [`PairingStore.kt`](../../../app/src/main/java/com/avirup/elmobdscanner/PairingStore.kt) |
| Unassigned recordings and **Which vehicle was this?** | [`History.kt`](../../../app/src/main/java/com/avirup/elmobdscanner/History.kt), [`SessionStore.kt`](../../../app/src/main/java/com/avirup/elmobdscanner/SessionStore.kt) |
| Vehicle file sources and licences in Settings | [`VehicleFilesPanel.kt`](../../../app/src/main/java/com/avirup/elmobdscanner/VehicleFilesPanel.kt) |

**How the open points were settled**

| Point | What was built |
|---|---|
| Details already on the phone | They become the first local profile, unchanged. The app asks once which vehicle they belong to. **Not in the list** makes it an Other vehicle, which can be changed later on the Vehicle screen |
| A match the app can only partly confirm | It asks once. This is not treated as a mismatch, so trips go to the chosen vehicle. Tests from a vehicle file wait for the answer |
| Decide later | Lasts until the app closes, for that car and that choice |
| The question over the screen | Only with no trip running or waiting, and speed read as zero within the last 4 seconds. The same question is always on the Vehicle screen, where it cannot be answered while moving |
| Gear ratios | They belong to the local profile. Ratios saved earlier are found by registration or by the remembered car, and the old entry stays |
| Recordings | The list shows the chosen vehicle's recordings and every unassigned one. **All vehicles** appears once another car has some. Giving a recording to a car writes one extra column and leaves its files alone |
| Files chosen in 30H2 | Still used when no vehicle is chosen on Home. New choices are made on Home |

**One extra reading.** No new kind of request was added. While a question is open on Home, the app also reads speed (`010D`), a standard request it already uses, about once a second. Without it the app could not know that the car is parked. It stops once the driver answers or chooses **Decide later**.

**The build without Diagnostics** now reads the VIN and calibration when it connects, like the normal build. It needs both to remember a car and to reconnect safely (B10).

## 30I · Investigation history

Link recordings, guided sessions, research review and replay through stable investigation and run IDs. Resume an unfinished investigation without rescanning. Show missing conditions and conflicting evidence. Check deduplication, deletion, partial files and filtered export. Keep original files authoritative. Limit the growth of request history (B15). Only the new storage from 30H3 needs support.

## 30J · Versioned updates

30H1 delivers import, checks, version history and restore. This batch adds the full comparison between two versions, renewed approval after a changed meaning, suspension, and replay of saved recordings with a chosen version. Follow the [update rules](DEFINITION_UPDATES.md). Format 1 is not supported. No network work belongs to this batch. The [online catalogue](VEHICLE_CATALOGUE.md) is deferred and has no batch. Checks: T11 to T13.

## 30K · Stabilization

Review all retained paths and the disabled build. Exercise the clean start, cancellations, exports, ordinary regression and device trials, with the Eon file and with no file. Record evidence and explicit gaps in [status](../../BUGS_AND_REFACTORS.md). Verify app identity, signing continuity and version before release. Defer release if evidence or data safety remains insufficient.

## Handoff after each batch

Update the ledger with status and source revision where available. Record changed paths, checks run and actual outcomes, pending hardware checks, owner decisions and next safe action. Distinguish implemented from verified. A build alone cannot establish ECU behaviour.
