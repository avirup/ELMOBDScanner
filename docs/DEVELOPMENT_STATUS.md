# Development status

**Resume here.** Alpha 29, version code 29. Source baseline [00af46c](https://github.com/avirup/ELMOBDScanner/commit/00af46c), Revision 5 requirements [49cdeb0](https://github.com/avirup/ELMOBDScanner/commit/49cdeb0). This documentation update changes no application behaviour.

At the 24 December 2026 audit, GitHub work contained three commits beyond main at 9987d3c before this documentation update. Continue on work unless directed otherwise. Check live refs on resumption. No release or merge policy has been agreed.

| Milestone | Evidence | Remaining checks |
|---|---|---|
| Alpha 27–28 | 3834d26 extracts RecordingRepository and ScannerConnection, including leases, deadlines and settings | Physical adapter cancellation and restoration |
| Alpha 29 | CaptureOperation, OperationDispatcher, RecordingSession, RecordingWriter, CaptureExecution and CapturePipeline in 00af46c | Vehicle, screen-off and interruption checks |
| Alpha 30 | [Specification and batch ledger](alpha-30/IMPLEMENTATION_PLAN.md) prepared | No Alpha 30 implementation batch completed |

Alpha 29 handoff reported a successful debug build, signing certificate match to Alpha 28 and simulated checks for duplicate stop/finalization and grouped CSV output. These were temporary checks with stand-ins. No current device or throughput results are asserted.

**Next action** — Review [30A navigation and unresolved choices](alpha-30/DIAGNOSTICS_UI.md) with the owner. Freeze the journeys and feature boundaries before 30B. Check [known issues](KNOWN_ISSUES.md) first.

Resume prompt for a new chat

> Read AGENTS.md and the status page. Inspect the current branch, local changes and the next assigned Alpha 30 batch. Verify prerequisites in source. Implement only that batch, build and perform its focused checks, update the ledger and outstanding verification, then commit and push to work. Report any unresolved decisions.

For an interrupted batch, record the exact last completed step, changed paths, outstanding checks and next safe action before handing off.
