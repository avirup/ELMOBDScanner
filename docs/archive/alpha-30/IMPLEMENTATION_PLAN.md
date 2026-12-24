# Alpha 30 implementation ledger

> **Detailed reference, still in use.** The [current documents](../../archive/README.md) win if they disagree with this one.

Baseline Alpha 29. **30A reviewed and 30B–30G implemented. 30H is next.** Batches 30H–30K remain pending. Follow [repository guidance](../../../AGENTS.md). Use [acceptance IDs](ACCEPTANCE_CRITERIA.md) below. Paths refer to the [Kotlin package](../../../app/src/main/java/com/avirup/elmobdscanner) unless indicated otherwise.

| Batch | Depends on | Scope and completion evidence | Status |
|---|---|---|---|
| 30A | Alpha 29 | [Journeys and T01 walkthrough](DIAGNOSTICS_UI.md#t01-walkthrough), [feature boundaries and defaults](REQUIREMENTS.md) | Complete · design only |
| 30B | A | Controller and admission at b0237ce. [T02 and T04 evidence](ACCEPTANCE_CRITERIA.md#30b-verification) | Implemented · device checks open |
| 30C | B | Independent execution and options at 1755b6c. [T03–T05 evidence](ACCEPTANCE_CRITERIA.md#30c-verification) | Implemented · device checks open |
| 30D | C | Research database foundation. T06 | Implemented, device checks open |
| 30E | D | Matching and safe shortlist. [T07](ACCEPTANCE_CRITERIA.md#30e-verification) | Implemented, device checks open |
| 30F | E | Response classification and ranking. [T08](ACCEPTANCE_CRITERIA.md#30f-verification) | Implemented, device checks open |
| 30G | B–F | Consolidated workspace and guided flow. [T01, T04 and T09](ACCEPTANCE_CRITERIA.md#30g-verification) | Implemented, device checks open |
| 30H | F, G | Block browser and configurable experiments. T03, T05, T10, T14 | Pending |
| 30I | D, H | Persistent investigations and evidence. T06, T11, T13 | Pending |
| 30J | I | Definition updates and replay compatibility. T11–T13 | Pending |
| 30K | A–J | Integration, field validation and release decision. T01–T16 | Pending |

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

## 30H · Experiment engine

Expose candidate detail, response history and reference selection. Adapt existing manufacturer runners, EonComparison and benchmarks to [frozen test plans](EXPERIMENT_ENGINE.md). Add bounded modes, timing summaries, explicit skips, markers and safe fallback. Verify actual requests match plan. No arbitrary command input or automatic installation of a faster source.

## 30I · Investigation history

Link RecordingRepository, DiagnosticCycle, ResearchReview and RideReplay through stable investigation and run IDs. Resume an unfinished investigation without rescanning. Show missing conditions and conflicting evidence. Check deduplication, deletion, partial files and filtered export. Keep original files authoritative.

## 30J · Versioned updates

Audit VehicleKnowledge, KnowledgePanel, package persistence, local reviews and replay against [update rules](DEFINITION_UPDATES.md). Preserve decoder 1 compatibility. Validate staging, review diffs, activation, suspension and rollback. Keep approved versions and unknown data traceable. Defer network distribution.

## 30K · Stabilization

Review all retained paths and the disabled build. Exercise migration, cancellations, exports, ordinary regression and device trials. Record evidence and explicit gaps in [status](../DEVELOPMENT_STATUS.md). Verify app identity, signing continuity and version before release. Defer release if evidence or data safety remains insufficient.

## Handoff after each batch

Update the ledger with status and source revision where available. Record changed paths, checks run and actual outcomes, pending hardware checks, owner decisions and next safe action. Distinguish implemented from verified. A build alone cannot establish ECU behaviour.
