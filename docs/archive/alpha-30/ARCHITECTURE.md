# Target ownership and execution

> **Detailed reference, still in use.** The [current documents](../../archive/README.md) win if they disagree with this one.

Compare the [implemented architecture](../ARCHITECTURE.md). The component names below are proposed responsibilities. Reuse existing implementations where they satisfy the contract.

| Owner | Responsibility | Boundary |
|---|---|---|
| Compose workspace | Select an operation, render immutable state, submit actions | No scanner calls or independent polling jobs |
| AdapterLink or smaller application coordinator | Connection status, normal preview and handoff | Delegate diagnostic decisions and result routing |
| OperationDispatcher | Atomically reserve one operation, expose busy and denial reasons | Same gate for UI, service and automation |
| DiagnosticsController | Validate prerequisites, own cycle, active test, progress, results and stop | No ordinary widget or Live Data demand |
| Diagnostic runner | Execute one frozen plan, classify replies, report evidence | Private timing, selections and failure policy per test |
| ScannerConnection | Lease, serialized exchanges, prompt framing, deadlines and settings | Single physical transport shared across modes |
| RecordingSession and RecordingWriter | Clock, token, files, sensor lifecycle, checkpoints and finalization | Accept explicit session options. No decisions about what to poll |
| RecordingRepository and research stores | Publish results, index, link and query history | Can read stored evidence offline without a lease |

## Operation lifecycle

1. **Idle → reserved.** Validate connection, identity and stationary requirements for the chosen test. Reject a busy or pending start with an explanation. Stop issuing preview work and drain the outstanding exchange. Recheck prerequisites after waiting.
2. **Reserved → running.** Acquire the exclusive lease. Snapshot settings, test version, target, recording options and budget. Create one session token. Activate only explicitly selected streams. Stationary tests require a valid speed check and periodic rechecks.
3. **Running.** One command at a time. Publish text progress and results for this token. Suppress ordinary preview, dashboard demand and automatic starts. A screen recreation reattaches to state. Background recording retains the foreground notification and Stop.
4. **Running → finishing.** Completion, cancellation, motion during a stationary test, lost speed verification, transport failure and service Stop converge on one idempotent close. Stop scheduling, drain or invalidate an unfinished exchange, close sensors, preserve partial evidence and record the reason. Ignore stale callbacks.
5. **Finishing → saved, partial or failed.** Restore scanner settings under the lease if safe. Invalidate a dirty connection. Release the lease even on file errors. Publish once and clear the reservation. Never replace a completed baseline with partial work. If indexing fails, preserve the file for recovery.
6. **Return.** Allow ordinary preview only with a clean connection and current demand. A disconnected diagnostic operation stays ended. A retry is a deliberate new run with a fresh identity check. Ordinary reconnection policy remains independent.

Stored browsing requires no live test. Reuse framing, decoding utilities, timestamps, exports and storage. Diagnostic plans may request their own grouped reads but cannot inherit the ordinary adaptive queue. See [acceptance](ACCEPTANCE_CRITERIA.md).
