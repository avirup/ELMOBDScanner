# Rebuild: design, decisions and progress

This is the main document for the rebuild. It says what is being built, why, and how far it has got. Update it whenever a decision, a file or a status changes.

Step 1 is implemented and awaits a real adapter. No later step waits for it, because the app must suit any adapter. See [progress](#progress).

## What this is

ELMOBDScanner is being rebuilt from its requirements. Connection and discovery come first. Recording, polling, diagnostics and history will be designed later on the new base.

The old app is a reference for requirements, observed behaviour and known faults. The new code does not depend on its implementation, databases or file formats, and does not read its data.

| | Old app | Rebuild |
|---|---|---|
| Branch | `main` | `rebuild` |
| Last version | Alpha 30H4, commit [`9eb7e0f`](https://github.com/avirup/ELMOBDScanner/tree/9eb7e0fe03b51be000e2a2a4056b1443866c016e) | See [version numbers](#version-numbers) |
| Application ID | `com.avirup.elmobdscanner` | `com.avirup.elmobd` |
| Name on the phone | ELMOBDScanner | ELM OBD 2 |

Both can be installed on one phone. Only one can use the adapter at a time. Keep recording trips in the old app until recording is rebuilt.

Useful parts of the old documentation:

- [Connection and live data requirements](https://github.com/avirup/ELMOBDScanner/blob/9eb7e0fe03b51be000e2a2a4056b1443866c016e/docs/archive/CONNECTION_AND_LIVE_DATA_REQUIREMENTS.md), sections 1 and 2. The timing limits there still apply.
- [Status and bugs](https://github.com/avirup/ELMOBDScanner/blob/9eb7e0fe03b51be000e2a2a4056b1443866c016e/docs/BUGS_AND_REFACTORS.md)
- [Project overview](https://github.com/avirup/ELMOBDScanner/blob/9eb7e0fe03b51be000e2a2a4056b1443866c016e/docs/PROJECT_OVERVIEW.md), including what was measured on the Eon

## Progress

| Step | Build | Finished when | State |
|---|---|---|---|
| 1 | Adapter check | The real adapter connects, gives its identity reliably, and the [open questions](#questions-for-the-real-adapter) are answered | Implemented. Phone and adapter validation pending. |
| 2 | Protocols, reply decoders, standard measurements and evidence. See the [step 2 plan](#step-2-plan) | They read the raw replies from step 1 and every known protocol layout | Request matching and live sample selection tightened. It closes when `AdapterReportTest` reads a real report from step 1 |
| 3 | Request queue, session and connection. See the [step 3 plan](#step-3-plan) | Requests are ordered, cancelled and recovered within fixed limits, on a simulated adapter with faults | Read commands, ECU deadlines and logging revised. Real adapter checks follow in step 7 |
| 4 | Vehicle files, discovery and live readings. See the [step 4 plan](#step-4-plan) | Live readings appear while discovery continues, and what the car reports replaces what its file says | 4A through 4G are built and reviewed together. Simulated checks pass. Real adapter checks follow in step 7 |
| 5 | Vehicle identity and main ECU. See the [step 5 plan](#step-5-plan) | Known, provisional and multi-ECU cars are handled | 5A through 5D are built. The 5D review and simulated checks are complete. Real car checks follow in step 7 |
| 6 | Local vehicle copies, storage and reconnection. See the [step 6 plan](#step-6-plan) | Saved facts are reused and never move between cars. What a car reports replaces what its file says | 6A through 6D reviewed with step 7. Tests cover rejected matches, immediate disconnects and file failures. Real car checks pending |
| 7 | Finished screens. See the [step 7 plan](#step-7-plan) | Checked on the phone and in the car | 7A through 7E compile and unit tests pass. Phone and car checks are pending. The adapter check is in Settings |
| 8 | Trip recording. See the [step 8 plan](#step-8-plan) | A real drive is recorded with the screen off, survives a lost connection and can be shared | Proposed. Waiting for the owner. Nothing is built |

### Files

About 35 production files are planned for connection and discovery. A file is added when something first uses it.

| Module | Written | Planned |
|---|---|---|
| `obd-core` | `Commands` (typed reads), `ElmDecoder`, `Adapter` (firmware only), `Protocol`, `CanDecoder`, `SerialDecoder`, `ObdDecoder`, `SupportBitmap`, `Measurement`, `MeasurementField`, `MeasurementCatalogue`, `Evidence`, `DiscoveryResult`, `VehicleIdentity`, `MainEcu`, `SavedFacts` and the data file `standard-measurements.json` | |
| `scanner-engine` | `Transport`, `CommandExecutor`, `Exchange`, `RequestQueue` (one worker per connection), `AdapterConfigurator` (per-connection settings and fault handoff), `ScannerSession` (search and page-zero updates), `ReadingReplies` (per-ECU deadlines and reply validation), `ConnectionEngine`, `EventLog`, `Recovery`, `ScannerState`, `Timing`, `DiscoveryEngine` (shared discovery pass, then the identity), `IdentityResolver`, `Choices` (driver decisions and automatic selection notices), `CurrentCar`, `SavedCars`, `CapabilityResolver` (reuses unchanged ECUs), `LiveMonitor` (one worker per monitor) and `LiveSchedule` (per-connection polling and refusals), `ScannerRepository` (discovery and polling for the app, including a fresh vehicle scope after a rejected match), `AdapterCheck` (temporary) | |
| `app` | `ScannerApp` (shared application scope), `MainActivity`, `BluetoothEnvironment`, `BluetoothTransport` (asynchronous socket release), `PhoneClock`, `PhoneConnection`, `ConnectionLog`, and in `ui` `ScannerScreens`, `Theme`, `ConnectionPresentation`, `HomeScreen`, `AdapterPicker`, `ReadingText`, `LiveScreen`, `SelectionNotice` (includes `NoticeTimer`), `CarScreen`, `SavedCar` and `SettingsScreens`. Font, icons and their licences come from the old app. Temporary files are `CheckRunner` and `CheckScreen` | Step 8: `TripService`, `TripsScreen`, `TripScreen`, `TripExport` |
| `vehicle-files` | `VehicleFile`, `VehicleFileReader`, `VehicleJson` (input checks), `BundledFiles` (shared indexed loader for the app and tests), `CarRecord`, `RecordJson`, `CarStore`, the data file `hyundai.eon-0.8-petrol.json` and the list of files `index.txt`. Tests share `BundledTestData` and `vehicle-examples.json` | More vehicle files. A car without a file must still connect |
| `trips` (proposed) | | `Trip`, `TripStore`, `RecordingPlan`, `TripRecorder`, `TripSummary` |

### Step 2 plan

Plain calculation in `obd-core`. It adds no commands. Parts 2A to 2E do not need the adapter. Each part is one commit.

| Part | Files | What it does | State |
|---|---|---|---|
| 2A | `Protocol`, `CanDecoder` | Lists protocols 1 to 9. Reads 6 to 9, joins long replies and checks byte boundaries for each ECU | Done, tests pass |
| 2B | `SerialDecoder` | Checks headers, lengths and checksums on protocols 1 to 5. Keeps damaged lines in order | Done, tests pass |
| 2C | `ObdDecoder`, `SupportBitmap` | Matches a reply to its request: data, refusal, "please wait" or a wrong answer. Checks the length, because protocol 3 cannot notice a lost zero byte. Joins the numbered parts of long answers on protocols 1 to 5. Lists supported readings | Done, tests pass |
| 2D | `standard-measurements.json`, `Measurement`, `MeasurementCatalogue` | Reads and checks the [formula file](#decisions) (R16). One converter turns bytes into values, later also for vehicle files. The 33 standard PIDs produce 36 values | Done, tests pass |
| 2E | `Evidence` | Track each fact and its source. The latest complete, valid reply wins. Do not record conflicts (R08, R15) | Done, tests pass |
| 2F | `ReplayTest`, `AdapterReportTest` | Goes from adapter text to evidence on every protocol, with answers of the owner's car from the old notes. Reads the raw log of a step 1 report as it is | Tests written and pass. The real report is still missing |

- `Framing` owns transport limits. Both support bitmaps and measurements use the same byte checks and unsigned bit extraction. The catalogue checks field positions when loading each PID layout.
- Each ECU tracks its own reply state. Waiting requires an explicit `7F` response with reason `78`. A single PID uses the latest complete payload. A grouped message contributes values only after every field fits.
- Use `Evidence.discovery` for durable values, `Evidence.support` for bitmap facts and `Evidence.live` to select a converted sample by ID. Direct discoveries accept immutable scalars, protocols and support bitmaps. Decoded discoveries require the matching ECU, service and single item. The request is given beside the fact and is not part of it, so that a car can replace the same fact of its file. Only the live path can create a successful sample. A reopened local copy retains its original provenance.
- Damaged, missing and refused replies stay apart, and none of them becomes zero. An unknown protocol or line is reported as unreadable, never guessed.
- Cut, mixed or damaged replies never produce a value. Every ECU is reported. Choosing the main one is step 5.
- CAN replies may be compact or spaced between whole bytes. A damaged frame with a readable address ends only that ECU’s unfinished reply. Completed messages keep their own bytes.
- Both decoders read whole bytes with a limit per frame. Standard OBD replies start with `41 6B` for PWM, `48 6B` for VPW and ISO 9141, or a physical KWP address format (`80` to `BF`) targeting `F1`. The source ECU varies.
- Step 2C uses `BusReply.parts` in order. A damaged serial line interrupts assembly for its apparent source. If the source is unknown, avoid joining across the gap. A damaged header or payload cannot establish a vehicle fact. A complete CAN message appears at its final frame.
- `ObdDecoder` gives one answer for each ECU: data, refused, waiting, damaged or mismatch. A mismatch outranks data from the same ECU, because replies and requests may be out of step. Damaged outranks refused, so a lost line never looks like "unsupported".
- Each bus reply carries its protocol. Step 2C checks the requested IDs and widths before decoding. Service 01 support pages and service 09 item 00 use the same four-byte bitmap. Fault codes come with diagnostics.
- For service 01, merge complete messages by ECU and PID. Only a later valid value for that PID replaces it. A wrong first PID indicates a mismatch. An unexpected later PID can mean a shifted field, so discard that message as damaged. A truncated refusal is also damaged.
- For numbered serial answers, damage discards the affected sequence, including a possible missing final part. Assembly can restart at part one. Unknown-source damage interrupts all sequences already in progress.
- Look up definitions and converted values by stable measurement ID. PID `03` uses the same state table for both fuel systems. Byte A keeps `fuel.status`. Byte B supplies `fuel.status2`, with zero meaning unavailable. Flags retain their numeric mask. Labels are for display only.
- Loading checks field bounds, code ranges, missing markers, shared table references and finite scaling across each raw range. Conversion validates each payload once. Catalogue definitions and results are read-only.
- The formulas were compared with the public PID table on Wikipedia, because the standard itself is not free. Codes that only one of the old app and that table explains are left out, and are shown as a number. The readiness tests in PID `01` come with diagnostics.
- "Not available" is kept apart from zero, for example when an oxygen sensor takes no part in the fuel trim.
- Each fact belongs to a vehicle scope, an ECU where applicable, and a stable discovery ID, support PID or live measurement ID. A vehicle-wide fact such as protocol has no ECU. Never combine facts across these boundaries.
- Current connection evidence takes precedence over saved discoveries, which take precedence over a vehicle file. Within a source, the latest complete, valid reply wins in arrival order even if the clock moves backwards. Failures leave established facts intact.
- PID support is independent of its live value. A complete bitmap can confirm or withdraw support on its own page. A positive bit survives reconnects without a reading. A new connection discards live values and refreshes file-only facts from the current file.
- Refusal codes `11`, `12`, `31` can establish unsupported status for a single discovery request, or for the matching service 01 PID when checking support. They can replace a file assumption but never an earlier known car value. Grouped, unrelated and temporary refusals remain inconclusive. Keep their reason code and retry individual items.
- Tests hold no VIN. Long replies are tested with the calibration ID in the ELM327 data sheet.
- The old notes hold real answers of the owner's car, but not the addresses, lengths or checksums around them. Those parts are rebuilt, so `ReplayTest` proves the meaning of the answers and not the exact text of the adapter.
- To finish 2F, put the raw log of a report in `obd-core/src/test/resources/adapter-reports` as a `.txt` file, without the lines above the log. Until then that one test is skipped, not passed. A recording of the old app has a `raw_reply` column and could serve too, after its VIN and location are removed. It needs a small reader first.
- The tests ran after 2E and again after 2F.

| Protocols | Test data | Proven on a real car |
|---|---|---|
| 1 and 2 | One layout from the ELM327 data sheet, whose checksums were verified. The other is made up from the standard | No |
| 3 to 5 | Made-up replies that follow the standard | No |
| 6 | Data sheet, and answers of the owner's car with rebuilt framing | Partly. Untouched replies are still missing |
| 7 to 9 | Made-up replies that follow the standard | No |

### Step 3 plan

| Part | Responsibility |
|---|---|
| 3A | One executor pairs each command with its prompt. A missing prompt or mismatched reply ends the link. The first loss reason wins. |
| 3B | The worker resets if needed and searches before serving reads. Live and discovery take turns. Equal waiting reads share a decoded result when command, address, protocol, layout and timeout match. Only active polls retain their single commands. Cancellation removes a waiting caller and leaves a sent exchange to finish. |
| 3C | Each connection configures echo, identity, line feeds, spaces, headers, memory, fault clearing when needed and protocol selection in that order. Retry a refusal once. Require headers. Allow three restarts during setup. |
| 3D | A connected adapter and an answering car are separate. Require data, refusal or a valid wait from an ECU. A damaged frame alone cannot establish the protocol. Never guess the protocol. Publish the latest search and successful silence probe to discovery. Only an explicit search retries a silent car. |
| 3E | A new target resets recovery. Retry an initial connection once. If either open succeeded, allow a third try with reset. After setup allow three replacements, refreshing the budget after a minute of operation. Never replay a failed request. |

- The owner approved moving reset and initial search ahead of queued readings. Callers can join startup. A new session starts with an empty queue.
- Search with `0100` for up to 35 s. Once the protocol is known, use the 8 s limit. Confirm the protocol with `ATDPN` after a search. Only hint after `ATM0` succeeds. Automatic reconnects try the last confirmed protocol first and allow fallback.
- `ERR94` and `LV RESET` block CAN until `ATFE` succeeds. Carry unconfirmed faults across automatic retries, even after `ATZ`. For a possible earlier fault, allow one speculative `ATFE` per connection after an unsuccessful search, only if a second attempt remains. Skip it after a known fault clear.
- A restart invalidates settings and identity. Allow 500 ms for a second prompt after `STOPPED`. `UNABLE TO CONNECT` and failed bus initialisation lose the car. `NO DATA` alone does not.
- After three car requests in a row without any ECU, page 0 is asked. If that is unanswered too, the car is `Quiet`, usually because the ignition is off. Readings go on, so the car comes back by itself, and searching again really asks it.
- SAE J1979 allows another five seconds after each pending response. Hold writes during that interval, including protocol identification when the framing is still unknown. A late reply is checked against the original request and completes the same exchange, so its answer is used. Validate the frame before waiting. Each ECU has its own deadline and a final answer ends its wait. Only the protocol confirmed by `ATDPN` supplies evidence.
- Allow 15 s to open. Wait 1 s before retrying, or 3 s after `LP ALERT`. Ignore `ACT ALERT`. Show `Closing` for disconnect or replacement. After 5 s waiting for release, report `ReleaseTimeout` and retain socket ownership. Retry shows `Connecting` and checks release before opening. After a disconnect, `Disconnected` follows as soon as the release ends, however late.
- The connected state carries the session, firmware and car state together, and is the only public place for the last two. The engine delivers wire events asynchronously in order on one clock across attempts. A failed callback loses that event. A full 128-event buffer drops new events so logging cannot stall a request, and a note says how many were lost. Background disconnection belongs to the app (R11).

### Step 4 plan

Approved by the owner on 27 December 2026. All parts are built and tested. The result: connect to any car and see live readings within seconds, while the app finds out what else the car offers. A vehicle file makes that faster and can add readings that are not standard. Everything is plain Kotlin, tested on the simulated adapter. Storage, identity and screens stay in steps 5 to 7.

| Part | Files | What it does |
|---|---|---|
| 4A | `VehicleFile`, `VehicleFileReader` in the new module `vehicle-files`, `Measurement` | Reads and checks the [file format](#vehicle-file-format). Values use the same description as `standard-measurements.json`, with byte order and signed numbers added |
| 4B | `DiscoveryResult`, `DiscoveryEngine` | Asks for each support page that the car announces, and records per ECU what is supported |
| 4C | `CapabilityResolver` | Combines file and car into one list: which reading, from which ECU, with which request, and how the app knows |
| 4D | `LiveMonitor`, `LiveSchedule`, `Commands` | Reads what is wanted, the most overdue first. Keeps value, time and state apart. Groups up to three standard readings on CAN |
| 4E | `Commands`, `AdapterConfigurator`, `ScannerSession`, `ObdDecoder` | Manufacturer reads from one ECU, for files that list them |
| 4F | `ScannerRepository` | The one object the app talks to. Starts discovery and readings on each new session, and keeps discoveries across a reconnect. Tests cover the whole path |
| 4G | The first real vehicle file | The owner's Eon, moved to the new format |

`ScannerRepository` connects the parts. Each explicit connection gets a new vehicle scope. A file chosen while disconnected belongs to the next connection. Switching cars clears the choice. Automatic reconnects keep the scope and choice. The session and its workers stay inside the engine module. On reconnect or a fresh search after an adapter restart, page 0 establishes the current responders. Previously refused pages may be asked again. Saved pages can guide polling only for ECUs heard on the current connection. A changed page 0 withdraws later saved pages for that ECU. A protocol change triggers fresh discovery. Ending a session clears live samples and available capabilities. Wishes name an ECU and a value but no car, so they stay when the car changes. The app gives this object a scope off the UI thread.

The monitor accepts capabilities for its own vehicle scope. Withdrawing a reading cancels a queued request. An exchange already on the wire finishes. Restarts use the same retry and backoff rules as missing replies. The session checks grouped reads against the current CAN bus before sending. Manufacturer requests require the exact file protocol and a responding ECU from the current search. Only that ECU can supply data or ask for more time.

The order gives every car standard readings first (4A to 4D). Each part is one commit with its tests.

#### Vehicle file format

One JSON file for each model, in `vehicle-files`. It comes with the app. `format` is 3, so that a file of the old app (1 or 2) is refused with a clear reason. The car in this example is invented.

```json
{
  "format": 3,
  "id": "example.city-1.0-petrol",
  "version": 1,
  "name": "Example City 1.0 petrol",
  "source": "Where the information came from",
  "licence": "CC BY-SA 4.0",
  "covers": { "make": "Example", "model": "City", "years": [2012, 2018], "engine": "1.0 petrol" },
  "vehicle": { "energy": "petrol", "engineCc": 998, "cylinders": 3 },
  "protocol": "6",
  "ecus": [
    { "address": "7E8", "name": "Engine", "calibrations": ["EXAMPLE-001"],
      "supports": ["04", "05", "0B", "0C", "0D"],
      "reads": [
        { "request": "2101", "bytes": 38, "values": [
          { "id": "engine.idleTarget", "name": "Idle speed target", "bit": 72, "width": 8,
            "factor": 10, "unit": "rpm", "confirmed": false }
        ] }
      ] }
  ]
}
```

- **Only the first six entries are required.** A file may know just the name and engine size. The car fills in the rest, so there is no separate kind of draft.
- **`supports`** lists PIDs defined in the standard catalogue. Their formulas stay in `standard-measurements.json` (R16) and are never repeated here.
- **`reads`** holds what is special to the car. `bytes` counts the data after the service and identifier. The length must match exactly, or the reply is refused as damaged.
- **`confirmed`** says whether a value was compared with a known one on a real car. Every value must say it. The others are shown as unconfirmed.
- **`littleEndian`** and **`signed`** describe numbers with the lowest byte first and numbers below zero. Both are off unless given.
- **`supports` and `reads` need a `protocol`.** Addresses are `7E8` to `7EF`, `18DAF1xx`, or two digits on protocols 1 to 5. Those older protocols can list `supports` only.
- **Same ID, same meaning.** A shared ID keeps its unit, state codes and flag definitions across ECUs and the standard catalogue. Only a confirmed manufacturer alternative may reuse a standard ID. It is used only when the ECU confirms the standard reading is absent. Missing, refused and damaged pages leave that question open.
- **Checked when read.** Unknown entries, wrong lengths, forbidden requests and repeated IDs refuse the whole file and name the entry. A file is at most 256 KiB in UTF-8. Calibration IDs have at most 16 characters. Duplicate JSON keys and ambiguous state codes are rejected. Validated collections are read-only. Tests check every bundled file and require distinct file IDs.
- **Never in a file:** a VIN, plate, adapter command or program code. The reader refuses anything that looks like a VIN, and the identification requests `22F180` to `22F19F`, `2180` and `2181`, because their replies can hold one.
- **Left out until a car needs it:** layouts that depend on another value, repeated items such as battery cells, text, and test plans. Each would raise `format`.

#### The Eon file

[`hyundai.eon-0.8-petrol.json`](../vehicle-files/src/main/resources/vehicles/hyundai.eon-0.8-petrol.json) is the first real file. Each value was checked against the [block map](https://github.com/avirup/ELMOBDScanner/blob/9eb7e0fe03b51be000e2a2a4056b1443866c016e/docs/archive/EON_BLOCKS_AND_POLLING.md) and [catalogue](https://github.com/avirup/ELMOBDScanner/blob/9eb7e0fe03b51be000e2a2a4056b1443866c016e/docs/archive/EON_PARAMETER_CATALOGUE.md) of the old app. They come from one car, so another Eon may differ. The Car screen lets the driver check and change the selected file.

| Values | Evidence | Confirmed |
|---|---|---|
| Engine speed, manifold pressure, coolant, intake air, throttle (`2101`), vehicle speed (`2102`) | 550 to 1,770 pairs each with the standard reading. Median differences 12.75 rpm, 1.27 kPa, 0.25 °C, 0.25 °C, under 0.001 points and 0.5 km/h | Yes |
| Supply voltage (`2101`) | 573 pairs, median difference 0.076 V, but up to 1.18 V | No |
| Idle speed target and three sensor voltages (`2101`), oxygen sensor (`2102`) | Plausible values, never compared closely enough | No |
| Injection count (`2102`) | Follows engine load. The time for each count is not known | No |
| High beam, closed throttle (`2103`) | High beam only on night drives. Throttle median 7.84 % when closed, 15.29 % when not | No |
| Air conditioning, cooling fan (`2104`) | Matches what the driver saw. Other codes stay unknown | No |
| Gear (`2110`) | Follows five speed ratios, with few samples in fifth. Zero was seen while moving, so it is not called neutral | No |

- A confirmed value has the ID of the standard reading and is used only if an ECU lacks that reading. An unconfirmed one has its own ID, so a guess never appears as the real thing.
- **Left out of the old file:** purge command (only zero was ever seen), injection counts 2 and 3 (always equal to the first), the unknown or blank blocks `2105` and `2111` to `2114`, the services `18` and `1A` (not allowed here, and `1A` can hold the VIN), fuel mixture and density, test plans and the 0 and 255 filler rule.

#### How file and car work together

1. The file is the starting point (R15). Without a file the list starts empty, and the car fills it.
2. The driver chooses the file. Choosing it automatically by calibration, with a notice, comes in [step 5](#which-vehicle-file-fits).
3. If the found protocol and ECU address agree with the file, its listed readings can be asked at once, before the support pages arrive. If they do not agree, the file supplies only its name and engine details, and the car's own answers are used.
4. Each complete reply from the car replaces what the file said, and adds what the file did not list. The file itself never changes, and no conflict is recorded (R08). When a complete page announces no further page, it withdraws all later pages for that ECU. If the ECU announces them again, they must be read again.
5. Until step 6 the result lives in memory. The local copy will save the same facts with their source and time. It is not an edited vehicle file.

#### Limits

| Subject | Proposed |
|---|---|
| Discovery | Target 5 s, end at 10 s after the protocol is known, including queue time. A page still missing stays "not asked" or "not answered", never "unsupported". A page without an answer is asked once more. Concurrent callers share one pass. A later pass retries only missing pages. Cached replies cost no attempts. After a restart, check the new page zero before retrying |
| Taking turns | The queue already alternates discovery and live reads (R06). The first reading does not wait for discovery to end |
| How often | The caller gives each wanted reading an interval. The monitor asks for the one that is most overdue for its interval, so a slow adapter slows everything evenly |
| Stale | A value turns stale after 3 s or twice its interval, whichever is longer. It keeps its time. A lost link clears live values |
| No answer | After three misses in a row, a reading is asked only every 10 s. A permanent refusal stops it until the next connection, even if the reading is removed and selected again. A temporarily absent ECU can be retried. An answer brings a slow reading back to its own interval. A restart of the adapter during a request counts as a miss, or as a failed group, so one bad request cannot block the others |
| Groups | Up to three standard readings in one request, on CAN only. After two failed groups on a connection, each reading is asked alone. A refused group says nothing about its members, so each is then asked alone. Only a member that answers alone counts against the group, so a silent car does not end groups. Readings that are nearly due may join, or they would fall out of step for good |
| Manufacturer reads | Services `21` and `22` only, on CAN only, from ECUs `7E8` to `7EF` and `18DAF1xx`. The app works out the sending address. Other modules need flow control settings, and protocols 1 to 5 have open [conditions](#conditions-for-later-steps) |

`ATSH` chooses the ECU for a manufacturer read. The adapter keeps that address until it is changed or reset, so standard requests must set their own address again. Requests therefore state the address they need, and the configurator sends `ATSH` only when it differs (R10). An adapter that refuses `ATSH` gets no manufacturer read at all. If it refuses the way back, the adapter must confirm a restart or the link closes. Otherwise standard requests could still reach one ECU only.

`scanner-engine` uses `vehicle-files`, which adds one arrow to the [architecture](#architecture). Both already share `obd-core`.

#### Approved by the owner

| Question | Decision |
|---|---|
| May the approved list grow by services `21` and `22` and the setting `ATSH`? | Yes. They read from one ECU. Session changes, security access and writes stay impossible |
| When may a manufacturer read be sent? | Only if the driver chose the file **and** its protocol and ECU agree with the car. Never tried on an unknown car. From step 5 the app may also choose it, see [telling the driver](#telling-the-driver) |
| May the Eon data of the old app be moved to the new format? R01 says that no old data is carried over | Yes, for this one file, checked value by value. It keeps its CC BY-SA licence and credits. Values that matched a standard reading are marked confirmed. The Nexon file can follow with its name and engine size |

### Step 5 plan

Approved by the owner on 28 December 2026, with a notice when the app selects a car by itself. All parts are built and tested on the simulated adapter only. The result: the app knows whether this is the same car as before, which ECU runs the engine, and which vehicle file fits. First readings do not wait for any of it. Everything is plain Kotlin, tested on the simulated adapter. Saving a car comes in step 6, and screens in step 7.

| Part | Files | What it does |
|---|---|---|
| 5A | `Commands`, `ObdDecoder` | Two new reads, the VIN (`0902`) and the calibration ID (`0904`) |
| 5B | `VehicleIdentity`, `MainEcu` in `obd-core` | Checks a VIN, compares two cars and finds the main ECU. Calculation only |
| 5C | `DiscoveryEngine`, `IdentityResolver` | Asks after the support pages and works out who the car is, also after a reconnect |
| 5D | `BundledFiles`, `ScannerRepository` | Finds the fitting vehicle file, reports when the app selected it, keeps choices with their car, and lets a wish name the main ECU. Tests cover the whole path |

Each part is one commit with its tests.

#### Which car it is

| State | When | What the app may do |
|---|---|---|
| Unknown | The identity has not been read yet | Read live values and discover, as today |
| Known | A valid VIN was read on this connection | Bring back what the driver chose for this car |
| Provisional | The car gives no usable VIN | Everything on this connection. Nothing is brought back from an earlier one |

- **A valid VIN** has 17 allowed characters and is not filler, such as one repeated character. The check digit is not used, because many countries do not require it.
- **Same VIN, same car. Different VIN, different car.** If one side has no VIN, the app does not guess.
- **ECUs that disagree.** A used part can carry the VIN of another car. The VIN of the main ECU counts. Without a main ECU the car stays provisional.
- **Calibration, protocol and address never prove that it is the same car.** Many cars share them. A difference in them does not prove another car either, because an ECU can get new software.
- **A new connection** starts with a new vehicle scope, as now. If the VIN belongs to a car seen since the app started, the driver's choices for it return: the file and the main ECU. Support pages are read again until step 6 saves them.
- **An automatic reconnect** keeps the scope and reads the identity again. A different VIN starts over with a new scope, and values, discoveries and choices of the first car are withdrawn. Without a VIN, a changed calibration or first support page does the same, because that is the safe side.
- **A lost reply changes nothing.** The car keeps its identity from before the reconnect until a complete reply says otherwise (R08).

#### Which ECU is the main one

This applies R09. An ECU counts as an engine if its first support page lists fuel trim (`06`, `07`), manifold pressure (`0B`), ignition timing (`0E`) or air flow (`10`).

| Found | Main ECU |
|---|---|
| Only one ECU answers | That one |
| Exactly one of several is an engine | That one |
| Several engines, or none | The driver is asked once. The screen comes in step 7, so step 5 only offers the list and accepts the answer |

An ECU without a readable first page leaves the question open. One that refuses it for good has no standard readings and does not count. An engine that was seen earlier and is silent after a reconnect stays the main ECU. A wish may name the main ECU instead of an address, so a dashboard works on any car. While the question is open, such a wish stays unread and other wishes work. The first ECU to reply is never assumed.

#### Which vehicle file fits

1. A file fits if its protocol, an ECU address and that ECU's calibration ID all agree with the replies of this connection.
2. If exactly one file fits, the app chooses it and [tells the driver](#telling-the-driver). If several fit, or none, nothing is chosen.
   After a reconnect the app's selection stays until a complete reply disagrees. Standard readings can start immediately. Automatic selection and reads based on an inherited file wait for the identity check so that a saved choice of no file takes effect before any manufacturer request.
3. The driver's own choice always wins, also the choice of no file. It belongs to one car. Choices made during a reconnect follow the car being checked. Choices for a known car are recorded immediately, even if the driver disconnects straight away.
4. Choosing a file sends nothing. Its requests go out only when one of its values is wanted, with the checks of part 4E.

`BundledFiles` finds the files through a list kept as data, because Android cannot search a folder inside the app. A new vehicle file must be added to [`index.txt`](../vehicle-files/src/main/resources/vehicles/index.txt), and a test checks this.

#### Telling the driver

The app never selects a car silently.

- **Popup.** It names the selected car, says that the app selected it automatically, and offers **Change**. For example: "Hyundai Eon 0.8 petrol was selected automatically. Check that this is your car."
- **Timed.** It closes by itself after 8 s and needs no tap, so it does not distract while driving. The time starts when the popup is visible, so it is not missed while the screen is off.
- **Afterwards** the car's name stays marked "Selected automatically" until the driver confirms or changes it. A missed popup therefore loses nothing.
- **Once for each selection.** An automatic reconnect to the same car does not repeat it. Another car, another file or a new match after a gap gets a new notice. Pass the displayed selection to `noticeShown` so a delayed acknowledgement cannot dismiss its replacement.
- **Not for the driver's own choice**, also when that choice returns for a known car.

Step 5 supplies the facts: which file is selected, whether the app or the driver chose it, and whether the notice was shown. The popup itself is part of the screens in step 7.

#### Privacy

Only the owner uses the app and its logs, so nothing is hidden inside it. Private data is removed when it leaves the app. This covers the VIN, the adapter's Bluetooth address and locations.

- **Inside the app** these are handled like other data. Logs may hold them, screens may show them, and step 6 saves them. The owner may ask for more protection later.
- **In every export or shared file** they are left out. For the VIN that means the car record, and everything received between `0902` and the next command. This does not depend on finding a VIN in the text, so damaged replies are covered too.
- **The exports today** are the adapter check, which holds none of them, and the connection log of step 7, which leaves them out.
- **Vehicle files, tests and documents** never hold them, because they are kept in the repository.

#### Limits

| Subject | Proposed |
|---|---|
| Order | Support pages first, then `0904`, then `0902`. They take turns with live readings (R06) |
| Time | Within the 10 s that discovery already has. Each is asked at most twice on a connection, or again if the car is found on another protocol. It is repeated only if no ECU answered or a reply was unusable. What is still missing is "not answered" |
| Older cars | Protocols 1 to 5 use the same two reads. Their numbered replies are already decoded. `0900` is not used, so its open question can wait |
| Not read | ECU name (`090A`), calibration check number (`0906`) and the manufacturers' own identification. Nothing here needs them |

#### Decided by the owner

| Question | Decision |
|---|---|
| May the approved list grow by `0902` and `0904`? | Yes. Both only read |
| May the app choose a vehicle file by itself? Step 4 allows manufacturer reads only if the driver chose the file | Yes, when protocol, address and calibration all agree with exactly one file. A timed popup says so, and the driver can always change it. This extends the rule of step 4 |
| What is private, and where? | The VIN, Bluetooth address and locations are left out of exports. Logs and storage inside the app need no hiding |
| What about a car without a VIN? | It works fully, but each new connection counts as a new car. From step 6 the driver can say once "this is my car", and the app then remembers it |

### Step 6 plan

Approved on 28 December 2026 with all proposals and built the same day. The result: the app remembers each car after it is closed. When the car returns, its support pages, vehicle file, main ECU and the driver's choices are back, and what the car says now still wins.

| Part | Files | What it does |
|---|---|---|
| 6A | `SavedFacts` in `obd-core`, `DiscoveryResult` | Turns what a car has said into plain data and back, with its ECU, time and adapter. Calculation only |
| 6B | `CarRecord`, `RecordJson`, `CarStore` in `vehicle-files` | The saved record of one car, its format and checks, and safe writing to a folder |
| 6C | `CurrentCar`, `SavedCars`, `ScannerRepository`, `DiscoveryEngine` | Recognises a saved car by its VIN, brings its facts and choices back, and saves changes |
| 6D | `AdapterRecord`, `CurrentCar`, `ScannerRepository` | Tries the adapter's last protocol first, lets the driver confirm a car without a VIN, and forgets a car on request. Tests cover the whole path, including an app restart |

Each part is one commit with its tests. Everything is plain Kotlin, and the app will only name the folder. That happens in step 7, when the screens use `ScannerRepository`. Step 6 therefore changes nothing in `app`.

#### How it is stored

**One JSON file for each car, and no database yet.** The database comes with trip recording.

| | One file for each car | Room or SQLite now |
|---|---|---|
| Fits the data | Yes. A record is small, and is always read and written whole | Made for many rows and searches, which start with recordings |
| Testing | Fully tested on a computer | Room and Android's SQLite need Android or extra libraries |
| New libraries | None. The app already reads JSON | Room needs a library and a code generator |
| Later transfer to another phone | One file is one car | Needs an export first |

This changed R13, which asked for a database now. The rest of R13 stays: each file has a format number, and a newer app must be able to read every older format.

#### What is saved

| Record | Holds |
|---|---|
| Car, one file each | A random ID, VIN, calibration IDs, protocol, the support pages of each ECU, the driver's file and main ECU, whether the notice about an automatic selection was shown, a name, and when it was last seen |
| Adapters, one file | Bluetooth address, name, firmware text, last protocol, and when it was last used |

- **Every fact keeps its origin:** ECU, time and adapter, as R08 asks. The first observation time survives a reconnect.
- **Not saved:** live values, failed or refused requests, and anything a screen can work out again.
- **The vehicle file is not copied.** The record names it, and the app combines both when it reads them. The car's own answers win as R15 asks, and a corrected vehicle file reaches every car at once. If the named file no longer exists, the choice counts as undecided.
- **Nothing is hidden**, as decided in [privacy](#privacy). The random ID is the file name, so the VIN does not appear in folder listings or error messages.

#### When a car returns

| What the car gives | What the app does |
|---|---|
| A VIN that is saved | Brings back its facts and choices |
| A VIN that is new | Starts a new record |
| No VIN, but the driver confirmed this car before | Brings it back if the adapter, protocol, every calibration ID and every first support page agree with exactly one confirmed car |
| No VIN, otherwise | Stays provisional, as now. Nothing is saved until the driver says "this is my car" |

- **Nothing is used too early.** Saved facts reach the connection only after the car is recognised. Until then it runs like a new car, so first readings never wait for storage.
- **The VIN is asked earlier.** If any saved car has a VIN, `0902` follows directly after the first support page. For a returning car this spares the other pages. With no saved car, the order of step 5 stays.
- **The car still decides.** The first support page is always read. If it or the calibration ID of an ECU changed, the other saved pages of that ECU are read again.
- **Saved facts guide only ECUs that answer now**, as in step 4.
- **The driver's confirmation** may also link a car whose VIN was lost this time. It is refused if the VIN that was read belongs to another car. If a car without a VIN gives one later, it is added to the record.
- **The adapter's last protocol** is only a hint. The adapter may be in another car, so a wrong hint falls back to the normal search. This needs only the Bluetooth address. Nothing else about an adapter is reused, so the open question about its firmware text can wait.

#### Writing safely

- **When:** after discovery ends, when the driver decides something, and when a car is confirmed. Never for each reply.
- **How:** one writer, away from the connection. The new text goes into a temporary file, which then replaces the old one. A crash leaves either the old or the new record, never half of one.
- **A failed write** never disturbs the connection. The app reports it and tries again at the next change.
- **A damaged file** is set aside, not deleted, and the app reports it. That car counts as new. Other cars are not affected.
- **A file from a newer app version** is left alone and never overwritten.
- **Forgetting a car** deletes its record. While it is connected, it stays forgotten until the next connection.

#### As built

- `connect` takes the adapter's Bluetooth address and name. Without an address, nothing about the adapter is saved and a car without a VIN cannot be confirmed.
- `confirmCar(id)` is "this is my car". Without an ID it makes a new record. `declineCar()` is "this is another car", and works only for a car recognised without a VIN.
- A record lists the adapters with which the driver confirmed the car. Two confirmed cars that look the same are never told apart, so the driver is asked each time.
- "Last seen" is the time of the last protocol reply. It is not saved separately.
- An automatic selection that no longer fits clears its notice, so a later fit is reported again.
- After a failed write the app tries again at the next change. `storageProblem` tells the screens.

#### Limits

| Subject | Proposed |
|---|---|
| Reading the records | Once, at the start and in the background. A connection does not wait for it |
| Size of one record | At most 256 KB, like a vehicle file. A normal one should be a few KB |
| Number of cars | No limit |
| Screens | None. The list of cars, the confirmation question, renaming and forgetting get their screens in step 7 |

#### Questions for the owner

| Question | Proposed |
|---|---|
| One file for each car now, and a database only with recording? This changes R13 | Yes |
| After you confirm a car without a VIN once, may the app recognise it by adapter, protocol, calibration and first support pages? Two cars of the same model without a VIN could be mixed up if one adapter is used in both | Yes, and you can always say that it is another car. Without a calibration ID the app asks at every new connection |
| May `0902` be asked before the other support pages when a car is saved? | Yes |
| Should the popup about an automatic selection return at each new connection of a saved car? | No, once for each car and file. The mark "Selected automatically" stays until you confirm it |
| When is the permanent signing key made? Without it, an app built on another computer cannot update the installed one. Uninstalling deletes the saved cars | Before recording. Until then a lost record costs only the driver's choices and confirmations. The app learns the rest again |

### Step 7 plan

Approved on 28 December 2026 with all proposals. Kotlin compilation and unit tests passed during the review. The screens still need a phone check. The driver picks the adapter, taps **Connect**, sees live readings and knows which car the app believes it is. Then it is tried on the phone and in the car.

| Part | Files in `app` | What it does |
|---|---|---|
| 7A | `ScannerApp`, `PhoneConnection`, `ScannerScreens` | One `ScannerRepository` for the whole app. Remembers the chosen adapter, names the folder for saved cars, and disconnects when the driver leaves the app |
| 7B | `Theme`, `ConnectionPresentation`, `HomeScreen`, `AdapterPicker` | Home with the connection card, choosing an adapter, permission and Bluetooth questions |
| 7C | `ReadingText`, `LiveScreen` | A list of live values with their unit and state |
| 7D | `SelectionNotice`, `CarScreen`, `SavedCar` | The timed popup, the vehicle file, the main ECU, confirming a car without a VIN, and saved cars |
| 7E | `ConnectionLog`, `SettingsScreens` | The last connection's log, shared without private data. Then the phone and car checks, and an APK |

All parts came in one commit, because the screens need each other. `PhoneConnection` replaces the planned `LocalScannerRepository`, because `ScannerRepository` already does that work.

**Not in step 7:** dashboards, graphs, recording, trips, fault codes and fuel. They are designed later on this base.

#### Look

The old Home screen stays as the model: dark colours, Barlow font, the connection card and the row **Bluetooth → Scanner → ECU**. The design, font and icons are taken over with their licence texts. The code is written new (R01).

| Screen | Shows |
|---|---|
| Home | Car name, connection card, entries for Live data, Car and Settings |
| Choose adapter | Paired adapters, the last used one marked, and a way to the phone's Bluetooth page |
| Live data | The readings of this car |
| Car | Name, VIN, protocol, ECUs, vehicle file and main ECU of the connected car, and the list of saved cars |
| Settings | Connection log, app version and font and icon licences. The adapter check stays here until it is retired |

No navigation library is needed for five screens. Rotation and a theme change keep the screen and the connection.

#### What the connection card says

One function turns states into a title, a note and one main button. Screens hold no other logic about the connection (rule 7).

| State | Title and note | Button |
|---|---|---|
| No permission, Bluetooth off, no adapter paired or chosen | What is missing | Allow, Open Bluetooth, Pair, Choose |
| Android refuses Bluetooth although the app has permission | Bluetooth cannot be used right now | Try again. This answers an [open question](#still-open) |
| Disconnected | Adapter name | Connect |
| Connecting | Adapter name | Cancel |
| Adapter connected, looking for the car | Looking for the car. This can take half a minute | Cancel |
| Car silent | The car does not answer. Is the ignition on? | Search again |
| Car went quiet | The car stopped answering. Readings return by themselves | Disconnect |
| Protocol unreadable | The app cannot read this car yet | Disconnect |
| Car answers | Connected, with the car's name | Disconnect |
| Reconnecting | Connection lost, trying again | Cancel |
| Failed | The reason in plain words, such as no power, out of range or an adapter that keeps restarting | Try again |

#### Live data

- **What is listed:** every value the car offers now, in the order of the formula file. The car's special values follow. An unconfirmed one is marked.
- **What is asked:** only rows on the screen, and only while the list is open. Engine speed, road speed, throttle and manifold pressure are wanted twice a second, everything else every two seconds. The schedule already copes when an adapter is slower.
- **Every row has one state:** waiting, value, old value (dimmed), not available, or asked rarely because it keeps failing. A real zero is shown as zero, and missing data never is.
- **Main ECU:** values of the main ECU come first. If the app cannot tell which it is, the list asks once, with the ECU addresses and what each one reports.
- **The screen stays on** while the list is open.

#### The car

- **The name** is the driver's own, otherwise the vehicle file's name, otherwise "Unknown car". The mark "Selected automatically" follows [telling the driver](#telling-the-driver).
- **The popup** lies over any screen for 8 s, counted only while it is visible. `noticeShown` receives the selection that was displayed.
- **Change** opens the list of bundled files, with "None of these".
- **A car without a VIN** is offered "Remember this car" on the Car page, not in a popup.
- **Saved cars** can be renamed and forgotten. Forgetting asks first.

#### Leaving the app

R11 stays: leaving ends the connection, and rotation does not. When the driver returns, the app connects again only if it was connected before. Opening the app fresh never connects by itself.

#### The log

The last connection's commands and replies stay in memory, up to 2,000 lines, so a fault in the car can be looked at. Sharing one is the first export that can hold private data. It leaves out everything received between `0902` and the next command, the Bluetooth address, and the car record. It also leaves out late pieces after the next command, and any reply whose request is missing from the log. This meets the condition for the first export.

#### How it is checked

| Where | What |
|---|---|
| On a computer | `ConnectionPresentation`, `ReadingText` and the log's removal of private data are plain Kotlin with tests. They cover the connection states, localized digits, notice timing, and whole, damaged and late VIN replies |
| On the phone, without a car | Permission refused and granted, Bluetooth off during a connection, rotation, leaving and returning, large text, and the pending [phone](#phone-regression-checks-pending) and [Bluetooth](#bluetooth-regression-checks-pending) checks |
| In the parked car | Connect, first reading, car name and popup, `0902` and `0904` on the Eon, ignition off and on, adapter unplugged and back, second connection to the saved car |

Set up and check only while parked. Record each result with adapter, phone and date. The owner does the phone and car checks.

**The adapter check goes last.** It stays until its questions are answered by one report, or until the owner drops it. No other part waits for it. Its removal follows the [list below](#when-the-permanent-connection-screen-replaces-the-adapter-check), except that the new log keeps the sharing code.

#### Questions for the owner

| Question | Proposed |
|---|---|
| Keep the look of the old Home screen? | Yes |
| Only a simple list of live values now, with graphs and dashboards as their own steps later? | Yes. The car check then comes much sooner |
| Connect again by itself when you return to the app? | Yes, if it was connected when you left |
| A log of the last connection that you can share, with private data removed? | Yes. Without it, a fault in the car is hard to find |
| May the Android SDK be installed in the cloud environment, to compile step 7 there? | The owner requested Kotlin compilation and unit tests for the review. The existing SDK was used |
| One APK at the end, or one after 7C as well? | No APK requested for the review |

### Step 8 plan

Proposed on 28 December 2026. **Waiting for the owner, and nothing is built.** No earlier document said what step 8 is. This plan proposes trip recording, because the other open work waits for it: background use (R11, R14), the database (R13), the signing key and history. Graphs, fuel and fault codes can build on it later.

The result: the driver taps **Record**, turns the screen off and drives. The trip survives a lost connection and a closed app, ends by itself after the drive, and can be looked at and shared.

| Part | Files | What it does |
|---|---|---|
| 8A | `LiveMonitor`, `LiveSchedule`, `ScannerRepository` | Hands over every value once, with its time. Lets the recorder and a screen want values at the same time |
| 8B | New module `trips`: `Trip`, `TripStore` | The database, its format number, safe writing and reading back |
| 8C | `Recovery`, `ConnectionEngine` | Keeps trying to reconnect for as long as a trip waits |
| 8D | `RecordingPlan`, `TripRecorder`, `TripSummary` in `trips` | What is recorded and how often, start and end, gaps, and the totals |
| 8E | `TripService`, `PhoneConnection`, `ScannerApp`, the manifest | Recording with the screen off, the notification, and R11 during a trip |
| 8F | `TripsScreen`, `TripScreen`, `TripExport`, `HomeScreen`, `LiveScreen` | Record and Stop, the list of trips, one trip, sharing and deleting |
| 8G | Build files | The permanent signing key, an APK if asked for, then the phone and car checks. The key can come first, see the [questions](#questions-for-the-owner-2) |

Each part is one commit with its tests. 8A to 8D are plain Kotlin, tested on the simulated adapter.

**Not in step 8:** graphs, dashboards, location and motion sensors, fuel, fault codes, automatic start, comparing trips, and import of old recordings (R01).

#### What must change first

Found by reading the present code. Recording on top of it as it is would lose or mix up data.

| Now | Problem for a trip | Change |
|---|---|---|
| `readings` shows only the latest state | A value that is replaced quickly is never seen by a second reader | 8A adds a stream with each accepted value once, its ECU, vehicle scope and time |
| `want()` replaces all earlier wishes, and Live data clears them when it closes | Opening or closing Live data would stop the recording | 8A gives each user of values its own wishes. The shortest interval wins |
| After three failed reconnects the connection ends as `Failed`. Connecting again starts a new vehicle scope | A trip could not continue as the same car | 8C keeps the scope and tries every 15 s while a trip waits |
| After a reconnect, standard readings start before the identity is checked | The first values could come from another car | 8D holds them back until the check ends. The same car, or no answer (R08): they are kept. Another car: they are dropped and the trip ends |
| Leaving the app always disconnects | The trip would end when the screen turns off | 8E asks the recorder whether a trip is active. This settles the open point of R11 |

The value stream has a fixed limit, so slow storage can never hold up a request. If it overflows, the trip notes that values were lost.

#### How it is stored

**One SQLite database for all trips.** Cars stay in their own files.

| | SQLite, used directly | Room | One text file for each trip |
|---|---|---|---|
| After a crash | The database repairs itself | Same | The app must repair the last lines. The old app had faults there |
| One value over a whole trip | Fast, by index | Same | The whole file is read |
| Tested on a computer | Yes, with `androidx.sqlite` and its own copy of SQLite | Yes, in new versions | Yes |
| New parts | One library | A library and a code generator | None |

SQLite used directly is proposed. The tables are few and simple, so Room would add more than it saves. This answers an [open question](#still-open).

Tried on a computer with version 2.5.2, outside the project:

- It compiles and runs with the project's Kotlin 2.0.21. Newer versions were not tried.
- One value takes about 22 bytes. A process killed in the middle of a write lost nothing that had been saved before.
- It adds about 2 MB for each processor type in the APK. **Not yet tried on Android.** 8B starts by compiling `app` with it.

| Table | Holds |
|---|---|
| Trip | Random ID, saved car or none, a copy of the car's name, start by the clock, length, how it ended, app version |
| Series | One value of one ECU in one trip: ID, name, unit, scaling, state names, source, confirmed or not |
| Value | Series, milliseconds since the start, number. "Not available" is stored as such, never as zero |
| Event | Connection lost, connection back, car silent, values lost |

- **The description is copied into the trip.** A corrected formula in a later version never changes an old trip silently. The scaling is kept, so the raw number can still be worked out.
- **Times** count from the start on the phone's steady clock, which keeps running while it sleeps. A changed clock or time zone does not disturb a trip.
- **Missing stays missing.** Only a valid reply makes a row. A gap has no rows, and the event says why.
- **Writing:** one writer, one transaction every 5 s. A crash loses at most those last seconds.
- **Format number:** as R13 asks, a newer app reads every older database, and a test keeps one of each. A newer database is left alone. A damaged one is set aside and reported, not deleted.
- **Privacy:** the database holds no VIN and no Bluetooth address. It only names the random ID of the car record.

#### What is recorded

Everything standard that the car offers, from every ECU, whatever the screen shows.

| How often | Values |
|---|---|
| 1 s | Engine speed, road speed, throttle, manifold pressure |
| 2 s | Engine load, ignition timing, short-term fuel trim, oxygen sensor, air flow, fuel rate |
| 10 s | All others, such as temperatures and voltage |
| 60 s | Values that hardly change, such as the warning light, OBD standard, distances and fuel type |

- For the Eon this is about 7 readings a second. The old app measured 14.8 in groups of three and 5.9 one at a time on that car. A slower adapter slows all of them evenly, and the trip keeps the real times.
- That gives about 27,000 values and 0.6 MB an hour, or 24 MB for 40 hours of driving.
- An open Live data list may ask more often. Those values are recorded too, each once.
- **Special values of a vehicle file** are recorded only if confirmed. The others need their own requests and a change of address, which would slow the rest.

#### Start and end

| Event | What happens |
|---|---|
| **Record** | Offered when the car answers. Starts one trip. A second tap changes nothing |
| **Stop**, in the app or the notification | Ends and saves the trip. The connection stays while the app is open |
| **Disconnect**, or another adapter | Ends and saves the trip first |
| Engine off: engine speed and road speed are both a real zero | Ends after 5 min, but only if the engine ran during this trip |
| The car stops answering, or the connection is lost | Notes a gap and keeps trying. Ends after 5 min |
| Another car answers | Ends the trip at the gap. Nothing of the new car is added |
| Less than 100 MB free | Refuses to start. During a trip, ends and saves it at 50 MB |
| Android closes the app | At the next start the trip is closed at its last value and marked "interrupted" |

- **A stop shorter than 5 min**, such as for fuel, stays one trip. The waiting time at the end is not counted in the length.
- **A missing value never counts as engine off.** A car without engine speed ends only by Stop or when it stops answering.
- **After the end**, the app disconnects if it is not on the screen, so it does not drain the car's battery.
- **A trip without any value** is not kept, and the app says so.
- **A car without a VIN** can be recorded. The trip gets its saved car if the driver confirms it before the trip ends.

#### Recording with the screen off

- **A foreground service** of the type "connected device", for which R14 already declared the permissions. Android sets no time limit for this type. It starts only from the open app, because Android forbids starting it from the background.
- **The notification comes first**, then everything else. Android can close an app that shows it too late, which was a fault of the old app (B7). It shows the car, the time and **Stop**, and says when the connection is lost.
- **The question about notifications** comes at the first **Record**. A trip also records when the answer is no. Then only the app itself can stop it.
- **The processor must stay awake,** or timers pause with the screen off. This needs the permission `WAKE_LOCK`, which the manifest lacks. Android grants it without a question. It is held only during a trip.
- **The adapter check** and choosing another adapter ask before they end a trip.

#### Screens

| Screen | Shows |
|---|---|
| Home and Live data | **Record**, or the running time and **Stop** |
| Trips, new on Home | Date, car, length and distance, newest first |
| One trip | Length, distance, top speed, gaps, how it ended, and the lowest, highest and average of each value. Share and Delete |

- **Distance** is worked out from the road speed of the main ECU. Gaps longer than 5 s are left out, and the trip says how much of the time is covered. Without road speed there is no distance, not zero.
- **Sharing** makes a CSV file with one row for each value: time, ECU, ID, name, value, unit and state. Numbers use a point in every language. It leaves out the VIN, Bluetooth address, car name and car ID. The file is written piece by piece, because a long trip does not fit well in memory. `SharedReport` must learn this.
- **Deleting** asks first. A running trip cannot be deleted.

#### How it is checked

| Where | What |
|---|---|
| On a computer | Each value once, two users of values, a lost and returning connection, the same and another car after a gap, every way to end, a killed writer, full storage, old, newer and damaged databases, distance with gaps, and a CSV file without private data |
| On the phone, without a car | Notifications refused and allowed, Record without a car, Home key, swiping the app away, updating the app with the permanent key |
| In the car | A trip of 30 min with the screen off, adapter unplugged for 1 min and for 6 min, Bluetooth off and on, a short stop, ignition off at the end, Stop from the notification, and battery use |

Set up while parked, and let a passenger do anything that is needed during the drive. The simulated adapter cannot show whether a phone's battery saver stops the service. Only the drive can.

#### Questions for the owner

| Question | Proposed |
|---|---|
| Is trip recording the right step 8? The alternatives are fault codes, or graphs and dashboards | Yes |
| Check step 7 on the phone and in the car before 8E? Recording relies on a connection that no real adapter has tried yet | Yes. 8A to 8D can be built meanwhile. It needs an APK, build 2 |
| SQLite used directly, with the library `androidx.sqlite`? | Yes |
| A fifth module, `trips`? This changes R03. Without it, the database and recorder would sit in `app`, where tests are harder | Yes |
| May the app try to reconnect for 5 min during a trip? This extends the limit of three in step 3 | Yes, only during a trip |
| May the manifest get `WAKE_LOCK`? | Yes |
| Start by hand only? The old app could also start by itself | Yes. Automatic start can follow once ending works in the car |
| Is 5 min the right time to end a trip by itself? | Yes |
| Record location too? The old app did. It needs another permission, and more care when sharing | Later, as its own step |
| Record the unconfirmed special values, such as the Eon's gear? | No, or later as a setting |
| What happens to its trips when a car is forgotten? | They stay, with the copied name |
| Who makes and keeps the permanent signing key? The repository is public, so the key and its passwords must never be in it. If the key is lost, the app can never be updated again without uninstalling | You make it once and keep two copies. The build reads it from a file that git ignores. For an APK from a cloud session, you add it to that session. Changing to it costs one last uninstall, so it is best done before build 2 |

### What has been checked

| Check | Result |
|---|---|
| Automated tests after 5D review | 393 passed, 1 skipped, 0 failed. 132 passed in `obd-core`, 242 in `scanner-engine` and 19 in `vehicle-files`. The skipped replay needs a real adapter report. |
| Simulated connection checks | Passed for late replies, independent ECU deadlines, false pending bytes, damaged frames, delayed Bluetooth release and failing log callbacks. |
| Android | Debug Kotlin compilation passed after the 5D review with JDK 17 and SDK 35. No APK built. |
| Pending checks | UI, sharing, Bluetooth socket behaviour and actual adapter timing still need phone checks. |
| Protocol list and CAN replies (2A) | Fifteen tests written in `CanDecoderTest`, including damaged interleaved replies, address limits, padding and byte ownership. Pass |
| Replies of protocols 1 to 5 (2B) | Twelve tests written in `SerialDecoderTest`, including header mismatches, length limits, split bytes, zero and ordered replies. Pass |
| Matching replies to requests, and supported readings (2C) | Fifteen tests in `ObdDecoderTest` and five in `SupportBitmapTest`, including per-PID replacement, gaps, invalid widths, service 09 support and immutable results. Pass |
| Standard measurements (2D) | Seventeen tests in `MeasurementCatalogueTest` cover ranges, overflow, invalid input, immutable results, bit extraction and both fuel systems. JSON syntax checked. Pass |
| Facts and their sources (2E) | Twenty-one tests in `EvidenceTest`, including source precedence, separate support and live values, isolation and grouped refusals. Pass |
| Whole path, adapter text to evidence (2F) | Five tests in `ReplayTest` and three in `AdapterReportTest`. The 23 readings in the real car's lists match the 23 that it answered. Pass, except the skipped one |
| Connection (3A–3E) | Simulated transport, ordering, setup, protocol identification, pending replies, device replacement, timeouts and recovery. Shared helpers live in `EngineTestHelpers.kt`. |
| Vehicle file format (4A) | Thirteen tests in `VehicleFileReaderTest` cover the example, duplicate and escaped keys, privacy, byte limits, immutable results and measurement definitions. Pass |
| Discovery (4B) | Ten tests in `DiscoveryResultTest` and sixteen in `DiscoveryEngineTest` cover changed page chains, separate ECUs, concurrent callers, retries, time limits, restarts, silence and link loss. Pass, simulated only |
| Combining file and car (4C) | Eight tests in `CapabilityResolverTest` include withholding manufacturer alternatives until standard support is known. Pass, simulated only |
| Live readings (4D) | Twenty-five tests in `LiveMonitorTest` cover wide identifiers, vehicle scopes, pace, individual retries, silence, refusals, age, several ECUs, changed wishes, restarts and lost links. Pass, simulated only |
| Manufacturer reads (4E) | Twelve tests in `ManufacturerReadTest` and four in `CommandsTest` cover exact bus and ECU matching, failed resets, refusals, wrong lengths and forbidden requests. Pass, simulated only. **Whether a real adapter keeps and restores the address is not known** |
| Whole path (4F) | Nineteen tests in `ScannerRepositoryTest` cover slow discovery, file removal during queued reads, reconnects, missing ECUs, bus changes, ignition off, changed wishes and shutdown. Pass, simulated only |
| First vehicle file (4G) | Four vehicle file tests check support, names, verified fields and example values. Two engine tests exercise the bundled CAN files using the same independent [examples](../vehicle-files/src/testFixtures/resources/vehicle-examples.json). Pass, simulated only. **The file has not been used on the car with this app** |
| Identity reads (5A) | Two tests in `CommandsTest` cover CAN, numbered replies of older cars, several calibrations, a refusal and forbidden requests. Pass |
| Comparing cars and the main ECU (5B) | Nine tests in `VehicleIdentityTest` and six in `MainEcuTest` cover filler, disagreeing ECUs, lost replies, new software and ties. Pass |
| Which car it is (5C) | Five tests in `DiscoveryEngineTest` and seven in `CarIdentityTest` cover order, repeats, restarts, the same car, another car and cars without a VIN. Pass, simulated only |
| Files, main ECU and choices (5D) | Twenty tests in `ChoicesTest` cover driver choices, delayed identity replies, ECU candidates, notices and retry limits. Both bundled file suites use the production index. Pass, simulated only. **Whether the real Eon answers `0902` and `0904` in this app is not known** |
| Saved facts (6A) | Eight tests in `SavedFactsTest` cover storage and return, changed software and first pages, other buses and cars, and impossible facts. Pass |
| Saved files (6B) | Six tests in `CarStoreTest` cover damaged, newer, half-written and refused files, and keep the VIN out of names and messages. Pass |
| Returning cars (6C, 6D) | Fourteen tests in `SavedCarsTest` restart the app and check pages, choices, notices, cars without a VIN, twins, forgetting, the protocol hint and storage trouble. Nine deliberate mistakes in the code were all noticed. Pass, simulated only |
| Automated tests after step 6 | 421 passed, 1 skipped, 0 failed. 140 passed in `obd-core`, 256 in `scanner-engine` and 25 in `vehicle-files` |
| Words, values and the shared log (step 7) | Tests in `ConnectionPresentationTest`, `ReadingTextTest` and `ConnectionLogTest` include connected states, permission refusal during recovery, localized digits, notice timing and delayed CAN fragments. Pass |
| Screens (step 7) | Compiled with `:app:compileDebugKotlin` using JDK 17 and SDK 35. No APK built. Screens have not been run on a phone |
| Review of steps 6 and 7 | 447 tests passed, 1 skipped, 0 failed. 142 passed in `obd-core`, 259 in `scanner-engine`, 27 in `vehicle-files` and 19 in `app`. `AdapterReportTest` still needs a real report |
| Phone, real adapter and car | **Not done** |

### Reply regression checks (pending)

- Send a prompt containing only zero bytes and whitespace, then a valid reply. Only the second frame should answer the command.
- Return `ELM327 compatible adapter` for `AT@1`. It should set neither banner nor restart. Append a separate `ELM327 v1.5` line and verify both flags. An explicit `ERR94` or `LV RESET` still signals a restart.
- A banner alongside an error must yield no firmware identity. A clean `vLinker MC` should remain valid.
- Accept `Adapter 20180815`. Reject a separate line of vehicle data such as `41 00 BE 3E B8 13` or `4100BE3EB813`. Mixed text and digits on one line are accepted to preserve dated names.
- Check that `A6` and `12.4V` decode as protocol 6 and 12.4 volts. Both decoders must reject multiline replies.

### Command executor regression checks (pending)

The 32-frame queue and 16-stray limit are defensive defaults pending validation on the real adapter.

- Call `start()` twice. Verify only one reader consumes replies.
- Queue 33 complete frames before a command. Verify overflow closes the link and no command is sent.
- Feed 17 stray prompts across the initial drain and reply wait. Verify the link closes. Up to 16 are tolerated per command, including its interrupt.
- Fail, time out or cancel a write. Verify only a completed write appears as sent or interrupted. Other attempts get an unconfirmed note.

### Bluetooth regression checks (pending)

- Fail one Bluetooth state read, then request a successful refresh. Verify the same reader publishes the new state.
- Delay socket close and request another connection. Verify the next socket opens only after close returns. Cancel a waiting connection and verify a subsequent attempt can still open.
- Cancel during socket creation and connection. Verify cleanup releases ownership once, even after repeated close calls.

### Step 7 checks on the phone and in the car (pending)

Kotlin compilation passed. Set up and check only while parked.

- Without a car: refuse and grant the permission, turn Bluetooth off during a connection, rotate every screen, and use large text.
- Leave the app while connected and return. It should connect again. After **Disconnect**, an unfinished initial connection or a fresh start it should stay disconnected.
- Choose an adapter, close the app and open it. The adapter should still be chosen.
- In the car: note the time to the first reading. Check that the popup names the right car, closes after 8 s and does not return at the next connection.
- Open **Car**. Note whether `0902` and `0904` are answered. Rename the car, close the app, connect again and check the name.
- Switch the ignition off and on, then unplug the adapter and plug it in again. Readings should return by themselves, and old values should be dimmed or gone.
- Rotate during the selection popup and check that it closes after eight visible seconds in total.
- Share the connection log and check that it contains no VIN fragments or Bluetooth address.

### Phone regression checks (pending)

- On Android 12 or later, deny Nearby devices and rotate. **Open app settings** should remain visible. Grant access and verify the prompt disappears.
- Rotate during a check and verify it continues. Press Home and return. The report should say the app left the screen.
- Turn Bluetooth off during a check. **Stop** should stay until the check ends.
- The adapter must still be in the list. Low Energy-only devices are now hidden.
- Share a report and confirm the receiving app can open the full text as `adapter-check.txt`.

### Questions for the real adapter

The app must work with any ELM327 adapter, so no answer about one adapter decides the design. Each question has a choice that is safe for all of them. The results only find mistakes and help with speed. Record them here with the adapter and date.

Run the check before anyone relies on the app in a car. Simulated tests cannot prove that Bluetooth and real replies work.

| Question | Safe choice for every adapter | Result |
|---|---|---|
| Can it connect again without a reset? Does it keep its settings? | Assume that it keeps nothing. Send every setting again after each connection | Open |
| Does it accept settings before a car is found? | Try them first. Repeat any refused one after the car answers, then ask `0100` again | Open |
| Does it accept a protocol hint, and is that faster? | Try the hint. If it is refused, search as usual. Always ask which protocol was found | Open |
| Does it stay in step after an interrupted request? | Assume not. Never interrupt a request, and connect again after a lost prompt ([R07](#decisions)) | Open |
| Does it give the same identity every time? | Never rely on the text alone. See the [conditions](#conditions-for-later-steps) | Open |
| How long do the search and a normal reply take? | Start with generous limits and measure during each connection | Open |

**How to run it**

1. Park. Plug in the adapter and switch on the ignition. The engine can stay off.
2. Close the old app and any other scanner app.
3. Open **ELM OBD 2**, choose the adapter and tap **Run check**. Leave the app open for one or two minutes.
4. Tap **Share report** before running the check again. The second run overwrites the first saved report.

Run it once more with the ignition off if possible. Its raw log becomes test data for step 2.

## Architecture

```mermaid
flowchart TD
  APP["app<br/>Bluetooth, storage, screens"] --> ENG["scanner-engine<br/>connection, queue, discovery, identity"]
  APP --> VF["vehicle-files<br/>vehicle definitions"]
  ENG --> VF
  ENG --> CORE["obd-core<br/>protocols, commands, decoding"]
  VF --> CORE
```

Only `app` may use Android. The build enforces this, because the other modules are plain Kotlin.

### Rules

1. **One owner for each fact.** Everything else is derived from it.
2. **Parse once, judge later.** A decoder reports all that arrived. The caller decides whether it is good enough, and never parses again.
3. **One command at a time.** One worker uses one executor. It completes startup before serving the read queue.
4. **Nothing follows a lost prompt.** A late reply could answer the wrong request.
5. **Unknown is not different.** An unanswered request never erases a known fact.
6. **Only read commands can exist.** `Command` can be created only in `obd-core`, against a fixed list.
7. **Wording never controls behaviour.** Screens turn state into text. No code reads that text back.

### Where things live

| To change | Open |
|---|---|
| Allowed commands, time limits and which reads can be shared | [`Commands.kt`](../obd-core/src/main/kotlin/com/avirup/elmobd/core/Commands.kt) |
| Adapter text, restart detection and firmware validation | [`ElmDecoder.kt`](../obd-core/src/main/kotlin/com/avirup/elmobd/core/ElmDecoder.kt) |
| Framing limits, byte and bit readers, protocols and ordered reply parts | [`Protocol.kt`](../obd-core/src/main/kotlin/com/avirup/elmobd/core/Protocol.kt) |
| Reading and joining replies from CAN cars (protocols 6 to 9) | [`CanDecoder.kt`](../obd-core/src/main/kotlin/com/avirup/elmobd/core/CanDecoder.kt) |
| Reading replies from older cars (protocols 1 to 5) and their checksums | [`SerialDecoder.kt`](../obd-core/src/main/kotlin/com/avirup/elmobd/core/SerialDecoder.kt) |
| Whether a reply answers its request, and what each ECU said | [`ObdDecoder.kt`](../obd-core/src/main/kotlin/com/avirup/elmobd/core/ObdDecoder.kt) |
| Which readings an ECU supports | [`SupportBitmap.kt`](../obd-core/src/main/kotlin/com/avirup/elmobd/core/SupportBitmap.kt) |
| The formula, unit and wording of a standard reading | [`standard-measurements.json`](../obd-core/src/main/resources/standard-measurements.json) |
| Validated PID layouts and conversion of fields to values | [`Measurement.kt`](../obd-core/src/main/kotlin/com/avirup/elmobd/core/Measurement.kt) |
| Reading and checking the formula file and looking up a measurement by ID | [`MeasurementCatalogue.kt`](../obd-core/src/main/kotlin/com/avirup/elmobd/core/MeasurementCatalogue.kt) |
| How one value is written in a data file | [`MeasurementField.kt`](../obd-core/src/main/kotlin/com/avirup/elmobd/core/MeasurementField.kt) |
| What a vehicle file holds | [`VehicleFile.kt`](../vehicle-files/src/main/kotlin/com/avirup/elmobd/vehicles/VehicleFile.kt) |
| UTF-8 size, duplicate keys and privacy checks | [`VehicleJson.kt`](../vehicle-files/src/main/kotlin/com/avirup/elmobd/vehicles/VehicleJson.kt) |
| Which vehicle files are accepted, and why one is refused | [`VehicleFileReader.kt`](../vehicle-files/src/main/kotlin/com/avirup/elmobd/vehicles/VehicleFileReader.kt) |
| Finding bundled files and when one fits | [`BundledFiles.kt`](../vehicle-files/src/main/kotlin/com/avirup/elmobd/vehicles/BundledFiles.kt) |
| What is known about the Hyundai Eon | [`hyundai.eon-0.8-petrol.json`](../vehicle-files/src/main/resources/vehicles/hyundai.eon-0.8-petrol.json) |
| Valid VINs, calibration IDs and whether it is another car | [`VehicleIdentity.kt`](../obd-core/src/main/kotlin/com/avirup/elmobd/core/VehicleIdentity.kt) |
| How the main ECU is found | [`MainEcu.kt`](../obd-core/src/main/kotlin/com/avirup/elmobd/core/MainEcu.kt) |
| What the car has said about its support pages | [`DiscoveryResult.kt`](../obd-core/src/main/kotlin/com/avirup/elmobd/core/DiscoveryResult.kt) |
| Vehicle and adapter scopes, fact ownership and evidence replacement | [`Evidence.kt`](../obd-core/src/main/kotlin/com/avirup/elmobd/core/Evidence.kt) |
| Command writes, late reply waits, reply buffering, stray prompt limits and why a link was lost | [`CommandExecutor.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/CommandExecutor.kt) |
| Read order, merging, cancellation and queue shutdown | [`RequestQueue.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/RequestQueue.kt) |
| Adapter settings, the addressed ECU, cache invalidation, restarts and CAN fault handoff | [`AdapterConfigurator.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/AdapterConfigurator.kt) |
| Matching late replies, ECU deadlines and mismatches | [`ReadingReplies.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/ReadingReplies.kt) |
| Finding the car and confirming its protocol | [`ScannerSession.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/ScannerSession.kt) |
| Asking for support pages and the identity, the time limit and repeats | [`DiscoveryEngine.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/DiscoveryEngine.kt) |
| Turning what a car said into saved facts and back | [`SavedFacts.kt`](../obd-core/src/main/kotlin/com/avirup/elmobd/core/SavedFacts.kt) |
| What is saved about a car and an adapter | [`CarRecord.kt`](../vehicle-files/src/main/kotlin/com/avirup/elmobd/vehicles/CarRecord.kt) |
| The format of the saved files | [`RecordJson.kt`](../vehicle-files/src/main/kotlin/com/avirup/elmobd/vehicles/RecordJson.kt) |
| Safe writing, damaged and newer files | [`CarStore.kt`](../vehicle-files/src/main/kotlin/com/avirup/elmobd/vehicles/CarStore.kt) |
| Recognising a saved car, confirming, declining and forgetting it, and choosing its file | [`CurrentCar.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/CurrentCar.kt) |
| Saved cars in memory, and when they are written | [`SavedCars.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/SavedCars.kt) |
| Known, unknown and provisional cars | [`IdentityResolver.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/IdentityResolver.kt) |
| The key of a value, the selected file and the driver's choices | [`Choices.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/Choices.kt) |
| Which values can be read, combining file and car | [`CapabilityResolver.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/CapabilityResolver.kt) |
| What is asked next, groups, misses and slow readings | [`LiveSchedule.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/LiveSchedule.kt) |
| Showing live values, their age and clearing them | [`LiveMonitor.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/LiveMonitor.kt) |
| What the app can ask for and show, and what is kept between connections | [`ScannerRepository.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/ScannerRepository.kt) |
| Exchange results, link losses and wire events | [`Exchange.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/Exchange.kt) |
| Delivering wire events without holding up a command | [`EventLog.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/EventLog.kt) |
| Retry limits and protocol handoff | [`Recovery.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/Recovery.kt) |
| Connection ownership, logging and socket release | [`ConnectionEngine.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/ConnectionEngine.kt) |
| What a screen can show about the connection | [`ScannerState.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/ScannerState.kt) |
| Fixed waits and connection limits | [`Timing.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/Timing.kt) |
| What the adapter check asks | [`AdapterCheck.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/AdapterCheck.kt) |
| Bluetooth input, output and socket ownership across reconnects | [`BluetoothTransport.kt`](../app/src/main/java/com/avirup/elmobd/scanner/BluetoothTransport.kt) |
| The chosen adapter, and what leaving and returning does | [`PhoneConnection.kt`](../app/src/main/java/com/avirup/elmobd/scanner/PhoneConnection.kt) |
| The connection log, and leaving the VIN out when it is shared | [`ConnectionLog.kt`](../app/src/main/java/com/avirup/elmobd/scanner/ConnectionLog.kt) |
| Which screens exist and where Back leads | [`ScannerScreens.kt`](../app/src/main/java/com/avirup/elmobd/ui/ScannerScreens.kt) |
| Colours, fonts and shared parts of a screen | [`Theme.kt`](../app/src/main/java/com/avirup/elmobd/ui/Theme.kt) |
| The words and buttons of the connection card, protocol names and the car's name | [`ConnectionPresentation.kt`](../app/src/main/java/com/avirup/elmobd/ui/ConnectionPresentation.kt) |
| Home and what its buttons do | [`HomeScreen.kt`](../app/src/main/java/com/avirup/elmobd/ui/HomeScreen.kt) |
| Choosing the adapter | [`AdapterPicker.kt`](../app/src/main/java/com/avirup/elmobd/ui/AdapterPicker.kt) |
| Which live values are asked and how often, and the main ECU question | [`LiveScreen.kt`](../app/src/main/java/com/avirup/elmobd/ui/LiveScreen.kt) |
| Decimals, and words for missing and old values | [`ReadingText.kt`](../app/src/main/java/com/avirup/elmobd/ui/ReadingText.kt) |
| The timed popup | [`SelectionNotice.kt`](../app/src/main/java/com/avirup/elmobd/ui/SelectionNotice.kt) |
| The connected car and choosing its vehicle file | [`CarScreen.kt`](../app/src/main/java/com/avirup/elmobd/ui/CarScreen.kt) |
| Renaming and forgetting a saved car | [`SavedCar.kt`](../app/src/main/java/com/avirup/elmobd/ui/SavedCar.kt) |
| Settings, log and licences | [`SettingsScreens.kt`](../app/src/main/java/com/avirup/elmobd/ui/SettingsScreens.kt) |
| Permissions and what Android starts | [`AndroidManifest.xml`](../app/src/main/AndroidManifest.xml) |
| Permission question, sharing and what leaving the app does | [`MainActivity.kt`](../app/src/main/java/com/avirup/elmobd/MainActivity.kt) |
| Preparing a separate cached copy on `Dispatchers.IO` for each share | [SharedReport.kt](../app/src/main/java/com/avirup/elmobd/check/SharedReport.kt) |
| Bluetooth state and paired adapters | [`BluetoothEnvironment.kt`](../app/src/main/java/com/avirup/elmobd/scanner/BluetoothEnvironment.kt) |
| The simulated adapter | [`SimulatedTransport.kt`](../scanner-engine/src/test/kotlin/com/avirup/elmobd/engine/SimulatedTransport.kt) |

## Decisions

Decisions 001 to 032 belong to the old app. These replace them for the rebuild.

| ID | Decision | Reason |
|---|---|---|
| R01 | Rebuild from requirements. No old code, data, database or file format is carried over | Moving the old structure would keep its duplication |
| R02 | New application ID, name and version line | Both apps can be installed, and old recordings stay safe |
| R03 | Four modules: `obd-core`, `scanner-engine`, `vehicle-files`, `app` | `vehicle-files` and the engine must share one definition of a protocol |
| R04 | Freeze the old app at 30H4. Fix only crashes and data loss. 30I to 30K are not built | Work there would be thrown away |
| R05 | Keep automated tests in the repository. Replaces 015. No CI yet | The old parsers drifted apart unnoticed |
| R06 | One request queue. Discovery and live readings alternate until discovery ends. Tests can ask for exclusive use | Readings appear early, and neither side starves |
| R07 | A lost prompt always means a new connection, on every adapter. A request is never interrupted in normal use | A wrong pairing is worse than a slow recovery, and one adapter that recovers says nothing about the others |
| R08 | Each fact is not asked, not answered, known, unsupported or invalid. A known value records its ECU, time, and whether it came from the vehicle file, the local copy or this connection. For the same car, ECU and fact, a newer complete, valid reply replaces the previous value even if the two differ. No conflict is recorded. An unanswered request never erases a known value. See R15 | In the old app, one lost `0140` reply erased the car's identity |
| R09 | The main ECU is the one that also reports engine-only readings such as fuel trim, ignition timing or manifold pressure. On a tie, ask the driver once and remember it | A gearbox can also report RPM, speed, load and coolant. Never assume `7E8` or the first reply |
| R10 | Requests state the adapter settings they need. The configurator sends only the differences | No separate restore step can be forgotten |
| R11 | Disconnect when the app goes to the background without an active trip. Rotation, theme and language changes keep the connection | Same product behaviour as before, without losing the link when the screen is recreated |
| R12 | Read-only limits belong in `obd-core` | Every command is created there, including later ones from vehicle files |
| R13 | One JSON file for each car. A database comes only with recording. Every file and schema has a format number, and a newer app reads all older ones | Changed by the owner on 28 December 2026. Nothing old is imported |
| R14 | Declare the background service and notification permissions now. The service itself, and the notification question to the user, come with recording | Asked for by the owner. Background behaviour stays as in R11 until then |
| R15 | Each car's data starts as a local copy of its vehicle file, and discoveries are added to it. If the car disagrees with the file, the car's version overwrites that value in the local copy. The vehicle file itself never changes. See [vehicle data](#vehicle-data) | Asked for by the owner. The car is the best source about itself |
| R16 | Standard formulas live in their own data file, `standard-measurements.json`, apart from the code and from vehicle files. The app supplies it, and only an app update changes it | Asked for by the owner. A formula is the same for every car, so one correction fixes all of them |

### Vehicle data

| Data | Holds | Changed by |
|---|---|---|
| Standard measurements, one file | Position, size, scaling and unit of each standard reading | An app update |
| Vehicle file, one for each model | Protocol, ECUs, which standard readings the car has, and what is special to it | A new version of the file |
| Local copy, one for each car | The vehicle file's data, replaced and extended by what the car reports | The app |

- **What may overwrite.** A complete, valid reply replaces the corresponding value in the local copy, whether it came from the vehicle file or an earlier reply from the same ECU. A missing, damaged or timed out reply changes nothing (R08).
- **Only the right car.** Nothing is overwritten until the car is known to be the one the copy belongs to. A different car gets its own copy.
- **Source.** Each value records whether it came from the file or the car, with the ECU, time and adapter. A new version of the vehicle file therefore replaces only values that the car has not reported.
- **No file.** The local copy starts empty and is filled from the car.
- **Live values** come only from the car, never from a file or a copy.
- **Private details** such as the VIN stay in the local copy, never in a vehicle file.
- **Commands.** No data file can add a kind of request. The approved list in `Commands.kt` still decides (R12).
- **Checked when read.** A file with an error is refused, and the error names the entry. The formula file is part of the app, so the tests catch its errors before a release.

### Still open

| Question | Needed by |
|---|---|
| **Pending** — derive whether a trip is active from the recording session for R11. Until then, leaving the app stops the adapter check | Step 8, part 8E |
| Whether older cars put a part number in their reply to `0900`. `ObdDecoder.vehicleInfoSupport` expects none, and no free source settles it. If they do, the reply counts as damaged and never gives a wrong list | Before `0900` is used on protocols 1 to 5 |
| Room or plain SQLite for the database of recordings. The [step 8 plan](#how-it-is-stored-1) proposes plain SQLite | Step 8, part 8B |
| A permanent signing key | Before recording is used. See the [step 8 plan](#step-8-plan), part 8G |
| What internet access is for, and how the offline rule changes. The owner plans to add it | Before the `INTERNET` permission is added |
| How data moves from phone to phone. The owner plans to add it | Before that transfer is built |

### When the permanent connection screen replaces the adapter check

- Remove `AdapterCheck`, `CheckScreen`, `CheckRunner`, their check-only tests and the references in `ScannerApp` and `MainActivity`.
- Keep `MainActivity.share()`, `SharedReport.kt`, its test, the `FileProvider` and `shared_files.xml`, because the connection log uses them. Move `SharedReport.kt` out of the `check` package and rename its files.
- Remove the check from `Screen` and `SettingsScreen`.
- Retire `description` (`AT@1`), `stnIdentity` (`STI`) and `ignition` (`ATIGN`) with their allowlist entries and simulator branches if still check-only. Keep voltage and protocol reads.
- Remove `ElmReply.hasBanner` while keeping decoder restart detection. Review `echoed` against report replay before removal. Drop `Exchange.interrupted`, interrupt log events and interrupt-only test cases with the interrupt path.
- Remove simulator switches `ignoresInterrupt`, `lateReply`, `losesSettings` and the check-only connection counter once their last tests are gone.
- Start the reader when constructing `CommandExecutor` with an open transport. Remove explicit `start()` calls and update the single-reader check. Remove `executeInterrupted`, which only the adapter check uses.

### Conditions for later steps

Found while reviewing the connection code. Each must be met in its step.

| Step | Condition |
|---|---|
| After 1 | The code allows 35 s for the protocol search and the requirements 30 s. Keep 35 s until real adapters are measured, because a shorter limit could close the link during a slow search |
| 4 | Before a vehicle file can read manufacturer data on protocols 1 and 2, `SerialDecoder` must accept its headers, such as `6C F1 10`. Now it refuses all but the standard ones |
| 4 | Before a vehicle file can ask for more than seven bytes on protocols 1 to 5, decide whether to approve `ATAL`. Without it, the adapter cuts longer replies and they are refused |
| Before adapter settings are saved | Match them on the Bluetooth address as well as the firmware, because many cheap adapters report the same text. Only the last protocol is saved now, and only as a hint |
| Before adapter settings are saved | Decide from the real adapter's reply whether to keep text after the ELM version. `ElmDecoder.firmware` drops it, and it may be all that tells two adapters apart |
| Every new export | Leave out the VIN, Bluetooth address and locations, as described in [privacy](#privacy) |
| Diagnostics | Older cars send several lines of fault codes without numbers, and a damaged line can seem to come from the wrong ECU. So one damaged line makes the list of every ECU in that reply incomplete. An incomplete list is never shown as "no codes" |

## Version numbers

The version has one source, [`gradle.properties`](../gradle.properties).

| Part | Example | Rule |
|---|---|---|
| `appVersion` | `2.0.0-alpha01` | The alpha number rises when a step is finished |
| `appBuild` | `1` | Rises by one for every APK handed over. Android uses it to order updates |
| Commit | `1a2b3c4` | Added by the build and shown in the app. `-dirty` means uncommitted changes |

The APK is named after both, for example `elmobd-2.0.0-alpha01-b1-debug.apk`.

**Signing:** builds use the debug key of the computer that made them. An APK from another computer, including a new cloud session, cannot update an installed one. Uninstall the old build first. From step 7 on, this loses the saved cars, their names and choices.

| Build | Version | Contents |
|---|---|---|
| 1 | `2.0.0-alpha01` | Adapter check |

## Lessons from the old app

Found by running its own classes on simulated replies.

| Fault | Prevented by |
|---|---|
| Several parsers gave different answers to the same reply | Rule 2 |
| One lost `0140` reply erased the car's identity, so a trip could not resume | R08 |
| A second ECU answering `0100` removed identity and saved settings | R08, R09 |
| 18 requests ran before the first live reading, with `ATI` and `0100` each sent twice | R06, step 4 |
| Some logic depended on message text such as "timed out" | Rule 7 |
