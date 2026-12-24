# Implemented architecture · Alpha 30C

> **Archived.** Kept for history. Start with the [current documents](README.md).

Updated through 1755b6c on the Alpha 29 baseline. All Kotlin names below are in the [application package](../../app/src/main/java/com/avirup/elmobdscanner). See [target architecture](alpha-30/ARCHITECTURE.md) separately.

| Entry point | What the source does |
|---|---|
| ScannerApp in RecordingService.kt, MainActivity, Launcher | Share an application-scoped AdapterLink. Compose reads its state. RecordingService uses a token-scoped RecordingControl for foreground sessions. |
| AdapterLink.connect and scan | Open Bluetooth Classic, request ATI, run Discovery.discover and Pairing.identify, construct TuneSession and publish results after scanning. Preview waits for discovery. |
| ScannerConnection, ScannerExchange, ScannerSettings | One reader and pending prompt per physical connection. A lease identifies the owner. Deadlines cover writes and replies. A missing prompt invalidates the connection. A completed NO DATA reply is a response. |
| AdapterLink.pollOnce, Adaptive.kt | Heartbeat or preview uses TunedSchedule. Visible demand can change. A capture waits for a pending preview exchange and then takes over. Preview and ordinary recording still use separate schedule instances. |
| OperationDispatcher, OperationRequest, CaptureOperation | Gate ordinary Record, automation, diagnostic captures and explicit rediscovery on the main thread. An AdmissionState snapshot replaces direct reads of AdapterLink. Return Started, WaitingForPreview or Denied with a reason. |
| [DiagnosticsController](../../app/src/main/java/com/avirup/elmobdscanner/DiagnosticsController.kt) | Own selections, test entry points, the diagnostic window, full capture progress, guided references and saved results. Derive active state from the dispatcher. Stop targets the current diagnostic session. |
| AdapterLink.beginCapture, CaptureExecution | Start one session. Only ordinary trips call recordTrip with widget demand and reconnect handling. Parked scripts and diagnostic drives own their options, polling memory and timing. |
| [DiagnosticDrive.kt](../../app/src/main/java/com/avirup/elmobdscanner/DiagnosticDrive.kt), FullCapture.kt, ResearchBudget | Rotate critical and supporting references, group up to three PIDs on identified CAN, split rejected groups and back off failed singles. Guided drives include advertised readings, adapter voltage and verified extras. Standalone comparisons use selected references and explicit setup checks. Full capture keeps identity checks and its ten-block sweep. |
| CapturePipeline, Telemetry, DerivedStream, FuelModels | Timestamp and decode replies, split grouped measurements, feed writers and calculation state. SessionCsv suppresses repeated wire metadata. Diagnostic samples go to DiagnosticsController.window. Ordinary samples update LiveWindow and engine state. |
| RecordingSession, RecordingWriter, PhoneRecorder | Own token, clock, checkpoint, stop, finalization, CSV writers, selected phone streams and compression. Phone-only capture uses no scanner. |
| RecordingRepository, RecordingFiles, RecordingIndex | Publish completed files, repair interrupted logs, read summaries, select export parts and delete recordings. DiagnosticsController clears affected references after deletion. |
| DiagnosticWorkspace, DiagnosticPages, DiagnosticPreflight, VehicleDiagnostics, DiagnosticTools, ScanReport, DiagnosticCycle, ResearchReview, KnowledgePanel | Present guided steps and tools, manage local research, replay and package review. DiagnosticWorkspace submits tests to DiagnosticsController. Launcher and LiveData read its state. |

## Data and failure paths

- The controller copies selections before preview drains. Admission rechecks prerequisites including precise location for opted-in GPS. Diagnostic drives start with all phone streams off. They capture raw replies and use fresh polling state without cached trip rows. Only verification and optimization copy a pairing strategy for their workload.
- CaptureExecution publishes manufacturer baselines after successful finalization. AdapterLink applies a verified optimizer result only for the matching pairing after clean completion. A transport loss ends a diagnostic drive with a gap and partial evidence.

- A busy preview can hold one waiting request. The reader releases its lease before the main thread rechecks admission. Disconnect clears the pending slot. A refused request leaves the current owner in place. Initial connection, ECU retry and ordinary recovery still use connection discovery.
- AdapterLink publishes completed files before routing diagnostic results. Partial or missing files cannot advance a cycle. A standalone scan can update the last snapshot without changing guided progress. Saved preferences retain their existing keys.

- [CapabilityStore](../../app/src/main/java/com/avirup/elmobdscanner/CapabilityStore.kt) owns capabilities.db v2. [Pairing](../../app/src/main/java/com/avirup/elmobdscanner/Adaptive.kt) checks CAN maps and a consistent responder. A persistent key depends on valid VIN-derived identity, adapter address and firmware, bus, support maps and calibration response. Missing identity limits reuse.
- [SessionStore](../../app/src/main/java/com/avirup/elmobdscanner/SessionStore.kt) owns sessions.db v3. KnowledgeStore and ReviewStore add packages, field summaries, assessments and decisions. The primary CSV name links sessions to sidecars. Private sessions and diagnostic-reports directories hold the data. Shared preferences retain openLog, last results and cycle references.
- CaptureExecution.drive marks gaps. Ordinary recovery asks AdapterLink to reconnect and checks sameRecordingSource before resuming. A diagnostic drive exits on transport loss. Session finalization drains sensors and events, releases the lease, closes streams and saves results. Scanner settings restoration failure requires clean reconnection.
- See [historical backend report](BACKEND_ARCHITECTURE_AND_DIAGNOSTICS.md) for the original call paths and migration rationale. Its baseline line numbers predate these extractions.
