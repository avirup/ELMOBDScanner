# Acceptance matrix

> **Detailed reference, still in use.** The [current documents](../../archive/README.md) win if they disagree with this one.

**30A completed the [T01 design walkthrough](DIAGNOSTICS_UI.md#t01-walkthrough)** by inspecting Alpha 29 source at 00af46c. The standalone snapshot path preserves guided progress and history uses local files. All Alpha 30 device trials remain pending, including T01 in 30G and 30K. Record build, revision, environment, steps, observed result, evidence and unresolved limitations for each trial. Hardware behaviour requires a device trial. Use the smallest relevant subset for each batch.

| ID | Exercise | Expected evidence |
|---|---|---|
| T01 | Trace old and proposed entry points including offline history | Every retained operation has one destination. Browsing sends zero commands. Quick scan leaves guided progress intact |
| T02 | Start during preview, pending start, active ordinary or phone trip and repeated taps | Preview drains. Conflicts explain refusal. One lease, token and file set. No interrupted ordinary trip |
| T03 | Run a focused test with different ordinary widgets, sensor settings and automation enabled | Wire sequence contains only test requests and stated safeguards. Text results only. No ordinary samples or unselected streams |
| T04 | Rotate, background, return, Stop twice and use notification Stop | Same test, one finalization, no orphan jobs. Restore clean preview only after release |
| T05 | Unplug, lose prompt, fail restore or move during parked test | Safe termination, explicit partial evidence, preserved baseline, no silent diagnostic restart or unsafe next request |
| T06 | Upgrade fixtures, interrupt, retry, open old reports, recover and export | Stable checksums and links, no duplicate rows, historical versions intact. See [migration](MIGRATION.md) |
| T07 | Unknown vehicle, missing identity, multiple ECUs, calibration change and new adapter | Explain exclusions. No unrelated manufacturer probes or reused timing plan. Retain applicable vehicle knowledge |
| T08 | Feed valid zero, constant, filler, negative, truncated, wrong responder, NO DATA, timeout and skipped cases | Separate outcomes, bounded retries, no false promotion. Preserve unknown payloads when enabled |
| T09 | Quick scan, guided before, drive, after and report with missing replies | Per-ECU comparison, changed faults and missing evidence distinguished. Accessible partial history and exports |
| T10 | Run single-block and paired experiments under a tight budget | Actual rates, reference skew, gaps, rejected pairs and skipped requests shown. No invented samples |
| T11 | Replay one ride twice, add conflicting ride, reject field, delete one source | Independent counts stable, counterexamples visible, rejection retained, missing evidence flagged |
| T12 | Install old and updated packages, malformed and incompatible file, rollback and replay | Atomic activation, unchanged originals, no imported traffic or inherited approval for changed meaning |
| T13 | Inspect research export including nested and raw files, with location present | Disclose sensitive full exports. Exclude identifiers and location from filtered output. No network transfer |
| T14 | Compare baseline with faster incomplete groups and switch adapters | Incomplete replies fail validation. Safe fallback and pairing isolation. No experimental ordinary traffic |
| T15 | Build default and diagnostics-disabled variants, run ordinary capture and return from Diagnostics | Home, preview, recording, recovery and exports work independently. No inaccessible actions or diagnostic dependency |
| T16 | Long screen-off run on Realme, adapter removal, ignition cycle and process death | Document actual timestamps, recovery, missing intervals, saved files and duplicates. No claims beyond observed conditions |
| T17 | Import valid, oversized, malformed and unsafe vehicle files. Decode the same Eon samples with the code tables and the Eon file | Unsafe files are refused with nothing saved. Values agree, or each difference is explained. Import sends no requests. The Nexon draft imports, matches no car and starts no test |
| T18 | Run every test mode for the Eon and four made-up cars: another CAN address, 29-bit CAN, an older protocol and an electric car. Include a car without a calibration | Same app for all. Sent requests equal the confirmed plan. A failed first check, changed calibration or moving car stops the test |
| T19 | Pair and use the Eon with its file turned off, and an unknown car. Then add, remove and refuse a file. Search the source for vehicle details | Same standard requests for both. Standard features work throughout. Every remaining search result is explained |
| T20 | First start over an older installation: save the ZIP, delete, cancel, interrupt and repeat | Nothing is deleted without a choice. Profile, fuel log, service records and layouts remain. New recordings work in every case |
| T21 | Pick a vehicle without entering anything. Give two vehicles local details, switch between them and connect each one while the other is chosen. Repeat without a VIN, with changed software, with several ECUs, while moving and during a trip | Every result in the [mismatch table](VEHICLE_SELECTION.md#checking-for-a-mismatch). No manufacturer request while unresolved. The trip is kept and can be assigned later. Records never move to the wrong car |
| T22 | Before and after each part of the AdapterLink refactor, use the simulated adapter to connect, preview, record, lose the adapter and reconnect, stop during a blocked request, cancel a pending start, record from the phone only and run a parked test | Same requests in the same order, same saved rows apart from timestamps, same status messages and same final state |

For code changes run `bash gradlew :app:assembleDebug`. For the alternate build use `bash gradlew :app:assembleDebug -Pdiagnostics=false`. Keep output identities clear and restore the default build before distributing an APK. No new test infrastructure is required for this plan.

## 30B verification

At b0237ce, Gradle 8.9 with JDK 17 and Android SDK 35 built the debug APK offline with both `-Pdiagnostics=false` and the default configuration. The final default APK passed `apksigner verify` with v2 signing. Package inspection confirmed com.avirup.elmobdscanner, version code 29, minimum API 26 and target API 35.

A temporary JVM harness exercised the dispatcher, controller, capture option and cycle types and RecordingSession with stand-ins for Android, Compose state, acquisition and storage. Nine simulated sessions produced nine release callbacks and nine report callbacks. All 21 expected refusals matched their reasons.

| Check | Observed in the harness | Still requires a device |
|---|---|---|
| T02 | A queued benchmark held the only slot. Duplicate, ordinary and rediscovery requests were denied. Completion started it once. Loss of connection during the wait prevented rediscovery. Active phone and vehicle trips retained their session. | Check physical preview drain, messages, lease ownership and exactly one file set under rapid taps. |
| T04 | Repeated controller and session Stop calls signalled cancellation once. Repeated finalization closed each writer once. A stale completion could not clear a newer session. | Rotate, background and return during a diagnostic drive. Test notification Stop, sensor shutdown, settings restoration and preview resumption after release. |

The harness also exercised quick scan isolation, partial drive rejection, guided restore and reference cleanup. No physical scanner traffic, Android service lifecycle or real recording files were tested.

## 30C verification

Source 1755b6c. Gradle 8.9, JDK 17, Android SDK 35, debug builds offline with diagnostics disabled and then enabled. The default APK retains version code 29. The checks below used simulated transactions. No phone, scanner or vehicle was attached.

| Check | Observed | Remaining trial |
|---|---|---|
| T03 | A temporary Kotlin harness ran guided, comparison and full schedules. A comparison configured for 2101 and 0105 issued only that block and reference after setup and before restore. Nonmatching calibration suppressed manufacturer reads. The controller copied queued selections, excluded ordinary cached readings and enabled only the selected gyroscope. GPS without precise permission was refused. | Vary widgets, ordinary logging options and automation on Android. Check actual traffic and sidecars, permission denial, text results and sensor rates. |
| T04 | The same harness exercised the dispatcher, controller and RecordingSession with Android, storage and transport stand-ins. Nine simulated sessions produced nine releases and report callbacks. Repeated Stop and finalization, stale completion and 23 expected denials passed. | Rotate, background, reopen and use notification Stop. Verify one file set, sensor shutdown and clean preview only after lease release. |
| T05 | Simulated transport loss ended both research drive modes without another command. Failed restore marked the simulated session partial. A separate JVM check against compiled app classes stopped parked scans on motion, NO DATA, a responder change and ambiguous responders. It also checked rejected group fallback and 50 guided requests including a verified extra. | Test unplug, lost prompt, rejected settings restoration and stationary interlocks on hardware. Inspect saved evidence, baseline retention and clean reconnection. |

The sampling benchmark checks stationary speed approximately every three seconds between requests. Guard rows use the guard stage. Guard time stays in the timed window and guard reads earn no throughput credit. Account for this when comparing to earlier builds.

## 30E verification

Built normal and diagnostics-disabled debug APKs with JDK 17, Gradle 8.9 and SDK 35 on the 4140dec baseline plus 30E. Temporary JVM fixtures ran the compiled matcher with a simulated exchange and synthetic identity data.

| Check | Observed |
|---|---|
| T07 scope | An exact target produced seven comparison templates in stable order. Missing or different calibration, wrong protocol, headerless fallback and multiple responders produced no manufacturer shortlist. Shared PIDs remained attributed to both responding ECUs. |
| T07 identity | Missing VIN retained a provisional match without a polling key or automatic reconnect. Changing adapter, calibration or support bits changed the provisional scope. Replacing the adapter preserved VIN-scoped applicability and invalidated the timing key. |
| Compatibility | The same three-page fixture gave identical poll-v1 keys in compiled 30D and 30E classes. Ordinary fallback and plan preservation checks passed again. |
| B3 | Padded and unpadded 11-bit replies agreed for discovery and RPM. A padded 29-bit response retained its address. Truncated, wrong-length and overlong CAN frames were rejected. A legacy three-byte header with checksum decoded. |
| Request boundaries | The simulated trace matched the existing discovery sequence. Only private identity reads followed eligible discovery. No manufacturer commands ran. The summary and shortlist omitted the synthetic VIN. Confirmation showed an eight-read ceiling for a single reference and skipped an unsupported reference. |

Still open on Android and hardware — compare Capabilities and parked confirmation on-device, verify physical startup traffic, use a second adapter and another vehicle, check multi-ECU attribution, and change calibration before a parked trial. T06 still gates new discovery writes.

## 30F verification

Normal and Diagnostics-disabled debug APKs built with JDK 17, Gradle 8.9 and Android SDK 35. On the 0966fdd baseline plus 30F, temporary host fixtures exercised the compiled Kotlin classes. The JVM harness passed 80 assertions. A separate SQLite fixture used the application history query. No automated suite is retained under decision 015.

| Check | Observed |
|---|---|
| T08 replies | Zero speed and a zero support map remained valid. Repeats were static. All-zero and all-FF manufacturer pages were filler. Unknown payloads survived CSV writing. Negative service and reason, temporary, unsupported, busy, unavailable, NO DATA, timeout, disconnect and interruption were distinguishable. |
| Framing | Padded 11-bit and 29-bit CAN, a targeted module and a long ISO-TP survey reply with sequence wrap decoded. Wrong source, mixed sources, bad sequence, truncated and malformed replies did not earn positive evidence. |
| Parked runner | Synthetic successful trials reached eight reads. Three consecutive NO DATA replies or one explicit unsupported response stopped a block. Address restoration ran in all three cases. Excluded blocks and unavailable references emitted skip reasons. Confirmation showed the read limit and missing coverage. |
| Ranking and isolation | Selected references, recent usable replies, static or blank history, mean cost and stable ID ties affected order. Diagnostic observation retained latency without updating ordinary evidence. SQLite excluded mismatched vehicles, protocols and calibrations, ordinary, unavailable, unfinished, skipped and interrupted rows. Replacement pairing remained separately identified. |
| B4 and R3 | Shared decoders handled CAN counted codes and three-slot ISO 9141, KWP and J1850 samples. Tests included stored, pending, permanent, no codes, legacy source attribution, headerless fallback, optional checksum and incomplete data. |

On Android, verify history refresh after capture and deletion, the displayed order against the wire log, adapter changes, transport loss and retry, and real legacy ECU headers. Continue T06 recovery, export and rollback checks before enabling new discovery writes.

## 30G verification

Normal and Diagnostics-disabled debug APKs built with JDK 21, Gradle 8.9 and Android SDK 35 on the 642fcbd baseline plus 30G. JDK 17 was not available. Temporary Robolectric and JVM fixtures ran the compiled screens, controller, transport and recording code against a simulated adapter. All 13 passed on the final code. Two were rerun after a fault in the simulated adapter was corrected. No phone, adapter or car was used. No automated suite is retained under decision 015. Lint reports the same 10 false-positive errors and 22 warnings as before.

| Check | Observed | Still open on a device |
|---|---|---|
| T01 | Every destination opened with and without a connection, and Back returned to the page that opened it. Browsing sent no commands. A quick scan left the guided session unchanged. Diagnostic history opened offline. | Large text, small screens and landscape. Export through the system file picker. |
| T04 | Recreating the screen during a drive kept the same session. Stay kept recording. Stopping twice saved one drive file. Losing the adapter saved a partial drive and kept the guided step open. Reconnecting the same pairing continued it. | Background and return, screen off, notification Stop, real reconnect. |
| T09 | A before, drive and after session produced a report with one new and one disappeared code. In direct comparisons, a missing after-drive reply was reported as not comparable and never as cleared. Two ECUs were listed separately with their own codes, readiness and warning light. Cancelled and moving-car scans were saved as incomplete. | A real three-step session, a car with more than one ECU, and an older protocol. |

The fixtures also started Verify, Optimize, the sampling benchmark, baseline polling tests, the Eon comparison, full survey, instrument cluster check, marked recording and Rediscover from their new pages. Each one finished and saved a file, except Rediscover, which refreshed discovery and sent only AT, 01 and 09 commands. The optional condition field was hidden in the survey fixture, because its blinking cursor prevents the test tool from settling. A plain Material dialog did the same.

Not run: longer groups, phone sensors, the remaining module and engine checks, and typing a test condition. Try each once while parked.

## 30H1 verification

Normal and Diagnostics-disabled debug APKs built with JDK 21, Gradle 8.9 and Android SDK 35 on the e681ffd baseline plus 30H1. JDK 17 was not available. Temporary JVM and Robolectric fixtures ran the compiled parser, storage and screen against a simulated adapter. No phone, adapter or car was used. No automated suite is retained under decision 015. Lint reports the same 10 false-positive errors as before.

| Check | Observed |
|---|---|
| T17 refusals | Refused, each with the place named: write, clear, session, security, routine, reset and actuator services, adapter commands, broadcast and out-of-range addresses, unknown `needs`, unknown or repeated properties, oversized lists and files, hidden characters, broken JSON and format 1. In 6,000 randomly damaged files, every accepted request was still an allowed read and nothing crashed. |
| T17 import | Five bad files were refused through the screen with nothing saved. A good file was saved only after Install. While the page was open, the simulated adapter received only the standard live readings already running. |
| T17 Eon values | 16 numeric fields gave the same value and unit as the code tables for 3,000 random replies each. |
| T17 Nexon | The draft is listed and searchable, matches no car and has no test. |
| T12 storage | The same file twice changed nothing. Different content under one version, a lower version, and a changed meaning without a higher field version were refused. Restore worked for imported and bundled versions. One unreadable saved file did not hide the others. |
| Matching | Exact, confirmed and no match behaved as specified for the Eon and the made-up cars, including a missing calibration and a wrong protocol or address. |
| Build | An Eon file changed to contain a write request stopped the build. The APK contains two vehicle files and no internet permission. |
| Regression | The 30G fixtures passed again. |

**Differences between the Eon file and the code tables**

| Difference | Reason |
|---|---|
| No fields for two voltages and oil temperature in `2101`, the downstream oxygen sensor in `2102`, and everything in `2105`, `2113` and `2114` | Already judged wrong. The raw bytes stay |
| A reply of only `00` or `FF` gives no values. The code decoded some of these as zero | A blank block is not a reading |
| `2104` values `03`, `07` and `24` show AC and fan as unknown | Their meaning is not established |
| Injection words appear only as raw counts | The time per count is unproven |

Still open on a phone: import through the system file picker, large text, and restoring a version after an app restart. On the car: the match shown for the real Eon, and "no file fits" on another car.

## 30H1b verification

Baseline `769a34e` on `work`. Default and Diagnostics-disabled debug builds passed before the refactor and after each extraction with JDK 17, Gradle 8.9 and SDK 35. A temporary offline Gradle init script mapped the missing Kotlin JVM plugin marker to the cached Kotlin Gradle plugin at the same version (2.0.21). No build settings changed in the repository.

A temporary JVM harness ran the compiled controllers, scanner, dispatcher, recording session, execution and CSV writers with a simulated Bluetooth socket, synthetic CAN replies and stand-ins for Android services, preferences and SQLite. It advanced scheduled callbacks explicitly. T22 compared six traces and eight CSV files after each extraction with the baseline. Request order, observed statuses, final state and CSV contents apart from UTC timestamps matched on the comparison runs. One unpaced parked test skipped intermediate status updates when the writer finalized before the UI queue drained. Repeating with a short simulated response delay reproduced the baseline messages.

| Check | Observed in simulation |
|---|---|
| T02 | A start waited for the preview prompt. A second tap was refused. Disconnect cancelled a pending start without a file. |
| T04 | Two stops saved one trip. On the final code, live preview started a trip after two running RPM samples. Stopping through the service control and then the screen saved it once. |
| T05 | Invoking the three-second stop callback closed a blocked request. A normal parked scan finished. On the final code, losing the link during a parked speed request saved an interrupted session with no further request. A queued preview reply from an old connection did not set engine state on its replacement. |
| T15 | Both builds passed. The final disabled build also ran ordinary capture, blocked Stop, pending cancellation and phone-only recording. The simulated phone registered an accelerometer with compression off and sent no scanner requests. |
| T16, T22 | With Diagnostics enabled, the same simulated vehicle reconnected after a lost request. One trip contained the gap and reconnection markers. |

Device checks remain open. Verify rotation, background and notification Stop, actual sensors, storage and exports, scanner restoration, ignition cycling, repeated reconnects, a long screen-off run and process death on the phone. Check reconnection on a real drive before 30H3. The harness does not establish physical timing or Bluetooth reliability.

## 30H2 verification

Normal and Diagnostics-disabled debug APKs built with JDK 21, Gradle 8.9 and Android SDK 35 on the `ccb23f3` baseline plus 30H2. JDK 17 was not available. Temporary JVM and Robolectric fixtures ran the compiled app against simulated cars that answer by scanner address, as a real bus would. No phone, adapter or car was used. No automated suite is retained under decision 015. Lint reports the same 10 false-positive errors and 21 warnings as before.

| Check | Observed in simulation |
|---|---|
| T18 every mode | The Eon and all four made-up cars finished Read once, Compare, Record with markers and Record a drive through the app. Every request belonged to the confirmed plan. Every block was read at its own address. Scanner addressing was back to normal after each test. |
| T18 car without a calibration | The older-protocol car offered no test until it was chosen by name and its parked check passed. The check sent one block request. Blocks that had not passed a parked test were left out of the drive. Reconnecting the same car kept the result. |
| T18 stops | A changed calibration, protocol or set of supported readings, or no reply, stopped every parked test before the first block request. Drives continued with standard readings only. A moving car or missing speed stopped a parked test. |
| Failed check | No answer, a short or long reply, a refusal, or a reply to another request all failed the check. No answer was tried three times. The others were tried once. |
| T03 | Tests sent only their plan and the listed safety checks. An ordinary trip on the same car sent nothing from the vehicle file. |
| T05 | Moving, cancelling and losing the scanner each saved a partial result with its reason. Nothing restarted. |
| T10 | Reports showed actual rates, time between a block and its reference, rejected pairs and skipped blocks. With a slow scanner, pairs more than one second apart were counted and not used. |
| T14 | Missing, cut, mixed, short and refused replies gave no values. A rejected group was read one by one. If the ECU asked for more time during a drive, only standard readings continued. |
| Private reads | Replies were absent from the screen, the report, earlier replies and the filtered export. They stay in the full recording. |
| Storage | A version 1 `vehicle-files.db` opened with its imported file intact. Deleting a recording removed its earlier replies. |
| Regression | The fixtures from earlier batches passed after updating them for the moved pages, including the older Eon tests, guided session and reconnection. |

**Still open**

- **Parked Eon:** run Compare engine blocks, Mark switches and accessories, and Read identification. Compare the values with the same tests under Earlier Eon tests, which exist only in the 30H2 build (`fc2e16e`).
- **Eon drive:** record one drive with blocks and check that speed and RPM stay smooth.
- **Another car:** check that an unlisted car offers no test.
- **Older protocols:** addressing follows the ELM327 command set and has never been tried on a real older car.
- **Phone:** large text, screen off during a drive, and export through the file picker.

## 30H3 verification

Normal and Diagnostics-disabled debug APKs built with JDK 21, Gradle 8.9 and Android SDK 35 on the `fc2e16e` baseline plus 30H3. JDK 17 was not available. Temporary JVM and Robolectric fixtures ran the compiled app against simulated cars. No phone, adapter or car was used. No automated suite is retained under decision 015. Lint reports the same 10 false-positive errors as before and 23 warnings. The two new warnings ask for a faster settings write in `OldFiles.kt`. The slower one is deliberate, so names and notes are gone from storage before the old files are deleted.

| Check | Observed in simulation |
|---|---|
| T15 | Both variants built. Ordinary capture, reconnection, blocked Stop, recovery, phone-only recording and exports passed in the normal build. The disabled build was only compiled. |
| T19 same requests | The Eon, even with its file recognised, and an unknown car got exactly the same discovery and trip requests. No manufacturer request was sent on a trip. The app has no switch to turn off a bundled file, so that exact case was not run. |
| T19 source search | One line remains, explained in the [30H3 record](IMPLEMENTATION_PLAN.md#30h3--remove-vehicle-knowledge-and-start-clean). |
| T19 files | Files with a write service, broadcast address, oversized list, unknown `needs` or adapter command were refused and nothing was saved. |
| T20 notice | It appeared once at first start. Cancel and Decide later kept every old file, and the same choices stayed under Recordings → Manage. |
| T20 ZIP | It held the old recordings, reports, both databases, and names and notes as text. A save that ran out of space changed nothing and could be repeated. |
| T20 delete | It asked for confirmation and was refused during a recording. It removed the old files and their names and notes only. A deletion interrupted halfway was offered again. |
| T20 what stays | Vehicle profile, new recordings and adapter settings remained. The fuel log, service records and layouts are in app settings that the deletion never touches. A trip recorded while the old files were still there was saved in the new storage with its profile ID. |
| Eon results | Decoded values for the recorded Eon replies were identical to those from before the change. |
| Other cars | The four made-up cars finished their tests from their files alone. The car without a calibration followed the confirmed path, and a wrong block length stopped it. |
| Fuel | No estimate appeared until engine details were entered. After that another car got the air-based estimate, and the recording kept the details used. |
| Surveys | Each survey asked only for items the car advertised. Identification replies stayed out of the filtered export. |
| Dashboard | A saved layout with a removed AC tile kept all its other tiles. |

**Still open**

- **First start on the phone:** install over the present app. Save the ZIP and open it on a computer before deleting anything.
- **Kept data:** check the vehicle profile, dashboard layouts, fuel log and service records after the update. If the profile was never saved in an earlier version, its name and registration start blank and need entering once.
- **Engine details:** enter them and compare fuel estimates with full-tank fills.
- **Polling:** run **Optimize polling** again, because old settings are not carried over.
- **30H2 checks:** the parked Eon tests, one drive with blocks and a real reconnection are still to be done.

## 30H4 verification

Normal and Diagnostics-disabled debug APKs built with JDK 21, Gradle 8.9 and Android SDK 35 on the `83371cd` baseline plus 30H4. JDK 17 was not available. Temporary JVM and Robolectric fixtures ran the compiled app against simulated cars. No phone, adapter or car was used. No automated suite is retained under decision 015. Lint still fails with the same 10 false-positive errors and 23 warnings.

| Check | Observed in simulation |
|---|---|
| T02 | The list opened during a trip, but the choice could not change and the recording kept its vehicle. A pending start and a test use the same lock, which was read in the code but not run. |
| T07 and T21 mismatch table | Every row gave the stated result, including the same VIN with changed software, a car without a VIN, an incomplete reply, several ECUs and an older protocol. |
| T21 two vehicles | Switching changed the number, name, engine details, odometer, fuel calibration, saved records, gear ratios, polling settings and trips. App settings and layouts stayed the same. Approvals could not be checked, because approval is not available yet. |
| T21 requests during a mismatch | After **Decide later**, the same discovery and trip requests as for a car that was never seen. No manufacturer request was sent. Saved polling settings and evidence of the chosen car were neither used nor changed. |
| T21 speed reading | While a question was open, Home also read `010D`, as described in the [30H4 record](IMPLEMENTATION_PLAN.md#30h4--choose-a-vehicle-on-home). |
| T21 trip during a mismatch | Saved in full as Unassigned. Giving it to a car later left every byte of the recording unchanged. |
| T21 while moving | Nothing covered the screen at 30 km/h or during a trip. The Vehicle screen showed the question with its buttons turned off. |
| T21 nothing entered | A vehicle was picked and used straight away. The first trip or remembered car created its profile. |
| Older details | The profile kept its ID, number, odometer, engine details, fuel calibration and gear ratios. At first start the notice about old recordings came first and the vehicle question after it. `recordings.db` v1 opened with its rows intact. |
| Newer vehicle file | All local details stayed. An exported file held none of them. |
| 200 made-up files | On the build computer, opening the list took about 0.2 s and each search 0.1 to 0.3 s. Comparing one car took a few milliseconds. |
| T15 | The disabled build remembered a car, warned about a mismatch and, during a trip, reconnected to the same car and refused a different one. |
| Layout | Checked at 360 and 393 dp, in landscape and with 180% text. |
| Earlier behaviour | Decoded Eon values and the simulated connection, trip, reconnect and Stop sequences matched those from before 30H4. |

**Still open**

- **First start on the phone:** answer which vehicle your details belong to, then check the number, odometer, fuel log, service records and gear ratios.
- **The real cars:** connect the Eon with Eon chosen and expect no question. Connect the Nexon with Eon chosen and expect the warning when parked.
- **The Nexon file is a draft.** With Nexon chosen, the app asks once whether this is your car.
- **While driving:** confirm that no question appears over the screen until the car stops.
- **Speed of the list** with many files on the phone. Only two files come with the app so far.
- **Reconnection** on a real drive, in both builds.

## Live data fixes after 30H4

Covers B1, B7 and issues #24, #25 and #31, on the `9eb7e0f` baseline. Both variants were compiled with JDK 21 and Android SDK 35. No APK was built, and lint was not run. A temporary JVM and Robolectric harness ran the app's connection, preview, trip and service code against a simulated ELM327. The four checks for the reported full-app faults (#24, #31 twice, B7) were also run on the baseline and failed there. No phone, adapter or car was used. The harness was not kept, under decision 015.

| Check | Observed in simulation |
|---|---|
| B1 one lost reply | RPM stayed at 3.7 updates per second, against 3.75 with no loss. Scattered losses rejected no group. |
| B1 group that always fails | Tried three times, then replaced by a pair. |
| Silent ECU | Thirty seconds of NO DATA rejected no group. |
| #24 live data | After a timeout on `010C0D0B`, the next connection started with `010C0D`. The timeout expired after ten minutes, a repeated one did not, and another car was unaffected. |
| #24 trip | A trip resumed without the group and stayed one recording. |
| Unplugged scanner | The trip resumed as one recording and still used the group. |
| #25 | A reading marked unavailable was asked again after 5 seconds, alone, and then polled normally. One that still gave no data cost one request in a simulated hour. |
| #31 | With the ignition off, the app sent one RPM request in 5 seconds. Live data returned within 7 seconds of the ECU answering, also after leaving and reopening the screen. Auto-start worked. **Retry ECU** worked during a check. |
| B7 | With storage blocked, the recording ended with a message. The service showed its notification before stopping. An ordinary start and stop still saved one trip. |

**Still open**

- **Key cycle in the car:** with Live data open, turn the ignition off for a minute, then start the engine. Try it with auto-start on and off. Some scanners restart when the engine cranks, and then need a manual reconnect.
- **Polling speed:** compare RPM updates with the previous build on the real scanner.
- **B7 on a phone:** Android's own rule was not exercised, because Robolectric does not enforce it.
