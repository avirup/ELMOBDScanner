# Alpha 30 implementation ledger

> **Detailed reference, still in use.** The [current documents](../../archive/README.md) win if they disagree with this one.

Baseline Alpha 29. **30A reviewed and 30B–30G implemented. 30H1 is next.** Batches 30H–30K remain pending. 30H was [revised](#30h--vehicle-files-and-experiment-engine) to remove all vehicle-specific code. Follow [repository guidance](../../../AGENTS.md). Use [acceptance IDs](ACCEPTANCE_CRITERIA.md) below. Paths refer to the [Kotlin package](../../../app/src/main/java/com/avirup/elmobdscanner) unless indicated otherwise.

| Batch | Depends on | Scope and completion evidence | Status |
|---|---|---|---|
| 30A | Alpha 29 | [Journeys and T01 walkthrough](DIAGNOSTICS_UI.md#t01-walkthrough), [feature boundaries and defaults](REQUIREMENTS.md) | Complete · design only |
| 30B | A | Controller and admission at b0237ce. [T02 and T04 evidence](ACCEPTANCE_CRITERIA.md#30b-verification) | Implemented · device checks open |
| 30C | B | Independent execution and options at 1755b6c. [T03–T05 evidence](ACCEPTANCE_CRITERIA.md#30c-verification) | Implemented · device checks open |
| 30D | C | Research database foundation. T06 | Implemented, device checks open |
| 30E | D | Matching and safe shortlist. [T07](ACCEPTANCE_CRITERIA.md#30e-verification) | Implemented, device checks open |
| 30F | E | Response classification and ranking. [T08](ACCEPTANCE_CRITERIA.md#30f-verification) | Implemented, device checks open |
| 30G | B–F | Consolidated workspace and guided flow. [T01, T04 and T09](ACCEPTANCE_CRITERIA.md#30g-verification) | Implemented, device checks open |
| 30H1 | F, G | Vehicle file format 2 and the Eon file. T12, T17 | Pending · request limits to be agreed first |
| 30H2 | 30H1 | One test runner and block browser. T03, T05, T10, T14, T18 | Pending |
| 30H3 | 30H2 | Remove vehicle knowledge and start clean. T15, T19, T20 | Pending |
| 30I | D, H | Persistent investigations and evidence. T06, T11, T13 | Pending |
| 30J | I | Definition updates, replay and online catalogue. T11–T13, T21 | Pending |
| 30K | A–J | Integration, field validation and release decision. T01–T21 | Pending |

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

Revised on 24 December 2026. The app must hold nothing specific to one vehicle, and older data does not need to be kept ([decisions 022 to 025](../../TECHNICAL_DECISIONS.md#decisions-made-on-24-december-2026)). Read [vehicle files](VEHICLE_FILES.md) first. The format must suit any car, not only the Eon. The three steps are separate deliveries. Each one builds, works and is pushed before the next begins.

### 30H1 · Vehicle file format

1. Confirm the [matching levels](VEHICLE_FILES.md#matching-a-car) and [request limits](VEHICLE_FILES.md#what-a-file-may-ask-the-app-to-send) with the owner. Then change AGENTS.md so that vehicle files may list read requests within the app's fixed limits. Until that change, the old rule applies.
2. Build the format 2 parser, checks, storage, matching and import screen. Nothing sends a request from a file yet.
3. Keep the parser and checks free of Android code, and provide them as a small desktop checker as well.
4. Write the Eon file from the code tables in the [catalogue layout](VEHICLE_CATALOGUE.md#layout). Compare both decoders on the same sample replies.
5. Write four made-up cars: another CAN address, 29-bit CAN, an older protocol and an electric car. If one needs a change to the format, make it now.

The built-in Eon tables stay in use during this step. Checks: T12, T17.

### 30H2 · One test runner

1. Build one runner that takes a [frozen test plan](EXPERIMENT_ENGINE.md) made from the matched file and the driver's choices.
2. Provide the modes once, compare, markers and drive. Include reference selection, timing summaries, skip reasons, stop rules and safe fallback.
3. Show the block browser with details, earlier replies and references. Move every research screen from 30G to the new runner.
4. Check that the requests sent match the plan. Run the four made-up cars and the Eon file through every mode. Include the confirmed path for a car without a calibration.

No typed commands. No automatic use of a faster source. Checks: T03, T05, T10, T14, T18.

### 30H3 · Remove vehicle knowledge and start clean

1. Delete the old runners and tables listed in [vehicle files](VEHICLE_FILES.md#where-each-piece-of-code-goes). Remove format 1.
2. Move engine size, cylinders and fuel values to the vehicle profile. They start empty. Fuel estimates stay off until they are entered. This closes B6 and B9.
3. Use neutral names for files, screens and code. Recordings start with `Trip`, `Test` or `Phone`.
4. Start new databases and a new recordings folder. Do not include any reader for the old ones.
5. On first start, say that older recordings and research cannot be opened. Offer to save the old files as one ZIP or delete them. Delete nothing until the driver chooses.
6. Keep settings, dashboard layouts, the vehicle profile, fuel log and service records, because their format does not change. Drop dashboard items that no longer exist.
7. Run the search in [Done when](VEHICLE_FILES.md#done-when) and explain every remaining line.

The change in step 4 replaces the preservation rule in AGENTS.md for this one release. Restore it afterwards for data in the new format. Checks: T15, T19, T20.

## 30I · Investigation history

Link recordings, guided sessions, research review and replay through stable investigation and run IDs. Resume an unfinished investigation without rescanning. Show missing conditions and conflicting evidence. Check deduplication, deletion, partial files and filtered export. Keep original files authoritative. Limit the growth of request history (B15). Only the new storage from 30H3 needs support.

## 30J · Versioned updates and online catalogue

30H1 delivers import, checks, version history and restore. This batch adds the full comparison between two versions, renewed approval after a changed meaning, suspension, and replay of saved recordings with a chosen version. Follow the [update rules](DEFINITION_UPDATES.md). Format 1 is not supported.

Then add stage 2 of the [online catalogue](VEHICLE_CATALOGUE.md): find and download a file from the app. Before starting, the owner chooses the hosting, creates the signing key and agrees to the internet permission. If any of these is open, deliver the first part alone. Browser download and import already work from 30H1. Checks: T11 to T13, T21.

## 30K · Stabilization

Review all retained paths and the disabled build. Exercise the clean start, cancellations, exports, ordinary regression and device trials, with the Eon file and with no file. Record evidence and explicit gaps in [status](../../BUGS_AND_REFACTORS.md). Verify app identity, signing continuity and version before release. Defer release if evidence or data safety remains insufficient.

## Handoff after each batch

Update the ledger with status and source revision where available. Record changed paths, checks run and actual outcomes, pending hardware checks, owner decisions and next safe action. Distinguish implemented from verified. A build alone cannot establish ECU behaviour.
