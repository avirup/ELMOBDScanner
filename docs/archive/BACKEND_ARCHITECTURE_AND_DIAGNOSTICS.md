# How ELMOBDScanner works and how to separate Diagnostics

> **Archived.** Kept for history. Start with the [current documents](README.md).

**Architecture report · Source baseline [9987d3c](https://github.com/avirup/ELMOBDScanner/tree/9987d3c) · Proposed design for the next refactor**

The phone runs the backend locally. Android connects to the scanner over Bluetooth Classic. The scanner translates text commands into vehicle bus messages. One or more electronic control units (ECUs) reply. The app interprets those replies, updates the screen and, during a recording, saves the data on the phone. Ordinary driving needs no server, account or network connection.

**An active diagnostic capture has exclusive use of the scanner and its own text results screen.** Dashboard, Live Data, ordinary recording and all background polling stop contributing work. Only the selected test determines what to request, when to request it and what to display or save. Even a valid diagnostic RPM reading stays inside that test.

Browsing saved reports and reviewing definitions are offline activities. Exclusive mode begins when the user starts a live diagnostic operation. Section 9 describes the handoff and proposed defaults for interruptions.

Parts I and II distinguish the implementation at the source baseline from the proposed changes. Part III shows how to migrate. The links to Kotlin files are relative to this repository. Line numbers refer to the baseline.

## Alpha 29 implementation status

The following sections retain the original baseline for comparison. As of Alpha 29, `AdapterLink` presents state and handles preview, discovery and the physical reconnection handoff. `OperationDispatcher` admits one operation, including while a preview request drains. `CaptureExecution` selects the routine. `CapturePipeline` decodes each exchange and supplies the selected result destination. `RecordingSession` controls the clock, service token, sensors, stop signal and cleanup. `RecordingWriter` owns active CSV and report files. `RecordingRepository` manages published files and interrupted recovery.

Normal Record and auto-start ignore stored research switches. For standalone research, select full capture or comparison in **Diagnostics → ECU research → Record research drive**. For guided recording, start the drive after the before-drive scan. Both use the Diagnostics text view and the notification stop action. They use private scheduling state with no widget demand. A diagnostic interruption ends the test. A verified ordinary trip may reconnect with its original session clock and an explicit gap.

Alpha 29 retains the ordinary preview handoff and existing diagnostic scripts. Consolidating diagnostic tools and introducing a persistent ordinary scheduler remain separate follow-up steps.

## Part I. Application at the original baseline

### 1. Who owns what today

```mermaid
flowchart TB
    App[ScannerApp] -->|creates one instance| Link[AdapterLink]
    UI[MainActivity and Compose screens] -->|actions and display demand| Link
    Service[RecordingService] -->|notification and lifecycle events| Link
    Link -->|starts and stops| Service
    Link -->|owns| Port[Bluetooth socket and prompt reader]
    Port <--> ELM[ELM compatible scanner]
    ELM <--> ECU[Vehicle ECUs]
    Link --> Scan[Discovery and pairing]
    Scan --> DB[(Capabilities and plans)]
    Link --> Preview[Preview heartbeat and TunedSchedule]
    Link --> Run[record function]
    Run --> Trips[Ordinary trips and Hyundai captures]
    Run --> Tests[Scans, research and benchmarks]
    Preview --> Window[LiveWindow]
    Run --> Window
    Window -->|observable values| UI
    Run --> Logs[CSV files and reports]
    Run --> Index[(Sessions and research evidence)]
    Phone[PhoneRecorder] --> Logs
    Run --> Phone
```

Arrows show who initiates work or delivers data. The calls to the scanner from the different paths all pass through code in `AdapterLink`. The diagram shows logical components within the Android process.

| Owner today | Lifetime and responsibility |
|---|---|
| [ScannerApp and RecordingService](../../app/src/main/java/com/avirup/elmobdscanner/RecordingService.kt) | The Android application lazily creates one `AdapterLink` per process. The foreground service uses that same instance. It owns the ongoing notification, Stop action, Bluetooth radio listener and CPU wake lock for a live trip. |
| [MainActivity](../../app/src/main/java/com/avirup/elmobdscanner/MainActivity.kt) and [Launcher](../../app/src/main/java/com/avirup/elmobdscanner/Launcher.kt) | Refresh permissions and Bluetooth state, show Home, select a destination and track foreground visibility. The activity disconnects on stop when there is no live trip. Screen recreation can reuse the application instance. Process death ends the in-memory connection. |
| [AdapterLink](../../app/src/main/java/com/avirup/elmobdscanner/AdapterLink.kt) | Holds the socket, timeouts, prompt slot, worker coordination, discovery results, scanner selection, tuning, recording flags, active operation, live values and access to saved files. Many screens read its Compose state directly. |
| [Discovery](../../app/src/main/java/com/avirup/elmobdscanner/Discovery.kt), [Adaptive](../../app/src/main/java/com/avirup/elmobdscanner/Adaptive.kt) and [CapabilityStore](../../app/src/main/java/com/avirup/elmobdscanner/CapabilityStore.kt) | Decode supported parameter identifiers (PIDs), identify a pairing when possible, choose requests and store evidence. `AdapterLink` currently decides when these functions run. |
| [LiveWindow](../../app/src/main/java/com/avirup/elmobdscanner/LiveWindow.kt) | Holds current values, statistics, up to 60 seconds of numeric history and recent transactions for inspection. Compose observes changes. It is a memory buffer, so history after a restart comes from saved files. |
| [Dashboard](../../app/src/main/java/com/avirup/elmobdscanner/Dashboard.kt) and [LiveData](../../app/src/main/java/com/avirup/elmobdscanner/LiveData.kt) | Select what to display, send demand to the link, render values and start or stop the same trip. Neither screen owns the socket. |
| [DiagnosticWorkspace](../../app/src/main/java/com/avirup/elmobdscanner/DiagnosticWorkspace.kt) | Presents workflows and selects tools. It relies on the link's shared task, recording, tuning and progress state. Tool-specific Kotlin files determine much of the command order. |
| [History](../../app/src/main/java/com/avirup/elmobdscanner/History.kt), [RecordingStorage](../../app/src/main/java/com/avirup/elmobdscanner/RecordingStorage.kt) and [Vehicle](../../app/src/main/java/com/avirup/elmobdscanner/Vehicle.kt) | Present recordings, storage and garage records. History still calls the live connection object for listing, reading, deleting and exporting files. The garage uses a saved profile separate from the capability database. |

### 2. What happens when you tap Connect

1. **Choose the adapter.** `refresh()` checks Android permissions and Bluetooth availability, lists bonded devices and restores the selection by Bluetooth address. `select()` saves that address. A paired device can be unplugged or out of range.
2. **Open the link.** `connect()` creates an RFCOMM socket using the Bluetooth Serial Port Profile (SPP). A worker opens it and sends `ATI` followed by a carriage return. The initial reader collects text until the scanner's `>` prompt. The current `active` flag becomes true before the socket opens, so it cannot by itself establish scanner readiness.
3. **Identify the scanner.** The app removes the command echo and checks the returned text. An unidentified but responsive adapter can proceed. The reader continues receiving subsequent replies. The firmware string is self-reported. A device reporting ELM327 v2.1 may implement only some commands.
4. **Initialize the adapter and find the ECU.** The current `discover()` sends `ATZ`, repeats `ATI`, configures echo, formatting and headers, requests automatic protocol selection and sends `0100`. It reads protocol information and adapter voltage, enables headers where possible and tries `0100` again to distinguish responders. `AT` commands address the scanner. `0100` requests information from the vehicle.
5. **Read support maps.** The four bytes after `41 00` advertise standard live PIDs. A continuation bit leads to `0120`, `0140` and further advertised ranges. The report retains source labels, but ordinary polling targets come from a combined set filtered by the built-in catalogue. A bit indicates advertised support. The first valid response supplies the actual value.
6. **Match local records.** `Pairing.identify()` currently expects a consistent single CAN responder for the supported CAN protocols. With identification enabled it requests VIN (`0902`) and calibration ID (`0904`). An eligible VIN and adapter identity allow a persistent key incorporating firmware, protocol, support maps and ECU identity. The app loads evidence and a compatible saved optimization plan. A vehicle can still supply basic readings without a persistent key.
7. **Publish results.** `scan()` installs the selected targets, tuning and polling memory, clears the live window and starts monitoring after discovery finishes. With an open scanner but no usable ECU response, Home can offer Retry ECU. A missing scanner prompt can instead cause connection failure.

**Why three separate Home indicators matter.** Your Eon can keep the scanner powered after key removal. Android can be paired, the scanner can answer `ATI`, and the ECU can still be silent. A valid zero RPM is an ECU reading. Silence provides no RPM information. The app should preserve that distinction in Home, automatic stop decisions and exports.

### 3. How a command becomes a reading

Consider a single RPM request. This illustrative reply uses the previously observed idle value of 865 rpm.

| Step | Data and interpretation |
|---|---|
| Request | The app sends `010C`. Service 01 requests current data and PID 0C requests engine speed. |
| Reply | With headers enabled, an example is `7E8 04 41 0C 0D 84` followed by the scanner prompt. The responder is `7E8`. Four payload bytes follow the length. |
| Validation | Check framing, responder, positive service `41`, PID `0C` and the two data bytes. A prompt merely ends the exchange. It can also follow `NO DATA` or an error. |
| Conversion | `0D 84` equals 3,460 decimal. The standard formula divides by four to give 865 rpm. |
| Consumption | The tachometer, Live Data, engine state and trip logger can use that observation. Gauge animation adds no samples. |

[Acquisition.kt](../../app/src/main/java/com/avirup/elmobdscanner/Acquisition.kt) implements `PromptSlot`. It reserves a single pending reply before the write. The reader completes it when a prompt arrives. A timeout closes the slot so later bytes cannot satisfy a new request on that slot. The initial ATI read has its own path. Socket closure also releases blocked Bluetooth I/O.

[Telemetry.kt](../../app/src/main/java/com/avirup/elmobdscanner/Telemetry.kt) represents a physical exchange as a `Transaction` containing command, request and receipt times, raw response, decoded readings and UTC time. [PollingLab.kt](../../app/src/main/java/com/avirup/elmobdscanner/PollingLab.kt) contains the CAN message parser and grouped decoder used in everyday polling too. It checks completeness, order and source. For `010C0D0B`, one prompt can contain RPM, speed and MAP. Logical readings share the exchange time. A malformed group gives evidence about that request and cannot establish that each member is unsupported.

[MeasurementCatalogue.kt](../../app/src/main/java/com/avirup/elmobdscanner/MeasurementCatalogue.kt) supplies byte counts, scales, units, priorities and expiry. [Definitions.kt](../../app/src/main/java/com/avirup/elmobdscanner/Definitions.kt) includes dependencies, calculated outputs and vehicle packages. For example, manifold vacuum needs fresh barometric pressure and MAP from a compatible source. Distance integrates valid speed intervals. A missing interval must remain a gap.

### 4. Who chooses the next command today

| Operating state | Current control path |
|---|---|
| Home with a responding ECU | When RPM is supported, the heartbeat requests it roughly three seconds after the previous response. |
| Dashboard or Live Data | Both call `viewLive()` and `dashboardPreview()`. Preview uses `TunedSchedule` and a set of prioritized command IDs. Dashboard also requests speed. Live Data combines visible rows, pins, selections or the Graphs tab. |
| Start a trip | `queue()` defers the start if a preview request is in progress. `record()` stops the heartbeat and discards the preview scheduler. [EonComparison.kt](../../app/src/main/java/com/avirup/elmobdscanner/EonComparison.kt) creates a trip scheduler even for an ordinary generic trip. |
| Full Hyundai capture | [FullCapture.kt](../../app/src/main/java/com/avirup/elmobdscanner/FullCapture.kt) checks protocol, ECU and calibration, then runs its own schedule interleaving standard readings and proprietary blocks. A failed match can leave standard capture only. |
| Parked operation | The task takes over after the current request. Its routine calls a request function supplied by `record()`. Some routines follow scripts. Others construct temporary schedules for trials. |
| Stop a trip | Files and metadata are finalized. The service stops. Preview can resume when the app remains visible and connected. |

The existing scheduler tracks latency, recent successes, retries, static snapshots and rejected commands. It favours RPM, speed and MAP. It can use verified larger groups or timing overrides for a matched combination. Its current visible/hidden input cannot express four viewport priorities and a separate recording minimum. Preview and trip share some learned information, but their scheduling clocks restart at the handoff.

### 5. Recording, recovery and local storage

During a live trip the app starts the foreground service, assigns a token and opens a primary CSV. Its filename identifies the session. `CaptureClock` anchors UTC once and uses Android elapsed time for intervals. [PhoneRecorder.kt](../../app/src/main/java/com/avirup/elmobdscanner/PhoneRecorder.kt) writes GPS and enabled motion sources using their event times. These streams have independent rates. Joining them by row number would pair unrelated samples.

The nested `request()` in `AdapterLink.record()` handles adapter settings, exchange, decoding, CSV rows, calculated outputs, research evidence, statistics, live updates and engine decisions. `SessionCsv` suppresses repeated raw responses for the same transaction. [TripGuard.kt](../../app/src/main/java/com/avirup/elmobdscanner/TripGuard.kt) distinguishes missing readings from sustained zero RPM and checks stationary evidence when speed is required.

| Storage | What lives there | Why it matters |
|---|---|---|
| Android preferences | Scanner selection, saved reports, recording options, dashboard layouts, Live Data choices, garage and labels | Preferences survive restarts. Saved profile data alone cannot establish the identity of a new connection. |
| `capabilities.db` | Vehicle, adapter, ECU, pairing, evidence and plans | A scanner change can alter performance without changing the vehicle. |
| [SessionStore](../../app/src/main/java/com/avirup/elmobdscanner/SessionStore.kt) in `sessions.db` | Session metadata, catalogue versions, gaps, settings, diagnostic links, imported packages, statistics, assessments and decisions | Historical analysis can identify the definitions in effect during capture. |
| Private `sessions/` directory | Primary CSV and matching GPS, accelerometer and gyroscope files | Actual samples remain recoverable independently of the index. Completed motion files can be compressed. |
| Private `diagnostic-reports/` directory | Text summaries, event markers, block bytes, reference comparisons and command reports where produced | Side files share the session filename stem. |
| Export destination | [RecordingFiles.kt](../../app/src/main/java/com/avirup/elmobdscanner/RecordingFiles.kt) writes a single payload directly or bundles multiple files in a ZIP. Numeric export selects standard readings. | Export choices determine which identifiers, locations and raw observations leave the app. |

**A dropped connection and a killed Android process have different outcomes.** On transport loss during a trip, the current writer marks a gap, resets calculation continuity and can retry within a bounded window when reconnection is enabled and a pairing key exists. The resumed key must match. Missing identity or failed recovery can end the whole trip, including phone logging. On process restart the app checks the saved open log, repairs incomplete CSV tails and marks interrupted sessions. It cannot recreate samples missed while the process was dead.

### 6. What Diagnostics actually shares today

The UI already has a Diagnostics destination. The backend still treats a parked scan, a benchmark and a trip as variants of one recording operation. See `AdapterLink.kt` lines 781–885 for entry points, 1033–1223 for the shared request function and 1245–1330 for task selection.

| Workflow | Current implementation | What it actually needs |
|---|---|---|
| Fault scan and before/after snapshots | [DiagnosticCycle.kt](../../app/src/main/java/com/avirup/elmobdscanner/DiagnosticCycle.kt) calls a parked sequence with repeated speed checks. [Diagnostics.kt](../../app/src/main/java/com/avirup/elmobdscanner/Diagnostics.kt) handles codes, freeze frames and multi-frame replies. | Ordered requests, stationary checks, complete responses and a report. A truncated reply must never become “0 codes”. |
| Guided drive | Before and after files are linked to a trip. A before scan can supply additional readings to collect during the drive. | A diagnostic workflow that links sessions and defines its own capture plan. |
| Benchmark and optimization | [Optimizer.kt](../../app/src/main/java/com/avirup/elmobdscanner/Optimizer.kt), polling verification and the polling lab compare request groups, addressing, timing and response counts. | Precise control of test order and timing. A trial may deliberately evaluate the ordinary policy as one candidate. |
| Manufacturer research | [Research.kt](../../app/src/main/java/com/avirup/elmobdscanner/Research.kt), full capture and Hyundai tools control reference reads, block rotation, timing and markers. | Vehicle checks, repeatable sampling order, raw evidence and measured time differences between references and blocks. |
| Definition review and replay | [VehicleKnowledge.kt](../../app/src/main/java/com/avirup/elmobdscanner/VehicleKnowledge.kt), [RideReplay.kt](../../app/src/main/java/com/avirup/elmobdscanner/RideReplay.kt) and [ReviewStore.kt](../../app/src/main/java/com/avirup/elmobdscanner/ReviewStore.kt) load definitions, compare independent rides and record decisions. | Read access to saved evidence and a versioned review store. No live scanner is required. |

A concrete example of the coupling is the `DIAGNOSTICS` build flag. It currently affects the address supplied to `Pairing.identify()` and the capability lookup. Disabling advanced tools can therefore affect everyday vehicle identification. In the other direction, a saved Hyundai capture setting can change what an ordinary Record action runs. These dependencies should be removed at their source.

## Part II. Proposed modular backend

### 7. Separate access to the scanner from the choice of requests

The connection manager grants one operation access to the scanner. The transport serializes exchanges and timestamps each reply. During normal use the adaptive engine chooses requests. During Diagnostics the active test is the sole command producer. Both can reuse transport and decoding utilities independently.

```mermaid
flowchart TB
    Home[Home and connection controls] --> CM[Connection manager]
    Screens[Dashboard and Live Data] -->|display demand| Daily[Everyday polling engine]
    Trip[Ordinary recording session] -->|recording demand| Daily
    Discovery[Basic discovery and identity] -->|bounded requests| Daily
    Tools[Diagnostics UI] --> DX[Diagnostic workflow]
    DX --> Script[Scan, benchmark or research strategy]
    Daily -->|ordinary access| CM
    Script -->|exclusive access| CM
    CM --> Wire[Single Bluetooth transport and prompt reader]
    Wire <--> Scanner[Scanner and vehicle]
    CM -->|reply to current owner| Daily
    CM -->|reply to current owner| Script
    Daily --> Values[Validated observations]
    Script --> Result[Operation text results]
    Values --> Screens
    Values --> Trip
    Script --> Evidence[Diagnostic evidence and reports]
    Evidence --> Archive[(Local files and session index)]
    Trip --> Archive
    Review[Offline review and replay] <--> Archive
    Evidence -->|verified plan after completion| Plans[(Capability and plan store)]
    Plans -->|matching saved plan| Daily
```

Only one path through the connection manager is active at a time. The manager returns each reply to its owner. Diagnostic samples go exclusively to the test result and evidence files. They never update ordinary gauges, graphs, trip calculations, auto-start logic or the ordinary polling history. After a successful test, a verified capability or tuning plan may be saved for a future ordinary session.

### 8. Ownership and dependency rules

| Proposed owner | Owns | Boundary and reason |
|---|---|---|
| Application and `AdapterLink` facade | Construction, lifecycle wiring and temporary compatibility for existing callers | Keep existing screens functioning during migration. Gradually give Home, History, Live Data and Diagnostics narrower interfaces. |
| Scanner transport | Bluetooth socket, reader, prompt framing, monotonic send and receive times, closing blocked I/O | Expose a bounded exchange through the connection manager. No feature receives the socket, output stream or prompt slot. |
| Connection manager | Selected device, connection attempt, scanner initialization, current access owner, active adapter settings, cancellation and recovery | Own the decision to admit, end or reject an operation. It has no widget list, research block list, fuel model or PID frequency table. |
| Identity and capability service | Scanner facts, protocol, responder maps, vehicle match, verified pair-specific plans and invalidation | Works even when Diagnostics is absent. Explicit diagnostic results can improve later ordinary operation through this service. |
| Everyday polling engine | Essential monitoring, ordinary discovery after negotiation, widget demand, Live Data priorities, recording demand, grouping, deadlines and backoff | A single continuous schedule for ordinary use. No research experiment or parked fault routine runs inside it. |
| Ordinary measurement processor | Shared standard decoders, eligible manufacturer definitions, derived measurements, validity, freshness and rolling history | Consumers see source, timestamps, units and validity. Diagnostic experiments cannot silently populate ordinary measurements. |
| Trip recorder and phone capture | Session clock, selected streams, Android foreground service, sensor subscriptions, markers, writes, gaps and finalization | A recorder consumes observations. Starting or stopping it changes demand without replacing the ordinary polling engine. |
| Diagnostics | Scan scripts, eligibility for each tool, experimental definitions, sampling strategies, trial statistics, diagnostic reports and multi-ride evidence | Depends on a connection contract and selected common services. Every live test owns its command plan, results and evidence. It runs independently of the ordinary scheduler and trip logger. |
| Recording repository | Completed session lookup, recovery, export and deletion | History and offline replay can run disconnected. Active writers retain sole ownership until close. |
| Vehicle profile store | User-entered vehicle name, plate, maintenance, fuel and odometer records by verified vehicle | Prevents the previous car's profile appearing when a scanner moves between cars. Preserve legacy entries pending a reliable association. |

**Where shared code belongs.** Move reusable CAN framing, ISO-TP assembly, standard PID formulas, transaction types, clock utilities and basic latency statistics into common Kotlin packages. Today some of these live in `PollingLab.kt`, `Diagnostics.kt`, `EonComparison.kt` and `Research.kt`. Move pairing and plan data types out of the scheduler where needed. The everyday engine should compile against common data types without importing a Hyundai test or a diagnostics screen. Diagnostics can opt into standard decoders, a CSV writer or a polling policy individually.

Start with Kotlin packages and explicit constructor dependencies inside the current Android app. A future Gradle module split can enforce the same boundaries once they are stable. Keep the existing SQLite files and CSV format. Give each feature a narrow repository interface so sharing a database file does not grant it control of another feature's tables.

### 9. Exclusive diagnostic capture

The following rule applies to fault scans, snapshots, benchmarks, optimization, manufacturer surveys, parked experiments and diagnostic drives. **Every scanner exchange during capture must be attributable to a step in the active test.** Sharing a connection does not give another screen permission to read or poll it.

#### What the driver sees

Starting a test opens its own text results screen. Show the test name, current step, requested results, relevant counts, any reason for interruption and the final outcome. Keep a Stop action available. Long captures can update the text as replies arrive. Rendering a result must never trigger another request. Omit gauges, graphs, general PID lists, dashboard widgets and unrelated status readings.

For example, a block timing test could show the following illustrative output. The numbers are examples only.

```text
Block 2102 timing
Collecting  18 of 30 replies
Valid replies  17
Incomplete replies  1
Median response time  284 ms

[Stop]
```

Keep raw replies, timestamps and other requested evidence in the diagnostic session for later review. A raw inspection test may display the requested bytes as text. The live presentation does not limit the detail saved for analysis.

#### What each test controls

Define the commands, eligible ECU, order, repetitions, cadence, timeouts, retries, prerequisites, stop conditions, result fields and evidence requirements for each operation. A test may explicitly use a scheduling algorithm as the subject of a benchmark. It never inherits ordinary demand or a running ordinary scheduler.

| Test | Permitted work during that operation |
|---|---|
| Block timing | After the declared identity, addressing and parked checks, repeat only the selected block during the timed interval. Include any required guard checks in the plan and account for their time separately. |
| Synchronized comparison | Request the selected block and only its declared reference PIDs in the specified sequence. Report the separation between observations. |
| Fault scan | Request only the services and readiness or freeze-frame data included in the scan. Apply its own stationary checks. |
| Guided before, drive and after | Each active phase has its own test plan and text results. The drive phase records a diagnostic session. Link the three outputs by workflow ID. |
| Polling benchmark | Use the specified control and candidate workloads, adapter configuration and timing. Preserve the previous verified plan if the trial is incomplete. |

There is no automatic RPM heartbeat, speed check for widget editing, adapter voltage refresh, continuation scan, capability refresh or ordinary recording minimum. A test that needs RPM, speed, ignition state or periodic stationary checks must declare them. Keep required vehicle and safety checks. Abort with a textual reason if a prerequisite cannot be verified. Ordinary GPS and motion preferences do not start sensor capture here. A test requesting phone data must declare the source and respect its permissions. Session timing remains available.

#### Entry, ownership and return

Use a temporary **lease** that identifies the operation and physical connection permitted to exchange commands. The connection manager enforces exclusivity even if a screen or delayed callback tries to bypass navigation restrictions.

| State | Behaviour |
|---|---|
| Browsing Diagnostics | Reading reports, configuring a test or replaying files requires no live lease. |
| Ordinary recording active or starting | Decline the test start and let the user stop and save the trip first. Never terminate a trip silently or queue a surprise start. |
| Preparing | Atomically block new ordinary starts, including auto-start. Stop the heartbeat, release display demand, cancel queued ordinary work and drain the current exchange. Leave unresolved discovery ranges unknown. Do not extend the original discovery deadline. |
| Running | Grant the lease only on a clean connection. Run the test's declared steps. Disable Dashboard, Live Data, ordinary Record and other test starts. Route attempts to open those screens back to the active text result. |
| Background or screen recreation | Keep ownership with the operation. Reattach to its results on return. A background-capable diagnostic drive uses its own session and notification. Backgrounding must never start normal capture. |
| Finishing or cancelling | Stop scheduling test requests, settle or invalidate the last exchange, save the outcome once and close the evidence files. Restore and verify the adapter configuration before releasing control. |
| Complete | Leave the final text available. Re-enable ordinary features after cleanup. Recompute demand on return, wait for fresh samples and preserve a gap in history. Do not start a trip merely because the test ended. |

```mermaid
sequenceDiagram
    participant U as User
    participant C as Connection manager
    participant P as Everyday engine
    participant D as Diagnostic operation
    participant E as Scanner
    U->>C: Start selected test
    C->>P: Suspend all ordinary work
    P-->>C: Last exchange settled
    C->>D: Grant exclusive access
    loop Only steps in the active test
        D->>C: Request command with deadline
        C->>E: Send one command
        E-->>C: Reply and prompt
        C-->>D: Return timed response
        D-->>U: Update operation text
    end
    D->>C: Finish or cancel and close capture
    C->>E: Restore changed settings if needed
    E-->>C: Confirm configuration
    C-->>U: Release access and retain final results
    U->>P: Return to ordinary operation
```

**On failure**, a missing prompt invalidates the slot. Discard late replies and revoke the lease on disconnect. Never send a reset into an unresolved exchange. If restoration fails, require clean reinitialization before ordinary polling. The proposed default is to mark the test interrupted, save partial evidence and require an explicit restart. The previous verified plan remains intact. Setup and restoration exchanges belong to the handoff or declared test setup and must be excluded from measured throughput.

### 10. How an optimization benefits ordinary driving

Suppose Diagnostics tests a four-PID group with one scanner. It runs controlled trials, checks that all requested values come from the expected ECU in the correct order, and compares measured throughput, gaps and errors against a control. The tool can run a copy of the everyday policy as a comparison without changing the active trip scheduler.

Publish only the verified result through the capability service. Store the exact group, applicable protocol, responder, firmware and pairing, required adapter settings, timing observations and verification date. Evidence from a failed trial remains a diagnostic result. It must not retire individual PIDs that work independently.

On the next matching connection the everyday engine can use that plan offline. A different adapter starts conservatively with up to three compatible PIDs, falling back to pairs and singles. Without reliable vehicle identification, keep pairing-specific tuning session-only. A failing optimization can be withdrawn without losing the vehicle profile.

**Polling confidence and measurement confidence are independent.** A fast reply to Hyundai block `2102` establishes that bytes can be acquired. It supplies no proof that a particular word is injector duration. Keep raw bytes, proposed interpretations, reviewed JSON versions, independent reference samples and owner decisions in Diagnostics. Revision 4 requires verified manufacturer publication and applicability for ordinary proprietary data. A positive review of an unpublished interpretation alone does not meet that rule.

## Part III. What to change and in which order

### 11. Align the earlier plans with this boundary

The [AdapterLink refactor plan](ADAPTERLINK_REFACTOR_PLAN.md) and [Revision 5](CONNECTION_AND_LIVE_DATA_REQUIREMENTS.md) now incorporate the following decisions. The first column records the earlier proposals.

| Earlier decision | Current decision | Practical consequence |
|---|---|---|
| Revision 4 §5.5 lists explicit diagnostics as a fifth demand source. | Four sources drive everyday polling. Explicit diagnostics use the connection manager directly through an independent operation. During a test the ordinary engine and all ordinary displays are suspended. | An oxygen sensor experiment can run at a controlled cadence without dashboard demand changing its results. |
| The refactor plan gives the polling coordinator serialization and settings responsibilities. | The connection manager enforces exclusive access, command serialization and physical settings. The current strategy requests the settings it needs. | Scans can run with everyday scheduling stopped and still receive timeout and recovery protection. |
| Step 3 puts guided and research requests into the same scheduler. | Each active phase, including a diagnostic drive, uses its own test plan and evidence files. | Ordinary and experimental sessions can share storage and reports without competing polling loops. |
| Earlier architecture calls for a single measurement processor. | Keep one ordinary observation stream and common validated decoders. Allow a separate experimental decoder and evidence stream. | A new proprietary interpretation cannot change the meaning of an old trip or bypass ordinary eligibility. |
| Early designs let a stored research setting change Record. | Ordinary Record always starts ordinary capture. Start experimental collection explicitly in Diagnostics. While it runs, display only the operation’s text results. | Users know which measurements are being acquired. A previous experiment cannot silently change tomorrow's drive. |

### 12. Preserve the everyday contract

The monitoring, recording and recovery rules below apply in ordinary mode. Section 9 governs active diagnostic captures.

- **Connection.** Keep Home's Bluetooth, Scanner and ECU stages. Try ATI, reconnect once and retry on communication failure, then reset on a usable link and retry. A responsive unidentified adapter can proceed. Collect optional identity fields as specified in Revision 4 §2.1. Basic matching and cached capability access must work even with diagnostic tools disabled.
- **Progressive discovery.** Maintain per-responder support maps. Once a usable map arrives, allow live display and recording. After negotiation aim to finish within five seconds and stop automatic discovery at ten seconds. Prioritize the first live request before optional slow requests. A single serial link cannot preempt a command already in flight. Preserve partial results and isolate late replies. Attaching a verified identity later must preserve session ID, original timestamps and source history.
- **Ordinary demand.** Combine essential checks, visible dashboard dependencies, Live Data rows and recording minimums at the highest requested rate per input. Expand dependencies before grouping. Keep discovery within the ordinary command stream. Use the P1–P4 rules and approximately 300 ms scrolling delay in §5.6. Keep rate targets and capacity reduction order in §§5.7–5.8 as the reference.
- **Display.** Keep all three dashboards and both orientations. Retain unavailable widgets with their label, unit and dash. Preserve valid zeroes. Track last attempt separately from last good sample. Live Data uses one ordered list with expandable histories. A visible widget can request an eligible signal only while ordinary polling owns the connection.
- **Phone and background operation.** Clock and monotonic timing are mandatory. GPS defaults on with permission unless explicitly disabled. Keep permission, preference, provider and fix state separate. Motion sensors remain opt-in. Screen-off removes display demand while active recording continues. A scanner interruption marks a gap and leaves eligible phone logging active. If continuity cannot be established, suspend ECU capture and allow saving the partial trip.
- **Diagnostics and research.** Preserve the [Phase 4F workflows](PHASE_4F_IMPLEMENTATION_PLAN.md), versioned [vehicle knowledge](VEHICLE_KNOWLEDGE.md), block coverage reports, verification, approvals and replay. Keep tool availability separate from ordinary identification and capture. No billing or licensing work is needed for this separation.

### 13. Migration sequence

Keep `ScannerApp.link` as a compatibility facade during migration. Existing Compose properties can delegate to a new owner. Avoid duplicating writable state in the facade and the extracted component.

| Step | Move or change | Condition for completion |
|---|---|---|
| 1. Completed files | Move analysis, report reading, export, deletion and recovery into the recording repository. Keep active writers with the session. | History and offline review work without an active scanner. Existing CSV, ZIP, motion sidecars and report links still resolve. |
| 2. Common primitives | Move transaction types, framing, basic decoding, timing and pairing value types out of feature-specific files. Keep the existing decoding rules. | Both ordinary and diagnostic clients can decode a standard response without a dependency on the other feature. |
| 3. Scanner access | Extract Bluetooth lifecycle, the initial ATI reader, prompt exchange, timeouts, settings tracking and cancellation. Route every existing command path through the manager. | One reader, one pending exchange and one valid owner. An old callback cannot affect a new connection. |
| 4. Break up `record()` | Extract writer lifecycle, measurement processing and operation dispatch. Distinguish ordinary trip, phone-only capture, parked operation and diagnostic drive explicitly. | A parked scan can save its own report without starting an ordinary trip. Stop and cleanup are safe when requested twice. |
| 5. Independent Diagnostics | Move task selection, experiment setup, research scheduling, safety checks and result handling behind a Diagnostics entry point. Route each tool through a scoped lease. | Every live test runs with ordinary polling and recording disabled. Cancelling a benchmark returns the scanner in a known state or forces recovery. |
| 6. Ordinary acquisition | Unify preview and recording schedules. Implement progressive discovery, capability matching, eligibility, demand and failure handling. | Starting Record during discovery keeps one command stream and one trip. Changing the scanner never reuses an unrelated plan. |
| 7. Migrate callers | Give Home connection state, monitoring screens ordinary samples, History a repository, and Diagnostics its own operation state. Move research controls out of ordinary settings. Enforce the active test screen on navigation and recreation. | The ordinary build can connect, identify, poll and record without loading any experimental implementation. |

Use separate commits for moving existing behaviour and changing policy. Keep the old preferences and file readers usable during migration. A rollback should restore a previous implementation without discarding rides, research assessments or user layouts. The original structural estimate predates independent diagnostic ownership. Re-estimate the handoff and diagnostic drive work after step 3, counting the overlapping Revision 4 work once.

### 14. Evidence needed before calling the separation complete

The [Revision 5 checks](CONNECTION_AND_LIVE_DATA_REQUIREMENTS.md#7-acceptance-checks) cover ordinary operation. Add these scenarios to the future manual review of the module boundary.

| Scenario | Expected evidence |
|---|---|
| Diagnostics unavailable | A known scanner and ECU still match, ordinary readings appear and a trip exports successfully. |
| Offline report with Bluetooth off | History, research replay and exports open without initiating a connection. |
| Fault scan from an idle dashboard | The final ordinary prompt is consumed before the first scan command. No heartbeat is inserted inside the scan. |
| Benchmark requested while recording | The same trip continues. No adapter timing or addressing commands are issued by the benchmark. |
| Attempt to open Dashboard or Live Data during a diagnostic drive | Only the current test text and controls are accessible. No diagnostic samples appear in ordinary history or trip files. |
| Run a single-block test with ordinary GPS, auto-start and many widgets enabled | Compare the command transcript with the declared test steps. No extra requests, ordinary sensor logs or automatic trips occur. |
| Rotate, background and reopen during a diagnostic capture | The same operation owns the connection and shows its own text. No duplicate run or ordinary heartbeat starts. |
| Return to ordinary use after completion | Settings are restored, stale pre-test values are invalidated and fresh ordinary samples resume without backfilling the gap. |

| Cancel or unplug during a diagnostic setting change | Late replies are rejected. Ordinary polling waits for verified restoration or a clean reinitialization. The previous valid plan survives. |
| Older vehicle without VIN | No profile or previous tuning is guessed. A dropout preserves the partial log and phone continuity without silently attaching a different ECU. |
| One scanner moved between cars and two scanners used on one car | Vehicle records follow verified vehicle identity. Measured polling performance follows the specific pairing. |

This report is based on source inspection. It describes proposed behaviour and future evidence. Android lifecycle behaviour, adapter timing, multiple ECU responses and recovery still need device and vehicle observations.
