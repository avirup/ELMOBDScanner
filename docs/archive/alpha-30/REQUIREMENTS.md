# Alpha 30 requirements

> **Detailed reference, still in use.** The [current documents](../../archive/README.md) win if they disagree with this one.

## Approved constraints

- R1. An ordinary drive works without research setup, benchmark, package, account or network. Opening stored results must never start an ECU operation.
- R2. A live diagnostic operation has exclusive use of the scanner. Suspend ordinary preview. Block concurrent ordinary capture, automation and diagnostic starts. A pending or active recording must be resolved explicitly before another operation starts.
- R3. While running, show text for this operation only. Use its parameters, order, timing, retries and optional phone streams. No widget demand, normal recording profile or automatic research traffic.
- R4. Keep basic read-only fault information independently accessible. Cover MIL, stored, pending and permanent codes, readiness and available freeze frames. Preserve ECU attribution and unsupported or partial results.
- R5. Support discovery, focused investigation over independent drives, review and eventual source comparison. Store vehicle applicability, research evidence and adapter performance separately. Preserve raw unknown data when retained.
- R6. Exclude untrusted interpretations from ordinary use. Require explicit local approval for each newly interpreted dashboard measurement. Check support, match, version, freshness, quality and conflicts separately. Never replace a layout during approval.
- R7. Maintain an offline database, reviewed file updates and recoverable recording history. Allow future online catalogue delivery without embedding a service dependency.
- R8. Keep demo features open. Basic scanning is a candidate for free access. Guided work, manufacturer research, optimization and advanced reports are possible future commercial boundaries. No billing, licensing, sign-in or AI calls now.

## 30A design decisions

- R9. Preserve ordinary navigation. Use **Vehicle diagnostics**, **Vehicle capabilities**, **ECU research**, **Polling optimization** and **Diagnostic history**. Give each operation one destination. The landing page opens **Quick fault scan** directly in Vehicle diagnostics for review before Start. It never changes guided progress. Show **Continue investigation** only for relevant unfinished work.
- R10. Before Start, show purpose, target, prerequisites, data retained, stop rule and skipped items. Explain unavailable actions and how to proceed. Connect from Home for live work, resolve pending or active recordings explicitly, and require a matching target for vehicle-specific tests. Keep saved evidence readable offline. Missing replies cannot establish a clean scan.
- R11. Closing preflight starts nothing. During acquisition Back offers **Stay** or **Stop and save partial results**. Stop once, preserve available evidence and the reason for interruption, and leave completed baselines intact. Distinguish cancellation, partial results, failure and success. Retry requires an explicit new start. Ending a guided sequence preserves its files.
- R12. Disclose local raw research capture before Start and default it on for replay. Keep exports explicit. Offer GPS, accelerometer and gyroscope individually, each off by default for diagnostic drives. Never inherit or change ordinary sensor preferences.
- R13. Parked research discovery makes one pass over eligible reviewed requests without automatic retries. Use an initial budget of **60 seconds or 30 candidate requests**, whichever comes first, pending device validation. Disclose mandatory safety checks and retain periodic speed checks. Stop on movement or lost speed verification. Report skipped and unfinished candidates. This budget applies only to parked research discovery.

## Alpha 30 feature boundary

Deliver controller isolation, a unified workspace, local candidate selection, explicit read-only experiments, linked history and reviewed updates. Carry forward existing benchmark and replay behaviour. Newly validated alternatives can be compared in Diagnostics. Automatic ordinary source substitution and scheduling changes require separate integration and verification.

Defer arbitrary ECU exploration, writing or clearing codes, new diagnostic sessions that change ECU state, formula discovery, fleet aggregation and background synchronization. A full scan means all applicable reviewed requests within the agreed budget. Show skipped and unfinished work.

See the [30A journeys and walkthrough](DIAGNOSTICS_UI.md). Follow [Revision 5](../CONNECTION_AND_LIVE_DATA_REQUIREMENTS.md) for ordinary behaviour.
