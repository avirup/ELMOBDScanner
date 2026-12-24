# Development status

> **Archived.** Kept for history. Start with the [current documents](README.md).

**Resume here.** Alpha 30E builds on the following baseline. Alpha 30C source [1755b6c](https://github.com/avirup/ELMOBDScanner/commit/1755b6c) follows 30B on work. This intermediate build retains version code 29 and version name 0.1.0-alpha29. Check live refs before editing.

The [implemented architecture](ARCHITECTURE.md) describes the current boundaries. [Revision 5](CONNECTION_AND_LIVE_DATA_REQUIREMENTS.md) and [Alpha 30 requirements](alpha-30/REQUIREMENTS.md) still govern behaviour. No release or merge policy has been agreed.

| Milestone | Evidence | Remaining checks |
|---|---|---|
| Alpha 27–28 | 3834d26 extracts RecordingRepository and ScannerConnection, including leases, deadlines and settings | Physical adapter cancellation and restoration |
| Alpha 29 | CaptureOperation, OperationDispatcher, RecordingSession, RecordingWriter, CaptureExecution and CapturePipeline in 00af46c | Vehicle, screen-off and interruption checks |
| Alpha 30A | Design review complete. [T01 journeys and source trace](alpha-30/DIAGNOSTICS_UI.md#t01-walkthrough) and [decisions 012–013](DECISIONS.md) recorded | Runtime T01 and parked discovery limits need device checks. See the [batch ledger](alpha-30/IMPLEMENTATION_PLAN.md) |
| Alpha 30B | DiagnosticsController and shared admission implemented. Both debug configurations built. [Focused JVM checks](alpha-30/ACCEPTANCE_CRITERIA.md#30b-verification) passed | T02 and T04 device trials remain open. No scanner or phone trial in this batch |
| Alpha 30C | Separate diagnostic request plans, phone options and drive execution in 1755b6c. Both debug builds and [focused checks](alpha-30/ACCEPTANCE_CRITERIA.md#30c-verification) passed | T03–T05 require Android and scanner trials. No measured performance claims |
| Alpha 30D | [Storage foundation](alpha-30/STORAGE_INVENTORY.md) in 4140dec | Android migration, recovery, export and rollback |
| Alpha 30E | [Vehicle matching and T07 checks](alpha-30/ACCEPTANCE_CRITERIA.md#30e-verification) | Physical scanner and vehicle trials |

Alpha 29 handoff reported a successful debug build, signing certificate match to Alpha 28 and simulated checks for duplicate stop/finalization and grouped CSV output. These were temporary checks with stand-ins. No current device or throughput results are asserted.

**Next action** — [30H vehicle files and experiment engine](alpha-30/IMPLEMENTATION_PLAN.md#30h--vehicle-files-and-experiment-engine), after the [30G device checks](alpha-30/ACCEPTANCE_CRITERIA.md#30g-verification). Verify T06 recovery, export and rollback on Android before new discovery writes. See [known issues](KNOWN_ISSUES.md).

Resume prompt for a new chat

> Read AGENTS.md and the status page. Inspect the current branch, local changes and the next assigned Alpha 30 batch. Verify prerequisites in source. Implement only that batch, build and perform its focused checks, update the ledger and outstanding verification, then commit and push to work. Report any unresolved decisions.

For an interrupted batch, record the exact last completed step, changed paths, outstanding checks and next safe action before handing off.
