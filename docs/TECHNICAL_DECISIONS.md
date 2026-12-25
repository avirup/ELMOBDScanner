# Technical decisions and architecture

This document covers how the app is built, which decisions shape it, which of them may not be the best choice, and what I suggest. The review covered `1755b6c` (Alpha 30C, 24 December 2026). Later batches are noted where they change it.

- **Decision** means you have settled it.
- **Suggestion** is review advice that you have not adopted. It does not change a decision.

See also the [project overview](PROJECT_OVERVIEW.md) and [status, bugs and refactors](BUGS_AND_REFACTORS.md).

## Decisions worth another look

These choices work today but carry a cost. You have already ruled on the first three, so they stand. The rest are open.

| # | Current choice | Why it may not be the best | Suggestion |
|---|---|---|---|
| 1 | **No tests in the repository** (015) | Batches 30B and 30C each wrote a temporary test harness, used it and discarded it. The next batch cannot tell whether it broke what they checked | Next time, commit the harness instead of discarding it. That adds little work and no new policy beyond keeping the file |
| 2 | **Research features come before everyday fixes** (016) | The slow-polling bug affects normal trips but would wait until Alpha 33 | Fix the storage half of it in 30D, which already changes that storage. See [B1](BUGS_AND_REFACTORS.md#b1-one-failed-group-slows-polling-permanently) |
| 3 | **Clean car-specific defaults from the code only** (018) | Old commits keep earlier values | Accept it knowingly, or make the repository private. Editing history gets harder as copies spread |
| 4 | **One failure rejected a group** (changed) | Cheap adapters drop replies at random. Revision 5 asks for a fallback after *repeated* failures | Built after 30H4. Three failures in a row reject a group for that connection. A missing prompt is handled separately, see [B1](BUGS_AND_REFACTORS.md#b1-one-failed-group-slows-polling-permanently) |
| 5 | **Hyundai knowledge sat inside general code** | Decision 002 says the engine is generic, yet 29 of the 68 source files mentioned the Eon | Settled by decision 022 and done in 30H3. No source file names a car |
| 6 | **One entry point for screens and the recording service** | Connection, discovery, preview and recording used to share one large file | Decision 032 implemented in 30H1b. Each now has its own controller |
| 7 | **All 68 source files share one package** | Nothing stops a screen from calling the transport directly | Split into packages when a batch already moves the files. The one separate Gradle module, `vehicle-files`, exists so the build can check vehicle files with the app's own code |
| 8 | **Two polling schedules, preview and recording** | Learned timing and sample age are lost at the handover | Alpha 33 already covers this |
| 9 | **The app has no complete backup** | Android backup is off, which protects privacy. But uninstalling or losing the phone loses trips, fuel log and service records, and the last two cannot be exported at all | Add one "Back up everything" file, saved wherever you choose |
| 10 | **Builds are signed with a debug key** | If that key is lost, an update cannot install over the old app, and uninstalling deletes the data | Create and safely store a release key before anyone else installs the app |
| 11 | **The version stays "Alpha 29" through 30B and 30C** | Three different builds report the same version, so a bug report cannot be traced to a build | Show the Git commit in Settings. Leave the version number alone if you prefer |
| 12 | **The Diagnostics-disabled build has no saved vehicle identity** | Automatic reconnection silently stops working in that variant | Done in 30H4. Both builds read and remember it |

## Decision register

### Decisions made on 24 December 2026

| ID | Decision | What it changes |
|---|---|---|
| 014 | Three current documents replace the overlapping set. Old files move to [`docs/archive`](archive/README.md) | Update these three files at each batch. The archive is reference material |
| 015 | Keep no automated tests or CI in the repository | Checks stay manual and per batch. Risk: a regression in decoding or polling is found on the road, or not noticed |
| 016 | Keep the current Alpha 30 to 34 order. Fix each bug when its area is reached | 30H4 is implemented. 30I is next. 30H was revised by decisions 022 to 032. [Each bug](BUGS_AND_REFACTORS.md#bugs) names the batch that reaches it |
| 017 | Your approval is enough to use a vehicle-specific reading as a fallback | The evidence checks must pass first. The reading must be labelled and used only when the standard one is missing. Replaces the publication rule in Revision 5 §3.3 and backend report §10 |
| 018 | Remove car-specific profile defaults from the source, without rewriting Git history | Done in 30H3 |
| 019 | Build for you first and others later | The design stays generic. Distribution and pricing stay open |
| 020 | For a car without a VIN, ask the driver to confirm it once | Settings may then be remembered for that car, adapter and matching ECU details, marked as user-confirmed. Replaces the session-only rule |
| 021 | Support several cars, planned with Alpha 32 | Decision 031 brought this forward. Done in 30H4 |
| 022 | The app contains nothing specific to one vehicle | The vehicle file format is redesigned to carry what the code holds today. See [vehicle files](archive/alpha-30/VEHICLE_FILES.md) |
| 023 | The Eon becomes a separate file that you import | It is kept in the repository as data, apart from the code. Decision 030 replaces the part about not packing it in the app |
| 024 | Breaking compatibility is acceptable, with a clean start | Done in 30H3, which cannot open older recordings, research, approvals or polling plans. It offers a ZIP of the old files before deleting them |
| 025 | One vehicle file format for every car. Online files come later | The format covers other protocols, modules and car types. No network work in Alpha 30, so the app keeps having no internet permission. A [design note](archive/alpha-30/VEHICLE_CATALOGUE.md) is kept for later |
| 026 | A vehicle file may make the app send read requests | Only within the [fixed request limits](archive/alpha-30/VEHICLE_FILES.md#what-a-file-may-ask-the-app-to-send). Replaces the rule that files can never add a request |
| 027 | Every car is paired with generic questions first. A vehicle file is an optional second step for more ECU blocks | Standard features never depend on a file. See [the order](archive/alpha-30/VEHICLE_FILES.md#from-pairing-to-extra-readings) |
| 028 | A file may be used when the exact software version is not listed | You pick the car by name and one parked check must pass. See [matching](archive/alpha-30/VEHICLE_FILES.md#matching-a-car) |
| 029 | The first two vehicle files are the Eon and the Tata Nexon petrol | Written in 30H1. The Eon file uses existing evidence. The Nexon is a draft, because nothing has been recorded from one. See [first two files](archive/alpha-30/VEHICLE_FILES.md#first-two-files) |
| 030 | As many vehicle files as possible come with the app | The code still names no car. A new install has no car chosen, but it can recognise the bundled ones. Each file needs a real source and a licence that allows sharing. See [bundled files](archive/alpha-30/VEHICLE_SELECTION.md#files-that-come-with-the-app) |
| 031 | The vehicle name on Home opens one list of all supported vehicles. Your own car is one of them: a global vehicle file plus a local profile with your details, such as the vehicle number | Personal details never go into a vehicle file. The app warns if the connected vehicle looks different. Several cars move from Alpha 32 to 30H4. See [choosing a vehicle](archive/alpha-30/VEHICLE_SELECTION.md) |
| 032 | Finish the `AdapterLink` refactor between 30H1 and 30H2 | Structure only, with no change in behaviour. Faster discovery and the shared polling schedule stay in Alpha 32 and 33. See [30H1b](archive/alpha-30/IMPLEMENTATION_PLAN.md#30h1b--finish-the-adapterlink-refactor) |

Decisions 029 and 030 were built in 30H1, along with the format for 025 and the matching for 028. 30H1b implemented 032. 30H2 implemented 026 and 028, and 020 for vehicle files only. 30H3 implemented 018, 022, 023 and 024. 30H4 implemented 021 and 031, and the confirmation in 020. The rest of 017 remains open. So do reconnection for a car without a VIN (020) and the online part of 025.

### Decisions already in force

| ID | Decision | Assessment |
|---|---|---|
| 001 | Offline app with local history and exports | Sound. Add a full backup (row 9) |
| 002 | Generic engine with vehicle definitions matched before use | Sound, only partly followed (row 5) |
| 003 | One scanner owner, one request at a time | Sound and well enforced. ELM327 adapters cannot do more |
| 004 | A diagnostic test has the scanner to itself | Sound. 30C largely delivers it. One gap remains in [B2](BUGS_AND_REFACTORS.md#b2-a-diagnostic-drive-can-slow-later-trips) |
| 005 | Short, progressive discovery: aim for 5 s, stop at 10 s | Sound, not built. Discovery still blocks the screen |
| 006 | Keep confidence, support, approval and freshness separate | Sound. 017 now settles what approval permits |
| 007 | Keep original samples, timestamps and decoder versions | Sound. This is what makes later research possible |
| 008 | Keep vehicle knowledge separate from adapter performance | Sound |
| 009 | Reviewed offline definition files first, online later | Sound. The importer is suitably strict |
| 010 | Demo stays open, commercial packaging undecided | Fine for now. See the licence note |
| 011 | Simpler everyday screens. GPS is the only phone sensor on by default | Sound, planned for Alpha 34 |
| 012 | Diagnostics journeys: quick scan stays independent, one route per task | Sound. The current screens still have duplicates |
| 013 | Diagnostic defaults: explicit cancel, raw data kept, phone sensors opt-in, discovery limited to 60 s or 30 requests | Sound. The limit is a guess until tried on the car |

### Technology choices

| Choice | Reason | Assessment |
|---|---|---|
| Kotlin, Compose, one app module | Simple build, one developer | Right size |
| Android 8.0 and later | Old phones make good dashboards | Good |
| Bluetooth Classic only | Matches the adapter in hand | Fine for now. "Others later" will need BLE, because many newer adapters use it |
| CSV files plus SQLite indexes | Readable anywhere, survives a crash | Good. Keep it |
| Bounded JSON definitions | New readings without reinstalling. No scripts or commands can be imported | Good |
| GPLv3 licence | Anyone who receives the app may get, change and share its source | You may still sell it, but not keep a distributed version closed. Settle this before accepting outside code. Hyundai field tables are adapted from OBDb under CC BY-SA 4.0 and need attribution. This is not legal advice |

## Architecture today

```mermaid
flowchart TD
  UI["Screens<br/>Home, Dashboard, Live data, Recordings, Diagnostics"]
  AL["AdapterLink<br/>actions and observable state"]
  BT["ConnectionController<br/>Bluetooth and recovery"]
  DS["DiscoveryController<br/>vehicle, support and evidence"]
  LP["LivePreview<br/>polling and engine checks"]
  CC["CaptureController<br/>recording options, start and finish"]
  DC["DiagnosticsController<br/>test selection, progress, results"]
  OD["OperationDispatcher<br/>admits one operation at a time"]
  CE["CaptureExecution and CapturePipeline<br/>run the trip or test, decode replies"]
  SC["ScannerConnection<br/>Bluetooth, one request at a time"]
  RS["RecordingSession and writers<br/>files, clock, phone sensors"]
  DB[("CSV files<br/>recordings.db, readings.db")]
  UI --> AL
  UI --> DC
  AL --> BT
  AL --> DS
  AL --> LP
  AL --> CC
  BT --> SC
  DS --> SC
  LP --> SC
  LP --> OD
  CC --> OD
  DC --> OD
  OD --> CC
  CC --> CE
  CE --> SC
  CE --> RS
  RS --> DB
```

| Part | Main files | Job |
|---|---|---|
| Scanner access | `ConnectionController`, `ScannerConnection`, `ScannerExchange`, `ScannerSettings` | Owns the Bluetooth link. A lease names the current owner. A missing prompt ends the connection, so a late reply can never answer the wrong request |
| Chosen vehicle | `Garages`, `Vehicle`, `CarCheck` | Holds the local profiles and the choice on Home, and compares each connection with it. During a mismatch the car is handled as unknown |
| Discovery and identity | `DiscoveryController`, `Discovery`, `VehicleMatching`, `PairingStore`, `CapabilityStore` | Lists supported readings. Builds a hashed key from VIN, adapter, firmware, bus, support maps and calibration |
| Everyday polling | `LivePreview`, `TunedSchedule` in `Adaptive.kt` | Picks the next request from screen demand, age, cost and past failures |
| Tests from vehicle files | `VehicleTests`, `VehicleTestPlan`, `VehicleTestRunner`, `EcuMessages`, `BlockReplies` | Picks the file for the connected car, fixes the plan, runs it and checks every reply. Contains no vehicle details |
| Diagnostic polling | `DiagnosticDrive`, `StandardSurvey`, `Optimizer`, `PollingLab` | Each test has its own fixed plan, separate from the dashboard |
| Admission | `CaptureController`, `OperationDispatcher`, `CaptureOperation` | Allows one operation, or explains the refusal |
| Decoding | `Telemetry`, `Definitions`, `MeasurementCatalogue`, `OlderRecords`, and the `vehicle-files` module | Turns replies into readings with source, unit and quality |
| Recording | `RecordingSession`, `RecordingWriter`, `PhoneRecorder`, `RecordingService` | Foreground service, one clock, files, crash checkpoint |
| Storage and history | `RecordingRepository`, `RecordingIndex`, `SessionStore`, `ReviewStore` | Repair, index, review, export and delete |

### How a reading reaches the screen

1. The schedule picks a request, for example `010C0D0B` for RPM, speed and MAP.
2. `ScannerConnection` sends it and waits for the adapter's prompt.
3. The reply is checked for the right ECU, length and order, then split into readings.
4. `LiveWindow` shows a reading only if it is valid, fresh and from one ECU.
5. The same reading is written to the trip file with its request and response times.

### Rules that must hold

- One scanner owner and one outstanding request.
- A running trip is never interrupted by a test.
- A failed or mismatched reconnection never joins two cars in one file.
- A lost prompt means a new connection before the next command.
- Vehicle files may add read requests only within the [fixed request limits](archive/alpha-30/VEHICLE_FILES.md#what-a-file-may-ask-the-app-to-send). They can never add any other command. The runner refuses anything that was not in the confirmed plan.
- Database changes only add. Existing trips must stay readable. Decision 024 made one exception, in 30H3. The rule applies again to everything recorded since.

### Where data is kept

| Store | Contents |
|---|---|
| Private `recordings/` and `reports/` folders | One main CSV per trip, with GPS, motion and event files beside it |
| `recordings.db` v2 | Trip index, local profile and vehicle file for each recording, the car you gave a recording to later, evidence and your review decisions |
| `readings.db` v1 | Vehicle, ECU, adapter, past request results and saved polling plans. Identifiers are hashed |
| `vehicle-files.db` v2 | Imported vehicle files, files chosen before 30H4, checks a car passed and earlier block replies. Private replies are never kept here |
| App preferences | Layouts, settings, crash checkpoint. One set for each local profile with its details, fuel and service records, gear ratios and remembered car. The VIN is kept only in scrambled form |

Storage from before 30H3 (`sessions/`, `diagnostic-reports/`, `sessions.db`, `capabilities.db`) is never opened. It stays on the phone until the driver deletes it, and can be saved as one ZIP.

Raw logs can contain the VIN and location even though the database hashes them.

## Suggested architecture

The Alpha 30 to 33 plan already points in a good direction. I suggest four additions.

1. **Separate the core from Android.** Put decoding, discovery, schedules, definitions and evidence rules in a package with no Android or Compose imports. Much of it already runs on a plain computer, as my checks did.
2. **Make "Vehicle" a real object.** One record would hold the identity source (VIN or user-confirmed), profile, fuel log, ECU details and approvals. Decisions 020 and 021 both need it, so design them together. 30E defines VIN-derived and provisional identity. Alpha 32 owns the confirmation screens.
3. **Record who produced each piece of evidence.** Mark every stored request result as ordinary, diagnostic or optimizer. Ordinary polling should learn only from the first kind and from verified optimizer plans. 30D records the origin on runs and keeps mixed legacy evidence read-only.
4. **Give approved fallbacks one route.** To honour decision 017, the ordinary schedule must request a manufacturer block only when a widget needs a reading, the standard source is missing, and an approved field matches this car. The value then passes through the same freshness and label checks as any other.

```mermaid
flowchart LR
  S["Standard reading"] --> E{"Eligibility check<br/>Alpha 31"}
  A["Approved vehicle-file reading"] --> E
  E -->|"standard is fresh"| W["Dashboard, normal label"]
  E -->|"standard missing,<br/>approval valid"| F["Dashboard, labelled fallback"]
  E -->|"neither"| D["Dash"]
```

## Details still to be settled

30F ranks parked comparisons only. The selected references express the goal. Local diagnostic evidence changes request order without changing decoder confidence, approvals or ordinary polling. See [ranking and scope](archive/alpha-30/VEHICLE_MATCHING.md#30f-implementation).

30E keeps missing VINs provisional. The in-memory confirmation scope includes adapter ID, firmware, protocol, responder, calibration and support pages. Any difference invalidates that scope. Matching details alone cannot enable saved settings or reconnect.

| Question | Needed by | My recommendation |
|---|---|---|
| Should each car have its own dashboard layout? | After 30H4 | Not at first. Share layouts and show a dash where a car has no reading |
| Which details must match for a user-confirmed car? | Built in 30H4 | Protocol, ECU, calibration and support maps, as recommended. The app asks again if any changes. The adapter is not compared on Home, so a new scanner asks nothing. Saved polling settings still belong to one scanner |
| Should automatic reconnection work for a user-confirmed car? | Alpha 32 | Yes, within the same trip and only if every known detail matches |
| How close must a vehicle-file reading be to the standard one, and in which driving conditions, before it can be approved? | 30J | Let each vehicle file state a tolerance for each reading, and keep the present minimum of three rides. The app cannot approve anything until this is settled |
| How is an approved fallback labelled on a small gauge? | Alpha 31 | A small marker on the widget, with the source on tap |
| What happens to a fallback that conflicts with the standard reading? | Alpha 31 | Suspend it, as the code already does for research drives, and tell the driver |
| Does the existing fuel log belong to the first car added? | Built in 30H4 | Yes, after asking once |
| Closed paid version, or open source? | Before accepting outside code | Decide the licence first |
