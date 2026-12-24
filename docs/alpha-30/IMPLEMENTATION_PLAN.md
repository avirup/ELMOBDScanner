# Alpha 30 implementation ledger

Baseline Alpha 29. **30A reviewed and 30B implemented. 30C is next.** Batches 30C–30K remain pending. Follow [repository guidance](../../AGENTS.md). Use [acceptance IDs](ACCEPTANCE_CRITERIA.md) below. Paths refer to the [Kotlin package](../../app/src/main/java/com/avirup/elmobdscanner) unless indicated otherwise.

| Batch | Depends on | Scope and completion evidence | Status |
|---|---|---|---|
| 30A | Alpha 29 | [Journeys and T01 walkthrough](DIAGNOSTICS_UI.md#t01-walkthrough), [feature boundaries and defaults](REQUIREMENTS.md) | Complete · design only |
| 30B | A | Controller and admission at b0237ce. [T02 and T04 evidence](ACCEPTANCE_CRITERIA.md#30b-verification) | Implemented · device checks open |
| 30C | B | Independent execution and options. T03–T05 | Pending |
| 30D | C | Research database foundation. T06 | Pending |
| 30E | D | Matching and safe shortlist. T07 | Pending |
| 30F | E | Response classification and ranking. T08 | Pending |
| 30G | B–F | Consolidated workspace and guided flow. T01, T04, T09 | Pending |
| 30H | F, G | Block browser and configurable experiments. T03, T05, T10, T14 | Pending |
| 30I | D, H | Persistent investigations and evidence. T06, T11, T13 | Pending |
| 30J | I | Definition updates and replay compatibility. T11–T13 | Pending |
| 30K | A–J | Integration, field validation and release decision. T01–T16 | Pending |

## 30A · Review before implementation

Reviewed Alpha 29 at 00af46c against 273c8ee. Mapped Launcher, DiagnosticWorkspace, History, KnowledgePanel and ResearchReview for first use, returning research and offline fault review. Recorded decisions 012–013 and R9–R13. Updated development status, decisions, roadmap and the Alpha 30 index, requirements, journeys, acceptance matrix and ledger. No application changes or pricing decisions. Repeat T01 in 30G and 30K and validate the parked discovery budget on hardware. The review established the scope for 30B.

## 30B · DiagnosticsController

Implemented in b0237ce. DiagnosticsController.kt owns diagnostic actions, selection, cycle restoration and updates, progress and saved results. OperationDispatcher.kt and CaptureOperation.kt share one reservation for capture and explicit rediscovery. AdapterLink.kt supplies current prerequisites, drains preview and starts admitted work. DiagnosticWorkspace.kt, Launcher.kt and LiveData.kt use the controller with existing layouts. Busy and unavailable starts now report reasons.

Both debug builds and focused JVM checks passed. See [verification limits](ACCEPTANCE_CRITERIA.md#30b-verification). Transport, scripts, session finalization, files and product decisions are unchanged. Continue with 30C. Keep hardware checks open.

## 30C · Independent diagnostic acquisition

Inventory CaptureExecution, CapturePipeline, RecordingSession, RecordingWriter, PhoneRecorder and ScannerConnection. First freeze per-operation options and separate ordinary preferences. Then isolate guided, comparison and full-drive execution from normal scheduling. Share storage and transport utilities. Verify [handoff and cleanup](ARCHITECTURE.md) for failure, late completion and repeated stop before changing the UI.

## 30D · Local storage

First document actual keys and migration fixtures for CapabilityStore, SessionStore and knowledge and review storage. Then add [research records](RESEARCH_DATABASE.md), scoped indexes and restartable linking using the [migration gates](MIGRATION.md). Prove existing history, exports and rollback before new discovery writes. No binary conversion.

## 30E · Vehicle matching

Inspect Pairing in Adaptive.kt, Discovery, CapabilityStore and VehicleKnowledge. Resolve target scopes and applicability reasons. Generate a deterministic shortlist from supported references and reviewed templates. Preserve provisional matches and separate adapter performance. Apply [matching rules](VEHICLE_MATCHING.md) without adding automatic startup requests.

## 30F · Outcomes and ranking

Map ScannerExchange and existing survey responses to explicit outcomes. Persist attempts, costs, exclusions and missing coverage. Rank eligible candidates by goal and evidence. Verify zero, negative replies, blank pages, timeouts and conflicting responders. Do not change ordinary adaptive scheduling.

## 30G · Consolidated UI

Replace string-based navigation in DiagnosticWorkspace with stable destinations. Move existing actions before removing duplicates. Connect controller state, diagnostic history filters and offline views. Complete guided comparisons and the text-only running screen. Verify the basic scan and all exit paths against 30A. Preserve ordinary Home and dashboard designs.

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
