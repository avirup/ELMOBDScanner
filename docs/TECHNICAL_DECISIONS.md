# Rebuild: design, decisions and progress

This is the main document for the rebuild. It says what is being built, why, and how far it has got. Update it whenever a decision, a file or a status changes.

**Current state:** step 1 is written and passes on a simulated adapter. It is not finished until the check has run on the real one. See [progress](#progress).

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
| 1 | Adapter check | The real adapter connects, gives its identity reliably, and the [open questions](#questions-for-the-real-adapter) are answered | Reply filtering and firmware validation updated. Waiting for phone and adapter checks. |
| 2 | Protocols, evidence, result models and all decoders | They read the raw replies from step 1 and every known protocol layout | Not started |
| 3 | Request queue, session and connection | Requests are ordered, cancelled and recovered within fixed limits | Not started |
| 4 | Discovery and live readings | Live readings appear while discovery continues | Not started |
| 5 | Vehicle identity and main ECU | Known, provisional, conflicting and multi-ECU cars are handled | Not started |
| 6 | Storage and reconnection | Saved facts are reused and never move between cars | Not started |
| 7 | Finished screens | Checked on the phone and in the car | Not started |

### Files

About 31 production files are planned for connection and discovery. A file is added when something first uses it.

| Module | Written | Planned |
|---|---|---|
| `obd-core` | `Commands`, `ElmDecoder`, `Adapter` (firmware only) | `Protocol`, `Evidence`, `VehicleIdentity`, `DiscoveryResult`, `MeasurementCatalogue`, `CanDecoder`, `SerialDecoder`, `ObdDecoder`, `SupportBitmap`, `RequestLimits` |
| `scanner-engine` | `Transport`, `CommandExecutor`, `AdapterCheck` (temporary) | `ScannerSession`, `ScannerState`, `RequestQueue`, `Timing`, `ConnectionEngine`, `AdapterConfigurator`, `DiscoveryEngine`, `LiveMonitor`, `CapabilityResolver`, `IdentityResolver`, `ScannerRepository` |
| `app` | `ScannerApp`, `MainActivity`, `SharedReport`, `BluetoothEnvironment`, `BluetoothTransport`, `PhoneClock`, `CheckRunner` and `CheckScreen` (temporary) | `LocalScannerRepository`, `ConnectionPresentation`, `ConnectionPanel`, `ConnectionScreen` |
| `vehicle-files` | None | Designed after step 5. Generic connection must work without it |

### What has been checked

| Check | Result |
|---|---|
| Automated tests on a computer | 26 passed: adapter text 8, command executor 9, adapter check 9. Not repeated since the command executor, the protocol hint and the adapter text decoder changed |
| Debug APK | Builds with JDK 21 and Android SDK 35 |
| Bluetooth on/off noticed without a screen | A one-off check on a computer passed on an earlier version. Not repeated since reads moved to the background |
| Light status bar icons, settings button after a refusal, sharing as a file, stop reasons | **Written, not compiled or tested yet** |
| SharedReportTest (background file writing and separate copies), permission restoration and background stop | No compile checks or tests run for this update |
| Pairing changes, adapter names and order, hidden Low Energy devices, Stop button, background Bluetooth reads, refusal despite permission, background socket closing, single open, closing a link that is out of step, real reason for a link lost between commands | No compile checks or tests run for this update |
| Refresh after a failed Bluetooth read and reconnect during a slow close | No compile checks or tests run for this update |
| Command queue limits, duplicate start and write confirmation | Tests and compile checks not run for this update |
| Hidden restarts, sleep warnings and car data refused as an adapter name | Tests and compile checks not run for this update. No tests cover them yet |
| Null-only prompts, descriptions mentioning ELM327, errors with banners and mixed firmware replies | Tests and compile checks not run for this update |
| Phone, real adapter and car | **Not done** |

### Reply regression checks (pending)

- Send a prompt containing only zero bytes and whitespace, then a valid reply. Only the second frame should answer the command.
- Return `ELM327 compatible adapter` for `AT@1`. It should set neither banner nor restart. Append a separate `ELM327 v1.5` line and verify both flags. An explicit `ERR94` or `LV RESET` still signals a restart.
- A banner alongside an error must yield no firmware identity. A clean `vLinker MC` should remain valid.
- Add `41 00 BE 3E B8 13` or `4100BE3EB813` beside that fallback name or on a separate line. Verify no firmware identity is returned.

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

Step 1 answers these. Steps 2 to 4 depend on the results. Record them here with the adapter and date.

| Question | Why it matters | Result |
|---|---|---|
| Can it connect again without a reset? Does it keep its settings? | Decides how fast a dropped link can recover | Open |
| Does it accept settings before a car is found? | Lets headers be switched on once, so `0100` is sent once | Open |
| Does it accept a protocol hint, and is that faster? | Decides whether to remember the last protocol | Open |
| Does it stay in step after an interrupted request? | Decides whether a lost prompt always needs a new connection ([R07](#decisions)) | Open |
| Does it give the same identity every time? | Identity is part of what saved settings are matched against | Open |
| How long do the search and a normal reply take? | Sets real time limits | Open |

**How to run it**

1. Park. Plug in the adapter and switch on the ignition. The engine can stay off.
2. Close the old app and any other scanner app.
3. Open **ELM OBD 2**, choose the adapter and tap **Run check**. Leave the app open for one or two minutes.
4. Tap **Share report**. The report has no VIN and no Bluetooth address.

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
| Which commands may be sent, and their time limits | [`Commands.kt`](../obd-core/src/main/kotlin/com/avirup/elmobd/core/Commands.kt) |
| Adapter text, restart detection and firmware validation | [`ElmDecoder.kt`](../obd-core/src/main/kotlin/com/avirup/elmobd/core/ElmDecoder.kt) |
| Command writes, reply buffering and stray prompt limits | [`CommandExecutor.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/CommandExecutor.kt) |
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
| R07 | A lost prompt means a new connection, until step 1 shows that the adapter recovers safely | A wrong pairing is worse than a slow recovery |
| R08 | Each fact is not asked, not answered, known, unsupported, invalid or in conflict. A known value records its ECU, time, and whether it came from this connection or storage. "Not answered" never replaces "known" | In the old app, one lost `0140` reply erased the car's identity |
| R09 | The main ECU is the one that also reports engine-only readings such as fuel trim, ignition timing or manifold pressure. On a tie, ask the driver once and remember it | A gearbox can also report RPM, speed, load and coolant. Never assume `7E8` or the first reply |
| R10 | Requests state the adapter settings they need. The configurator sends only the differences | No separate restore step can be forgotten |
| R11 | Disconnect when the app goes to the background without an active trip. Rotation, theme and language changes keep the connection | Same product behaviour as before, without losing the link when the screen is recreated |
| R12 | Read-only limits belong in `obd-core` | Every command is created there, including later ones from vehicle files |
| R13 | A new database with its own schema. Migrations are required from the first version that stores data worth keeping | Nothing old is imported |
| R14 | Declare the background service and notification permissions now. The service itself, and the notification question to the user, come with recording | Asked for by the owner. Background behaviour stays as in R11 until then |

### Still open

| Question | Needed by |
|---|---|
| **Pending** — derive whether a trip is active from the recording session for R11. Until then, leaving the app stops the adapter check | When recording is implemented |
| Room or plain SQLite for the new database | Step 6 |
| What to tell the user when Android refuses Bluetooth although the app has permission. The state is `Unknown`, and the temporary screen shows nothing for it | Step 7 |
| A permanent signing key | Before anything in the app is worth keeping. See below |
| What internet access is for, and how the offline rule changes. The owner plans to add it | Before the `INTERNET` permission is added |
| How data moves from phone to phone. The owner plans to add it | Before that transfer is built |

### Conditions for later steps

Found while reviewing the connection code. Each must be met in its step.

| Step | Condition |
|---|---|
| After 1 | Keep `executeInterrupted` only if the real adapter recovers safely. Otherwise delete it |
| After 1 | Set one limit for the protocol search from the measured time. The code allows 35 s and the requirements 30 s |
| 3 | Once the protocol is known, a request gets a short limit, not the one for the search |
| 3 | Turn the adapter's memory off (`ATM0`) before a protocol hint. Otherwise it saves a hinted protocol that works |
| 3 | Dropping a request cancels it only while it waits. A running one finishes, because cancelling it closes the link. Leaving a screen must not force a reconnect |
| 3 | A lost link is announced at once, with a reason type instead of text |
| 3 | A reply that does not match its request closes the link. This needs the decoders from step 2 |
| 3 | After `ElmReply.restarted`, all settings are sent again. Decide whether to approve `ATFE`, because a restart can stop the adapter from searching CAN protocols |
| 3 | `ElmReply.sleepWarning` is acted on, also when the warning arrives between commands |
| 4 | Grouped requests are added to the approved list with an exact limit on their size |
| 5 | The VIN is hidden before anything is logged, and printing an `ElmReply` does not show its lines. No VIN command may be added without this |
| 6 | Saved adapter settings are matched on the Bluetooth address as well as the firmware, because many cheap adapters report the same text. The address stays in private storage |
| 6 | Decide from the real adapter's reply whether to keep text after the ELM version. `ElmDecoder.firmware` drops it, and it may be all that tells two adapters apart |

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
