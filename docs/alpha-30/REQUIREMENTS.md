# Alpha 30 requirements

## Approved constraints

- R1. An ordinary drive works without research setup, benchmark, package, account or network. Opening stored results must never start an ECU operation.
- R2. A live diagnostic operation has exclusive use of the scanner. Suspend ordinary preview. Block concurrent ordinary capture, automation and diagnostic starts. A pending or active recording must be resolved explicitly before another operation starts.
- R3. While running, show text for this operation only. Use its parameters, order, timing, retries and optional phone streams. No widget demand, normal recording profile or automatic research traffic.
- R4. Keep basic read-only fault information independently accessible. Cover MIL, stored, pending and permanent codes, readiness and available freeze frames. Preserve ECU attribution and unsupported or partial results.
- R5. Support discovery, focused investigation over independent drives, review and eventual source comparison. Store vehicle applicability, research evidence and adapter performance separately. Preserve raw unknown data when retained.
- R6. Exclude untrusted interpretations from ordinary use. Require explicit local approval for each newly interpreted dashboard measurement. Check support, match, version, freshness, quality and conflicts separately. Never replace a layout during approval.
- R7. Maintain an offline database, reviewed file updates and recoverable recording history. Allow future online catalogue delivery without embedding a service dependency.
- R8. Keep demo features open. Basic scanning is a candidate for free access. Guided work, manufacturer research, optimization and advanced reports are possible future commercial boundaries. No billing, licensing, sign-in or AI calls now.

## Proposed release boundary

Deliver controller isolation, a unified workspace, local candidate selection, explicit read-only experiments, linked history and reviewed updates. Carry forward existing benchmark and replay behaviour. Newly validated alternatives can be compared in Diagnostics. Automatic ordinary source substitution and scheduling changes require separate integration and verification.

Defer arbitrary ECU exploration, writing or clearing codes, new diagnostic sessions that change ECU state, formula discovery, fleet aggregation and background synchronization. A full scan means all applicable reviewed requests within the agreed budget. Show skipped and unfinished work.

[30A](DIAGNOSTICS_UI.md) must resolve the presentation and default choices. Follow [Revision 5](../CONNECTION_AND_LIVE_DATA_REQUIREMENTS.md) for ordinary behaviour.
