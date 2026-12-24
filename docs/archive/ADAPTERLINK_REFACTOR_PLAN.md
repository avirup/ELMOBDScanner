# Refactoring AdapterLink for progressive discovery and shared polling

> **Archived.** Kept for history. Start with the [current documents](README.md).
>
> **Where this stands:** steps 1 to 3 are done, except for starting and finishing a recording. The rest of the structural work is planned as [30H1b](alpha-30/IMPLEMENTATION_PLAN.md#30h1b--finish-the-adapterlink-refactor). The behaviour changes in steps 4 to 6 stay in Alpha 31 to 34.

**Implementation sequence · Original baseline `9987d3c` · Updated through Alpha 29**

Alpha 27 extracted completed recording management. Alpha 28 centralized scanner access. Alpha 29 separates operation admission, active recording, file writing and response processing. The [backend report](BACKEND_ARCHITECTURE_AND_DIAGNOSTICS.md) defines the exclusive Diagnostics boundary.

[Revision 5 of the connection and display requirements](CONNECTION_AND_LIVE_DATA_REQUIREMENTS.md) governs everyday behaviour. This plan describes how to reach it from the Alpha 26 code. The [project context](PROJECT_CONTEXT.md), [Phase 4F plan](PHASE_4F_IMPLEMENTATION_PLAN.md) and [vehicle knowledge format](VEHICLE_KNOWLEDGE.md) explain the recording and research workflows to preserve. Component names below are proposals.

## Why the order changes

Keep the first extraction small. Move completed recording operations out of [AdapterLink.kt](../../app/src/main/java/com/avirup/elmobdscanner/AdapterLink.kt), then establish one owner for commands and one path for processing replies. Split recording responsibilities **before** enabling progressive discovery. Finish the scheduling policy and screen changes once they can use that shared path.

At the baseline, `scan()` publishes results at the end. `pollOnce()` returns while scanning or recording, and `record()` refuses to start during a scan. Starting a trip stops the preview heartbeat. Preview, `recordTrip()` in `EonComparison.kt` and `fullTrip()` in `FullCapture.kt` construct their own schedules and take turns using the connection. Moving only the preview code would preserve those handoffs. Revision 5 requires the driver to be able to tap Record as soon as a usable map arrives, even if a VIN or another PID range is still pending.

## Ownership after the refactor

| Owner | Responsibilities | Existing code to reuse |
|---|---|---|
| `AdapterLink` | Application entry point for UI actions, observable state and service callbacks. Delegate work and expose current results. | `ScannerApp.link`, Compose properties and existing public methods |
| `RecordingRepository` | Locate, read, analyse, export and remove completed recordings and related files. Coordinate index updates and interrupted file repair. | `RecordingFiles.kt`, `RecordingIndex.kt`, `SessionStore`, `recoverRecording()` |
| `ScannerConnection` | Bluetooth selection, socket lifetime, single reader, command exchange, timeout cancellation and transport recovery. | SPP reader, `PromptSlot`, existing socket close logic |
| Discovery and capability management | Produce the next identification or map request, consume replies by ECU, report readiness, match saved identities and load plans. | `Discovery.kt`, `Pairing`, `CapabilityStore`, `TuneSession` |
| `PollingCoordinator` | Choose the next command, serialize access, merge demand, maintain deadlines and apply verified settings. | `Adaptive.kt`, `TunedSchedule`, `PollMemory`, acquisition statistics |
| Measurement processing | Decode each reply once, apply source eligibility, resolve calculations, publish samples and retain history. | `MeasurementCatalogue.kt`, `Definitions.kt`, `Telemetry.kt`, `DerivedStream`, `LiveWindow` |
| `RecordingSession` | Own the session ID, clock, accepted samples, writers, markers, phone sensors, service lifetime, gaps and finalization. | `RecordingService`, `CaptureClock`, `PhoneRecorder`, `TripGuard`, `SessionCsv` |
| Diagnostic operations | Specify requested commands, decoding rules, experiment conditions, evidence and reports. | Existing scans, optimizer, full capture, guided drive, knowledge review and replay |

Keep these as Kotlin responsibilities in the existing application. Introduce a class only where it owns a distinct lifecycle or decision. Keep Android UI state updates on the main thread and blocking Bluetooth, database and file work off it. Each state value has one writer. Expose delegated values through the current facade while migrating callers.

## Implementation sequence

Each step can span several commits. Commit mechanical moves separately from changes in behaviour. The first three steps establish the structure needed by the previously planned application batches.

### 1. Extract completed recording operations

Start with `analyse()`, `readReport()`, `exportParts()` and `export()` near lines 1534–1606. Move file selection and I/O first. Keep observable progress and callbacks in the facade. Next move deletion and interrupted file repair, preserving the startup guard that hides a recording until repair finishes.

Keep the existing single CSV and multi-file ZIP rules, compressed motion files, numeric exports and legacy naming. Delete the primary file last. Return the actual files removed so the facade can clear affected diagnostic links, report references and saved results. Keep active writers under session control.

**Exit condition** — History, Storage and Diagnostics resolve the same files and results as before. Opening history or exporting a completed trip requires no scanner access.

### 2. Centralize scanner exchanges and cancellation

Move socket ownership from `connect()`, the nested `Transport`, `dropTransport()` and `disconnect()` into the connection component. Cover the initial ATI exchange, adapter configuration, discovery, preview, recording and diagnostic requests. Route all writes through one serialized path. Preserve the existing handoffs during this extraction.

Associate every command, timeout and completion with the connection instance that created it. Reject stale callbacks after reconnect. Use monotonic deadlines with millisecond precision so an optional read can fit the remaining discovery budget. A timed-out prompt invalidates the current slot. With the existing `PromptSlot`, reopen the transport before issuing another command. Cancelling a blocked write must still be possible by closing the socket.

**Exit condition** — One reader and at most one outstanding command per connection. Stop during a blocked request or reconnect cannot close a newer connection or deliver a late reply to a new request.

### 3. Split recording from command execution

Break the large `record()` method into three reviewable moves.

1. Replace combinations of phase strings and Boolean flags with explicit operation types for ordinary trips, phone-only trips, guided drives, parked scans, experiments and benchmarks. Capture options and definition versions when each operation begins.
2. Extract session start, checkpointing, writes, stop and cleanup. Make finalization safe to call once even when the notification, UI and transport report a stop together. Preserve the service token, foreground notification and interrupted CSV recovery.
3. Extract the nested `request()` processing. Deliver each physical reply with its request time, receipt time, source and operation. Validate and split grouped replies once. Retain raw data once per transaction when enabled. Resolve dependent values after the relevant inputs are available, integrate each interval once and send the same samples to the display and recorder. Keep per-trip totals separate from rolling history.

Alpha 29 keeps the preview-to-trip handoff. A later ordinary polling refactor will route preview and ordinary trips through one persistent scheduler. Starting a recording will add recording demand and a writer. Stopping will remove them. Preserve sampling deadlines, measured costs and valid history across the transition. Exclude earlier preview samples from trip totals. Label cached static readings as metadata.

**Exit condition** — Only one operation can own the scanner. Ordinary Record and auto-start always use ordinary options. Start guided drives, comparisons and full proprietary capture explicitly in Diagnostics. Each test uses its own schedule and results buffer. No dashboard demand, preview heartbeat or ordinary logger may contribute requests. Finish or cancel the operation and restore settings before returning control. Require a fresh connection if restoration fails. A diagnostic interruption saves partial evidence and requires explicit restart. Ordinary trip recovery requires a verified identity match.

### 4. Enable progressive discovery and vehicle matching

This step delivers application batches 1 and 2. Replace the blocking discovery sequence with incremental requests. Track scanner communication, ECU readiness, discovery progress and recording independently. Update Home, Dashboard and Live Data eligibility together so a pending optional read cannot disable Record.

- Follow Revision 5 §2.1 for ATI, one reconnect and retry, then reset and retry on an open link if communication still fails. Skip rejected optional identification commands. Allow a responsive unidentified adapter.
- Follow §2.2 for stage budgets. Reuse the first valid `0100` reply when it establishes the protocol. Start the discovery clock at negotiation completion. Include the first map read if the protocol is already established.
- Publish each usable support map by responder immediately. Give requested live readings and essential monitoring priority over optional identity and continuation reads. A supported PID stays in Waiting until a valid sample arrives.
- Aim to finish in five seconds. Stop queued discovery work at ten seconds across all ECUs and retries. Keep verified results, mark unfinished ranges unknown and isolate outstanding replies. A single slow command can delay other work on a serial link. Schedule the first live request before optional slow reads and skip optional requests when insufficient time remains.
- Keep identity and capability lookup available independently of the Diagnostics flag. Scope saved tuning to the verified vehicle, ECU, protocol, adapter and firmware. Preserve old garage entries without assigning a default plate to an unknown vehicle. Use conservative settings when identity is uncertain.
- If recording starts before identification finishes, keep the original session ID and timestamps. Attach later verified metadata only to the matching connection. Record when additional sources become available. Do not relabel earlier samples or apply newly learned definitions retroactively.

**Exit condition** — A user can record from an available ECU during discovery. Missing identity, a slow lookup or a second responder cannot restart the session or transfer another vehicle's profile.

### 5. Generalize measurement eligibility and scheduling

Application batches 3 and 4 extend the shared path from step 3.

- Give Dashboard, Live Data and the writer one catalogue of stable measurement IDs. Resolve each to its applicable ECU and wire request, or phone source. Keep equivalent sources under one entry while retaining actual source and units on each sample. Preserve old widget keys and CSV decoding.
- Apply §§3–4 to standard readings, calculations requiring no setup, verified manufacturer publications and eligible phone data. Keep calibrated gear inference, experimental fuel models, unpublished interpretations and raw inspection in Diagnostics. Preserve owner review, research evidence and historical replay.
- Track last attempt, last valid reading and current availability independently. Preserve valid zero, dim temporarily stale values and invalidate disconnected sources. Stop calculations across gaps.
- Merge essential monitoring, Dashboard, Live Data and ordinary recording demand by the highest rate per required input. Interleave bounded discovery through the same queue. Suspend this scheduler during live Diagnostics. Replace the Boolean visibility flag and permanent RPM, speed and MAP preference with deadlines based on actual demand.
- Apply §§5.6–5.8 for rates, grouping and overload. Group compatible requests for the same responding ECU. Fall back from three to two to individual PIDs after repeated failures. Reserve larger groups and timing overrides for verified combinations. Reduce background demand first, preserve independent recording needs and restore rates as capacity returns.

**Exit condition** — A 4 Hz widget and a 2 Hz recording request for RPM produce one 4 Hz target. Closing the widget leaves 2 Hz if no other consumer needs more. Actual timestamps and achieved rates remain visible when the adapter cannot meet the target.

### 6. Migrate screens and finish recovery

Application batches 5–7 complete the user experience.

- Preserve all three dashboard designs, orientation-specific layouts, editing safeguards and gauge animation. Keep unavailable widgets in place with label, unit, a dash and no needle.
- Migrate saved Live Data order and visibility to one ordered list. Retain inline graphs, multiple expansions, unavailable placeholders and separate reset actions. Apply P1–P4 based on actual row position after scrolling settles for about 300 ms. Remove obsolete pin and graph preferences only after successful migration.
- Release display demand when the screen turns off. Preserve the recording service, clock and enabled sensors. Keep GPS preference independent of permission and fix availability. Keep motion capture opt-in.
- On ECU loss, mark a gap, clear affected readings and continue eligible phone recording. Reconnect through the same connection owner. Resume ECU data only after confirming continuity. If identity is uncertain, keep ECU capture suspended and allow the user to save the partial trip. Never join two vehicles' readings silently.

**Exit condition** — UI, background recording and diagnostics follow Revision 5 with existing sessions, layouts, research definitions and reports still readable.

## Acceptance and rollout

Use the numbered checks in [Revision 5 §7](CONNECTION_AND_LIVE_DATA_REQUIREMENTS.md#7-acceptance-checks). The following mapping is a validation plan. No results are claimed here.

| Area | Checks | Evidence to retain |
|---|---|---|
| Discovery, identity and deadlines | 1–3, 16–19 | Timing of negotiation, readiness, first reading and discovery end, plus responder and cache decisions |
| Eligibility and display | 4, 7–10 | Saved layouts in both orientations, expanded rows, unavailable and restored sources |
| Session continuity and phone data | 5–6, 11, 13, 19 | Session ID, sample timestamps, phone files and gap markers across screen changes and interruption |
| Demand, capacity and fallback | 12–15 | Requests, achieved rates, gaps, rejected groups and fallback on the matching adapter |

For each extraction, review the changed callers and compile the debug build. Use existing recordings to compare exports, derived values and replay. Reserve Bluetooth timing, adapter removal, ignition cycles, screen-off recording and recovery checks for the Realme and vehicle. Include another adapter or vehicle when available before claiming broader compatibility.

Keep each migration reversible through a separate commit. Preserve existing preference keys, session files and database records until the replacement reader is proven. If a stage regresses, revert that stage without deleting user data. The earlier 5–8 developer-day estimate covered structural extraction only. Steps 4–6 and the shared scheduler changes in step 3 overlap the application upgrade estimate and should be budgeted once.
