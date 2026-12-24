# Implemented architecture · Alpha 29

Source audit at 00af46c. All Kotlin names below are in the [application package](../app/src/main/java/com/avirup/elmobdscanner). See [target architecture](alpha-30/ARCHITECTURE.md) separately.

| Entry point | What the source does |
|---|---|
| ScannerApp in RecordingService.kt, MainActivity, Launcher | Share an application-scoped AdapterLink. Compose reads its state. RecordingService uses a token-scoped RecordingControl for foreground sessions. |
| AdapterLink.connect and scan | Open Bluetooth Classic, request ATI, run Discovery.discover and Pairing.identify, construct TuneSession and publish results after scanning. Preview waits for discovery. |
| ScannerConnection, ScannerExchange, ScannerSettings | One reader and pending prompt per physical connection. A lease identifies the owner. Deadlines cover writes and replies. A missing prompt invalidates the connection. A completed NO DATA reply is a response. |
| AdapterLink.pollOnce, Adaptive.kt | Heartbeat or preview uses TunedSchedule. Visible demand can change. A capture waits for a pending preview exchange and then takes over. Preview and ordinary recording still use separate schedule instances. |
| OperationDispatcher, CaptureOperation | Admit one operation or reserve one pending start. The admission code directly reads AdapterLink. Ordinary Record selects Trip or Phone. Diagnostic drives require explicit initiation. |
| AdapterLink.beginCapture, CaptureExecution | Snapshot options, acquire a lease when required, run the selected script or drive. Diagnostic drives have private polling state and empty widget demand. They still reuse recordTrip or fullTrip. |
| CapturePipeline, Telemetry, DerivedStream, FuelModels | Timestamp and decode replies, split grouped measurements, feed writers and calculation state. SessionCsv suppresses repeated wire metadata. Diagnostic samples go to diagnosticWindow. Ordinary samples update LiveWindow and engine state. |
| RecordingSession, RecordingWriter, PhoneRecorder | Own token, clock, checkpoint, stop, finalization, CSV writers, selected phone streams and compression. Phone-only capture uses no scanner. |
| RecordingRepository, RecordingFiles, RecordingIndex | Publish completed files, repair interrupted logs, read summaries, select export parts and delete recordings. AdapterLink still clears diagnostic references. |
| DiagnosticWorkspace, DiagnosticCycle, ResearchReview, KnowledgePanel | Present guided steps and tools, manage local research, replay and package review. AdapterLink still owns test entry points, selection, saved results and cycle updates. |

## Data and failure paths

- [CapabilityStore](../app/src/main/java/com/avirup/elmobdscanner/CapabilityStore.kt) owns capabilities.db v2. [Pairing](../app/src/main/java/com/avirup/elmobdscanner/Adaptive.kt) checks CAN maps and a consistent responder. A persistent key depends on valid VIN-derived identity, adapter address and firmware, bus, support maps and calibration response. Missing identity limits reuse.
- [SessionStore](../app/src/main/java/com/avirup/elmobdscanner/SessionStore.kt) owns sessions.db v3. KnowledgeStore and ReviewStore add packages, field summaries, assessments and decisions. The primary CSV name links sessions to sidecars. Private sessions and diagnostic-reports directories hold the data. Shared preferences retain openLog, last results and cycle references.
- CaptureExecution.drive marks gaps. Ordinary recovery asks AdapterLink to reconnect and checks sameRecordingSource before resuming. A diagnostic drive exits on transport loss. Session finalization drains sensors and events, releases the lease, closes streams and saves results. Scanner settings restoration failure requires clean reconnection.
- See [historical backend report](BACKEND_ARCHITECTURE_AND_DIAGNOSTICS.md) for the original call paths and migration rationale. Its baseline line numbers predate these extractions.
