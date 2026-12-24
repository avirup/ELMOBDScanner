# Diagnostics interface and journeys

> **Detailed reference, still in use.** The [current documents](../../archive/README.md) win if they disagree with this one.

**30A design baseline.** Preserve Home and ordinary navigation. Opening Diagnostics displays stored context and available actions without transmitting commands.

| Destination | Contents | Current actions to retain or move |
|---|---|---|
| Vehicle diagnostics | Quick fault scan and new or resumed guided session | Fault scan, Before drive, Record drive, After drive and report |
| Vehicle capabilities | Identity, match quality, responder maps, observed support and last verified date | Discovery results, saved capabilities and scanner details. Explicit refresh only |
| ECU research | Discover blocks, inspect a block, design a test, review evidence and manage definitions | ECU research, manufacturer scans, targeted experiments, raw inspection, marked drives, Research review and Vehicle knowledge |
| Polling optimization | Pairing, previous benchmark, baseline comparison and safe fallback | Scanner tools timing tests and group verification. Link to the same result from other screens |
| Diagnostic history | Past sessions, partial results, comparisons and export | Filter existing Recordings by diagnostic links. Maintain a single copy of each file |

Offer **Continue investigation** only if a relevant unfinished investigation exists. Display vehicle match, last result and next missing evidence. For another vehicle, allow offline reading and require a match before running.

## Quick and guided journeys

Quick scan shows supported fault information by ECU with time, status and missing replies. It cannot advance the guided session. Provide a concise empty result only after successful reads.

| Guided step | Output and next action |
|---|---|
| Identify | Confirm current scanner, vehicle evidence, ECU and protocol. Show uncertainties |
| Verify capabilities | Reuse applicable evidence, display gaps and offer optional discovery |
| Before drive | Save stationary faults, readiness, freeze frames, supported operating and electrical values |
| Drive | Review the test plan while parked. Start explicit capture. Display only test text and Stop |
| After drive | Verify target, repeat comparable checks and distinguish missing evidence from changed results |
| Report | Show identity, new or disappeared codes, readiness changes, conditions, trip totals, coverage, interruptions and separate experimental findings. Link originals and export |

## Research journey

Discover → inspect responses and costs → select blocks and references → save experiment → collect labelled runs → review conflicts and missing conditions → approve or reject a versioned interpretation → compare eligible sources. Each stage can be revisited without repeating the full scan.

## Running and recovery states

Before Start show purpose, identity, required conditions, data retained, duration or stop rule, skipped items and why Start may be disabled. During acquisition show operation name, progress, current text results, errors, last reply, optional marker and Stop. Keep interaction minimal while moving. No live gauges or charts. Back must never silently abandon an active test. After completion distinguish saved, partial, failed and cancelled. Offer View results, Export or Retry when applicable.

## T01 walkthrough

Review of Alpha 29 source at 00af46c, unchanged in 273c8ee. These are the intended paths for the consolidated workspace. See [R9–R13](REQUIREMENTS.md#30a-design-decisions) for defaults, unavailable states and cancellation.

1. **First visit.** Open Diagnostics and inspect stored context. Choose Quick fault scan, review prerequisites and explicitly start while parked. Read results by ECU and open the saved scan. Starting or resuming the six guided steps above remains a separate choice. A quick scan between steps leaves the next step unchanged.
2. **Returning researcher.** Continue an unfinished investigation or open ECU research. Inspect the last run and missing evidence. Match the vehicle before starting another labelled run. Replay selected drives, review conflicts and choose Approve, Keep in Diagnostics or Reject for the interpretation. Approval preserves ordinary layouts.
3. **Saved fault scan without a connection.** Open Diagnostic history or Recordings → Diagnostics, select the scan, inspect its timestamp, summary, missing replies and available raw data, then export or go back. No scanner access is required. Explain how to connect for a fresh scan.

## Alpha 29 routing evidence

Source files are in the [application package](../../../app/src/main/java/com/avirup/elmobdscanner). Routes below describe what to retain when consolidating the UI.

| Existing entry | Destination and behaviour |
|---|---|
| Launcher.kt and DiagnosticWorkspace.kt overview | Vehicle diagnostics owns standalone scan, guided steps, start again, end sequence and report. Saved steps and last scan link to Diagnostic history. |
| Scanner tools | Vehicle capabilities owns recent raw replies, pairing details, discovery, explicit rediscovery and saved discovery export. Move timing tests to Polling optimization. |
| ECU research and Targeted experiments | ECU research owns block and reference selection, manufacturer surveys, engine and other module checks, comparison and full capture options, parked markers, research drives, research targets and experimental fuel review. Link both existing experiment entries to the same editor. |
| KnowledgePanel.kt and ResearchReview.kt | ECU research retains identity and confidence inspection, JSON preview, install, enable, disable and restore, versioned replay, local decisions and privacy-filtered ZIP preview, save or discard. |
| Polling optimization and Scanner tools | Polling optimization owns preview statistics, sampling benchmark, configurable polling tests, verification, optimization, longer groups and default restoration. All Last benchmark links share one result. Return to the invoking screen. |
| Launcher.kt review and History.kt | Diagnostic history uses the existing Diagnostics filter. Retain search, titles, notes, linked steps, raw previews, graphs, comparisons, individual and grouped exports, storage management and confirmed deletion. Keep one copy of each recording. |

DiagnosticWorkspace opens a confirmation before dispatch. AdapterLink.startSnapshot selects QUICK for standalone scans. The snapshot completion path updates guided progress only for BEFORE and AFTER. History reads local recording parts. Duplicate benchmark and experiment routes and fixed Back targets remain for 30G. In 30B, DiagnosticsController took over snapshot routing and OperationDispatcher gained typed denials. In 30C, drive preflight offers independent GPS, accelerometer and gyroscope switches. All reset to off for each drive. Verify zero browse-triggered commands and guided progress on the integrated build.
