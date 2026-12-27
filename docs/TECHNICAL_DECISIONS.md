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
| 2 | Protocols, reply decoders, standard measurements and evidence. See the [step 2 plan](#step-2-plan) | They read the raw replies from step 1 and every known protocol layout | Code complete and tested. It closes when `AdapterReportTest` reads a real report from step 1 |
| 3 | Request queue, session and connection. See the [step 3 plan](#step-3-plan) | Requests are ordered, cancelled and recovered within fixed limits, on a simulated adapter with faults | Implemented. The 3E review fixes await automated checks. Real adapter checks follow in step 7 |
| 4 | Vehicle files, discovery and live readings. The file format is designed before this step starts | Live readings appear while discovery continues, and a car is compared with its file | Not started |
| 5 | Vehicle identity and main ECU | Known, provisional and multi-ECU cars are handled | Not started |
| 6 | Local vehicle copies, storage and reconnection | Saved facts are reused and never move between cars. What a car reports replaces what its file says | Not started |
| 7 | Finished screens | Checked on the phone and in the car | Not started |

### Files

About 31 production files are planned for connection and discovery. A file is added when something first uses it.

| Module | Written | Planned |
|---|---|---|
| `obd-core` | `Commands`, `ElmDecoder`, `Adapter` (firmware only), `Protocol`, `CanDecoder`, `SerialDecoder`, `ObdDecoder`, `SupportBitmap`, `Measurement`, `MeasurementCatalogue`, `Evidence` and the data file `standard-measurements.json` | Steps 4 and 5: `DiscoveryResult`, `RequestLimits`, `VehicleIdentity` |
| `scanner-engine` | `Transport`, `CommandExecutor`, `RequestQueue` (one worker per connection), `AdapterConfigurator` (per-connection settings and fault handoff), `ScannerSession` (search and reply validation), `ConnectionEngine` (connection ownership and recovery), `ScannerState`, `Timing`, `AdapterCheck` (temporary) | `DiscoveryEngine`, `LiveMonitor`, `CapabilityResolver`, `IdentityResolver`, `ScannerRepository` |
| `app` | `ScannerApp`, `MainActivity`, `BluetoothEnvironment`, `BluetoothTransport` (asynchronous socket release), `PhoneClock`. Temporary files include `CheckRunner`, `CheckScreen` and `SharedReport` | `LocalScannerRepository`, `ConnectionPresentation`, `ConnectionPanel`, `ConnectionScreen` |
| `vehicle-files` | None | Format designed after step 2, files read in step 4, local copies saved in step 6. A car without a file must still connect |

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
- Use `Evidence.discovery` for durable values, `Evidence.support` for bitmap facts and `Evidence.live` to select a converted sample by ID. The generic answer path marks incompatible data invalid. A reopened local copy retains its original provenance.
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

Plain Kotlin in `scanner-engine`, with small additions in `obd-core`. Nothing changes on the phone until step 7. Each part is one commit with its own tests, and the tests of both modules run with every part.

| Part | Files | What it does | State |
|---|---|---|---|
| 3A | `Commands`, `ElmDecoder`, `CommandExecutor` | A short limit once the protocol is known. A lost link is announced at once with a reason type. Sleep warnings and restarts between commands are noticed | Done, tests pass |
| 3B | `RequestQueue` | Discovery and live reads take turns. Equal waiting reads share one exchange. Settings and resets keep their place | Done, tests pass |
| 3C | `AdapterConfigurator` | Identifies the adapter and sends only the settings that are missing. Rechecks the link before reusing settings and sends them all after a restart or a new connection | Done, tests pass |
| 3D | `ScannerSession`, `Timing` | Runs one open connection. Finds the protocol, then decodes the first reply. Closes the link if a reply does not match its request | Done, tests pass |
| 3E | `ConnectionEngine`, `ScannerState` | Connects, recovers, retries and waits for transport release on disconnect | Review fixes await checks |

Approved by the owner:

- **Reconnecting after a fault:** at most three times in one minute, then stop and offer Retry. The request that caused the fault is not repeated by itself.
- **First connection:** if it fails, try once more, then reset the adapter, then stop and offer Retry. "Adapter connected" and "car answering" are separate, so a silent car can be asked again without a new connection.
- **`ATM0`** is sent before a protocol hint, so the adapter does not save it. **`ATFE`** is sent only after a fault that keeps the adapter from searching CAN protocols. The owner later approved one more use: when a search finds no car, `ATFE` is sent once per connection and the search runs a second time, because a fault from before the connection is unknown. Both act on the adapter and send nothing to the car.
- **"Please wait" with nothing after it:** ask the car nothing for up to five seconds.

Found while building 3A, in the ELM327 data sheet:

- `ACT ALERT` comes a minute before sleep and any command stops it, so it is ignored. `LP ALERT` comes two seconds before sleep and nothing stops it, so it ends the link (`LinkLoss.Asleep`).
- `LV RESET`, `ERR94` or a start-up text can arrive between two commands. The next command is then not sent, and its result is `Restarted`, because the settings are gone.
- `LV RESET` keeps the adapter from searching CAN protocols just like `ERR94`, so 3C sends `ATFE` after either one.
- The five seconds after "please wait" come from SAE J1979, as quoted there. They start again with every "please wait".
- A request may take 8 s once the protocol is known. That covers one "please wait" and a slow older car. It is not shortened from measured times, because a car that is suddenly busy would then cost the connection.

Decided while building 3B:

- Each connection gets its own queue. When the link is lost, everyone who waits is told why, and nothing is carried over to the next connection. Discovery and live readings decide for themselves whether to ask again.
- Each read and time limit has one command instance. Equal waiting reads share one decoded result. Settings and resets run individually in order, and neither lane can merge or move reads across them.
- Cancellation removes a waiting caller immediately. Once the worker selects a batch, it finishes the exchange even if a caller leaves. New requests never join an exchange in progress.
- Link loss releases waiting callers independently of the current exchange, which keeps its own outcome. If the loss signal fails or is cancelled, the queue closes with `ClosedByApp`.
- `Timing` moved to 3D, because the queue needs no times. Exclusive use for tests (R06) is added with the first test that needs it.

Decided while building 3C:

- The order is echo off, identity, line feeds off, spaces off, headers on, memory off, `ATFE` if needed, and last the protocol search or hint. Setup uses `ATSP0` when there is no usable hint. Reads and resets use `execute`. Only `prepare` sends settings.
- `Restarted` says whether the restart was a fault that blocks CAN. An ordinary restart gets no `ATFE`. The fault outlives the connection and even `ATZ`, so `canBlocked` is handed to the next configurator.
- Before returning cached readiness or header refusal, setup checks for pending restarts and link loss without writing a command. A reset or restart clears the previous identity and settings.
- The reader counts observed CAN faults, even just before disconnection. A confirmed `ATFE` clears only faults seen before that request. A refusal leaves the fault pending for the next connection.
- A refused command is asked for once more per setup cycle. Only headers are essential, because without them nobody can tell which ECU answered. If `ATM0` is refused, no hint is sent.
- An adapter still busy with an earlier search answers `STOPPED`, then answers the rest of the command as well. The configurator waits half a second after each `STOPPED`, including the final attempt, to keep later replies in step.
- Setup allows three restarts and gives up on the fourth.

Decided while building 3D:

- The worker decodes each car reply before it sends anything else. Callers get the decoded answers in `Exchange.car`, and equal requests share them. No answers there means that no ECU was heard.
- A session looks for the car by itself when it starts and after a restart. A silent car is searched again only through `findCar`. Until then car requests get `NoCar` at once, and adapter reads such as the voltage still work.
- The second search is skipped when the adapter refuses `ATFE` or has already accepted it on this connection. With the ignition off, the first search can therefore take up to twice the 35 s limit.
- `UNABLE TO CONNECT` or a failed `BUS INIT` means that the adapter gave the car up. `NO DATA` does not.
- A protocol the app cannot read, or an adapter that does not say which one it found, gives `Unreadable`. Nothing is guessed.
- If the adapter searched again by itself, its protocol is asked again before that reply is decoded.
- The first reply is kept for `findCar`. It can be damaged, so discovery must check it and can ask `supportPage(0)`.
- The startup search takes priority over queued reads. Settings must go through setup. Invalid settings are rejected before they reach the worker.
- A search has at most two attempts. The optional `ATFE` runs only when a retry remains. Its timeout or link failure reaches the caller. If the second attempt restarts the adapter, ordinary readings still wait for an explicit search.
- After an unresolved "please wait", the executor holds all writes, including adapter commands, for five seconds from receipt. Each additional pending reply starts the wait again. Late replies use the original request for mismatch checks. Link loss ends the wait.

Decided while building 3E:

- `connect` and `disconnect` only state what is wanted. The previous connection has completely ended before the next one starts, and `Disconnected` appears only when the Bluetooth link is free. `connect` is also the Retry.
- "First connection" lasts until an adapter has accepted its settings. It is tried twice. A third try with `ATZ` follows if either attempt opened the link. I/O failures while creating or opening a transport count as unreachable attempts.
- After that, a lost link is replaced up to three times. The count starts again only after a full minute from the first successful setup to link loss. Opening, setup and cleanup time are excluded. This also stops an adapter that is out of range, where each try takes so long that three rarely fit into one minute.
- A connection attempt may take 15 s. The pause before the next is 1 s, or 3 s when the adapter said it is going to sleep.
- `ConnectionEngine.session` is empty until the adapter is ready. Each connection has a new session, so requests never move to the next one and a failed request is not repeated.
- A known CAN fault is handed to the next connection, but not across `connect`. A new connection sends `ATFE` by itself if it finds no car.
- The session publisher stops before the engine clears the session. A connected adapter enters `Closing` while the transport releases its socket. Replacement and `Disconnected` wait for that release, including when the app scope is cancelled.
- The engine does not know about screens. Disconnecting in the background (R11) is up to the app in step 7.

### What has been checked

| Check | Result |
|---|---|
| Step 3E review fixes | Tests and compilation were not run. No hardware checks were performed. |
| Automated tests at `4519844`, 27 December 2026 | 200 passed, 1 skipped, none failed: 97 in `obd-core` and 103 in `scanner-engine`. They include the session fixes of `dbc1b23`. The skipped test waits for a real adapter report. No hardware was used |
| Earlier automated checks | 26 passed on an earlier revision (8 adapter text, 9 command executor, 9 adapter check). A separate Bluetooth on/off check predates background reads. |
| Debug build | Build 1 produced an APK. Debug Kotlin compilation passed at `6615f8d` with Java 21 and Android SDK 35. |
| Pending software checks | UI and sharing, Bluetooth handling, command execution and reply decoding need regression testing. The decoder and executor tests pass, but the manual checks below and the current `app` code have not been run or compiled. |
| Protocol list and CAN replies (2A) | Fifteen tests written in `CanDecoderTest`, including damaged interleaved replies, address limits, padding and byte ownership. Pass |
| Replies of protocols 1 to 5 (2B) | Twelve tests written in `SerialDecoderTest`, including header mismatches, length limits, split bytes, zero and ordered replies. Pass |
| Matching replies to requests, and supported readings (2C) | Fifteen tests in `ObdDecoderTest` and five in `SupportBitmapTest`, including per-PID replacement, gaps, invalid widths, service 09 support and immutable results. Pass |
| Standard measurements (2D) | Fifteen tests in `MeasurementCatalogueTest` cover ranges, overflow, invalid input, immutable results, bit extraction and both fuel systems. JSON syntax checked. Pass |
| Facts and their sources (2E) | Nineteen tests in `EvidenceTest`, including source precedence, separate support and live values, isolation and grouped refusals. Pass |
| Whole path, adapter text to evidence (2F) | Five tests in `ReplayTest` and three in `AdapterReportTest`. The 23 readings in the real car's lists match the 23 that it answered. Pass, except the skipped one |
| Lost links, sleep and restarts (3A) | Eight new tests in `CommandExecutorTest`, one in `AdapterCheckTest` and one in `ElmDecoderTest`. Seven rules were broken on purpose in a scratch copy, and the tests caught each one |
| Request queue (3B) | The original ten tests include 2,000 requests from several threads. Five new tests in `RequestQueueTest` cover ordering, cancellation, single worker ownership, link loss and failure paths. The shared read test now checks result reuse. Pass |
| Adapter setup (3C) | Twenty tests in `AdapterConfiguratorTest`. Seven of them cover cached state, CAN fault handoff, settings access and repeated interruptions. Pass |
| One open connection (3D) | Twenty-four tests in `ScannerSessionTest`. Eight of them cover startup, settings, resets, search limits, fault clearing and late replies. Pass |
| Connecting and recovering (3E) | The original seventeen tests passed at `4519844`. Five additional cases in `ConnectionEngineTest` cover factory failure, mixed initial failures, setup time and delayed transport release. The scope cancellation test also checks the final state |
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
| Does it give the same identity every time? | Never rely on the text alone. See the conditions for step 6 | Open |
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
  ENG --> CORE["obd-core<br/>protocols, commands, decoding"]
  VF --> CORE
```

Only `app` may use Android. The build enforces this, because the other modules are plain Kotlin.

### Rules

1. **One owner for each fact.** Everything else is derived from it.
2. **Parse once, judge later.** A decoder reports all that arrived. The caller decides whether it is good enough, and never parses again.
3. **One command at a time.** Everything goes through one executor and, from step 3, one queue.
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
| Vehicle and adapter scopes, fact ownership and evidence replacement | [`Evidence.kt`](../obd-core/src/main/kotlin/com/avirup/elmobd/core/Evidence.kt) |
| Command writes, late reply waits, reply buffering, stray prompt limits and why a link was lost | [`CommandExecutor.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/CommandExecutor.kt) |
| Lane order, settings, merging, cancellation and queue shutdown | [`RequestQueue.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/RequestQueue.kt) |
| Adapter settings, cache invalidation, restarts and CAN fault handoff | [`AdapterConfigurator.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/AdapterConfigurator.kt) |
| Finding the car, decoding replies and when a reply ends the link | [`ScannerSession.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/ScannerSession.kt) |
| When to connect, reset, reconnect or give up | [`ConnectionEngine.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/ConnectionEngine.kt) |
| What a screen can show about the connection | [`ScannerState.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/ScannerState.kt) |
| Fixed waits and connection limits | [`Timing.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/Timing.kt) |
| What the adapter check asks | [`AdapterCheck.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/AdapterCheck.kt) |
| Bluetooth input, output and socket ownership across reconnects | [`BluetoothTransport.kt`](../app/src/main/java/com/avirup/elmobd/scanner/BluetoothTransport.kt) |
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
| R13 | A new database with its own schema. Migrations are required from the first version that stores data worth keeping | Nothing old is imported |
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
| **Pending** — derive whether a trip is active from the recording session for R11. Until then, leaving the app stops the adapter check | When recording is implemented |
| Whether older cars put a part number in their reply to `0900`. `ObdDecoder.vehicleInfoSupport` expects none, and no free source settles it. If they do, the reply counts as damaged and never gives a wrong list | Before `0900` is used on protocols 1 to 5 |
| The vehicle file format, how a file is matched to a car, and which module holds the shared vehicle data. Format 2 of the old app is the reference. It has no place for discoveries | Before step 4 |
| Room or plain SQLite for the new database | Step 6 |
| What to tell the user when Android refuses Bluetooth although the app has permission. The state is `Unknown`, and the temporary screen shows nothing for it | Step 7 |
| A permanent signing key | Before anything in the app is worth keeping. See below |
| What internet access is for, and how the offline rule changes. The owner plans to add it | Before the `INTERNET` permission is added |
| How data moves from phone to phone. The owner plans to add it | Before that transfer is built |

### When the permanent connection screen replaces the adapter check

- Remove `AdapterCheck`, `CheckScreen`, `CheckRunner`, their check-only tests and the references in `ScannerApp` and `MainActivity`.
- Remove `MainActivity.share()`, `SharedReport.kt` and `SharedReportTest.kt`. Unless trip sharing needs them, remove the manifest's `FileProvider`, `shared_files.xml` and the direct `androidx.core:core` dependency after checking for other users.
- Remove `ElmReply.hasBanner` once its check-only callers are gone. Keep restart detection in the decoder.
- Start the reader when constructing `CommandExecutor` with an open transport. Remove explicit `start()` calls and update the single-reader check. Remove `executeInterrupted`, which only the adapter check uses.

### Conditions for later steps

Found while reviewing the connection code. Each must be met in its step.

| Step | Condition |
|---|---|
| After 1 | The code allows 35 s for the protocol search and the requirements 30 s. Keep 35 s until real adapters are measured, because a shorter limit could close the link during a slow search |
| 4 | Page 0 is asked with `ObdCommands.supportPage(0)`, not with `firstSupportPage`, which has the long limit of the search |
| 4 | Before a vehicle file can read manufacturer data on protocols 1 and 2, `SerialDecoder` must accept its headers, such as `6C F1 10`. Now it refuses all but the standard ones |
| 4 | Before a vehicle file can ask for more than seven bytes on protocols 1 to 5, decide whether to approve `ATAL`. Without it, the adapter cuts longer replies and they are refused |
| 4 | A refusal of a grouped request says nothing about each reading in it. Ask for them one by one before recording `Evidence` |
| 4 | Grouped requests are added to the approved list with an exact limit on their size |
| 5 | Assign a fresh vehicle scope until identity is established. Reuse a saved scope only for the same confirmed car. |
| 5 | The VIN is hidden before anything is logged, and printing an `ElmReply` does not show its lines. No VIN command may be added without this |
| 6 | Map opaque scopes to private vehicle and adapter records. Preserve the original observation time and adapter across reconnects. Firmware alone cannot identify the adapter. Persist only durable discoveries and support. |
| 6 | Saved adapter settings are matched on the Bluetooth address as well as the firmware, because many cheap adapters report the same text. The address stays in private storage |
| 6 | Decide from the real adapter's reply whether to keep text after the ELM version. `ElmDecoder.firmware` drops it, and it may be all that tells two adapters apart |
| Diagnostics | Older cars send several lines of fault codes without numbers, and a damaged line can seem to come from the wrong ECU. So one damaged line makes the list of every ECU in that reply incomplete. An incomplete list is never shown as "no codes" |

## Version numbers

The version has one source, [`gradle.properties`](../gradle.properties).

| Part | Example | Rule |
|---|---|---|
| `appVersion` | `2.0.0-alpha01` | The alpha number rises when a step is finished |
| `appBuild` | `1` | Rises by one for every APK handed over. Android uses it to order updates |
| Commit | `1a2b3c4` | Added by the build and shown in the app. `-dirty` means uncommitted changes |

The APK is named after both, for example `elmobd-2.0.0-alpha01-b1-debug.apk`.

**Signing:** builds use the debug key of the computer that made them. An APK from another computer, including a new cloud session, cannot update an installed one. Uninstall the old build first. This loses only the last check report.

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
