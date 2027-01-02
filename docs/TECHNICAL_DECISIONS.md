# Rebuild: design, decisions and progress

This is the main document for the rebuild. It says what is being built, why, and how far it has got. Update it whenever a decision, a file or a status changes.

Step 1 is implemented and awaits a real adapter. No later step waits for it, because the app must suit any adapter. See [progress](#progress).

## What this is

ELMOBDScanner is being rebuilt from its requirements. Connection and discovery come first. Live polling and offline trip recording are implemented. Recording, history, live dashboards and read-only diagnostics await phone and car validation.

The old app is a reference for requirements, observed behaviour and known faults. The new code does not depend on its implementation, databases or file formats, and does not read its data.

| | Old app | Rebuild |
|---|---|---|
| Branch | `main` | `rebuild` |
| Last version | Alpha 30H4, commit [`9eb7e0f`](https://github.com/avirup/ELMOBDScanner/tree/9eb7e0fe03b51be000e2a2a4056b1443866c016e) | See [version numbers](#version-numbers) |
| Application ID | `com.avirup.elmobdscanner` | `com.avirup.elmobd` |
| Name on the phone | ELMOBDScanner | ELM OBD 2 |

Both can be installed on one phone. Only one can use the adapter at a time. Keep recording trips in the old app until recording is verified on the phone.

Useful parts of the old documentation:

- [Connection and live data requirements](https://github.com/avirup/ELMOBDScanner/blob/9eb7e0fe03b51be000e2a2a4056b1443866c016e/docs/archive/CONNECTION_AND_LIVE_DATA_REQUIREMENTS.md), sections 1 and 2. The timing limits there still apply.
- [Status and bugs](https://github.com/avirup/ELMOBDScanner/blob/9eb7e0fe03b51be000e2a2a4056b1443866c016e/docs/BUGS_AND_REFACTORS.md)
- [Project overview](https://github.com/avirup/ELMOBDScanner/blob/9eb7e0fe03b51be000e2a2a4056b1443866c016e/docs/PROJECT_OVERVIEW.md), including what was measured on the Eon

## Progress

| Step | Build | Finished when | State |
|---|---|---|---|
| 1 | Adapter check | The real adapter connects, gives its identity reliably, and the [open questions](#questions-for-the-real-adapter) are answered | Removed in build 10, as the owner decided. Normal use and the connection log now answer the questions. Adapter validation pending. |
| 2 | Protocols, reply decoders, standard measurements and evidence. See the [step 2 plan](#step-2-plan) | They read the raw replies from step 1 and every known protocol layout | Request matching and live sample selection tightened. It closes when `AdapterReportTest` reads a real report from step 1 |
| 3 | Request queue, session and connection. See the [step 3 plan](#step-3-plan) | Requests are ordered, cancelled and recovered within fixed limits, on a simulated adapter with faults | Read commands, ECU deadlines and logging revised. Real adapter checks follow in step 7 |
| 4 | Vehicle files, discovery and live readings. See the [step 4 plan](#step-4-plan) | Live readings appear while discovery continues, and what the car reports replaces what its file says | 4A through 4G are built and reviewed together. Simulated checks pass. Real adapter checks follow in step 7 |
| 5 | Vehicle identity and main ECU. See the [step 5 plan](#step-5-plan) | Known, provisional and multi-ECU cars are handled | 5A through 5D are built. The 5D review and simulated checks are complete. Real car checks follow in step 7 |
| 6 | Local vehicle copies, storage and reconnection. See the [step 6 plan](#step-6-plan) | Saved facts are reused and never move between cars. What a car reports replaces what its file says | 6A through 6D reviewed with step 7. Tests cover rejected matches, immediate disconnects and file failures. Real car checks pending |
| 7 | Finished screens. See the [step 7 plan](#step-7-plan) | Checked on the phone and in the car | 7A through 7E compile and unit tests pass. The [new Home screen](#the-home-screen) also compiles and passes its tests. Phone and car checks are pending. |
| 8 | Offline trip recording. See the [step 8 plan](#step-8-plan) | One trip survives screen changes and automatic reconnects. After a crash, committed samples can be reopened without mixing cars | Recording can start on a provisional match. Zero RPM or connection loss starts one five-minute countdown. R19 removes the confirmation prompt on recovery. Compiles and simulated tests pass. Phone and car checks pending |
| 9 | [Trip history, review and export](#step-9-trip-history-review-and-export) | Reopen and compare saved trips, inspect gaps and save filtered files on the phone | Implemented with schema 3, bounded graph queries and label recovery. Phone and car checks pending |
| 10 | Live dashboards, adapted from the old app. See the [step 10 plan](#step-10-plan) | The three old styles show live gauges and graphs on any car, can be rearranged while parked, and are checked on the phone and in the car | 10A through 10J and the follow-up on gear learning, gauge limits and recording controls are written with tests. Compiles and simulated tests pass. Phone and car checks pending |
| 11 | Read-only diagnostics. See the [step 11 plan](#step-11-plan) | One scan reads codes, checks, freeze frames and test results, is compared with the last one, and never calls an incomplete reply "no codes". Checked in the car | 11A through 11J implemented. See the automated checks below. Phone and car checks pending |
| 12 | Garage and fuel analysis | Review fills, date and distance reminders, fuel history, trip estimates and tank calibration | Implemented, with the [new Garage screens](#the-garage-screens). Compiles and automated tests pass. Phone checks pending |
| 13 | Playground, for finding out what a car's data means. See the [step 13 plan](#step-13-plan) | The hidden readings experiment passes on real cars, whichever are at hand: known values are found again, and nothing false becomes Likely | 13A to 13J written. They compile and automated tests pass. Phone and car checks pending |
| Identity patch | [VIN and engine ECU serial](#vin-and-engine-ecu-serial) | Restore on either key, retry missing keys once and prefer VIN | Format 5, confirmed-car history, adapter fallback and file preferences implemented. Compiles and automated tests pass. Vehicle validation pending |
| Settings refresh | Settings, connection log, licences and adapter choice in the card style of Garage. The adapter check is gone | Implemented. Compiles and tests pass. Phone checks pending. |
| Garage forms refresh | Free-text service entry, grouped fill-up fields, one picture of a generic hatchback for every car and unified Edit car page | Implemented. Phone checks pending. |
| Trips refresh | Trip cards grouped by month and tabbed review with whole-trip export from one download icon on every tab | Implemented. Phone checks pending. |
| Live data refresh | Inline values and units with a one-minute trend, drag handles and a trend-only measurement page | Implemented. Phone checks pending. |
| UI 11 | App design foundation | Mint preset, shared page title, actions, flat cards and destination tiles. Instrument screens retain their original theme. | Implemented. Phone checks pending. |
| UI 12 | Home and adapter selection | Adaptive six-tile Home, adapter name, recording controls, automatic silent ECU retry and likely OBD devices in the picker. Build 14 adds every paired device and one steady message for a silent car. | Implemented. Phone checks pending. |
| UI 13 | Garage and Car details | Use a shared adaptive vehicle card and the Home navigation grid. | Implemented. Phone checks pending. |
| UI 15 | Live data and Measurement | Grouped rows, inline units, trend and shared recording controls | Implemented. Phone checks pending. |
| UI 16 | Trips, search, filtering and comparison selection | Shared cards, car filter sheet, separate search state and empty results | Implemented. Phone checks pending. |
| UI 17 | Trip review and comparison | One export action, shared tabs, chart controls, fuel summaries and matching trip cards | Implemented. Phone checks pending. |
| UI 18 | Fuel, Services and Calibration | Shared visit controls, estimate settings, reminders and calibration feedback | Implemented. Phone checks pending. |
| UI 19 | Diagnostics and scan results | Shared summary, ECU-specific fault details, checks, history and saved report actions | Implemented. Phone checks pending. |
| UI 20 | Settings, Appearance and support | Built-in themes with live previews, adapter choices, connection log and licences | Implemented. Phone checks pending. |
| UI 21 | Consistency review | Reviewed reuse, missing logic and failure paths. Dashboard excluded. | Static review complete. Phone checks pending. |
| UI 22 | Save recovery and file selection | Keep failed drafts, retry storage, respect explicit file rejection. Complete trip ZIP only per owner. | Implemented locally. Checks pending. |
| UI 23 | Trip comparison and fuel editing | Back restores candidates, then review, then Trips. Validation shares model limits. Full-trip ZIP remains the only export. | Implemented locally. Checks pending. |
| UI 24 | Shared components, spacing and formatting | Home, Garage and Car details share a responsive layout. Lists share card edges, dividers and row spacing. Counts and measurement values use common display formats. Dashboard layout stays separate. | Implemented locally. Device checks pending. |
| UI 25 | Trip history queries and cleanup | Garage reads count and latest start. Garage Trips, Calibration and Diagnostics filter in SQLite. Trips reads storage in the same snapshot. Reuse tank and adapter lookups and one car edit path. | Implemented locally. Checks pending. |
| UI 26 | Accessibility, responsive layouts and regression | Larger chart controls, accessible sample inspection, spoken comparisons, responsive trip headers, tabs and dates, and higher recording icon contrast. Dashboard excluded. | Implemented locally. Phone checks pending. |
| UI 27 | Everyday corrections | Keep Reload available if the first history read fails. Allow same-day and historical fill-ups with consistent odometer readings. Explain reversed calibration dates. Allow reading existing notes while edits are locked. | Implemented. Phone checks pending. |
| UI 28 | Simplification and efficiency | Prepare searchable times with trip labels, reuse Garage calculations and number formatting, and separate note saving from trip deletion. Dashboard excluded. | Implemented. Phone checks pending. |
| #143 | CAN polling recovery | Preserve grouped throughput after occasional lost replies and retry after persistent failures | Implemented. Tests and simulation passed. Drive check pending. |
| Group composition | Group composition | Prefer similar target intervals and limit early requests for slow values | Implemented. JVM tests passed. Real adapter checks pending. |
| PID combinations | PID combinations | Avoid repeatedly failing sets without excluding the same PIDs from other sets | Implemented. JVM tests passed. Real adapter checks pending. |
| Polling health | Polling health | Keep per-connection counters with trip checkpoints | Implemented. JVM tests passed. Database and phone checks pending. |

### Files

About 35 production files are planned for connection and discovery. A file is added when something first uses it.

| Module | Written | Planned |
|---|---|---|
| `obd-core` | `Commands` (typed reads), `ElmDecoder`, `Adapter` (firmware only), `Protocol`, `CanDecoder`, `SerialDecoder`, `ObdDecoder`, `SupportBitmap`, `Measurement`, `MeasurementField`, `MeasurementCatalogue`, `Evidence`, `DiscoveryResult`, `VehicleIdentity`, `MainEcu`, `SavedFacts`, for diagnostics `DiagnosticCommands`, `DiagnosticDecoder`, `FaultCode`, `Readiness`, `MonitorResult` and `EcuInfo`, and the data files `standard-measurements.json` and `fault-codes.json` | |
| `scanner-engine` | `Transport`, `CommandExecutor`, `Exchange`, `RequestQueue` (one worker per connection), `AdapterConfigurator` (per-connection settings and fault handoff), `ScannerSession` (search and page-zero updates), `ReadingReplies` (per-ECU deadlines and reply validation), `ConnectionEngine`, `EventLog`, `Recovery`, `ScannerState`, `Timing`, `DiscoveryEngine` (shared discovery pass, then the identity), `IdentityResolver`, `Choices` (driver decisions and automatic selection notices), `CurrentCar`, `SavedCars`, `CapabilityResolver` (reuses unchanged ECUs), `LiveMonitor` (one worker per monitor) and `LiveSchedule` (per-connection polling and refusals), `ScannerRepository` (discovery and polling for the app), `PollingDemand`, `TripSession` (start eligibility and stop timer) and `TripStore` (includes `SampleBatch` and `TripSummary`), `LiveHistory` (the last five minutes for graphs), `ReadingPriority` (the one priority list), `CarGauges` (limits of a gauge from the driver or the vehicle file), `GearResolver`, `GearLearner`, `DiagnosticSession` (one scan at a time), `ScanReader` (what a scan asks), `DiagnosticScan` (the result, its verdict and `ScanStore`) and `ScanComparison`. `CarMap` lists what a car offers, also without a formula | |
| `app` | `ScannerApp` (shared application scope), `MainActivity`, `BluetoothEnvironment`, `BluetoothTransport` (asynchronous socket release), `PhoneClock`, `PhoneConnection`, `ConnectionLog`, and in `ui` `ScannerScreens`, `Theme`, `ConnectionPresentation`, `HomeScreen`, `HomeCard`, `AdapterPicker`, `ReadingText`, `LiveScreen`, `SelectionNotice` (includes `NoticeTimer`) and `SettingsScreens`. Font, icons and their licences come from the old app. Recording uses `TripDatabase`, `RecordingService` and `RecordingControls`. History uses `TripHistory`, `TripGraph`, `TripAnalysis`, `TripExport`, `TripFiles`, `HistoryScreen`, `HistoryValue` (shared background reads), `TripReview` and `TripChart`. The package `dashboard` holds `DashGrid`, `Presets`, `TileValue`, `DashboardFile`, `DashboardStore`, `GaugeScale`, `TileState`, `FaceInk` (shared drawing), `DialFace`, `BarFace`, `NumberFace`, `TrendFace`, `InstrumentFace`, `DashTile`, `DashboardScreen`, `DashboardHeader`, `DashboardEditor`, `TileSettings` and `LimitsDialog`. `LiveWishes` (what a visible screen asks) and `GraphScreen` are in `ui`. The package `diagnostics` holds `ScanFiles`, `ScanText`, `ScanReport` and `Driven`, and its screens `DiagnosticsScreen` and `ScanContent` are in `ui`. The package `playground` holds `PlaygroundScreen` (start page and which car is shown), `CarMapScreen` (one ECU) and `CarMapText` | |
| Identity patch | `Commands`, `VehicleIdentity`, `VehicleFile`, `VehicleFileReader`, `DiscoveryEngine`, `CarMatch`, `IdentityResolver`, `CurrentCar`, `ScannerRepository`, `SavedCars`, `HomeScreen`, `GarageCars`, `TripSession`, `TripStore`, `TripDatabase`, `ScanContent`, `CarRecord` | |
| Step 13C | `PlaygroundSession`, `PlaygroundStore`, `RecordingText`, `PlaygroundDatabase`, `Sql` (shared by both databases), `PlaygroundParts` (`ByteRow`), `PlaygroundText`, `WatchScreen`, `RecordingsScreen`, `PlaygroundRunning` | |
| Step 13D | `CandidateValues`, `Profiles`, `HiddenCheck` in `scanner-engine`. `ValueText`, `ValuesScreen` (list and check of the method), `ValueScreen` in `app` | |
| Step 13E | `TestPlan`, `Findings`, `ReplyReader`, `playground-actions.json` in `vehicle-files`. `LlmPackage`, `FindingsBook` in `scanner-engine`. `AskScreen`, `ReplyScreen`, `StepText` in `app` | |
| Step 13F | `TestPlanner`, `TestConditions`, `StepRunner`, `Checks`, `GearCheck`, `Score`, `Shelf` (opens findings and judges finished tests) in `scanner-engine`. `FindingsScreen` (list), `FindingScreen` (one value, and own actions), `TestScreen`, `StepScreen`, `ResultScreen`, `FindingText` in `app` | `Bar` is now in `Cards` |
| Step 13G | `HiddenRuns` in `scanner-engine`, `HiddenRun` in `Findings`, `RunsScreen` in `app` | |
| Step 13H | `BlockCourse`, `BlockScan` in `scanner-engine`. `BlockSearch` in `Findings` and `IdSet` (the numbers that were tried, one bit each) in `vehicle-files`. `BlockScanScreen` and `BlockCheckScreen` in `app` | |
| Step 13I | `Findings` (`stillKnown` and `known`, the only rule for a promoted finding), `Score`, `LlmPackage`, `ReplyReader`, `FindingScreen`, `CarMapScreen` | |
| Step 13J | `RecordedScreen` in `app`. The car button is `CarMenu` in `GarageCars`, shared with Garage | |
| Settings refresh | `SettingsScreens`, `AdapterPicker`, `Cards` (now holds `CardChoice`), `CarDetails` and `SharedReport` (moved from the removed `check` package) | |
| Garage forms refresh | `GarageScreen`, `GarageOverview`, `GarageCars`, `car_hatchback.webp` (36 KB, rendered for this app from its own 3D model, lit by a CC0 Poly Haven photo), `CarDetails`, `FuelScreen`, `ServicesScreen`, `VisitFields`, `GarageForms` and `GarageFormsTest` | |
| Trips refresh | `HistoryScreen`, `TripCards`, `TripReview`, `TripChart`, `TripActions`, `FuelReview`, `GarageScreen`, `ScannerScreens`, `TripHistory`, `TripAnalysis`, `TripFiles`, `TripExport`, search and download icons, `TripPresentationTest` and `TripDatabaseTest` | |
| Phone formats | `PhoneFormats` (dates, times and decimal marks), read by `ScannerApp` and `MainActivity`, used by `TripCards`, `HistoryScreen`, `GarageText`, `GarageForms`, `ScanText`, `LimitsDialog` and `GaugeScale` | |
| Live data refresh | `LiveOrder`, `LiveScreen`, `GraphScreen`, `RecordingControls`, `ScannerScreens`, `GarageOverview`, `LiveOrderTest` and `GraphTest` | |
| Garage and fuel | `Garage`, `Service` (the checklist and the next service), `GarageTest` and car JSON format 7 in vehicle-files, `ScannerRepository.updateGarage` and `editCar`, `TripSession` and `TripStore` in scanner-engine, `GarageScreen` (which page and which car), `GarageOverview`, `GarageCars` (car menu, unknown and no car, rename and forget), `CarDetails`, `FuelScreen`, `ServicesScreen`, `GarageForms` (input checks), `GarageText` (words, dates and money), `Cards`, `Fields`, `GarageFormsTest`, the picture `car_hatchback`, `Calibration`, `FuelReview`, `TripFuel`, `TripFiles`, `TripHistory`, `TripDatabase`, `TripDatabaseTest` and `TripFuelTest` in app | |
| `vehicle-files` | `VehicleFile`, `VehicleFileReader`, `VehicleJson` (input checks), `BundledFiles` (shared indexed loader for the app and tests), `CarRecord`, `RecordJson`, `CarStore`, `SafeFile` (writing for car records, dashboards and scans), the data file `hyundai.eon-0.8-petrol.json` and the list of files `index.txt`. Tests share `BundledTestData` and `vehicle-examples.json` | More vehicle files. A car without a file must still connect |
| App design foundation | ui/design/AppTheme, Theme, Cards, NavigationTile, ScannerScreens, ComponentPreviews and AppDesignTest | Phone checks |
| Home and adapter selection | HomeScreen, HomeCard, HomePreviews, ConnectionPresentation, AdapterPicker, ScannerScreens, HistoryScreen, ScannerRepository and their tests | Phone checks |
| Vehicle UI | VehicleCard, NavigationTile, HomeScreen, GarageScreen, GarageOverview, GarageCars, GarageText, CarDetails, GaragePreviews and GarageFormsTest | Phone checks |
| Live UI | MeasurementComponents, LiveScreen, LiveOrder, GraphScreen, RecordingControls, PhoneLink (Bluetooth, the chosen adapter and Connect, shared with Home and the dashboard), ReadingText, Cards, AppTheme, GarageOverview, ScannerScreens, LivePreviews and tests | Phone checks |
| Trips browser | HistoryScreen, TripBrowser, TripCards, Fields and TripBrowserTest | Check large text, search, rotation and return position on a phone |
| Fuel and service UI | VisitFields, Cards, GarageOverview, GarageForms, FuelScreen, ServicesScreen, Calibration, TripFuel, GarageFormsTest and TripFuelTest | Check full and partial fills, reminder changes, large fonts and drive selection after rotation on a phone |
| Diagnostics UI | DiagnosticsScreen, ScanContent, ScanDetails, ScanText and ScanTextTest | Check scan cancellation, history scroll, share and delete on a phone |
| Appearance and support | ScannerApp, ScannerScreens, SettingsScreens, AdapterPicker, HomeCard, ThemePicker, ic_palette, AppTheme, ThemeStore, ConnectionLog, ThemeStoreTest and ConnectionLogTest | Check rotation, restart, large text and theme changes while connected on a phone |
| Trip review UI | TripReview, MeasurementComponents, TripChart, TripActions, FuelReview, HistoryScreen, TripCards and TripReviewTest | Check small screens, chart gestures, rotation and picker cancellation on a phone |
| UI 22 | HistoryScreen, TripActions, TripReview, TripFiles, TripExport, TripFuel, ConnectionPresentation, CarDetails, GarageScreen, ScannerScreens, SavedCars, ScannerRepository | TripReviewTest, TripDatabaseTest, TripFuelTest and SavedCarsTest |
| UI 23 | HistoryScreen, TripBrowser, Fields, FuelScreen, FuelReview, GarageForms, Garage, TripFuel, Calibration and ConnectionLog | TripBrowserTest, GarageFormsTest and ConnectionLogTest |
| UI 24 | AppTheme, Cards, Theme, NavigationTile, HomeScreen, VehicleCard, LiveOrder, Calibration, Fields, SettingsScreens, PhoneFormats, ReadingText and their screen callers. Removed the unused duration helper from RecordingControls. | AppDesignTest, TripPresentationTest, GarageFormsTest and RecordingControlsTest |
| UI 25 | TripHistory, HistoryScreen, GarageOverview, Calibration, Driven, AdapterPicker, FuelScreen, GarageText and ScannerRepository | TripDatabaseTest, GarageFormsTest, ConnectionPresentationTest and SavedCarsTest |
| UI 26 | Cards, TripCards, TripChart, TripReview, GraphScreen, MeasurementComponents, VisitFields, VehicleCard, AppTheme and Calibration | AppDesignTest, GraphTest and TripPresentationTest |
| UI 27 | HistoryScreen, GarageForms, Calibration, TripActions and TripReview | GarageFormsTest and TripReviewTest |
| UI 28 | TripCards, TripBrowser, HistoryScreen, TripActions, TripSession, GarageOverview, GarageText, FuelScreen, Calibration and Driven | TripBrowserTest, TripPresentationTest, TripReviewTest, GarageFormsTest and ScanTextTest |
| #143 | LiveSchedule | GroupRecoveryTest and LiveMonitorTest |
| Group composition | LiveSchedule | GroupCompositionTest, ReadingPriorityTest |
| PID combinations | LiveSchedule | PidCombinationTest, GroupRecoveryTest |
| Polling health | PollingHealth, LiveMonitor, LiveSchedule, TripSession, TripStore, TripDatabase, TripHistory, TripExport | PollingHealthTest, TripDatabaseTest |

### Step 2 plan

Plain calculation in `obd-core`. It adds no commands. Parts 2A to 2E do not need the adapter. Each part is one commit.

| Part | Files | What it does | State |
|---|---|---|---|
| 2A | `Protocol`, `CanDecoder` | Lists protocols 1 to 9. Reads 6 to 9, joins long replies and checks byte boundaries for each ECU | Done, tests pass |
| 2B | `SerialDecoder` | Checks headers, lengths and checksums on protocols 1 to 5. Keeps damaged lines in order | Done, tests pass |
| 2C | `ObdDecoder`, `SupportBitmap` | Matches a reply to its request: data, refusal, "please wait" or a wrong answer. Checks the length, because protocol 3 cannot notice a lost zero byte. Joins the numbered parts of long answers on protocols 1 to 5. Lists supported readings | Done, tests pass |
| 2D | `standard-measurements.json`, `Measurement`, `MeasurementCatalogue` | Reads and checks the [formula file](#decisions) (R16). One converter turns bytes into values, later also for vehicle files. The first 33 standard PIDs produced 36 values. Since 13B there are 85 PIDs and 111 values | Done, tests pass |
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
- Each bus reply carries its protocol. Step 2C checks the requested IDs and widths before decoding. Service 01 support pages and service 09 item 00 use the same four-byte bitmap. Fault codes have their own decoder, see [step 11](#step-11-plan).
- For service 01, merge complete messages by ECU and PID. Only a later valid value for that PID replaces it. A wrong first PID indicates a mismatch. An unexpected later PID can mean a shifted field, so discard that message as damaged. A truncated refusal is also damaged.
- For numbered serial answers, damage discards the affected sequence, including a possible missing final part. Assembly can restart at part one. Unknown-source damage interrupts all sequences already in progress.
- Look up definitions and converted values by stable measurement ID. PID `03` uses the same state table for both fuel systems. Byte A keeps `fuel.status`. Byte B supplies `fuel.status2`, with zero meaning unavailable. Flags retain their numeric mask. Labels are for display only.
- Loading checks field bounds, code ranges, missing markers, shared table references and finite scaling across each raw range. Conversion validates each payload once. Catalogue definitions and results are read-only.
- The formulas were compared with the public PID table on Wikipedia, because the standard itself is not free. Codes that only one of the old app and that table explains are left out, and are shown as a number. The readiness tests in PID `01` are read by `Readiness` (step 11).
- "Not available" is kept apart from zero, for example when an oxygen sensor takes no part in the fuel trim.
- Each fact belongs to a vehicle scope, an ECU where applicable, and a stable discovery ID, support PID or live measurement ID. A vehicle-wide fact such as protocol has no ECU. Never combine facts across these boundaries.
- Current connection evidence takes precedence over saved discoveries, which take precedence over a vehicle file. Within a source, the latest complete, valid reply wins in arrival order even if the clock moves backwards. Failures leave established facts intact.
- PID support is independent of its live value. A complete bitmap can confirm or withdraw support on its own page. A positive bit survives reconnects without a reading. A new connection discards live values and refreshes file-only facts from the current file.
- Refusal codes `11`, `12`, `31` can establish unsupported status for a single discovery request, or for the matching service 01 PID when checking support. They can replace a file assumption but never an earlier known car value. Grouped, unrelated and temporary refusals remain inconclusive. Keep their reason code and retry individual items.
- Tests hold no VIN. Long replies are tested with the calibration ID in the ELM327 data sheet.
- The old notes hold real answers of the owner's car, but not the addresses, lengths or checksums around them. Those parts are rebuilt, so `ReplayTest` proves the meaning of the answers and not the exact text of the adapter.
- To finish 2F, put a shared connection log in `obd-core/src/test/resources/adapter-reports` as a `.txt` file, without the lines above the log. Until then that one test is skipped, not passed. A recording of the old app has a `raw_reply` column and could serve too, after its VIN and location are removed. It needs a small reader first.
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
| 3E | A new target resets recovery. Retry an initial connection once. If either open succeeded, allow a third try with reset. After setup allow three replacements, refreshing the budget after a minute of operation. From step 8 on, an active trip extends this (R18). Never replay a failed request. |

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

`ScannerRepository` connects the parts. Each explicit connection gets a new vehicle scope. A file chosen while disconnected belongs to the next connection. Switching cars clears the choice. Automatic reconnects keep the scope and choice. The session and its workers stay inside the engine module. On reconnect or a fresh search after an adapter restart, page 0 establishes the current responders. Previously refused pages may be asked again. Saved pages can guide polling only for ECUs heard on the current connection. A page 0 that announces no further page withdraws the later saved pages for that ECU. A protocol change triggers fresh discovery. Ending a session clears live samples and available capabilities. Wishes name an ECU and a value but no car, so they stay when the car changes. The app gives this object a scope off the UI thread.

The monitor accepts capabilities for its own vehicle scope. Withdrawing a reading cancels a queued request. An exchange already on the wire finishes. Restarts use the same retry and backoff rules as missing replies. The session checks grouped reads against the current CAN bus before sending. Manufacturer requests require the exact file protocol and a responding ECU from the current search. Only that ECU can supply data or ask for more time.

The order gives every car standard readings first (4A to 4D). Each part is one commit with its tests.

#### Vehicle file format

One JSON file for each model, in `vehicle-files`. It comes with the app. `format` is 4. The reader still accepts 3, which has no limits or gearing. A file of the old app (1 or 2) is refused with a clear reason. The car in this example is invented.

```json
{
  "format": 4,
  "id": "example.city-1.0-petrol",
  "version": 1,
  "name": "Example City 1.0 petrol",
  "source": "Where the information came from",
  "licence": "CC BY-SA 4.0",
  "covers": { "make": "Example", "model": "City", "years": [2012, 2018], "engine": "1.0 petrol" },
  "vehicle": { "energy": "petrol", "engineCc": 998, "cylinders": 3 },
  "gauges": { "engine.rpm": { "redFrom": 5800 } },
  "gearing": [140.0, 85.0, 58.0, 43.0, 35.0],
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
- Vehicle files cannot contain personal identifiers, adapter commands or code. Manufacturer `reads` still exclude `22F180` to `22F19F`, `2180` and `2181`. Only format 5 can select a [fixed identity retry](#vin-and-engine-ecu-serial).
- **`gauges` and `gearing`** hold the ends of a gauge, its red zone and the engine speed for each km/h by gear. See [limits and gearing](#limits-and-gearing-of-each-car).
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
| How often | The caller gives each wanted reading an interval. The monitor asks for the one that is most overdue for its interval, so a slow adapter slows everything evenly. Step 8 changes this: values on the screen come first (R17) |
| Stale | A value turns stale after 3 s or twice its interval, whichever is longer. It keeps its time. A lost link clears live values |
| No answer | After three misses in a row, a reading is asked only every 10 s. A permanent refusal stops it until the next connection, even if the reading is removed and selected again. A temporarily absent ECU can be retried. An answer brings a slow reading back to its own interval. A restart of the adapter during a request counts as a miss, or as a failed group, so one bad request cannot block the others |
| Groups | On CAN, up to three standard readings may travel together, including nearly due readings. Retry missing readings individually. A successful single confirms one failure for an empty group, or for the specific missing reading in a partial reply. Silence gives no evidence against grouping. Four consecutive confirmed failures pause grouping for 30 s at the affected scope. Keep polling individually. Each failed probe doubles the pause up to 300 s. Any grouped data resets the connection streak and pause. Each reading resets its own when returned in a group. Reconnecting clears all grouping history. |
| PID combinations | Track each exact set of standard PIDs on this connection. Count at most one confirmed failure per attempt. After four, skip that set for the same progressive cooldown. Only a complete reply for that set clears its streak. Other pairs and triples remain eligible under the connection and reading rules. |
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
| 5C | `DiscoveryEngine`, `IdentityResolver` | Asks after the first support page and works out who the car is, also after a reconnect |
| 5D | `BundledFiles`, `ScannerRepository` | Finds the fitting vehicle file, reports when the app selected it, keeps choices with their car, and lets a wish name the main ECU. Tests cover the whole path |

Each part is one commit with its tests.

#### Which car it is

| State | When | What the app may do |
|---|---|---|
| Unknown | The identity has not been read yet | Read live values and discover, as today |
| Known | A valid VIN was read on this connection | Restore the matching car immediately |
| By serial | Only the engine ECU serial matched one linked car | Restore that car and label its VIN as saved if present |
| Provisional | No usable VIN or linked serial | Let the driver select or save a car in Garage |

- **A valid VIN** has 17 allowed characters and is not filler, such as one repeated character. The check digit is not used, because many countries do not require it.
- **At each explicit connection** use the [VIN and engine ECU serial](#vin-and-engine-ecu-serial) as independent keys. If they disagree, the VIN wins. Keep the histories separate.
- **ECUs that disagree.** A used part can carry the VIN of another car. The VIN of the main ECU counts. Without a main ECU the car stays provisional.
- Calibration, protocol and ECU address alone never identify a car. With neither key available, a single confirmed car on this adapter can return.
- **A new connection** starts with a new vehicle scope. A unique match restores the saved vehicle file, ECU choice and local records.
- **An automatic reconnect** keeps the same car and any completed identity check (R19).
- **A lost reply changes nothing.** If the link broke before the check was complete, the reconnect continues it (R08).

#### VIN and engine ECU serial

A garage record keeps its random ID for trips, settings, service and fuel history. Car JSON format 6 added an optional private engine serial, its source ECU, time and adapter firmware. Format 7 adds the [service checklist](#step-12-garage-and-fuel-analysis). Formats 1 to 6 remain readable. Missing replies never remove a saved association.

After the first support page, ask for VIN (`0902`), engine serial (`22F18C`) and calibration (`0904`) before the other pages. Retry only missing identifiers once, silently. Addressed reads require a responding main ECU on CAN. Without one, repeat `0902` for a missing VIN and skip the serial. No guessed address, session change, write or unlock is allowed.

Vehicle file format 5 adds an optional object such as `"identity": {"vin": "0902", "serial": "22F18C"}`. Both entries are optional. The saved file choice takes priority over a unique calibration match. The first reads are fixed. On retry, `obd-core` accepts only `22F190` (default) or `0902` for VIN and only `22F18C` for serial. Formats 3 and 4 remain readable with the defaults and cannot declare this object. Bundled files use the defaults until a vehicle-specific retry is verified.

A fallback VIN needs exactly 17 bytes and the usual VIN validation. For serials the first implementation accepts complete printable text of 6 to 64 bytes, trims padding and preserves case. It rejects obvious filler, VIN-shaped values and the engine’s own calibration ID. Binary or unusual formats may go unrecognised. A serial identifies hardware and may be reused by another supplier. A unique local match is useful evidence, never a guarantee of global uniqueness. Support and stability on the real car remain unverified.

A first serial alone requires one confirmation in Garage. A VIN can replace or move a serial association automatically. A serial stored on several records cannot identify a car by itself. See [returning cars](#when-a-car-returns).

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
   A calibration match can guide the retry immediately. Activate the file and show any notice only after restoring saved preferences or finishing identification without a match. A saved choice of no file takes precedence.
3. The driver's own choice always wins, also the choice of no file. It belongs to one car. Choices stay with the current car during automatic retries. Choices for a known car are recorded immediately, even if the driver disconnects straight away.
4. Choosing a file sends nothing. Its requests go out only when one of its values is wanted, with the checks of part 4E.

`BundledFiles` finds the files through a list kept as data, because Android cannot search a folder inside the app. A new vehicle file must be added to [`index.txt`](../vehicle-files/src/main/resources/vehicles/index.txt), and a test checks this.

#### Telling the driver

The app never selects a car silently.

- **Popup.** It names the selected car, says that the app selected it automatically, and offers **Change**. For example: "Hyundai Eon 0.8 petrol was selected automatically. Check that this is your car."
- **Timed.** It closes by itself after 8 s and needs no tap, so it does not distract while driving. The time starts when the popup is visible, so it is not missed while the screen is off.
- **Afterwards** the car's name stays marked "Selected automatically" until the driver confirms or changes it. A missed popup therefore loses nothing.
- **Once for each selection.** An automatic reconnect does not repeat it. Another car, another file or a new match after a gap gets a new notice. Pass the displayed selection to `noticeShown` so a delayed acknowledgement cannot dismiss its replacement.
- **Not for the driver's own choice**, also when that choice returns for a known car.

Step 5 supplies the facts: which file is selected, whether the app or the driver chose it, and whether the notice was shown. The popup itself is part of the screens in step 7.

#### Privacy

Only the owner uses the app and its logs, so nothing is hidden inside it. Private data is removed when it leaves the app. This covers the VIN, engine ECU serial, the adapter's Bluetooth address and locations.

- **Inside the app** these are handled like other data. Logs may hold them, screens may show them, and step 6 saves them. The owner may ask for more protection later.
- **In every export or shared file** they are left out. For both identifiers that means the car record, and everything received after `0902`, `22F190` or `22F18C` until the next command. This does not depend on finding a VIN in the text, so damaged replies are covered too.
- **Exports** include the filtered connection log, the Step 9 readings and trip summary, and the Step 11 scan report.
- **Vehicle files, tests and documents** never hold them, because they are kept in the repository.

#### Limits

| Subject | Proposed |
|---|---|
| Order | Support pages, calibration and VIN, then the two possible addressed reads described below. A saved VIN can move the VIN request earlier. Live readings take turns with discovery (R06) |
| Time | Within the existing 10 s discovery budget. At most two attempts per protocol for each of VIN, serial and calibration |
| Older cars | Protocols 1 to 5 use the same two reads. Their numbered replies are already decoded. `0900` is not used, so its open question can wait |
| Diagnostics only | ECU name (`090A`) and calibration verification number (`0906`) are excluded from identity matching |

#### Decided by the owner

| Question | Decision |
|---|---|
| May the approved list grow by `0902` and `0904`? | Yes. Both only read |
| May the app choose a vehicle file by itself? Step 4 allows manufacturer reads only if the driver chose the file | Yes, when protocol, address and calibration all agree with exactly one file. A timed popup says so, and the driver can always change it. This extends the rule of step 4 |
| What is private, and where? | The VIN, Bluetooth address and locations are left out of exports. Logs and storage inside the app need no hiding |
| What about a car without a VIN? | Restore by unique serial, or by a single confirmed adapter association when both keys are absent. Otherwise offer confirmation |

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
| Car, one file each | A random ID, VIN, engine ECU serial, calibration IDs, protocol, the support pages of each ECU, the driver's file and main ECU, whether the notice about an automatic selection was shown, a name, when it was last seen, the driver's gauge limits, a grown engine speed scale, learned gearing and progress towards learning it |
| Adapters, one file | Bluetooth address, name, firmware text, last protocol, and when it was last used |

- **Every fact keeps its origin:** ECU, time and the adapter's firmware text, as R08 asks. Earlier files also hold the adapter's address with each fact. It is read and ignored. The first observation time survives a reconnect.
- **Not saved:** live values, failed or refused requests, and anything a screen can work out again.
- **The vehicle file is not copied.** The record names it, and the app combines both when it reads them. The car's own answers win as R15 asks, and a corrected vehicle file reaches every car at once. If the named file no longer exists, the choice counts as undecided.
- **Nothing is hidden**, as decided in [privacy](#privacy). The random ID is the file name, so the VIN does not appear in folder listings or error messages.

#### When a car returns

| What the car gives | What the app does |
|---|---|
| Matching VIN with a matching or missing serial | Restore the saved record and keep any previous serial |
| Matching VIN with a new serial | Save the new serial and retire the old one |
| New VIN | Prefer a matching serial-only car. Otherwise reuse one matching VIN-less record on the same adapter, preserving its ID and history. Create a record if there is no unique match |
| No VIN and a unique linked serial | Restore the same car even with a different Bluetooth adapter |
| Neither identifier available after retries | Restore the only car linked to the adapter by confirmation, VIN or unique saved serial. Otherwise offer confirmation |
| Unlinked serial alone | Confirm once in Garage |
| VIN and serial point to different cars | Select the VIN owner and move the serial association. Keep both histories |

- **Nothing is used too early.** Saved facts reach the connection only after the car is recognised. Until then it runs like a new car, so first readings never wait for storage.
- Restore the name, file choice, gears and limits immediately on a unique match. Delay joining saved ECU facts on a serial match until the VIN retry finishes. For a new VIN, compare the protocol, responding ECUs, calibration IDs and first support pages before joining stored facts. Require a calibration, a first page and no conflicting serial. Existing separate histories stay separate.
- **The car still decides.** The first support page is always read. If it announces no further page, the saved pages after it are dropped. The app does not look for an ECU that got new software (R19). After such a change, forget the car to read all its pages again.
- **Saved facts guide only ECUs that answer now**, as in step 4.
- Confirmation can associate an unused serial with a saved car. A different stored VIN cannot be overwritten.
- **The adapter's last protocol** is only a hint. The adapter may be in another car, so a wrong hint falls back to the normal search. This needs only the Bluetooth address. Nothing else about an adapter is reused, so the open question about its firmware text can wait.

#### Writing safely

- Save a new VIN when recognised, update facts as discovery completes and save driver decisions immediately.
- **How:** one writer, away from the connection. The new text goes into a temporary file, which then replaces the old one. A crash leaves either the old or the new record, never half of one.
- **A failed write** never disturbs the connection. The app reports it and tries again at the next change.
- **A damaged file** is set aside, not deleted, and the app reports it. That car counts as new. Other cars are not affected.
- **A file from a newer app version** is left alone and never overwritten.
- **Forgetting a car** deletes its record. While it is connected, it stays forgotten until the next connection.

#### As built

- Without a Bluetooth address the driver can still confirm a reported serial. A car without either identifier needs an adapter address for manual confirmation.
- `confirmCar(id)` is "this is my car". Without an ID it makes a new record.
- Manual confirmation keeps existing identifiers when the current connection supplies neither.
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
| Can an adapter alone restore a car? | Yes, when both keys are absent and the adapter is linked to exactly one car |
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
| 7D | `SelectionNotice`, and `CarScreen` and `SavedCar`, now `GarageCars` and `CarDetails` | The timed popup, the vehicle file, the main ECU, confirming a car without a VIN, and saved cars |
| 7E | `ConnectionLog`, `SettingsScreens` | The last connection's log, shared without private data. Then the phone and car checks, and an APK |

All parts came in one commit, because the screens need each other. `PhoneConnection` replaces the planned `LocalScannerRepository`, because `ScannerRepository` already does that work.

**Not in step 7:** dashboards, graphs, recording, trips, fault codes and fuel. They are designed later on this base.

#### Look

The old Home screen stays as the model: dark colours, Barlow font, the connection card and the row **Bluetooth → Scanner → ECU**. The design, font and icons are taken over with their licence texts. The code is written new (R01).

| Screen | Shows |
|---|---|
| Home | Car name, one card for the connection and the trip, six tiles. See [below](#the-home-screen) |
| Choose adapter | Paired adapters, the last used one marked, and a way to the phone's Bluetooth page |
| Live data | The readings of this car |
| Garage | One car at a time: its picture, odometer and economy, and tiles for services, fuel, trips and details. See [below](#the-garage-screens) |
| Settings | Connection holds the adapter and connection log. Appearance opens App theme. About holds the version and licences, which open one at a time. Refresh shows the newest event first. An empty log cannot be shared. |

Settings offers Mint (default), Glacier and Iris only. Each option shows the same illustrative pressure trace. Selection immediately changes the app accent and selected controls without restarting the activity. The private appearance preference holds one stable key. Missing or unknown keys use Mint. One background writer saves changes. A failed save restores the last saved choice with a message unless a newer selection has superseded it. Connection status, warning, error and recording colours stay fixed. Dashboard and its editor keep their own colours, typography and saved layouts.

No navigation library is needed for five screens. Rotation and a theme change keep the screen and the connection.

#### The Home screen

Redesigned with the owner on 29 December 2026.

- **Title:** the name of the connected car, otherwise "No car connected". It never shows the last car. Choosing a car on Home is left for later.
- **Card:** connection and recording share one card (`HomeCard`). Its usual height is the same in every state, so the tiles stay in place. Long or large text makes it taller, and then the page scrolls.
  - *Not connected:* the state, its buttons and the row Bluetooth → Adapter → ECU. Use Settings to change adapters. Initial selection stays available on Home. The picker lists likely OBD names first. **Show all paired devices** adds the rest, because an adapter can have any name. Home leads there as soon as anything is paired. Android controls the full pairing list.
  - *Connected:* **Disconnect** and **Record trip**. The adapter name stands under "ECU connected". A car that is not recognised is asked about here, and **Confirm** opens Garage.
  - *Recording:* the phase, time, countdown and **Stop recording**. Disconnect is left out, so that a trip does not end by accident. If the car is lost, the card says why and offers only what can help, such as **Open Bluetooth**.
- **Tiles:** Dashboard, Live data, Diagnostics, Trips, Garage and Settings. They fill the height that is left. In landscape they stand beside the card.
- Open saved drives from Trips. No last-trip shortcut appears on Home.

#### The Garage screens

Redesigned with the owner on 29 December 2026. Most drivers have one car, so that car fills the screen. Every page works without a connection. Only the values that the car reports right now need one.

- **Which car:** the connected one, otherwise the one seen last. With two or more cars, a button beside the title lists them. It changes only which car is looked at, never the connection. The Playground has the same button, with the number of recordings instead of the odometer.
- **Card:** the name with a dot, filled when connected and hollow when not. A half-filled amber dot means identification is pending. The dot has a spoken state. The name sits above Last seen, the picture of a generic hatchback (the same for every car), the latest odometer with its date, the average economy, and **Add fill-up**. The menu opens Edit car or forgets the car.
- **Before there is data:** without any odometer reading, one row asks for it. With a reading but no economy, a hint says "2 full tanks" or "1 more full tank" to see it. It is not styled as a number. A dash is never shown here.
- **Tiles:** Services, Fuel, Trips and Car details use the Home navigation grid with a secondary line. The grid and vehicle metrics stack at narrow widths or large text sizes. An empty one says what to do, such as "Log a service". Services turns amber in the last tenth of an interval and red when it is due.
- **Fuel:** economy, the latest cost for each km, all fill-ups, and the fuel estimate with its calibration. The form groups litres, optional payment and the full tank switch. Fuel type, station and notes expand together. The form previews price per litre. Fill-ups and services share a date and odometer row without a previous-reading hint. Advanced fuel settings expand below engine size and display field errors. Economy appears in the fuel log.
- **Services:** the next service, and each visit with its work, note and cost. Describe the work directly or choose common tasks. Done applies the checklist to the draft and Cancel discards picker changes. Spark plugs are hidden for a diesel unless already selected. One reminder covers the visit. The editor explains when saving replaces the previous reminder.
- **Car details:** The shared vehicle card puts Last updated below the name, using the effective odometer date. Missing dates stay unknown. The odometer shows only distance beside registration. The top pencil opens Edit car for the name, registration, odometer and vehicle file. File selection and confirmation take effect on Save changes. Back discards the draft. Identity values use the full width under their labels. For a car that is not connected these are the saved values, with their time.
- **No car or an unknown one:** without a saved car, the page leads to Home. A connected car that is not recognised is asked about before anything else. The driver can still look at a saved car from the button beside the title.
- **Width:** the pages are laid out for a phone 360 dp wide, the width of the owner's phone.
- **Money:** only the sign is shown, from the country of the SIM, the network or the phone's region, in that order. Amounts are stored as plain numbers (R26).

A car can be added only by connecting to it. Adding one by hand and attaching invoices are left out.

#### What the connection card says

One function turns states into a title, a note and one main button. Screens hold no other logic about the connection (rule 7).

| State | Title and note | Button |
|---|---|---|
| No permission, Bluetooth off, no adapter paired or chosen | What is missing | Allow, Open Bluetooth, Pair, Choose |
| Android refuses Bluetooth although the app has permission | Bluetooth cannot be used right now | Try again. This answers an [open question](#still-open) |
| Disconnected | Adapter name. Home says "Ready to connect" | Connect |
| Connecting | Adapter name | Cancel |
| Adapter connected, looking for the car | Looking for the car. This can take half a minute | Cancel |
| Car silent | Waiting for the car. Retry discovery after 15 s of silence while the adapter remains connected. The words stay the same during each new search. | Disconnect |
| Car went quiet | The car stopped answering. Readings return by themselves | Disconnect |
| Protocol unreadable | The app cannot read this car yet | Disconnect |
| Car answers | Connected, with the car's name | Disconnect |
| Reconnecting | Connection lost, trying again | Cancel |
| Failed | The reason in plain words, such as no power, out of range or an adapter that keeps restarting | Try again |

#### Live data

One button in the title row of Live data, Measurement and the dashboard (`LiveAction`, or the lower `LiveSmallAction` in the dashboard header). It is **Connect** without a connection, **Record** with one and **Stop** during a trip, also when the link is lost. Connect does the same as on Home and works only when Bluetooth is on, the chosen adapter is paired and no other try is running. Record waits until the car answers. A countdown or blocking message can appear below the title. The routine connection banner is omitted. Live data, while empty, and the dashboard header name what is missing, such as "Bluetooth is off", and why the last try failed.

- **What is listed:** every value the car offers now, initially in formula file order. Hold the grip and drag within an ECU, or use the Move up and Move down accessibility actions. Each saved car keeps its order locally until forgotten. Numeric rows use a 112 dp minimum (about 10% shorter than the 124-unit mockup), with room to grow for warnings, longer names and larger text. Values and units share a baseline. Numeric rows show one minute of history with breaks for missing samples. An unconfirmed one is marked.
- **What is asked:** only rows on the screen, and only while the list is open. Engine speed, road speed, throttle and manifold pressure are wanted twice a second, everything else every two seconds. The schedule already copes when an adapter is slower.
- **Every row has one state:** waiting, value, old value (dimmed), not available, or asked rarely because it keeps failing. A real zero is shown as zero, and missing data never is.
- **Main ECU:** values of the main ECU come first. If the app cannot tell which it is, the list asks once, with the ECU addresses and what each one reports.
- **The screen stays on** while the list is open.

#### The car

- **The name** is the driver's own, otherwise the vehicle file's name, otherwise "Unknown car". The mark "Selected automatically" follows [telling the driver](#telling-the-driver).
- **The popup** lies over any screen for 8 s, counted only while it is visible. `noticeShown` receives the selection that was displayed.
- **Change** opens the list of bundled files, with "None of these".
- **Garage** shows the identifiers under Car details, labels saved values and offers confirmation. The vehicle file of a saved car can be changed there without a connection. The card on Home links to Garage when a decision is needed.
- **Saved cars** can be renamed and forgotten. Forgetting asks first.

#### Leaving the app

R11 stays: leaving ends the connection, and rotation does not. When the driver returns, the app connects again only if the connection had worked before. This includes one that was lost, for example because Bluetooth was off, even when the tries have run out. Opening the app fresh never connects by itself.

#### The log

The last connection's commands and replies stay in memory, up to 2,000 lines, so a fault in the car can be looked at. Sharing one is the first export that can hold private data. It leaves out everything received after `0902`, `22F190` or `22F18C` until the next command, the Bluetooth address, and the car record. It also leaves out late pieces after the next command, and any reply whose request is missing from the log. This meets the condition for the first export.

#### How it is checked

| Where | What |
|---|---|
| On a computer | `ConnectionPresentation`, `ReadingText` and the log's removal of private data are plain Kotlin with tests. They cover the connection states, localized digits, notice timing, and whole, damaged and late VIN replies |
| On the phone, without a car | Permission refused and granted, Bluetooth off during a connection, rotation, leaving and returning, large text, and the pending [phone](#phone-regression-checks-pending) and [Bluetooth](#bluetooth-regression-checks-pending) checks |
| In the parked car | Connect, first reading, car name and popup, `0902` and `0904` on the Eon, ignition off and on, adapter unplugged and back, second connection to the saved car |

Set up and check only while parked. Record each result with adapter, phone and date. The owner does the phone and car checks.

**The adapter check is gone.** The owner dropped it on 29 December 2026, before any result from a real adapter was recorded. See [what was removed](#what-was-removed-with-the-adapter-check).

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

**Offline trip recording is implemented and awaits validation.** The owner [decided](#decided-by-the-owner-1) polling, the end of a trip, the database, `WAKE_LOCK` and signing on 28 December 2026. Recording started with SQLite schema 1 and the proposed batching limits. Step 9 now upgrades the schema to 3. See [checks](#what-has-been-checked) for verification status.

Assume the same car and ELM adapter throughout a trip (R19). Focus on ordinary stops, Bluetooth dropouts and reconnecting to that adapter. Do not check during a trip whether it is still the same car.

While parked, the driver connects, waits for recording to become available and taps **Record**. The trip continues on Home, in another app and with the screen off. **Stop** saves it. After reopening the app the driver can check the last trip’s duration, recorded channels, sample counts, gaps and reason for ending.

Builds keep the debug key for now, so installing an APK from another computer or cloud session [deletes the saved cars and trips](#version-numbers). The owner accepts this. The real adapter comes later and holds up no part. Until then every recording result is a simulated one.

#### Implementation order

Each part includes its regression checks. Keep the four existing modules. The engine uses plain Kotlin for trip state and samples. Android owns the database, foreground service and screens.

| Part | Work | Evidence of completion |
|---|---|---|
| 8A | In `scanner-engine`, add `PollingDemand` to `ScannerRepository`. Each screen states what it shows, and recording states its slower background pace. Resolve the main ECU before merging by actual ECU and measurement ID. Teach `LiveSchedule` the [order](#what-is-asked-first) | A shown and a recorded value share one poll at the shorter interval. Scrolling away, backgrounding or closing Live data removes only display demand. On a slow adapter the shown values keep their pace, and every background value is still read. Discovery still gets its turns |
| 8B | Have `LiveSchedule.take` and `LiveMonitor` deliver a `SampleBatch` for each completed poll using the existing conversion. Include the connection, vehicle scope and acquisition times | Two identical successive readings produce two samples. A redraw, stale transition or change of polling rate produces none. Grouped replies keep each ECU and field separate |
| 8C | Add `TripSession` and a `TripStore` interface in the engine. Extend `Recovery` and `ConnectionEngine` so that an active trip keeps trying in the same vehicle scope. Exercise start, recording, gaps, stop and failure with a fake store and the simulated adapter | Repeated taps create one trip. A delayed reply from a previous session cannot enter it. Without a trip the limit of three stays. The tests below cover interruptions and car changes |
| 8D | Implement `TripDatabase` in `app`. Write ordered batches, close a trip and recover unfinished trips on startup | Reopen after a forced interruption at each transaction boundary. Recover the same committed rows exactly once. Verify migration, storage failure and a newer schema. Begin by compiling `app` with `androidx.sqlite`, because the library has not been tried on Android. It compiles |
| 8E | Add `RecordingService` to the manifest. Connect `ScannerApp`, `MainActivity` and `PhoneConnection` to the same trip session | Screen off and rotation keep a single scanner owner. Stop from the notification works. A failed start releases the service and leaves ordinary monitoring usable |
| 8F | Put shared `RecordingControls` on Home and Live data. Add `TripSummary` and guard adapter changes in `ScannerScreens` | Start from one screen, stop from the other, reopen and compare the summary with the stored rows. Check both a saved and a provisional car |

#### Which readings enter the trip

- Enable **Record** on a recognised car during retries, or once identity checks end. Never backfill preview samples. The trip keeps the vehicle ID, name, ECU and fuel model selected at start (R19). A later VIN can change the current car for future trips. Saving never waits for an identity retry. Diagnostics show discovery in progress until the support-page search finishes.
- Check the same condition in `TripSession` before starting. The car must still answer and offer at least one standard reading. Record every standard reading that the car offers, from every ECU, so there is nothing to choose. A VIN and a vehicle file are optional.
- The screen decides the pace and never what is recorded. Keep one queue, one monitor and the existing grouping, retry and refusal limits. Apply the same file, protocol, ECU and confirmation rules as Live data. Add no commands. Values that only a vehicle file describes are recorded only while they are shown, because each needs its own request.
- Save every genuine result once, also when the screen requests a faster rate. `ScannerRepository.readings` holds the latest display state and can skip intermediate samples. The connection log can drop events. Neither is a recording source.
- Use one elapsed clock across connections, backed by `PhoneClock`. Convert exchange times to that clock before storing them. Keep wall time for the trip date. Preserve real zero, codes, flags and unavailable values. Record misses and refusals as outcomes. Never repeat a previous sample to fill a gap.
- A trip that ends without any value is not kept, and the app says so.

#### What is asked first

Decided by the owner (R17). It follows the behaviour of the old app, which recorded all standard values and asked for the shown ones faster. Its code, saved group failures and adapter timing commands are not taken over (R01, R12).

| Order | Values | Pace |
|---|---|---|
| 1 | Engine speed first, then road speed, during a trip. Only RPM controls the engine-off countdown | At least every 1 s |
| 2 | What the open screen shows: Live data now, dashboards later | As in [Live data](#live-data), 0.5 or 2 s |
| 3 | Everything else that is recorded, during a trip only | Throttle and manifold pressure 1 s. Load, ignition timing, short-term trim, oxygen sensor, air flow and fuel rate 2 s. Engine torque 2 s. Values that hardly change, such as the warning light, distances and fuel type, and oxygen sensors 3 to 8, 60 s. All others 10 s |

- **A slow adapter** delays the third group first. Nothing is dropped: a shown or recorded value that has waited three times its pace moves ahead once.
- **Engine speed and road speed** lead only once they have waited 1 s, and then the one that is further behind goes first. Until then they count as shown values. Leading at their faster screen pace would leave no turn for anything else. If an adapter cannot manage both each second, they take turns.
- These numbers are proposed and will be tuned with real adapters.
- **With the screen off**, or on a screen without readings, only the first and third group remain. Without a trip nothing is asked then, as now.
- For the Eon the background alone is about 7 readings a second. The old app measured 5.9 a second one at a time and 14.8 in groups.

#### When the connection changes

`TripSession` alone determines whether a trip is active (R11). A trip belongs to the explicit connection on which it started, with an optional saved car ID. Check the session at acquisition and before accepting a batch. Store the actual ECU for every reading.

| Event | Proposed behaviour |
|---|---|
| A response is missing or the car goes quiet | Keep the trip open and let ordinary polling detect the car’s return. Mark a gap when communication stops. An individual missing reading does not end the trip |
| The engine is off but the car answers | Keep recording. See the 5 minutes below |
| The link is lost or the adapter restarts | Suspend recording demand and open one gap. After the usual three quick tries, retry 15 s after each failure in the same vehicle scope. If Bluetooth is connected but the car is silent, retry the car search. Bluetooth being off counts as a failed try |
| The car answers again | Once the ECUs answered the first support page again, resume the same trip automatically. The VIN is not asked again. Keep Stop visible above the scrolling Live data list. |
| The driver stops, disconnects or wants to switch adapters | Stop accepting samples, remove recording demand and drain accepted batches before closing. Require the trip to finish before switching adapters. Repeated Stop actions are harmless |

**Automatic stop after five minutes (R18)**

For the trip timer, use the first ECU to return a valid RPM reading during recording. Keep that ECU as the RPM source for the trip even if reply order changes. Other ECUs can still supply recorded values. This choice is local to the timer and leaves the main ECU used for vehicle identity under R09 unchanged.

| Event | Timer action |
|---|---|
| First fresh 0 RPM from that ECU, even at the start of the trip | Start a five-minute countdown immediately, regardless of road speed |
| Loss of the adapter link or confirmed loss of ECU communication | Start the same countdown if idle. A single missed poll never counts as zero |
| Further zeroes, loss after zero, or a reconnect with zero RPM | Keep the original deadline |
| Bluetooth reconnects, other readings arrive or RPM is stale or missing | Leave the timer alone |
| Fresh positive RPM from the trip’s ECU before expiry, after polling resumes | Cancel the countdown and continue the same trip. The next stop gets a full five minutes |
| Five minutes expire | Stop automatically, drain and save the trip under the normal storage rules, and release the wake lock. Disconnect if the app is in the background |

Use one deadline on `PhoneClock` in `TripSession`. It must expire even while no replies arrive or a reconnect is pending. Continue recording available readings during the countdown. Manual Stop and storage failures still end capture immediately.

For example, the engine stops at 12:00 and Bluetooth drops at 12:03. The trip ends at 12:05 unless the engine starts again and the app receives positive RPM before then. Count a stop within a trip in its duration. Exclude the final waiting period from the displayed duration and retain committed samples. Mark an automatic end as complete if zero RPM was observed during that countdown, otherwise partial due to lost communication.

#### Storage and recovery

Use a versioned local database for recordings (R13). Keep the step 6 car JSON files separate. A renamed or forgotten car must leave its old trips readable. Never open the old app’s database or rewrite original samples during review.

| Data | Store |
|---|---|
| Trip | Random ID, optional car ID, display name at start, wall start time, elapsed duration, app build, status, last committed sequence and end reason |
| Channel | Trip ID, measurement ID, actual ECU, protocol, request, unit, value type, confirmation status and a snapshot of the definition including file ID and version where applicable. A changed source gets a new channel |
| Sample | Trip ID, batch sequence, channel, elapsed request and reply times, typed value or outcome. Enforce uniqueness on trip, sequence and channel |
| Event | Ordered elapsed time, gap start or end, reconnect, source change, interruption or storage error |

Use one writer off the UI and scanner threads. Commit each batch and its checkpoint in one transaction. Start with a bounded queue and a proposed flush interval of one second or 100 samples, whichever comes first. Measure actual loss on process death, queue depth, write latency and storage per hour before tuning.

If the queue fills or a write fails, stop capture and report the last durable checkpoint. Never silently drop rows or claim success. If the final status cannot be written, leave the unfinished trip recoverable. On the next launch, recover through the last committed batch as **Interrupted**. Reopening twice must give the same result. Never restart capture automatically. Leave newer schemas untouched and test each migration without destructive fallback. Check the whole database only after an interrupted trip, because the check reads every trip. Set a damaged database aside and report it. Refuse to start with less than 100 MB free, and end and save a running trip at 50 MB.

The recorder adds no VIN, engine serial or Bluetooth address to the database. The random car ID leads to the car record. The driver's name for the car is stored as it is, because [nothing is hidden inside the app](#privacy). The channel's copied definition includes the scaling, so a later formula correction never changes an old trip silently and the raw number can still be worked out.

**Measured on a computer, outside the project.** SQLite was used directly through `androidx.sqlite` 2.5.2, which brings its own copy of SQLite and also runs without Android.

| Subject | Result |
|---|---|
| Tooling | Compiles and runs with the project's Kotlin 2.0.21. `app` compiles with it. Not run on Android. Room was not tried |
| Size | About 22 bytes for each value with one time and no outcome, so 0.6 MB an hour at 8 values a second. The table above holds more for each sample. Schema 1 needs 35 bytes, or 1 MB an hour, with a short trip number and a code for the outcome |
| Writing | A batch of 40 values took 0.2 ms on average and 1.1 ms at most. A phone is slower |
| Process killed during a write | All 40,840 committed values were still there, and the integrity check passed |
| APK | About 2 MB more for each processor type |

#### Android lifecycle

- Start from a visible activity after a driver action. The Bluetooth, service and notification permissions already exist. Declare a non-exported foreground service of type `connectedDevice` and check Bluetooth access. Ask for notification permission on Android 13 and later. Explain how to stop in the app if notifications are hidden. Android sets no time limit for this service type.
- Keep the processor awake during a trip, and only then. Otherwise timers pause with the screen off. This needs the permission `WAKE_LOCK`, which 8E adds to the manifest. Android grants it without a question.
- Promote the service promptly with a starting notification before opening storage or waiting for a reply. Show **Recording** only after the trip is open. Handle immediate Stop, denied service start, permission loss and storage failure. Provide **Stop** in the ongoing notification.
- During a trip, leaving and returning must neither disconnect nor start a second connection. After background Stop, release the connection and service. In the foreground, keep ordinary live monitoring available. With no trip, preserve [step 7 behaviour](#leaving-the-app), including return after a previously working connection was lost.
- Keep recording offline. This proposal adds no location collection or export. The existing [privacy rules](#privacy) cover every future share, including reports and test fixtures.

#### Acceptance checks

1. **Simulated adapter.** Compare the delivered and stored batches with two ECUs, grouped reads, equal values, missing members, zero, stale data, delayed replies and a clock change. Verify that live values appear during discovery and both screens and the engine prevent starting a trip until the pass finishes. Slow the adapter down and check the order of polling with the list open, closed and the screen off. Verify one outstanding exchange and no duplicate rows.
2. **Recovery.** Use a simulated clock. Start with zero RPM while other readings keep arriving. Verify the trip is active at 4:59 and saved at 5:00. Repeat with connection loss alone and with zero followed by loss. Verify positive RPM at 4:59 cancels the timer, a second ECU cannot reset it, and a subsequent stop gets five minutes. Check the gap boundaries and every sample’s owner. Inject a slow writer, a full disk and a crash before and after commit.
3. **Owner’s phone and parked car.** Check notification permission allowed and denied, screen off, rotation, background Stop, Bluetooth off and on, adapter removal for less and more than the gap limit, swiping the app away, and process death on a disposable trip. Record 30 minutes with the screen off and note battery use, because only a real phone shows whether its battery saver stops the service. Reopen twice and compare counts, elapsed time and gaps. Record phone, Android version, adapter model, build and results separately from simulated tests.

#### Questions for the owner

| Choice | Recommendation |
|---|---|
| What belongs in the first recorder? | Manual start and stop, all standard readings and the last-trip summary. Defer automatic start, GPS and motion sensors |
| How much recent data may a crash cost? | Start with the proposed batching limits. Review actual loss and battery use on the phone before treating them as a guarantee |

#### Decided by the owner

| Question | Decision |
|---|---|
| How long does a trip wait for the car? | 5 minutes, with a new try every 15 s. This extends the limit of three in [step 3](#step-3-plan) during a trip only |
| When can recording begin? | As soon as a car matches or identity checks finish, with a live standard reading available |
| What starts automatic stop? | Zero RPM from the first ECU reporting RPM or loss of communication. Both use one five-minute countdown |
| What if a car never reports RPM? | No special handling. Only RPM cancels the countdown, so a loss of communication ends such a trip after five minutes even if other readings return |
| What decides how often a value is asked? | What the screen shows, as in the old app. This changes the even slowing of [step 4](#limits). Recording the other standard values more slowly follows from the same behaviour |
| Room or plain SQLite? | SQLite, used directly through `androidx.sqlite` |
| May the manifest get `WAKE_LOCK`? | Yes. Held only during a trip |
| Check step 7 with a real adapter before 8E? | No. The real adapter comes later, and no part waits for it |
| Is a permanent signing key needed now? | No. The debug key stays, because only the owner uses the app and data loss is acceptable |

#### Suggested order after recording

Steps 9 to 11 are implemented. Vehicle records remain a suggestion.

1. **Trip history and review.** Browse by car, inspect graphs with visible gaps and manage storage. Add privacy-checked exports so the owner can verify recordings outside the app. Proposed is a CSV file with one row for each value: time, ECU, ID, name, value, unit and state, without the car's name or ID. Work out distance from the main ECU's road speed, leave out gaps longer than 5 s, and say how much of the time is covered.
2. **Live dashboards and graphs.** See the [step 10 plan](#step-10-plan). Reuse the shared polling schedule. Compare requested and actual rates on real adapters before tuning it.
3. **Read-only diagnostics.** See the [step 11 plan](#step-11-plan). Start with supported fault codes, readiness and freeze frames. Keep exclusive tests separate from ongoing or recovering trips. Any new read needs review under R12.
4. **Vehicle and fuel records.** Build on reliable trip history. Add service reminders and validate any derived figures against recorded evidence.

### Step 9. Trip history, review and export

Open **Trips** on Home. Search by local date, recorded car name or note. The filter groups recordings by saved car ID. Choose one car from the sheet and remove its chip to clear the filter. Compare with has its own query, filter and scroll position and omits the first trip. Clearing a comparison search leaves the Trips list unchanged. Trips without an ID appear under Unassigned. Only finished trips are listed, including recovered ones. Compare two summaries side by side.

Group trip cards by month. Show the local date and start - end times in the phone's format (R27) with a space between date and time. Add the driving duration before formatting the end time and mark overnight trips. The automatic stop countdown remains visible in Readings. Trips and Compare with share a card. The date, time range and car name share the header above a 96-bin speed preview. A name that does not fit there moves to its own line. Review and Compare with show the full date and time on one line below the page title, and Compare trips shows them for both trips. Stop reasons and notes appear only in review. Notes remain searchable. Review splits Overview, Readings and Fuel into tabs. One header action on every tab opens the system file picker for the complete trip ZIP. No export options depend on the current measurement or fuel model. Choosing a measurement changes only the graph.

Schema 2 added an optional main ECU at recording start, a private note and an index for dates. Schema 3 removes the large channel index if present and records when a screen-only reading resumes. The migration runs in a transaction and preserves samples and notes. Readers use separate query-only snapshots with write-ahead logging. Only the recording writer changes notes and deletes finished trips, while idle. It deletes samples in one primary-key range before deleting the trip in the same transaction, then refreshes Last trip. SQLite reuses freed pages.

Distance integrates consecutive confirmed road speeds by trapezoids, within trip duration. Use the main ECU, or a single unambiguous speed channel when no main ECU was saved. Never join across missing values, connection changes, recorded gaps or intervals over five seconds. Coverage is the summed duration of usable intervals divided by trip duration. Average speed uses only covered time. Without usable intervals these figures are unknown.

Graphs keep the high and low points of 600 time bins. The first scan records sequence bounds for each bin and samples up to 257 valid intervals. Review caches up to eight such indexes. Zoom and pan query the overlapping sequence range and filter by elapsed time. Leaving the chart cancels processing between rows.

A graph breaks at a missing value, connection change, recorded interruption or resumption of a screen-only reading. Older trips have no screen resumption markers. The minimum time limit is the larger of five seconds and the normal tolerance for that reading. After three valid intervals the limit can rise to 2.5 times the lower median, capped at twice the minimum. Failed samples and interruptions never contribute an interval. Distance keeps its five-second rule.

A reconnect can save the same reading under another source, as a second channel. History, distance and exports join channels with the same ECU, request, name, confirmation and conversion. The database keeps them apart. The interruption list shows loss and resumption times. CSV streams one row per result for all channels. It includes elapsed milliseconds, ECU, measurement ID and name, value, text, unit, outcome, channel, confirmation, connection and a gap marker. The text column names codes and flags. Unsupported or malformed labels leave text blank and preserve the numeric code. Numeric channels skip label decoding. The file starts with a UTF-8 mark, so that Excel shows °C correctly. The trip ZIP contains readings.csv and a trip.csv summary of duration, end reason and gap count. Trip schema 5 adds polling.csv with cumulative counters at each checkpoint per connection. A complete group returns all requested fields. The success ratio is complete groups divided by attempted groups. Values per second counts available values since the first request, including zeros. Retries count single exchanges made to resolve group misses. Fallback time counts connection-wide cooldowns through the last poll. Missing rates stay blank. Earlier trips have only the header. No file includes raw data, car records, private notes, wall dates or trip identifiers.

On the phone, check migration with a previous recording, recovery after interruption, browsing while recording, large graphs, rotation, document picker cancellation, all-channel exports, low space, notes and deletion of the latest trip. Verify the distance and coverage against an exported drive.

### Step 10 plan

**Proposed and approved on 28 December 2026.** All parts are written, compile and pass their simulated tests. Nothing has run on a phone yet. The owner asked for the dashboard of the old app to be adapted, because it more or less works. This is an exception to R01 and is recorded as [R20](#decisions). The owner also decided [polling](#what-is-asked-first-on-the-dashboard) (R21), [gauge limits and gear](#limits-and-gearing-of-each-car) (R22). Step 9 has no plan yet, and step 10 does not depend on it.

The result: from Home the driver opens a full-screen dashboard in one of the three old styles, sees live gauges and graphs, and can rearrange them while parked. It works on any car, during discovery and during a trip.

#### What is adapted

The old code is in commit `9eb7e0f`, under `app/src/main/java/com/avirup/elmobdscanner/`.

| Old code | Kept | Changed, and why |
|---|---|---|
| `DashGrid` and `Tile` in `DashboardLayout.kt` | The grid of 12 × 24 cells upright and 24 × 12 sideways, the smallest size of 3 × 2, the overlap check, swapping tiles of equal size, and the search for a free place | A tile names a `ValueKey` instead of an entry in the fixed `Metric` list. Any value the car offers can then be shown, including those of a vehicle file, which the old dashboard [never could](https://github.com/avirup/ELMOBDScanner/blob/9eb7e0fe03b51be000e2a2a4056b1443866c016e/docs/BUGS_AND_REFACTORS.md#b5-approved-readings-never-reach-the-dashboard) |
| `DashGrid.preset` | Modern Digital, Motorsport and OEM Classic, each upright and sideways | Nothing but the value names. The IDs of the two apps are the same |
| `Metric` | The short labels and the gauge ranges, such as 0 to 180 km/h | They become a small table by measurement ID, for display only. Name, unit, decimals and decoding come from `Measurement` (rule 1) |
| `InstrumentFace` in `Instruments.kt` | The drawing of dial, segmented bar, number and trend, the needle movement, and the rule that a needle never sweeps up from zero when data returns | Split into one file for each face. It receives a finished tile state and no longer looks into the connection, the garage or a clock |
| `Dashboard.kt` | Header, style and orientation menu, grid dots, drag to move, corner to resize, snapped outline, 25 steps of undo, reset, tile settings | Split into view, editor and settings. It uses `ScannerRepository` and the shared trip session |
| `SearchPicker` in `RecordingCharts.kt` | Searching a reading by name | Lists what this car offers first |
| `Signal.points` and `Trace` | A trend of 60 seconds with gaps | Replaced by `LiveHistory`, see below |
| `matchedGear` and `confirmedGear` | The gear from engine and road speed, shown only when two pairs of readings agree | Reads `LiveHistory`. The driver no longer types the ratios. They come from the vehicle file or are learned |

**Faults of the old dashboard that are not taken over**

| Fault | In the rebuild |
|---|---|
| One unreadable tile silently replaced the whole layout with the preset | The file is set aside, the presets are used and the app says so |
| The red zone started at 6,000 rpm on every car | It comes from the vehicle file. The top of the scale follows from it. Without a known limit there is no red zone |
| An old value was blanked | The number stays, dimmed. The needle, bar and lit segments disappear, because they cannot show that they are old |
| The trend stretched the smallest noise over its full height | The scale has a smallest span and shows its lowest and highest value |
| Leaving the dashboard forced the upright position | The app follows the phone again, because the other screens can turn too |

#### Parts

Each part is one commit with its tests.

| Part | Files | What it does | Evidence of completion |
|---|---|---|---|
| 10A, built | `LiveHistory` in `scanner-engine`, `LiveSchedule`, `LiveMonitor`, `ScannerRepository` | Keeps the last five minutes of every number that arrives | Two equal readings in a row give two points. Zero is a point. A gap stays a gap. Another car starts empty |
| 10B, built | `ReadingPriority` in `scanner-engine`, `PollingDemand`, `LiveSchedule`, `LiveScreen` | The priority list, and polling that adjusts to the adapter | Tests at 0.17, 0.4 and 0.7 s a request, one at a time and in groups, with and without a trip. Nothing shown or recorded is left out |
| 10C, built | `VehicleFile`, `VehicleFileReader`, the Eon file, `CarRecord`, `RecordJson` | Gauge limits and gearing in the vehicle file, and what is saved with each car | Vehicle files of format 3 and car records of format 1 still load. Impossible limits refuse the file |
| 10D, built | `DashGrid`, `Presets`, `TileValue`, `DashboardFile`, `DashboardStore` in a new package `dashboard` in `app` | Layout rules, the six presets, short labels, and safe saving | Every preset fits its grid. Move, resize and swap never overlap. A damaged, newer or half-written file loses nothing |
| 10E, built | `TileState`, `GaugeScale`, `DialFace`, `BarFace`, `NumberFace`, `TrendFace` | Turns a reading and the limits of the car into what a tile shows, then draws it | Every kind of evidence has a tested state. Missing never looks like zero. Drawing holds no decisions |
| 10F, built | `DashboardScreen`, `DashboardHeader`, `HeaderLayout` (around the camera), `HeaderStatus` (the words), `DashTile`, `ScannerScreens`, `HomeScreen`, `RecordingControls` | The screen, its polling, the header with Record and Stop, orientation, and a tile on Home | Opening, turning, leaving and returning ask for exactly the shown values |
| 10G, built | `DashboardEditor`, `TileSettings`, `LimitsDialog` | Add, move, resize, change, remove, undo and reset. Limits for this car | Editing closes when the car moves. Each change survives a restart |
| 10H, built | `GraphScreen`, `LiveWishes`, `LiveScreen` | A large graph of one value, opened from a Live data row | The graph is there at once, with the points already received |
| 10I, built | `GearResolver` in `scanner-engine`, `ScannerRepository`, `CarDetails` | The gear from the ECU, otherwise calculated from the gearing in the vehicle file | The ECU's gear comes first. The calculated one disappears with the clutch pressed and on old readings |
| 10J, built | `GearLearner` in `scanner-engine`, `ScannerRepository`, `CarDetails` | Learns the gearing of a car whose file does not have it | On simulated drives with gear changes, clutch slip and an automatic without fixed gears, it never shows a wrong gear. Uncertain stays a dash |

10J comes last, because real trips recorded with the app can then test it.

#### Live history (10A)

`ScannerRepository.readings` holds only the latest state and can skip samples, so a graph cannot be built from it. `LiveMonitor` already hands every result to the trip at one place. The history is filled at the same place, before the new state is published.

- **One history for the whole app,** kept in `ScannerRepository` so that it survives screens, rotation and reconnects. It is not saved. Trips keep their own data.
- **Every number is kept,** also those that a trip reads in the background. A graph opened during a trip is therefore already filled. Without a trip, only shown values are asked, as now.
- **Time** is when the reply arrived, on the elapsed clock used for trips. A change of the phone's time cannot bend a graph.
- **Gaps.** Two points are joined only if the first was not yet [old](#what-is-asked-first-on-the-dashboard) when the second arrived. One missed reply does not cut the line. A lost connection and "not available" always do.
- **An explicit connection** clears it. An automatic reconnect keeps it, with a gap.
- **Limits.** Five minutes and 1,200 points for each value. A screen gets a copy, never the list itself.

#### What a tile shows

| Reading | Number | Needle, bar | Trend |
|---|---|---|---|
| Current, including a real zero | Value | At the value, or at the end of the scale if it lies outside | Line up to now |
| Old | Dimmed | None | Line ends at the last point |
| Waiting, no answer, unreadable, refused, not available | Dash, with the reason in place of the label | None | Line ends at the last point |
| Not offered by this car, or not connected | Dash, with the label | None | Empty |

- **A tile never moves or disappears by itself,** also when the car changes. It fills again when the value returns.
- **The number is always the last reading.** Only needle and bar move smoothly. Moved positions never reach the history or a trip.
- **States and flags,** such as the fuel system, are shown as words. Dial, bar and trend are offered for numbers only.
- **A clean dashboard.** Tiles carry no marks for unconfirmed or calculated values. The owner decided this. Live data and its graph page say where a value comes from and whether it is confirmed.
- **Tiles do not respond to touch** for now, except while editing. Graphs on the dashboard are the trend tiles. Large graphs open from Live data only.
- **Full screen.** The dashboard hides the phone's status and navigation bars, which take more room than the header. A swipe from the edge shows them for a moment. Beside another app in split screen they stay. Chosen by the owner on 2 January 2027 from three mock-ups.
- **Header.** The car name with the status below it, the time, the recording time during a trip, the button and the options. No line separates it from the gauges. Upright it is 48 dp high with two lines on both sides of the camera (`headerPlace`), or below the camera where they do not fit beside it. Sideways it is one line of 40 dp with the time in the middle. A long name is cut off. The time follows the 12 or 24-hour setting of the phone, without "pm".
- **Recording.** The status (`headerStatus`) names the trip first, then the connection: "Recording", "Stops in 4:32", "Connection lost", "Ready to record", "Bluetooth is off". Recording results and errors appear below the header for eight seconds and remain available on Home. In landscape, Live data puts the action beside the status with at least a 48 dp touch target.
- **Main ECU.** Tiles ask for the main ECU unless the driver picked another one. While the app cannot tell which it is, a button below the header offers the existing question.
- **Each tile has its own spoken description,** and colour is never the only sign.

#### What is asked first on the dashboard

Decided by the owner (R21). Every reading has a level. It says how often the reading is wanted, and how long it may wait at most when the adapter cannot keep up.

| Level | Readings | Wanted every | Waits at most |
|---|---|---|---|
| 1 | Engine speed, road speed | 0.4 s | 1 s |
| 2 | Manifold pressure, throttle, accelerator pedal | 0.5 s | 2 s |
| 2 | Gear reported by the ECU | 1 s | 2 s |
| 3 | Engine load, ignition advance, air flow, fuel rate, engine torque, and the other throttle and pedal sensors | 1 s | 4 s |
| 4 | Fuel trims, oxygen sensors, fuel system, temperatures, voltage, and all others not named here | 3 s | 8 s |
| 5 | Values that hardly change: fuel level, air pressure and temperature outside, time since start, warning light, distances, fuel type | 30 s | 60 s |

**How polling adjusts.** Before each request the schedule decides again:

1. A reading that has waited longer than it may goes first, the latest one before the others.
2. Otherwise the highest level that is due goes first.
3. On CAN, up to two more readings join it. Respect exceeded limits first, then prefer due readings, priority level and the closest target interval by ratio. Break ties by relative lateness. A companion may join early by at most half the shorter of its own interval and the first reading’s interval. For example, a 3 s reading can join a 400 ms group from 2.8 s onwards.

No speed of the adapter has to be guessed or saved. A fast adapter reaches every wanted pace. A slow one keeps engine and road speed as quick as it can, and the lower levels fall back towards their limit. If even the limits cannot be kept, everything slows evenly.

- **It also follows what is shown.** Changing the style, the layout or the orientation, or opening a graph, changes what is asked at once. A reading opened in large moves up one level.
- **During a trip** the recorded values that are not shown come after the shown ones, at the pace [decided for step 8](#what-is-asked-first), and wait at most three times that pace. This replaces the rule by which they moved ahead once. Engine and road speed keep their level with the screen off, at 1 s.
- **The first round.** Values shown for the first time go ahead once, so a new screen fills quickly. Values that only a trip needs queue instead and are read within about 20 s, or up to 90 s on the slowest adapter in the model. What a trip wants only once a minute may queue for 30 s, so that not everything comes due at once. A car with every reading of the first page needs up to 2 minutes on that adapter. Otherwise engine speed would stand still for several seconds when a trip starts.
- **Live data** uses the same list, so there is one rule for all screens.
- **Old values.** A reading counts as old after one and a half times its longest wait, but never before 3 s. Otherwise a slow adapter would make normal values look old.
- What stays: one queue, groups of three, the turns for discovery, and the pauses after missing or refused replies.
- **Which readings are asked:** the dashboard uses `ScannerRepository.want`. `ValueKey(null, …)` already means the main ECU, and a value on two tiles is asked once. Road speed is always wanted, because editing depends on it.
- While the phone is turned, the wishes stay, or every value would go blank for a moment. Leaving the screen or the app removes them.

A model of this rule was run on a computer with the values of the Modern Digital style, including a gear from the ECU. Average seconds between readings:

| Adapter | Engine and road speed | Manifold pressure, throttle | Load | Coolant, voltage |
|---|---|---|---|---|
| Groups of three, 0.18 s a request, as measured with the old app | 0.4 | 0.5 | 1.1 | 2.2 |
| The same during a trip | 0.4 | 0.6 | 0.8 | 2.3 |
| One at a time, 0.17 s | 0.6 | 1.5 | 4.2 | 8.4 |
| One at a time, 0.4 s | 1.6 | 3.2 | 6.4 | 12.8 |

The numbers will be tuned with real adapters.

#### Limits and gearing of each car

Decided by the owner (R22). The top of the scale and the red zone belong to a car, not to a tile, because all cars share the layouts. The vehicle file supplies them and the gauges adapt when the file or the car changes. This raises the vehicle file to format 4 with two optional entries. The numbers here are invented:

```json
"gauges": { "engine.rpm": { "redFrom": 5800 }, "engine.coolant": { "low": 40, "high": 120, "redFrom": 110 } },
"gearing": [140.0, 85.0, 58.0, 43.0, 35.0]
```

- **`gauges`** can name any value with a unit. `low`, `high` and `redFrom` are each optional. For the engine speed, the red line in `redFrom` is enough. The red zone runs to the top of the scale. `gearing` is the engine speed for each km/h, from first gear up.
- **Checked when read:** the value must exist, the limits must be in order, and the gearing must fall from gear to gear. The author says in the file's `source` where they come from.
- **In use:** the driver's own limit for this car, otherwise the vehicle file, otherwise the general scale of the old app without a red zone.
- **A general scale grows.** If two readings in a row are above the top of a general scale, the top moves to the next 1,000 rpm. It never shrinks and never makes a red zone.
- **Rev scale.** On every car the scale ends 1,000 rpm above the red line. A red line at 6,000 rpm gives a 7,000 rpm scale. The vehicle file stores only the red line. The driver can enter a specific maximum, or clear Highest to return to this rule. Without a red line, the general scale applies.
- **The driver's entry replaces the file's as a whole,** so a red zone can be removed too.
- **Saved with the car:** the driver's own limits, a grown scale and learned gearing. Format 3 adds partial gear learning and still reads formats 1 and 2. What the vehicle file says is not copied, as in [step 6](#what-is-saved), so a corrected file reaches every car. A car that is not saved keeps them until it is disconnected.
- **The driver need not enter anything.** Limits can be changed for this car in the tile settings.

**The Eon.** Its file gets the gearing measured in the old app's recordings: 145.8, 88.8, 57.6, 40.6 and 34.5 rpm for each km/h. First to third rest on 53 to 108 samples, fourth on 18 and fifth on 6. The red line is 6,000 rpm, so the scale ends at 7,000 rpm. The owner chose this limit on 28 December 2026. No published figure was found, and the file's `source` says so. [One road test](https://www.autocarindia.com/car-reviews/hyundai-eon-review-test-drive-282257) says that the 0.8 has no rev counter to compare it with.

#### Gear

| Order | Source | Shown |
|---|---|---|
| 1 | A gear that the ECU reports, from the vehicle file, such as `2110` on the Eon | As reported |
| 2 | Calculated with the gearing of the vehicle file | The calculated gear |
| 3 | Calculated with learned gearing | The calculated gear |
| 4 | None of these, or unsure | Dash |

- **The source is not shown on the tile.** The Car page says whether the gear comes from the ECU, the vehicle file or learning.
- **Any ECU may report the gear,** because often only the gearbox knows it. If several do, the main ECU counts.
- **The ECU's gear** counts only if it is fresh and has a known meaning. The Eon sometimes sends 0 while moving. That is not a gear, so the calculated one takes over.
- **Calculating** follows the old app: two recent pairs of engine and road speed from the same ECU must both fit the same gear within 6 %, above 10 km/h and 1,000 rpm. With the clutch pressed, while changing gear or standing still, the tile shows a dash. It never says neutral.
- **Learning** needs no action by the driver. While engine and road speed are read, steady driving in one gear always gives the same ratio, so the gears appear as separate groups. The highest group that returns after most starts from standstill is taken as first gear. Until enough starts and gears were seen, the tile says "Learning gears".
- **Limits of learning.** Clutch slip gives no steady group. A gearbox without fixed gears never gives one, so no gear is shown. If a higher group appears later, the numbers are worked out again. Learned gearing can be deleted on the Car page.
- **When learning is certain.** At least three groups with four steady stretches each, first gear after more than half of the starts and at least five times, few stretches outside the groups, and steps that shrink from gear to gear. A skipped gear or a start in second breaks one of these rules, so nothing is learned.
- **How long it takes.** In the model about 7 starts on a fast adapter. It needs engine and road speed about every 0.6 s or faster. On slower adapters first gear passes too quickly, so the tile keeps saying "Learning gears".
- **What is kept.** Until the ratios are known, a saved car keeps up to 400 completed steady stretches for its main ECU. Each stores the ratio and whether it followed a standstill. Short drives can add up. When a car is confirmed during a drive, that drive is added to what was saved before. Once learned, only the ratios are saved. Learn the gears again clears both the ratios and partial progress.
- **One known gap.** A car with very short gears that always starts in second gets numbers that are one too low, until first gear is used.
- The calculated gear never enters a trip, because it can be worked out again from the recorded values. The gear from the ECU is recorded only while it is shown, like every value of a vehicle file.
- The standard has its own reading for the gear, PID `A4`. It is not used yet, see [still open](#still-open).

#### Editing

- **When:** disconnected, or while the car reports a fresh speed of zero and no trip is running. This is the old rule. Otherwise the menu says why, and an open editor closes. Nothing is lost, because each change is saved at once.
- **Tile settings:** the reading, how it is drawn and the accent colour. **Limits for this car** opens the scale and the red zone of that reading. They are saved with the connected car and apply to every tile that shows it.
- **Not offered by this car:** such readings can still be chosen from the standard list, behind a switch. They show a dash.
- **Reset** restores the preset of this style and orientation only, after a question.

#### Storage

One file `dashboards.json` in the app's folder, format 1, with the chosen style, the orientation and up to six layouts. A layout is saved only once it was changed, so a better preset in a later version reaches everyone else.

- Layouts are shared by all cars, as before. The file holds measurement IDs and no VIN or address.
- Safe writing moves out of `CarStore` into a small shared helper, so there is one version of it. A newer file is left alone and never overwritten.
- An ID that this version does not know keeps its tile and its place.
- `app` needs the serialization plugin and library that `vehicle-files` already uses. The APK holds that library today.
- Layouts of the old app cannot be read, because it is another app. They start from the same presets.

#### Graph page

A tap on a row in Live data opens the value in large. Dashboard tiles do not open it. The page shows the last one or five minutes, lowest and highest, the current value, its ECU and source, whether it is confirmed, and the pace reached. Average is weighted by elapsed time along the drawn segments. Gaps are excluded and a dash means no covered interval. Trend is the only view. Its range selector and current value share the top of the panel where space allows. Minimum, Average and Maximum are centred beneath the plot. The scale follows the visible points, with round numbers. Drawing uses Compose, without a chart library. Trip review can later use the same drawing.

#### Not in this step

Decided by the owner: fuel economy, fuel used, trip distance, averages and trip history wait. Manifold vacuum, adapter voltage, miles and Fahrenheit, warnings with sound, several dashboards for each style, and sharing layouts can follow when wanted.

#### How it is checked

| Where | What |
|---|---|
| On a computer | 10A, 10B, 10I and 10J on the simulated adapter: grouped replies, two ECUs, a reconnect, another car, slow and fast adapters with and without a trip, and simulated drives through the gears. 10C to 10E as plain Kotlin: files, limits, grid rules, presets, states and scales. The four faces and the editor are only compiled |
| On the phone, without a car | All six presets, turning in each orientation setting, dragging and resizing at the edges, undo, reset, restart, large text, and leaving with a locked orientation |
| In the parked car | Engine speed against the old app, one after the other, the pace on the graph page, ignition off and on, adapter out and in, Record from the dashboard, and that the editor closes when the car rolls |
| On a drive, watched by a passenger | The gear from the ECU against the one the driver chose, then the calculated gear against both, smooth needles, reading in sunlight, and battery and warmth after 30 minutes |

Tests, compilation and an APK follow only when the owner asks for them.

#### Decided by the owner

| Question | Decision |
|---|---|
| Where does the red zone of the Eon start? | At 6,000 rpm |
| May the Eon's unconfirmed gear (`2110`) come before the calculated one? | Yes, and without a mark. The dashboard stays clean |
| Share the layouts between all cars? | Yes. The limits stay with each car |
| Does a dashboard tile open a graph? | No. Tiles do not respond to touch yet. Only Live data opens graphs |

### Step 11 plan

Approved by the owner on 29 December 2026. See the check table for automated results. It reads what the car knows about its own faults and never changes anything. Clearing codes stays impossible.

Everyday monitoring and diagnostics stay apart. A scan starts only when the driver asks for it, and it has the adapter for itself. A trip that runs, recovers or is being saved blocks a scan, and a scan blocks a trip. Recordings that cannot be opened block only trips.

```mermaid
flowchart LR
  S["Diagnostics screen"] --> D["DiagnosticSession"] --> X["Exclusive use of the queue"] --> Q["RequestQueue"] --> C["obd-core decoders"] --> R["Saved scan"]
```

#### The one screen

```
‹ Diagnostics                      History

2 fault codes
Today, 18:40 · My car
Warning light                        On

SINCE 12 DEC · 1 trip, 42 km
  + P0171 is new
  – P0420 is no longer reported

CODES
  P0301   Misfire in cylinder 1    Stored   ›
  P0171   System too lean, bank 1  Pending  ›
  Permanent codes: no usable reply

CHECKS
  Emission checks          6 of 8 ready    ›

  More details                             ›

[            Scan again            ]
  Park with the ignition on. Only reads.
```

- Opening it sends nothing to the car. Offline, the last scan names its car. With a recognised car it shows the latest scan of that car, or a newer one made before the car was saved. Otherwise it shows the latest scan of all, so a result stays when the ignition goes off (R19). Before the first scan there is only the button with its instruction.
- The button stays below the scrolling results. During a scan it becomes a progress line with **Stop**, and results appear on the same screen as they arrive. Stopping, losing the link or a car that goes silent keeps what was read, as an incomplete scan. If nothing was read, nothing is kept.
- When no scan can start, the button is disabled and says why.
- A code opens its description, the ECU that reported it, and the freeze frame when it belongs to that code. The summary flags failed on-board tests. **More details** holds software, check values and the results of the car's own tests, with **Share report** and **Delete scan**.
- **History** opens older scans in this same screen, without a connection.
- There is no guided session. Scan, drive with an ordinary recorded trip, and scan again. The section **Since** counts the finished trips of this car between the two scans and adds up their distance.
- Comparing any two chosen scans is not included.

#### Parts

| Part | Files | What it does |
|---|---|---|
| 11A | `Commands`, `DiagnosticCommands`, `DiagnosticDecoder` | The new reads and their layouts on every protocol (R23) |
| 11B | `FaultCode`, `fault-codes.json` | Stored, pending and permanent codes, and descriptions of standard ones |
| 11C | `Readiness` | The warning light and emission checks from PID `01`, for petrol and diesel |
| 11D | `DiagnosticCommands`, `ScanReader` | The first freeze frame, for the standard readings the app knows |
| 11E | `MonitorResult`, `EcuInfo` | Results of service 06 with unit and limits, only on CAN. Name and check values of each ECU |
| 11F | `RequestQueue`, `DiagnosticSession`, `ScanReader`, `DiagnosticScan`, `DiagnosticsScreen`, `ScanContent`, `ScanText`, `ScanReport` | One scan with exclusive use, the screen and the shared report |
| 11G | `ScanFiles`, `ScanComparison` | Saved scans, and what changed since the last one |
| 11H | `Driven` | Trips and distance between two scans |
| 11I | `ObdDecoder`, `DiagnosticDecoder`, `ScanReader`, `DiagnosticScan`, `ScanComparison`, `DiagnosticSession`, `TripSession`, `ScanFiles`, `ScanText`, `ScanReport`, `Theme`, `HistoryValue`, `TripChart`, `TripReview`, `DashTile` and the Home and Diagnostics screens | Shared reply validation and report wording, startup recovery guard, scan selection, incomplete evidence and fixed scan controls. Trip review, charts and diagnostics share background reads. Gear and trace displays share one refresh routine |
| 11J | `DiagnosticCommands`, `DiagnosticSession`, `TripSession`, `ScanText` and the Home and Diagnostics screens | A finished scan stays visible when the car goes silent, repeated codes are kept, and a trip database that cannot be opened does not block a scan. Removes the scan tracking per connection of 11I, which R19 does not need |

#### When a scan says "no codes"

| Headline | When |
|---|---|
| Fault codes, with their number | At least one was read. The count includes an incomplete scan warning when a list was damaged or the scan stopped |
| Scan incomplete | The scan did not finish, some ECU did not give its stored codes in full, or any list was damaged |
| Warning light on, but no stored codes | Every list is complete, but the light is on |
| No stored fault codes | The stored codes are complete, but some ECU never answered about pending or permanent ones. Many cars do not have those |
| No fault codes | Every ECU gave each list in full, or refused it as something it does not have |

- Each ECU also counts its stored codes in PID `01`. If it counts more than it listed, the list is incomplete. A valid zero count can stand in for silence on service 03, because older cars may stay silent without codes. A damaged reply still makes the list incomplete.
- On CAN a list starts with its number of codes, which must match the length of the list. A repeated code is kept, and a list of only zeros is damaged. On older cars one damaged line makes the list of every ECU in that reply incomplete. A list can go on after a prompt, and damage before it still counts.
- An incomplete or missing reply is asked for once more, and the better answer of each ECU counts. A temporary refusal is not an answer.

The summary pairs the warning light with readiness. An unanswered check stays pending during a scan. Mixed ECU coverage is marked partial. Fault rows include the source ECU. History groups reports by local date and retains its scroll position. Details show failed tests first within each ECU. Deletion confirmation is tied to the selected scan ID.

#### Comparing two scans

- A scan, also one that ended early, is compared with the last scan of the same saved car that ran to its end. A car that is not saved gets no comparison.
- A code is new or no longer reported only when both scans read that list in full. Otherwise it "could not be compared". A missing reply is never a cleared fault, and "no longer reported" never says "repaired".
- Changes of the warning light and of each emission check are shown too. Missing evidence on either or both scans is flagged in the screen and report.

#### Storage and sharing

- One JSON file for each scan in the folder `scans`, with a format number. Damaged files are set aside, and newer ones stay as they are. A scan holds the bytes as they came, so a corrected formula also corrects old scans.
- A scan holds no VIN. The shared report also leaves out the car's name, because the driver may have written anything into it.

#### Limits

- Descriptions are our own words for 292 common standard codes. The meanings were compared with the list in python-OBD 0.7.3, because SAE J2012 is not free. Other standard codes say that the app has no description, and a maker's own codes say "Manufacturer code".
- Units of service 06 were compared with the same source. An unknown unit shows the car's own counts.
- Service 06 on older cars has another layout, so it is not asked there. Only the first freeze frame is read.
- Leaving the app ends the connection (R11), and with it the scan. The screen stays on during a scan.

#### How it is checked

| Where | What |
|---|---|
| On a computer | Decoders on CAN and older cars, damaged and missing replies, exclusive use, a scan and a trip excluding each other, stopping, a car that goes away, files, comparison and words. See the Step 11I and 11J results below |
| In the parked car | Whether each service is answered and how long a scan takes. Compare the codes, the light and the checks with another scanner. Stop a scan, switch the ignition off during one, and try Record while it runs |
| Over two scans | Drive a recorded trip in between, and check the count, the distance and the changes |

### Step 12. Garage and fuel analysis

Open [Garage](#the-garage-screens). Registration, odometer, fuel settings, fills and service records stay in its private record. Formats 1 through 3 open with empty garage details. Format 4 keeps existing logs with blank notes and no calendar reminders. Forgetting a car removes those details. The latest odometer is the highest entered reading.

A service visit holds the ticked work, a note for everything else, and the cost. Each car has one reminder (R25), and the latest visit that sets one controls it. A visit without a reminder leaves it as it is. Switching it off or removing that visit clears it, and no older one returns. The first date or distance reached makes it due, and the limit that is used up further is the one shown. Format 7 stores the ticked work. When an older record is read, its free text moves to the note, and only the latest reminder is kept.

A full fill starts a tank. The next full fill closes it and includes all intermediate purchases. Average economy divides total completed distance by total replacement litres. Missing cost leaves cost per km unknown.

Trip review integrates confirmed standard fuel rate separately from an optional four-stroke air estimate. Both use the recorded main ECU or one unambiguous source. Trip schema 4 saves the model at recording start. Older trips without a model use current settings when available, labelled as recalculated. Recalculation leaves the recording intact. The estimate omits fuel cut and enrichment. Break integration on interruptions, stale inputs or missing readings. Show coverage and calculate economy only over intervals with speed.

Live data includes standard ECU fuel rate among the discovered readings. The separate calculated fuel strip and its extra requests were removed in build 15. Trip estimates and fuel setup remain available. The optional petrol setup suggests 80% volumetric efficiency, 14.7 air/fuel mass ratio and 740 g/L as editable assumptions. Engine size comes from the selected vehicle file when available.

Calibration recalculates the selected drives at factor 1 and divides the latest full tank’s replacement litres by the resulting estimate. The driver checks which trips fell between the fills and applies the factor explicitly. Initial safeguards require completed trips without gaps, at least 95% paired time per trip and distance within 5% of the tank distance. The screen shows both full tank dates and readings, pumped and estimated litres, recorded distance and the reason Apply is unavailable. Trip exclusions survive rotation. These thresholds need field validation.

### Step 13 plan

**Draft of 30 December 2026. Nothing is built.** The owner asked for this plan and will refine it. The binding rules and the [decision table](#decisions) do not change until the plan is approved.

The goal is a **Playground**, a separate part of the app with its own entry on Home. The driver scans the ECU, tries things out, and sees what the app knows, what it suspects and how strong the evidence is. The findings can be given to any LLM on the phone, and its reply can be imported. Findings belong to the car.

```mermaid
flowchart LR
  A["Scan the ECU"] --> B["Record: idle, rev, drive, use things"]
  B --> C["App: profile of each value"]
  C --> D["LLM: meanings and tests"]
  D --> E["App guides the driver"]
  E --> F["App judges the result"]
  F --> G["Evidence score"]
  F -->|next round| D
```

**The app measures, the LLM interprets and designs the tests, the driver does the steps, and the car's data decides.** Mockups of the screens: [Playground mockups](https://claude.ai/artifact/7QqU2sGDAjyFcALQw1ZSdV), private to the owner. The page "The loop" follows this plan. The page "Earlier fixed tests" does not. The same plan in plain words, with the screens: [How the Playground works](https://claude.ai/artifact/JMrvrUwxD8Eve9KTw8oYD8), also private.

#### Agreed so far

| Question | Agreed on 30 December 2026 |
|---|---|
| Where does it live? | It is a separate part of the app. It shares the polling engine, recording and export, but not the screens |
| What happens to the rest of the app while it runs? | Dashboard and Live data are blocked |
| Must the car be parked? | That depends on the test. Each test names its condition, such as idle or moving |
| Does a moving test count as a trip? | No. Tests have their own list |
| May the first scan for blocks run while moving? | No, only while standing. A moving test reads only blocks that have already answered |
| May the app read blocks that no vehicle file lists? | Yes, started by the driver and after a clear warning. This widens [step 4](#approved-by-the-owner), which allows manufacturer reads only from a matching file |
| Which cars does it work with? | Every car. No part, test or check may depend on the Eon or on a vehicle file. Blocks need a CAN connection, and tests need the road speed |
| What works without a connection? | Everything that was saved: each car, its blocks, findings, runs, and what each recording holds |
| What is the LLM for? | The Playground needs it. It names what a value probably is and designs the tests that guide the app and the driver |
| Are there fixed tests, or a screen for each value? | No. A test is a list of reusable steps with changed details |
| Can an LLM raise a score by itself? | No. Its probability is a starting guess. Only a test on the car's own data moves the score |
| Can a finding become Known? | Yes, when the driver promotes it. The app offers this once the finding is Likely, and never does it alone |
| Can a finding be used on the dashboard? | Not for now. That comes later, as its own step |
| Where does the gear come from? | From the ECU, through the vehicle file. It is derived from measurements only if the ECU's gear is not available. This is R22, which is already built |
| Where are tests saved? | In a database file of their own, separate from trips |
| What does the export leave out? | Only private IDs such as the VIN. All other data goes in, also bytes that never change |

#### How it fits into the app

| Block of the app | Use in the Playground | What has to change |
|---|---|---|
| Connection, queue and discovery | As they are | Nothing |
| Polling engine | Reads the blocks and known readings of the running test | It polls only values with a formula. A block without one must be possible |
| Recording | Saves each test with every byte, and keeps going with the screen off | Its own database file. The trips database is not changed, so a test can never be listed as a trip |
| Export and sharing | The same share menu and file picker | A new format for LLMs, and a reply to import, once for each round |

- One switch decides who may use the car: everyday use or the Playground. While a test runs, its wishes are the only ones the polling engine gets.
- Dashboard and Live data then show that the Playground is running, with a way to open or stop it. A trip or a diagnostic scan cannot start during a test, and a test cannot start during either.
- Browsing findings, exporting and importing do not use the car, so they block nothing.
- A running test counts like a trip for R11, so leaving the app does not end the connection. Losing the link marks a gap.

#### How cars organise their data

| Layer | Layout | Meaning |
|---|---|---|
| Service `01` | One code for each reading. The ECU lists what it supports | Standard, in `standard-measurements.json` |
| Service `21`, older cars | At most 256 blocks, each with many values | Chosen by the maker. Known only from a file or a test |
| Service `22`, newer cars | 65,536 IDs, often with one or a few values each | A few ranges are standard, most are the maker's own |

Ranges of service `22` that help. They come from secondary sources, because ISO 14229-1 is not free.

| IDs | Use |
|---|---|
| `F180` to `F19F` | Identity, such as the VIN and serial. Stays excluded from this scan, as in `ManufacturerReads` |
| `F400` to `F4FF` | The standard readings under new numbers. Known answers for testing the profiles |
| `FD00` to `FEFF` | The supplier of the ECU |
| Most others | The car maker |

What the old app found on the owner's Eon: ten of the 256 service `21` blocks gave data, in the clusters `2101` to `2105` and `2110` to `2114`. Two of the ten were blank. All 104 service `22` requests that were tried were refused with `11`, "service not supported". Engine speed fills two whole bytes, on/off states are single bits, and the formulas are simple.

#### Parts, in the proposed order

| Part | What it does | Main work |
|---|---|---|
| 13A | **Playground and car map.** The new entry, and every ECU and standard reading that the car announces, also those the app cannot decode | Discovery already has them, but `CapabilityResolver` leaves out PIDs without a formula. No new request |
| 13B | **More standard readings**, such as ambient temperature and fuel trims of bank 2 | New entries in `standard-measurements.json`. They then also appear in Live data and trips |
| 13C | **Record and watch.** Live bytes of each block, and short recordings without a guess at their meaning | The switch between everyday use and Playground, blocks in the polling engine, and recordings of tests |
| 13D | **Profiles.** What each changing value does, and which known reading it follows | First test: stage 1 of the [hidden readings experiment](#hidden-readings-experiment) |
| 13E | **LLM export and import** | Two text formats, the preview and strict checks of the reply |
| 13F | **Guided tests and evidence score.** Runs the steps of a reply and judges them | Seven steps and five checks. First test: anything the driver can switch, such as the high beam, or an unconfirmed value of a vehicle file |
| 13G | **Hidden readings experiment.** Shows whether the whole loop finds things that are already known | A mode that hides them, decoys and a result page. Works on every car |
| 13H | **Block scan** for blocks that no file lists | A read for a block of unknown length. Without it only cars with a vehicle file have blocks, so it no longer waits for 13G. The scan itself notices an adapter that is not reliable |
| 13I | **Promote a finding** to Known | Saved with the car. Its use in Live data, on the dashboard and in trips is a later step |

Profiles, steps, checks and scores are plain Kotlin in `scanner-engine`, with tests. Only `app` knows about files and sharing. The [implementation plan](#implementation-plan) splits each part into commits.

#### Block scan

1. The driver starts it for a saved car, after a clear warning. The main ECU comes first, then the others, each with service `21` and then `22`. Only CAN and only the addresses that [step 4](#limits) allows.
2. Refusal `11` or `7F` for three different IDs, with nothing found before, ends that service. Refusals `12` and `31` count only for the ID. After `22` or `33` the block exists but could not be read, and it is never unlocked. If the first 16 requests get no answer, the scan goes to the next service. Silence proves nothing.
3. Service `21` is read in full, except the identity blocks. At the six requests a second measured on the Eon this takes about a minute.
4. All of service `22` would take about three hours. So the scan tries the standard readings under their new numbers (`F4xx`), the start of each group, and then every sixteenth ID. Around each hit it goes on in both directions until eight IDs in a row are missing. That is about 4,900 requests, or 14 minutes for one ECU at six a second. Isolated blocks can be missed, so the app never says that there is nothing. This is the **quick search**.
5. The road speed is asked at the start and after every ten requests. The scan ends when the car moves or does not report its speed, on **Stop**, when the connection is lost, and after ten damaged replies in a row.
6. It saves what it found after every 40 requests and at the end, in the findings of the car, and goes on from there later.
7. **Check all the rest**, asked for by the owner on 30 December 2026. The driver opens one service of one ECU, may set the number to start at, and the app asks every number from there to the last one. That is up to 65,504 for service `22`, about three hours. It can be stopped and goes on at the same number.
8. The app remembers every number that got a clear answer, also a refusal or silence, and leaves it out. A damaged reply does not count, so that number is asked again. Only **Check again what was already tried** asks everything again. A block that was found stays, even if it does not answer this time.

#### The loop

1. **Record.** The driver makes short recordings: idle, revving, driving, and using things in the car. Nothing is named yet.
2. **Profile.** The app works out what each changing value does. LLMs calculate badly with thousands of bytes but recognise patterns well, so the app does the arithmetic.
3. **Ask.** The LLM gets the profiles with samples. It returns possible meanings with a probability, and tests that tell them apart.
4. **Check the past.** Meanings that saved recordings already contradict are dropped, so the driver is not asked for nothing. Old recordings can only rule out. They never support, because the LLM has seen them.
5. **Guide.** The driver sees the remaining tests, picks the ones to run and follows the steps.
6. **Judge.** The app compares what happened with what the test expected, and moves the score.
7. **Next round.** The next export holds the results, also of failed tests. The LLM drops wrong meanings, refines formulas and designs tests for what is left.

The loop ends when the values are Likely or no useful test remains. One reply covers many values. Values that the vehicle file marks as unconfirmed enter the loop with the meaning from the file.

**A profile** holds:

| Part | Example |
|---|---|
| Behaviour | Constant, on/off, steps, smooth or counter |
| Range and speed of change | 0 to 3, changes only while standing |
| Follows a known reading | Engine speed, with the best simple formula and its error |
| Neighbours | Four similar values side by side |

The profile finder tries whole bytes, pairs in both byte orders and simple scales first. It searches one part of the data and checks on another. A reading that hardly changed proves nothing.

#### Steps of a test

The LLM can use only these steps and fill in their details. A new kind of value needs no new screen.

| Step | Details | What the driver sees |
|---|---|---|
| Switch | Item, on or off | "Turn the rear wiper ON" |
| Select | Item, options | "Set the blower to 2" |
| Change | Item, up or down, amount | "Lower the front left tyre by 3 psi" |
| Enter | Labels, unit, limits | "Type the fuel level" |
| Hold | Known reading, range, seconds | "Keep 2,000 to 2,500 rpm" |
| Drive | Speeds or gears to cover | "Just drive normally" |
| Wait | Time or known reading | "Wait until the coolant reaches 80 °C" |

- The app writes the sentences. The LLM gives only short names, numbers and units. Items come only from the [list of actions](#list-of-actions). The driver sees all steps before a test starts and can refuse it.
- The driver confirms Switch, Select, Change and Enter by tapping. The app sees by itself when Hold, Drive and Wait are done.
- The app ignores the first moments after each step, because the ECU and the driver need time.
- Switch, Select, Change, Enter and Hold only while standing. A moving test has only Drive and Wait.
- Hold stays below the red line of the vehicle file, or below 3,000 rpm if none is known.
- A test repeats as often as the app needs, whatever the reply says. A switch needs at least five rounds.

**The checks**, which only the app carries out:

| Check | Passes when the value |
|---|---|
| Follows a switch | Has one state for on, another for off, in every round |
| One value per option | Is the same each time an option returns, and differs between options |
| Matches what was typed | Equals it with one formula. Two different entries are enough if the formula was given before the test. If the app fits the formula it needs three, because two points always fit a line |
| Follows a known reading | Rises or falls with it, within the stated error. For the calculated gear: has one value for each gear |
| Stays the same | Does not react. It rules out other meanings |

#### List of actions

The app decides what a driver may be asked to do. One data file lists every item, and a reply can only choose from it.

| Entry | Example |
|---|---|
| Item and its steps | Blower: Select. High beam: Switch. Tyre pressure: Change and Enter |
| Conditions | High beam: engine off or idle |
| Options or limits | Blower: 0 to 4. Tyre pressure: at most 5 psi up or down |
| Note for the driver | Tyre pressure: set it back afterwards |

- **It starts with** lights, wipers, washer, blower, air conditioning, heated window, windows, mirrors, doors, brake, clutch and accelerator pedal, gear lever, tyre pressure and fuel level. The gear lever is moved only with the engine off.
- **Never in it:** airbags, belts while driving, handbrake, fuses, plugs, warning lights reset by a tool, anything under the bonnet or under the car.
- An item that is not listed is refused and shown by name. The driver can add an own item for Switch and Select, only while standing. A reply cannot. So new experiments stay possible without an app update.
- Hold and Drive are limited too. A Drive step names at most 80 km/h, says "just drive normally" and never asks the driver to reach a speed.

#### Conditions of a test

| Condition | Good for | The app checks |
|---|---|---|
| Ignition on, engine off | Block scan, lights and other switches | Engine speed and road speed are zero |
| Idle | Air conditioning, fan, warm-up, idle values | Engine runs, road speed is zero |
| Parked, revving | Engine speed, throttle, manifold pressure | Engine runs, road speed is zero |
| Moving | Road speed, gears, load, fuel cut | Nothing stops it. The recording holds the speed |

- The block scan always runs while standing. It pauses if the car moves.
- In a reply the four are called `engineOff`, `idle`, `revving` and `moving`.
- The test states its condition before it starts. If the car leaves a standing condition, the test pauses and says why.
- A moving test is set up and started while standing. On the move the screen asks for nothing and shows nothing to tap except **Stop**. It is judged afterwards.

#### Safety

- Only services `01`, `21` and `22`. No session change, unlocking, write or test of an actuator, also when a reply from an LLM asks for it.
- A test or scan stops when the ECU goes silent.
- Before the first scan of unlisted blocks the app warns that even a read can upset a poorly designed ECU.

#### Evidence score

| Shown as | Score | Needs |
|---|---|---|
| Known | None | A standard reading, a value confirmed in the vehicle file, or a promoted finding |
| Likely | 75 to 95 | Passes in at least two sessions with a different order, and nothing else explains it |
| Possible | 40 to 74 | Passes in one session, or is known from another car of the same maker and fits here |
| Idea | Below 40 | A meaning from the LLM or a pattern, not tested yet |
| Unknown | None | The value changes, but nothing explains it |

- **The LLM's probability is shown beside the score.** It orders the meanings of one value and decides which test comes first. It never lifts a meaning above Idea.
- One value can have several meanings. A test that supports one and contradicts another moves both.
- Each score opens its reasons, such as "followed the headlights 5 of 5 times", and what would raise it.
- It is called an evidence score, not a probability, until it has been compared with values that are already known. The limits above are a first proposal, and so are the [scoring rules](#technical-requirements).
- Contradicting data lowers a score. It can also take a promoted finding back from Known, and the app says so. The next export then asks about it again. A later pass brings it back. A missing reply changes nothing.
- **Coincidence.** A bit that changes at random follows three on/off rounds in 1 of 32 cases, and five rounds in 1 of 512. A block of 38 bytes has 304 bits, so other bits may still follow five rounds. The app says how many did, and a second session sorts them out.
- **Validation session.** The second session is made by the app, not by the LLM. It changes the order of the steps and options, and the pauses between them. The same order again does not count, because a value that only changes with time would pass twice.
- **Rounds are not independent.** Ten rounds in one session cannot make a finding Likely.
- **Rival values.** All other recorded values and the known readings are checked against the same steps. Air conditioning also raises the engine load, so a load value seems to follow the switch. As long as such a rival is not separated, the finding stays Possible. The next test must then hold the rival steady or move it alone.
- **Copies.** Values that are always equal count as one finding with several positions.
- **Chance check.** The app repeats the check on the same recording with the step times shifted. If the value then passes in more than 5 % of the tries, the pass does not count.

#### Finding the gear

- The Playground looks for a gear that the ECU reports. It does not replace that search with a calculation.
- The [calculated gear](#gear) serves only as the known reading to compare with, in a moving test. A byte that keeps one value for each gear is a candidate, whatever the codes are.
- **Following is not enough.** The calculated gear comes from engine and road speed, so a value that the ECU works out from the same two follows it just as well. Such a value is first called "Follows the gear ratio" and stays Possible.
- It becomes a gear only when it also does what the ratio cannot explain:

| Situation | A gear | Only a ratio |
|---|---|---|
| Same gear at different speeds and loads | One code | May drift |
| Clutch pressed while rolling | Keeps a code or shows a fixed one for "none" | Follows the engine speed |
| Standing, engine off, lever moved | Changes with the lever, if the car has a sensor | No change |

- Clutch and gear changes happen by themselves in a normal drive, so a moving test needs no extra request. The app looks at these moments separately, because no gear can be calculated there.
- Many manual cars have no sensor at the lever. The ECU's gear is then its own estimate. That is still useful, and the finding says "estimated by the ECU".
- A gear that is found reaches the dashboard only when it is added to the vehicle file. Until then the calculated gear stays.
- If the car announces the standard gear reading, PID `A4`, the car map shows its bytes. A moving test could then answer what they mean, see [still open](#still-open).

#### Exchange with the LLM

1. **Export.** One text file holds instructions, engine type, the profiles, samples of recorded bytes beside known readings, earlier meanings with their results, the steps and checks, and the exact format of the reply. Each file is complete, so a new chat or another LLM can continue. A long recording is thinned evenly and the file says so. All rows can be saved as CSV.
2. **Send.** Android's share menu offers the installed apps. **Copy text** helps when an LLM app does not accept files. The app itself stays offline and gets no `INTERNET` permission.
3. **Return.** Android cannot bring the reply back by itself. The driver pastes it, opens a file or shares it to the app.
4. **Check.** The reply must name the export it belongs to. Unknown steps, checks and conditions, impossible positions and blocks outside that export are refused one by one, and the rest is used. A preview shows both.

Without a reply the app can still scan, record and show profiles. Meanings and new tests need the LLM.

A reply can also propose a block to read. It must pass the approved list and needs the driver's consent. A reply never holds a command to the car.

An invented reply. Positions and scales use the words of the [vehicle file format](#vehicle-file-format).

```json
{
  "format": 1,
  "export": "7f3a",
  "values": [
    { "ecu": "7E8", "request": "2104", "bit": 48, "width": 8,
      "meanings": [
        { "id": "blower", "name": "Blower speed", "probability": 60, "why": "Four steps, only while standing" },
        { "id": "wiper", "name": "Wiper speed", "probability": 30, "why": "Few steps" }
      ] }
  ],
  "tests": [
    { "condition": "idle", "repeat": 3,
      "steps": [
        { "step": "select", "item": "blower", "options": ["0", "1", "2", "3"] },
        { "step": "select", "item": "wipers", "options": ["off", "slow", "fast"] }
      ],
      "expect": [
        { "meaning": "blower", "during": 0, "check": "onePerOption" },
        { "meaning": "blower", "during": 1, "check": "same" },
        { "meaning": "wiper", "during": 1, "check": "onePerOption" },
        { "meaning": "wiper", "during": 0, "check": "same" }
      ] }
  ]
}
```

#### Privacy

The export leaves out private IDs and nothing else. This follows the existing [privacy](#privacy) rule.

- **Private IDs** are the VIN, the engine ECU serial, the registration and the adapter's Bluetooth address. The Playground records no location.
- **Known IDs.** The app knows the VIN and serial of most cars, so it looks for them in every block and replaces their bytes with "private". Anything else that reads like a VIN is replaced too.
- **Identity blocks** (`2180`, `2181` and `22F180` to `22F19F`) are never part of a scan, so they cannot reach an export.
- **What can slip through.** An ID in an unusual code cannot be recognised. The preview therefore shows the whole export before it leaves, and says that the LLM's provider will have the data.
- A reply from an LLM is checked for a VIN before it is saved.

#### Limits

- "All data" means all that the ECU gives without unlocking, in the ranges that were checked.
- ABS, airbag and other modules need further adapter settings and are not included. Neither are manufacturer blocks on protocols 1 to 5, see the [conditions](#conditions-for-later-steps).
- Many comfort values, such as a rear wiper or tyre pressures, usually sit in those other modules. The loop would work for them too, but reading them would be a part of its own.
- Finding speed and gears needs a moving test. Its distance is missing from trips and from the [tank calibration](#step-12-garage-and-fuel-analysis).
- The polling benchmarks of the old app are left out. They describe the adapter, not the car.

#### Technical requirements

Proposed on 30 December 2026 after reading the code. Nothing was built or run for them. No new library and no new permission is needed.

**Changes to the code**

| Part of the app | Today | Needed |
|---|---|---|
| `CapabilityResolver` | Leaves out readings without a formula | The car map also lists what the car announces but the app cannot decode |
| `Commands` | A read must state its exact length. `asksCar` depends on that length | A read for a block of unknown length, checked against the same `ManufacturerReads` list |
| `RequestQueue` | `exclusively` serves only the lane `Diagnostics` | Exclusive use for the block scan too |
| `LiveSchedule`, `LiveMonitor` | Poll a `Capability`, which needs a `Measurement` | Poll a whole block without one |
| `PollingDemand` | Follows the screen and the trip | Follows only the test while one runs |
| `TripSession.hold` | Keeps a trip and a diagnostic scan apart | Done in 13C1. The Playground takes the same hold, so only one of the three can run |
| `TripDatabase`, trip history, distance and fuel | Every recording is a trip and holds decoded values | No change. The Playground gets its own `playground.db`, which holds replies as bytes, and steps |
| `RecordingService` | Keeps only a trip alive | Keeps a recording or test of the Playground alive, with its own notification and **Stop** |
| `PhoneConnection` | Leaving the app disconnects unless a trip runs | A running test also keeps the connection |
| `AndroidManifest`, `MainActivity` | Nothing can be shared to the app | Accept shared plain text as a reply |

**Where new code goes.** Session, block scan, profiles, steps, checks, score and the contents of the export go into `scanner-engine`. The findings and the reader for replies go into `vehicle-files`, which already reads JSON. Screens, service, database and sharing stay in `app`.

**Reading**

- The length of a block is accepted after two complete replies of the same length. Later reads must match it.
- Every reply is stored as data, refused, no answer or damaged. These are never merged.
- Refusal `11` for three different IDs ends a service. `21` (busy) is tried once more. `33` (locked) is recorded and never unlocked.
- In a recording, engine speed and road speed share one request. At six requests a second, one block with the two speeds is read about three times a second, and five blocks about once.

**Storage**

- `playground.db` lies beside `trips.db` and has its own schema number. It uses the same SQLite library. If it is damaged or deleted, trips are not affected.
- The bytes of a reply are stored once, with ECU, request, send time, reply time and outcome, not once for each value.
- A step stores its start, the driver's tap or typed value, and its end, on the clock of the replies.
- The five-minute countdown of R18 does not apply to tests. A round with a gap is repeated and never judged. A test that the phone ended is marked as interrupted.
- Findings are one JSON file for each car, with a format number, named by the car's random ID. Forgetting the car deletes them. They need a saved car.

**Measuring**

- A value is compared with a known reading at the same moment. The known reading is interpolated between its two nearest replies, never across a gap.
- **Formulas are tested on new data.** A formula fitted by the app or given by the LLM is judged only on recordings made after it was fixed. For typed values one entry is always kept out of the fit. The error on this new data is the one shown.
- The work runs off the UI thread and can be cancelled. The target is under 10 s for ten minutes of ten blocks.

**How many blocks a test can read**

The app works this out for each test, so there is no fixed number. It measures how long each block takes on this adapter.

| Test | Rule | At six requests a second |
|---|---|---|
| Standing | Step time = settling time + 3 × (blocks + 1) ÷ requests a second. The app lengthens the step up to 10 s, then splits the test | 5 blocks need 4.5 s for each step, 10 blocks need 7 s |
| Moving | Blocks = requests a second ÷ readings needed a second − 1 | 5 blocks once a second, 2 blocks twice a second |

- The value under test comes first, then its rivals, then other blocks.
- If the adapter gets slower during a test, the step gets longer. A moving test that falls below its rate is marked unclear.
- The app says how short a change it can still see, such as "changes under 2 s may be missed".

**Scoring rules**

| Situation | Score |
|---|---|
| Only an LLM guess | Half of its probability, at most 39 |
| Unconfirmed value from the vehicle file | 35 |
| Known from another car of the same maker, and fits here | 40 |
| Passed in one session | 53, plus 3 for each clean round, at most 74 |
| Passed in two or more sessions with a different order | 75, plus 3 for each clean round after the first session, at most 95 |
| Each rival value that passed the same test | 10 less, but not below 40. Not Likely until separated |
| Another meaning of the same value still fits | Not Likely until separated |
| Passes as well with shifted step times | The pass does not count |
| Mixed rounds | No change, shown as Unclear |
| Failed in every round | Ruled out |

**Export and reply**

- The export has a format number and a random ID. Its numbers and times use one fixed format (R27). The driver's own name for the car is left out.
- The VIN and serial are searched for in the raw bytes, also as pieces of six or more characters. The finished text is checked once more, and an export that still holds a private ID is blocked.
- The app finds the JSON of a reply inside a code block or other text. Broken JSON, repeated keys, a newer format, an unknown export or a VIN refuses the whole reply. Any other error refuses only its item.
- Names, reasons and units are plain text. Nothing is saved or started before the driver agrees to the preview.

**Starting limits**, kept in one place and corrected after the first tests in a car:

| Limit | Starting value |
|---|---|
| Settling time after a step | 1.5 s |
| Replies needed in each step | 3 from each tested block |
| Oldest road speed accepted as standing | 3 s |
| Test without a connection | Ends after 5 minutes |
| Export | Aim for 60 KB, at most 200 KB |
| Reply | 256 KB, 64 values, 20 tests, 12 steps in a test, 8 options in a step |
| Length of a name | 40 characters |
| Longest standing step | 10 s |
| Highest speed in a Drive step | 80 km/h |
| Passes allowed in the chance check | 5 % |
| Results kept for a meaning | 20. Those that prove nothing are dropped first, so they never push out a pass or a failure |

#### Hidden readings experiment

Before the Playground looks for unknown values, it must find known ones that were hidden from it. This shows whether the loop works at all, and gives real numbers for the scores.

| Stage | Hidden | What it shows |
|---|---|---|
| 1. Measuring, **Check the method** | Values whose place is certain: those that the vehicle file confirms, and standard readings that the car also sends as a block (`22F4xx`) | Whether the profiles find the place of each one. On the Eon these are six fields in `2101` and `2102` |
| 2. Whole loop, **Check the whole loop** | The standard readings of pressure, air flow, load, coolant, intake air and throttle, as far as the car has them and they changed. Also the high beam and air conditioning if a vehicle file lists them | Whether an LLM names them and its tests separate right from wrong. Engine and road speed stay, because safety needs them |

- **On every car.** Not every car has known blocks. So the hidden standard readings are put side by side into one invented block, with their raw bytes in a random order. It looks like a block of the car, but its answers are known. At least three readings must have changed in the recordings. A car without a usable place for stage 1 is told to use stage 2.
- **Sealed answers.** The app still records the hidden standard readings, but keeps them and their copies away from profiles, export and score. They are compared only at the end. A real block that follows a hidden reading counts as right too. For high beam and air conditioning the driver knows the answer.
- **No looking up.** The export names only fuel, cylinders and engine size, not the car. Each run uses a new chat with web search off. The invented block is in no public map, so no LLM can know it from training.
- **Decoys.** The export also holds blocks that mean nothing in this test, made from real blocks shifted in time, or from the invented one. Everything found in them is a false discovery.
- **Tests.** A test of an invented block asks the car for what it is made of. Standard readings are asked once a second, so its steps last at least 5.5 seconds.
- At least three runs, with at least two different LLMs.

**What is counted:** hidden values named correctly, values at the wrong position, false discoveries at Possible and at Likely, error of each formula, rounds, and minutes of the driver's time.

| Proposed to pass | |
|---|---|
| Stage 1 | Every field that changed at the right position |
| Stage 2 | At least two of three hidden values named correctly within four rounds, in each run |
| Both | No wrong meaning and no decoy reaches Likely |

- **Not every value can reach Likely.** Without a known reading or something the driver can switch or type, coolant can be named but hardly proved. "Named" and "proved" are counted separately.
- **Few values say little.** Ten right answers out of ten still allow a real error rate of about one in four. The results can correct the bands, not turn the score into a probability.
- If stage 2 fails, the runs show whether profiles, meanings or tests are the weak part.

#### How it is checked

| Where | What |
|---|---|
| On a computer | Simulated blocks with known answers, noise and constants. Wrong matches must stay low. Damaged and hostile LLM replies are refused. A simulated car runs whole tests, and a wrong meaning must lose against the right one. No VIN or serial placed in a block reaches an export. Dashboard, Live data, trips and scans stay blocked during a test and work again after it |
| In any car | Standing: the scan finds blocks, and both stages of the hidden readings experiment pass. Moving: road speed and gear. The Eon is one of them when it is there again: the scan must then find its ten known blocks |
| On the phone | Sharing to the owner's LLM apps, and paste, file and share on the way back |

#### Implementation plan

Written on 30 December 2026 against the code of build 18 and UI step 20. Nothing is built. Each row is one commit with its tests, and leaves an app that works. Names of new files are proposals.

**Order**

```mermaid
flowchart LR
  A[13A Car map] --> C[13C Record and watch]
  C --> D[13D Profiles]
  C --> H[13H Block scan]
  D --> E[13E Export and reply]
  E --> F[13F Guided tests]
  F --> G[13G Hidden readings]
  F --> I[13I Promote]
  B[13B Standard readings]
```

13B needs nothing and can be built at any time. 13I needs only 13F. The gates of the first plan are gone, because the owner asked for the later parts first and no longer has the Eon. What a car shows later is corrected then.

**Look and components**

The Playground is a normal part of the app. It uses `ScannerTheme` with the driver's preset, `Layout` for every distance, and the components below. It adds no colour, text size or button style. The mockups show what is on a screen. Where they differ from a component, the component wins.

| On the screen | Component that exists |
|---|---|
| Entry on Home | A seventh `Destination` in `NavigationGrid`. An odd last tile already fills its row. Status in `detail` |
| Page, main button, pinned controls | `ScrollPage`, or `Page` for a long list, with `FooterAction`. Both are a `CardPage`, which is used alone only while a page loads or is empty |
| Groups, cards, dividers | `CardTitle`, `PlainCard`, `GlowCard`, `CardDivider` |
| Lists of ECUs, blocks, values, tests and recordings | `ListCard` in a `Page`. For a few rows `CardList` with `CardLink`, `CardChoice`, or `CardFact` for something to read |
| Counts | `whole` and `counted`, never a plain `toString()` |
| Empty, blocked or waiting page | `VisitHint`, `TripMessage`, `Note` |
| A live or decoded value and its line | `MeasurementRow`, `MetricValue`, `Sparkline`, `TrendChart`, `StatisticsRow` |
| Progress and **Stop** | `LinearProgressIndicator` with a secondary `Action`, as in `ScanControls` |
| Options of a Select step, tabs | `CardChoice`, `SegmentedControl` |
| Typed value of an Enter step | `Field` with unit, hint and error |
| Agreeing to a preview, conditions before a test | `Tick` |
| Details that open and close | `VisitOptions` |
| Delete and warning | `AlertDialog`, worded as in Diagnostics |
| Saved data, screen on, sharing | `historyValue`, `KeepScreenOn`, `PhonePages.share` |

- **A guess is shown as a `Measurement`.** The app makes a temporary one from the position, width and formula, with the unit `raw` until a formula is known. Decoding, `MeasurementRow`, `Sparkline` and `TrendChart` then work without a second version, and the row already says "Not checked against a known value".
- `ScrollPage`, `CardList` and `CardFact` were added to the shared `Cards.kt` for the Playground, and any screen can use them.
- `PlaygroundParts.kt` holds what only the Playground needs: `CarNotSaved`, `ScoreBar` (the `Bar` of Calibration with the percentage and the word, such as Likely), `ByteRow` (one block as bytes, changing ones marked) and `StepCard` (one instruction in `headlineLarge` with the time left). `Bar` moves to `Cards.kt`, because it is now shared.
- One new icon from Lucide, the set in use. Colour is never the only sign of a result.
- Previews for each screen in `PlaygroundPreviews.kt`, at 360 dp and at text size 1.5, like the other previews.

**13A. Playground and car map**

| Part | Files | What it does | Checked by |
|---|---|---|---|
| 13A1 | New `CarMap.kt` in `scanner-engine`, `CapabilityResolver` | Written. Lists each ECU with its announced readings, also those without a formula, and the blocks of the vehicle file. Uses `DiscoveryResult` as it is and asks the car nothing | Tests: two ECUs, a reading without a formula, saved facts, no car |
| 13A2 | New package `playground` in `app`: `PlaygroundScreen`, `CarMapScreen`, `CarMapText`. `ScannerScreens`, `HomeScreen`, `ic_flask` | Written. The tile, the start page and a page for each ECU. Without a connection it shows the saved car that was seen last. `PlaygroundParts` comes with the first part that needs it, and the grid of all blocks with 13H | `CarMapTextTest` and previews. On the phone: opens with and without a car |

**13B. More standard readings**

| Part | Files | What it does | Checked by |
|---|---|---|---|
| 13B1 | `standard-measurements.json` | Written. 52 more readings: second fuel trims, all oxygen sensors, catalyst temperatures, outside air, the other throttle and pedal sensors, EGR, EVAP and fuel rail pressures, injection timing and engine torque. Left on the map without a formula: `1E`, the limits in `4F` and `50`, readings with flags for fitted parts, and `54`, where the sources disagree about the zero point | Worked examples and published ranges in `MeasurementCatalogueTest`. Compared with a second source |
| 13B2 | `PollingDemand`, `ReadingPriority`, `LiveSchedule`, `TileValue` | Written. A pace for each new reading, so that they do not slow down the important ones during a trip. Short names and useful scales for the dashboard | `ReadingPriorityTest`, with an ordinary car and one with every reading of the first page |

**13C. Record and watch**

| Part | Files | What it does | Checked by |
|---|---|---|---|
| 13C1 | `TripSession`, `DiagnosticSession`, `RecordingControls`, `ScanText` | `hold` says who has the car: a scan or the Playground. Written. Trip, scan and Playground exclude each other, and each screen names the one that runs | Tests of every pair, and that the hold always ends |
| 13C2 | `LiveSchedule`, `LiveMonitor`, `PollingDemand` | Written. A whole block can be polled without a `Measurement`. While the Playground runs, only its blocks and a few known readings are asked: engine and road speed as often as a block, manifold pressure, throttle and load each second, coolant and intake air every ten seconds. 13D compares the blocks with them. They mostly fill free places in the request for the speeds | `ReadingPriorityTest`, `PlaygroundSessionTest`. Everyday polling must not change |
| 13C3 | New `PlaygroundStore` in `scanner-engine` and `PlaygroundDatabase` in `app`, `ScannerApp` | Written. A separate file, `playground.db`, with recordings and replies as bytes. It writes and recovers like `TripDatabase`. The shared SQL helpers are in `Sql.kt`, and the trip schema did not change. Steps get their table in 13F, when something writes them | `PlaygroundDatabaseTest` on a phone for writing, interruption, damage and deleting. Low storage in `PlaygroundSessionTest`. The trip tests stay unchanged |
| 13C4 | New `PlaygroundSession.kt` and `RecordingText.kt` in `scanner-engine`, `ScannerRepository` | Written. Starts, stops and records. Marks gaps, and ends after five minutes without a connection. New `RecordingText` writes the shared text and hides private IDs. Later parts run their tests through the session | `PlaygroundSessionTest` and `RecordingTextTest`, with the new `SimulatedCar` on `SimulatedAdapter`: blocks with known meanings, noise, constants, copies and rivals |
| 13C5 | `RecordingService`, `PhoneConnection` | Written. The same service keeps a recording alive with the screen off, with its own words and **Stop** | On the phone |
| 13C6 | `WatchScreen`, `RecordingsScreen`, `PlaygroundParts`, `PlaygroundText`, `PlaygroundRunning`, `ScannerScreens`, `MainActivity` | Written. Live bytes of the chosen blocks, short recordings, their list, delete and share. Watching has the car only while its page is open. A recording goes on without it. Dashboard and Live data show "Playground is running" with **Open** and **Stop** | Previews and the phone. In the Eon: `2101` and `2102` while idling, revving and driving |

A shared recording leaves out private IDs and never goes into this public repository.

**13D. Profiles**

| Part | Files | What it does | Checked by |
|---|---|---|---|
| 13D1 | New `CandidateValues.kt` | Written. Splits blocks into bits, bytes and pairs in both byte orders. Removes constants, groups copies | `SimulatedCar` with known answers |
| 13D2 | New `Profiles.kt` | Written. Follows, delay, formula, and the chance check. Uses one part of a recording to fit and another to test. A move in time after which the reading looks like itself again is left out of the chance check, and with too few moves left there is no match. A reading that crossed its middle fewer than three times gives only a weak match | Wrong matches stay low on noise. Ten minutes of ten blocks in under 10 s |
| 13D3 | `ValuesScreen`, `ValueScreen` | Written. Uses the newest eight recordings of the car. Values grouped by what they do, and one value with its line and nearest known reading | Previews and the phone |
| 13D4 | New `HiddenCheck.kt`, a page behind Playground | Written, as **Check the method**. Runs the profiles, then compares them with the vehicle file and with standard readings that a block repeats | **Stage 1**, on recordings from 13C, so no new drive is needed. Any car with such values |

**13E. LLM export and reply**

| Part | Files | What it does | Checked by |
|---|---|---|---|
| 13E1 | New `TestPlan.kt`, `Findings.kt` and `playground-actions.json` in `vehicle-files`, `CarStore`, `FindingsBook` | Written. The rules of `TestRules` decide what a test may ask. The seven steps, the list of actions, and one file of findings for each car. Forgetting the car deletes it | Round trip, damaged file, unknown step or action refused |
| 13E2 | New `LlmPackage.kt` in `scanner-engine` | Written. Samples of all values stand beside the known readings at the same 16 moments. The export text: task, profiles, results so far, allowed steps and a sample reply. Stays below the size limit by dropping the least useful values first, and says so | A VIN or serial placed in a block never gets out. The sample reply is read by 13E3 |
| 13E3 | New `ReplyReader.kt` in `vehicle-files` | Written. A proposal to read another block is not used yet. Finds the JSON in the text and checks it. Refuses the whole reply or only an item, with a plain reason | Broken, oversized, repeated, hostile and wrong-export replies |
| 13E4 | `AskScreen`, `ReplyScreen`, `SharedReport`, `MainActivity`, `AndroidManifest` | Written. The activity is now `singleTask`, so that a shared reply opens in the running app. Preview and share the export. Take a reply by paste, file or share, show its values and tests, and save after the driver agrees. **Paste** reads the clipboard straight into the preview | On the phone with the owner's LLM apps |

**13F. Guided tests and score**

| Part | Files | What it does | Checked by |
|---|---|---|---|
| 13F1 | New `TestPlanner.kt` | Written. Turns a reply's test into a run: rivals, blocks, step times for this adapter, splits, and a second session in another order | Slow and fast adapters, ten blocks, no safe split |
| 13F2 | New `TestConditions.kt` | Written. Standing, engine state, missing speed. A car that offers no engine speed is judged by its road speed alone, except for Revving. Asked before and during a run. The limits of Drive are in `TestRules`. A moving test starts while standing | Every condition lost in the middle of a step |
| 13F3 | `PlaygroundSession`, new `StepRunner.kt`, `PlaygroundDatabase` | Written. Goes through the steps, waits for a tap or a typed value, records each one. A lost condition or connection starts the step again. `playground.db` has schema 2 with a table for the steps | `SimulatedCar` with a driver that is late, wrong or gone |
| 13F4 | New `Checks.kt` | Written. The five checks for the value and its rivals, with the chance check. Keeps 20 results of a meaning and drops those that prove nothing first. When a reply is saved, older recordings rule out a stated formula that is clearly wrong | A wrong meaning loses against the right one. Two that both fit stay unseparated |
| 13F5 | New `Score.kt`, `Findings`, `LlmPackage` | Written. Applies the scoring rules. The results go into the next export | One test for each row of the scoring table |
| 13F6 | `FindingsScreen`, `FindingScreen`, `TestScreen`, `StepScreen`, `ResultScreen`, `ValueScreen` | Written. Findings with their scores, a preview of the test, one step at a time, the result with its reasons. The driver can add own actions. A finished test is judged when the findings are opened, also after a restart | Previews and the phone. In any car: something the driver can switch |
| 13F7 | New `GearCheck.kt`, using `GearResolver` | Written. "Follows the gear ratio", and "estimated by the ECU" when the value keeps one code or a fixed other while no gear matches | `SimulatedDrive` with coasting and clutch. In a car that reports its gear |

`StepScreen` is one screen for all seven steps. A new kind of value needs no new screen.

**13G. Hidden readings experiment**

| Part | Files | What it does | Checked by |
|---|---|---|---|
| 13G1 | New `HiddenRuns.kt`, `Shelf.kt` | Written. Takes the readings of stage 2 out of every recording before profiles, export and checks see it, puts them into an invented block and adds up to two decoys. Needs no vehicle file. A run has its own findings, so it never mixes with the real ones | No hidden name, value or car name in profiles, export or score |
| 13G2 | New `RunsScreen.kt` | Written, as **Check the whole loop**. Rounds, results against the sealed answers, driver's time, and a report to share. Names are recognised by their words, so the page also shows how the LLM called each value | **Stage 2**: at least three runs in any car with two LLMs |

**13H. Block scan**

| Part | Files | What it does | Checked by |
|---|---|---|---|
| 13H1 | `Commands`, `ObdDecoder` | Written. A read for a block of unknown length, only for IDs that `ManufacturerReads` allows | One and several ECUs, empty, long, refused. No write or unlock can be built |
| 13H2 | New `BlockCourse.kt` and `BlockScan.kt`, `PlaygroundSession`, `ScannerRepository`, `BlockSearch` in `Findings`, `IdSet`, `CarMap` | Written. `BlockCourse` decides which ID comes next and knows nothing of the connection. `BlockScan` asks, watches the road speed and saves. It has the car for itself, so trips, scans and Live data wait. What it finds joins the car map | `BlockCourseTest`, and `SimulatedCar`: locked, silent, stopped, moving, no speed, lost |
| 13H3 | `BlockScanScreen` | Written. Warning, progress, time left, result for each ECU, and going on | Previews. In a car: how long it takes and what it finds |
| 13H4 | New `BlockCheckScreen.kt`, `BlockCourse`, `IdSet` | Written. **Check all the rest** with a start number, the time it takes, and a thorough check again | `BlockCourseTest`, `FindingsTest`, `CarMapTextTest`, one in `PlaygroundSessionTest` |

**13J. Every car, and saved data without a connection**

Asked for by the owner on 30 December 2026.

| Part | Files | What it does | Checked by |
|---|---|---|---|
| 13J1 | `PlaygroundSession`, `PollingDemand`, `WatchScreen` | Written. A recording needs no block, so older connections and cars without known blocks can use both checks. Air flow is recorded where the car has no manifold pressure | `PlaygroundSessionTest` |
| 13J2 | `HiddenRuns`, `HiddenCheck`, `TestPlanner`, `TestConditions` | Written. See the [hidden readings experiment](#hidden-readings-experiment) | A car without a file or blocks in `HiddenRunsTest` and `ProfilesTest` |
| 13J3 | New `RecordedScreen.kt`, `PlaygroundScreen`, `RecordingsScreen`, `CarMenu` in `GarageCars` | Written. The button beside the title, the same one as in Garage, opens the saved data of any car, also while one is connected. A connected car that is not saved yet counts as well, so a single saved car can be opened beside it. The button is hidden while the Playground has the car. A recording opens each reading and block: its line, its last bytes, and which of them changed. Only the connected car can be scanned, watched and tested | Previews and the phone |

**13I. Promote**

| Part | Files | What it does | Checked by |
|---|---|---|---|
| 13I1 | `Findings`, `FindingScreen`, `CarMapScreen` | Written. **Promote** on a Likely finding, with undo. It becomes Known in the Playground and shows on the car map. A later test that contradicts it takes that back, and the app says so. The score, the car map, the export and the reply all use `Meaning.stillKnown`, never the saved flag. So a contradicted finding goes back into the next export, and a reply can correct it. It keeps its promotion only if formula, name, unit and states stay the same. Later tests do not compare with it yet | Not offered below Likely. Survives a restart. Changes nothing in Live data, Dashboard or trips |

**When a build for the phone is worth it**

| After | What the owner can try |
|---|---|
| 13A and 13B | The car map, and more readings in Live data |
| 13C | Watching bytes and making the recordings for stage 1. The first build that needs the car |
| 13D | Stage 1 on those recordings, at home |
| 13F | The whole loop: export, reply, test and result |
| 13H | The block scan, which gives a car without a vehicle file its blocks |
| 13G and 13I | Stage 2 and promoting |

**Main risks**

| Risk | What we do |
|---|---|
| 13C1 and 13C2 change code that trips and scans depend on | They come first in 13C, alone, with the existing tests unchanged |
| The adapter reads too slowly for useful profiles | 13C measures the real rate before 13D depends on it |
| Profiles find matches that are not real | Both stages count false matches |
| A simple adapter loses parts of long blocks | The scan ends after ten damaged replies in a row and says so |
| An LLM does not keep to the format | 13E2 and 13E3 share one sample. A refused item gives a reason that can be sent back |

Next: a build for the phone. Then in any car: look for blocks, record idle, revving and a drive, measure the real read rate, and run both checks. The owner asked on 30 December 2026 to write everything before the first result from a car, so parts may have to be corrected after it.

#### Questions for the owner

| Question | Proposed |
|---|---|
| What about a car that reports no speed? | The driver confirms that the car stands. The scan of unlisted blocks is not offered |
| May vehicle files be exported from findings and imported from others? | Later, as its own step |

### What has been checked

| Check | Result |
|---|---|
| Garage forms refresh | Debug Kotlin compiles in [build 9](#version-numbers). All tests pass since [build 10](#version-numbers), the first run after this change. No device run. Check both edit paths, file selection and cancellation, task picker, optional fields, large text, keyboard scrolling and long ECU values on a phone. |
| Trips refresh | Compiled and tested with [build 7](#version-numbers). Not run on a phone. Check overnight trips, graph inspection and the download icon on each tab on a phone. Since [build 15](#version-numbers) the icon also stands on Readings and replaces the button below its graph. That compiles, and no test covers it. |
| Live data refresh | Compiled and tested with [build 7](#version-numbers). Not run on a phone. Check drag, edge scrolling, saved order, history gaps, inspection and trip controls on the phone. |
| Automated tests after 5D review | 393 passed, 1 skipped, 0 failed. 132 passed in `obd-core`, 242 in `scanner-engine` and 19 in `vehicle-files`. The skipped replay needs a real adapter report. |
| Simulated connection checks | Passed for late replies, independent ECU deadlines, false pending bytes, damaged frames, delayed Bluetooth release and failing log callbacks. |
| Android | Debug Kotlin compilation passed after the 5D review with JDK 17 and SDK 35. No APK built. |
| Pending checks | UI, sharing, Bluetooth socket behaviour and actual adapter timing still need phone checks. |
| Protocol list and CAN replies (2A) | Fifteen tests written in `CanDecoderTest`, including damaged interleaved replies, address limits, padding and byte ownership. Pass |
| Replies of protocols 1 to 5 (2B) | Twelve tests written in `SerialDecoderTest`, including header mismatches, length limits, split bytes, zero and ordered replies. Pass |
| Matching replies to requests, and supported readings (2C) | Fifteen tests in `ObdDecoderTest` and five in `SupportBitmapTest`, including per-PID replacement, gaps, invalid widths, service 09 support and immutable results. Pass |
| Standard measurements (2D) | Twenty tests in `MeasurementCatalogueTest` cover ranges, overflow, invalid input, immutable results, bit extraction and both fuel systems. JSON syntax checked. Pass |
| Facts and their sources (2E) | Twenty-one tests in `EvidenceTest`, including source precedence, separate support and live values, isolation and grouped refusals. Pass |
| Whole path, adapter text to evidence (2F) | Five tests in `ReplayTest` and three in `AdapterReportTest`. The 23 readings in the real car's lists match the 23 that it answered. Pass, except the skipped one |
| Connection (3A–3E) | Simulated transport, ordering, setup, protocol identification, pending replies, device replacement, timeouts and recovery. Shared helpers live in `EngineTestHelpers.kt`. |
| Vehicle file format (4A) | Thirteen tests in `VehicleFileReaderTest` cover the example, duplicate and escaped keys, privacy, byte limits, immutable results and measurement definitions. Pass |
| Discovery (4B) | Ten tests in `DiscoveryResultTest` and sixteen in `DiscoveryEngineTest` cover changed page chains, separate ECUs, concurrent callers, retries, time limits, restarts, silence and link loss. Pass, simulated only |
| Combining file and car (4C) | Eight tests in `CapabilityResolverTest` include withholding manufacturer alternatives until standard support is known. Pass, simulated only |
| Live readings (4D) | Twenty-five tests in `LiveMonitorTest` cover wide identifiers, vehicle scopes, pace, individual retries, silence, refusals, age, several ECUs, changed wishes, restarts and lost links. Pass, simulated only |
| Manufacturer reads (4E) | Twelve tests in `ManufacturerReadTest` and four in `CommandsTest` cover exact bus and ECU matching, failed resets, refusals, wrong lengths and forbidden requests. Pass, simulated only. **Whether a real adapter keeps and restores the address is not known** |
| Whole path (4F) | Tests in `ScannerRepositoryTest` cover slow discovery, file removal during queued reads, reconnects, missing ECUs, bus changes, ignition off, changed wishes and shutdown. Pass, simulated only |
| First vehicle file (4G) | Four vehicle file tests check support, names, verified fields and example values. Two engine tests exercise the bundled CAN files using the same independent [examples](../vehicle-files/src/testFixtures/resources/vehicle-examples.json). Pass, simulated only. **The file has not been used on the car with this app** |
| Identity reads (5A) | Two tests in `CommandsTest` cover CAN, numbered replies of older cars, several calibrations, a refusal and forbidden requests. Pass |
| Comparing cars and the main ECU (5B) | Nine tests in `VehicleIdentityTest` and six in `MainEcuTest` cover filler, disagreeing ECUs, lost replies, new software and ties. Pass |
| Which car it is (5C) | Tests in `DiscoveryEngineTest` and `CarIdentityTest` cover order, repeats, restarts, reconnects and cars without a VIN. Pass, simulated only |
| Files, main ECU and choices (5D) | Tests in `ChoicesTest` cover driver choices, delayed identity replies, ECU candidates, notices and retry limits. Both bundled file suites use the production index. Pass, simulated only. **Whether the real Eon answers `0902` and `0904` in this app is not known** |
| Saved facts (6A) | Tests in `SavedFactsTest` cover storage and return, shorter page lists, other buses and cars, and impossible facts. Pass |
| Saved files (6B) | Eight tests in `CarStoreTest` cover damaged, newer, half-written and refused files, and keep the VIN out of names and messages. Pass |
| Returning cars (6C, 6D) | Tests in `SavedCarsTest` restart the app and check pages, choices, notices, cars without a VIN, missed replies, forgetting, the protocol hint and storage trouble. Nine deliberate mistakes in the code were all noticed. Pass, simulated only |
| Automated tests after step 6 | 421 passed, 1 skipped, 0 failed. 140 passed in `obd-core`, 256 in `scanner-engine` and 25 in `vehicle-files` |
| Words, values and the shared log (step 7) | Tests in `ConnectionPresentationTest`, `ReadingTextTest` and `ConnectionLogTest` include connected states, permission refusal during recovery, localized digits, notice timing and delayed CAN fragments. Pass |
| Screens (step 7) | Compiled with `:app:compileDebugKotlin` using JDK 17 and SDK 35. No APK built. Screens have not been run on a phone |
| Review of steps 6 and 7 | 447 tests passed, 1 skipped, 0 failed. 142 passed in `obd-core`, 259 in `scanner-engine`, 27 in `vehicle-files` and 19 in `app`. `AdapterReportTest` still needs a real report |
| Returning after a lost connection | One test in `ScannerRepositoryTest` covers when a connection counts as having worked, with Bluetooth off at the start and after a loss. Simulated only. After it, 429 module tests passed and 1 was skipped. The change in `PhoneConnection` was not compiled |
| Step 9 | App debug Kotlin, app unit and Android test sources and scanner engine test sources compiled with JDK 17, Gradle 8.9 and SDK 35. Added checks for schema migration, finished trips, deletion, export privacy, gaps, distance, CSV quoting and long plots. Tests were not run. No APK built. Phone and car checks pending. |
| Rev scale rule | After build 3. The scale ends 1,000 rpm above the red line instead of 2,000, and the Eon’s file (version 3) no longer stores a maximum. Tests updated. JSON and whitespace checks only. **No tests or compilation run.** No APK built |
| Step 9 history follow-up | JDK 17, Gradle 8.9 and SDK 35. App and Android test sources compiled. 527 JVM tests passed, 1 skipped for lack of a real adapter report, 0 failed. All 10 database tests passed separately on desktop with bundled SQLite 2.5.2, including schema 1 and 2 upgrades. A temporary four-hour desktop fixture with 48 channels and 576,000 generated samples plus 48 initial values took 384 ms for the first graph, 7 ms for a zoom and 1,351 ms for deletion in one run. No APK built. Phone and car checks pending. |
| Step 9 fixes | Slow readings draw a line, readings split by a reconnect are joined, codes and flags have text in the CSV, UTF-8 mark added, unused index removed. JDK 21. **523 tests passed**, 1 skipped (needs a real adapter report), none failed. They include the tests of step 9 and of the rev scale rule, which had not been run before. The phone tests compile. The 7 database tests, with the upgrade from schema 1, also passed on a computer against the same SQLite version, in a temporary copy of the project. Nothing has run on a phone. No APK built |
| Build 3 | 517 tests passed, 1 skipped, 0 failed. 141 passed in `obd-core`, 297 in `scanner-engine`, 31 in `vehicle-files` and 48 in `app`, with JDK 21 and SDK 35. This covers step 8 with R19, step 10 and its follow-up. The skipped `AdapterReportTest` still needs a real report. The phone tests compile but were not run. Fixed one fault: confirming a car without a VIN replaced its saved gear progress. A test showed it before the fix. Simulated only. **The APK was not run on a phone or in a car** |
| Step 10 follow-up | Static review only. Added tests for several short drives, older saved cars, rev scale limits, recording messages and countdown rounding. No tests or compilation run. No APK built. Check both orientations, a recording interruption and learning over several drives on the phone. |
| Step 10 merged with the R19 follow-up | Conflicts resolved by hand. The automatic recovery of R19 stays, so the dashboard has no question about the same car. The decisions of step 10 became R20 to R22. Static checks only. **No tests or Kotlin compilation run on the merged code.** No APK built |
| R19 follow-up | Static review only. Updated tests for automatic recovery without a VIN, capability changes, saved choices, repeated finalisation and summary failure. No tests or compilation run. On the phone, check Stop while scrolling and recovery after a Bluetooth interruption. |
| Step 8 review fixes | Fixed starved values on a slow adapter during a trip and live values that went blank during discovery. Made the trip tables smaller and removed duplicated logic. 459 tests passed, 1 skipped, 0 failed. 142 passed in `obd-core`, 271 in `scanner-engine`, 27 in `vehicle-files` and 19 in `app`. `app` and its phone tests compile with JDK 21 and SDK 35. The four tests in `TripDatabaseTest` also passed on a computer in a copy outside the project, with the same SQLite library. **Not run on a phone or in a car. No APK built.** A model of the polling order at 100 to 700 ms a request left no value unasked. The SQL statements passed on SQLite on a computer: duplicates and orphans refused, empty trips dropped, an interrupted trip recovered once. Added tests for the polling order and for stored refusals |
| Step 8 implementation | Static review, manifest XML and Git whitespace checks only at the owner’s request. Added simulated trip and Android SQLite recovery tests. No tests or Kotlin compilation run. Android library compatibility, phone behaviour and parked-car checks are unverified. No APK built |
| Step 13 plan | Documentation only, a draft. Strengthened after a review by the owner. Compared with the scanner code, last at build 18, the old app's Eon records and public descriptions of service `22`. The implementation plan was compared with the same code and the shared UI components. Tests are saved in a separate database file, chosen by the owner on 30 December 2026. No tests or Kotlin compilation run |
| Step 13A | JDK 21, Gradle 8.9 and SDK 35. Debug Kotlin compiled, previews included. 642 JVM tests: 154 in obd-core (1 skipped for lack of a real adapter report), 318 in scanner-engine, 44 in vehicle-files and 126 in app, none failed. `CarMapTest` covers two ECUs, readings without a formula, an unfinished list, vehicle file, saved facts and no car. Simulated only. No APK built. The previews were not looked at, and nothing has run on a phone or in a car |
| Step 13B | JDK 21, Gradle 8.9 and SDK 35. Debug Kotlin compiled. 645 JVM tests: 157 in obd-core (1 skipped for lack of a real adapter report), 318 in scanner-engine, 44 in vehicle-files and 126 in app, none failed. Simulated only. Every formula was compared with the public PID table. A script compared those that python-OBD 0.7.3 also has at 3,588 points, with no difference. The script used its own version of `32`, because python-OBD also takes the low byte as signed, which does not fit the published range. python-OBD lists the sensors of `1D` in the opposite order. Both follow the public table here, as `13` already does, so check `1D` on a car that has it. The lambda half of `24` to `2B` and `34` to `3B` was compared with py-obdii only. `61` to `63` are not in it and were compared with py-obdii 0.10.5. An earlier run failed two tests in `ReadingPriorityTest`: many oxygen sensors on an adapter that needs 0.7 s a request delayed the important readings of a trip. The paces and the first round were then changed. A model of the schedule outside the project gave the same two failures before the change and none after it. The limit for the first value stays 90 s for an ordinary car and is 2 minutes for one with every reading. No APK built. Nothing has run on a phone or in a car |
| Step 13C | JDK 21, Gradle 8.9 and SDK 35. Debug Kotlin and the Android test sources compiled. 664 JVM tests: 157 in obd-core (1 skipped for lack of a real adapter report), 333 in scanner-engine, 44 in vehicle-files and 130 in app, none failed. The database tests also ran on the computer, in a copy outside the project with bundled SQLite 2.5.2: 4 for the Playground and 11 for trips, none failed. Simulated only. No APK was built, previews were not looked at, and nothing ran on a phone or in the car, so the read rate is not measured |
| Step 13D | Compiled and run together with 13E, 13F, 13G and 13I. JDK 21, Gradle 8.9 and SDK 35. Debug Kotlin and the Android test sources compiled. 731 JVM tests: 157 in obd-core (1 skipped for lack of a real adapter report), 377 in scanner-engine, 57 in vehicle-files and 140 in app, none failed. Simulated only. No APK built and the previews were not looked at. The first run found errors in the matching, which are corrected: two bytes that change fast were not joined, a formula with whole numbers was given up too easily, and a regular rhythm was taken for chance. `ProfilesTest` (9) now also checks 60 recordings of random and drifting bytes, without a false match. `ValueTextTest` (4). The matching rules were first tried in a prototype outside the project on 60 simulated cars. The six stage 1 fields came first in 57 to 60 of them. No match on white noise. In that prototype about 1 % of slowly drifting noise still matched coolant, intake air or road speed. Stage 1 in the Eon is open |
| Step 13E | Run with 13D, passed: `FindingsTest` (8), `ReplyReaderTest` (5), `LlmPackageTest` (5) and `StepTextTest` (2). Sharing, pasting and opening a reply are open on the phone, and so are the owner's LLM apps |
| Step 13F | Run with 13D, passed: `GuidedTestTest` (13), `ScoreTest` (8), `FindingTextTest` (4), one in `PlaygroundSessionTest`. The database tests ran on the computer, in a copy outside the project with bundled SQLite 2.5.2: 6 for the Playground and 11 for trips, none failed. They did not run on a phone. The gear check was wrong during a gear change and is corrected. It then gave the right answer on 20 simulated drives, and the switch test on 60 simulated runs. No test has run in a car |
| Step 13G | Run with 13D, passed: `HiddenRunsTest` (8). Changed since then, see 13H and 13J. Stage 2 needs three runs in any car with two LLMs |
| Step 13H and 13J | Run after merging UI steps 21 to 28 from `rebuild`. JDK 21, Gradle 8.9 and SDK 35. Debug Kotlin and the Android test sources compiled. 772 JVM tests: 158 in obd-core (1 skipped for lack of a real adapter report), 400 in scanner-engine, 58 in vehicle-files and 156 in app, none failed. Simulated only. Among them `BlockCourseTest` (11), `HiddenRunsTest` (11) and `PlaygroundSessionTest` (17). The first run found one preview that did not compile. The database tests were not run again. Previews were not looked at. No APK built. Nothing has run on a phone or in a car, so the time of a scan is only calculated |
| Step 13 screens | Every Playground screen was compared in the code with the shared components after UI steps 21 to 28. Pages, rows, lists, counts and failure messages now use them. JDK 21, Gradle 8.9 and SDK 35. Debug Kotlin, the previews and the Android test sources compiled. 772 JVM tests, 1 skipped for lack of a real adapter report, none failed. They do not check how a screen looks. The screens were not looked at as pictures. No APK built |
| Step 13I | Run with 13D, passed. Covered by `ScoreTest`, `FindingTextTest` and `FindingsTest` |
| Step 10 plan | Documentation only. Read the old dashboard code and requirements. Recalculated its six presets on a computer: each fills its grid without overlap. Ran a model of the polling rule at 0.17 to 0.7 s a request, outside the project. It is not the real schedule. No project tests or Kotlin compilation run |
| Step 8 plan | Documentation only. Reviewed the discovery gate and countdown rules against the scanner design. Checked document links and tables. No project tests or Kotlin compilation run for this plan. The library trial ran outside the project. All recording checks remain pending |
| Step 10 (10A to 10J) | Written with tests at the owner's request. **No tests or Kotlin compilation run.** Whitespace, JSON and document links checked. The learning of gears was tried in a model outside the project with simulated drives, 100 for each case. Manual gearboxes got the right numbers, and skipped gears, starts in second and gearboxes without fixed gears taught nothing. No APK built |
| Step 11 (11A to 11H) | Written with tests for decoders, values, exclusive use, scans, comparison, files and words. Static review only: the reply examples were worked out by hand, the scaling table of service 06 was compared by script with python-OBD 0.7.3, and the meanings of the fault codes were read beside the same source. **No tests or Kotlin compilation run.** No APK built. Nothing has run on a phone or in a car |
| Step 11I | JDK 17, Gradle 8.9 and SDK 35. Debug Kotlin compiled. 568 JVM tests passed (155 core, 316 engine, 31 vehicle files and 66 app), zero failed. One replay skipped because no real adapter report is available. Android debug lint passed with 10 warnings covering dependency versions, backup rules, wake lock timeout and storage space. No APK built. Phone and car checks pending, including scrolling with the fixed footer, trip charts and dashboard refresh. |
| Step 11J | JDK 21, Gradle 8.9 and SDK 35. Debug Kotlin compiled. 569 JVM tests passed (155 core, 317 engine, 31 vehicle files and 66 app), zero failed. One replay skipped because no real adapter report is available. Simulated only. Lint not run and no APK built. Phone and car checks pending |
| Step 12 | Static review only. Tests added for car records, tank boundaries, correction, stale inputs, gaps, paired speed, reminders, CSV source values, calibration thresholds and stored trip settings. No tests or Kotlin compilation run. No APK built. Check two saved cars, edits after restart, service reminders and trip coverage against recorded evidence on the phone. Check live freshness, export and estimate accuracy against complete tanks. |
| Simpler car checks (R19) | JDK 21, Gradle 8.9 and SDK 35. Step 12 was compiled and tested as merged first, and passed. After the change: debug Kotlin compiled and 571 JVM tests passed (153 core, 311 engine, 36 vehicle files and 71 app), zero failed. One replay skipped because no real adapter report is available. Simulated only. Phone tests, lint and an APK were not run or built. In the car, check how soon a trip resumes after Bluetooth was off, and that a car without a VIN returns by itself |
| Rest of the R19 cleanup | Removed the search for ECUs with new software, the adapter address stored with each fact, and the tests for both and for an adapter swapped at 63 moments. Car files that hold the address still open, which a new test checks. JDK 21, Gradle 8.9 and SDK 35. Debug Kotlin compiled and 568 JVM tests passed (152 core, 308 engine, 37 vehicle files and 71 app), zero failed. One replay skipped because no real adapter report is available. Simulated only. Phone tests, lint and an APK were not run or built |
| Simplified identity | Updated checks for request order, bounded retries, format 5, VIN priority, adapter fallback and a late VIN during recording. Debug app and all four modules’ JVM test sources compiled with Gradle 8.9, JDK 17 and SDK 35. Tests and hardware checks not run. No APK built. Verify serial stability and addressed reads on the parked car. |
| Identity follow-up | Added or updated checks for delayed VIN, notices, no file, marked retries, history continuity, shared adapters, early readings and trip ownership. Static review only. Compiled and tested later, with [build 5](#version-numbers). Vehicle checks were not run. |
| New Home screen | Compiled and tested with [build 5](#version-numbers). Added tests for the buttons that Home offers, the help offered during a trip and rounded trip lengths. **Not seen on a phone yet.** There, check every state of the card, large text, landscape, that the tiles stay in place, and Bluetooth turned off during a trip |
| Build 5 | JDK 21, Gradle 8.9 and SDK 35. Debug Kotlin compiled and 586 JVM tests passed (153 core, 319 engine, 39 vehicle files and 75 app), zero failed. One replay skipped because no real adapter report is available. Simulated only. Lint and phone tests were not run |
| New Garage, fuel and services | Compiled and tested with [build 6](#version-numbers). Added tests for the next service, the single reminder, older records, input checks, wording, currency and choosing a file without a connection. In a copy outside the project, the pages were drawn on the computer and one run went through adding, editing and removing entries, the fuel estimate, Car details and forgetting, without a connection. Renaming could not be run there. **Not seen on a phone yet.** There, check renaming, the keyboard over the forms, the date picker, large text, landscape, the currency sign, a car that is not recognised, and that services logged earlier are still there |
| Build 6 | JDK 21, Gradle 8.9 and SDK 35. Debug Kotlin compiled and 602 JVM tests passed (153 core, 320 engine, 44 vehicle files and 85 app), zero failed. One replay skipped because no real adapter report is available. Simulated only. Lint and phone tests were not run |
| Garage at 360 dp | Changed after the owner saw build 6 on the phone, where text wrapped. Added tests for the economy hint and the last seen line. In a copy outside the project, the pages were drawn on the computer at 360 dp and one run went through odometer, fill-ups, a service and the vehicle file without a connection. On the phone, check the car card in each state, large text and landscape |
| Build 7 | JDK 21, Gradle 8.9 and SDK 35. Debug Kotlin compiled and 611 JVM tests passed (153 core, 320 engine, 44 vehicle files and 94 app), zero failed. One replay skipped because no real adapter report is available. This is the first compile and test run of the Trips and Live data refresh. The database tests for the phone compile and were not run. Simulated only. Lint and phone tests were not run |
| Phone formats (R27) | Tests cover the 12 and 24-hour clock, date order, language, decimal marks and typed thousands separators. In a copy outside the project, Android's own patterns were checked on the computer for India, the United States and Germany with the switch both ways, and an open page followed it. Not run on a phone. There, switch between 12 and 24-hour time and another region, then return to an open Trips, Garage and Diagnostics page. Type 1,200 as an amount paid |
| Build 8 | JDK 21, Gradle 8.9 and SDK 35. Debug Kotlin compiled and 616 JVM tests passed (153 core, 320 engine, 44 vehicle files and 99 app), zero failed. One replay skipped because no real adapter report is available. Simulated only. Lint and phone tests were not run |
| Build 9 | JDK 21, Gradle 8.9 and SDK 35. The APK was built from a clean checkout of `rebuild`. **Tests were not run** after the Garage forms refresh. The last full run is build 8. Lint and phone tests were not run |
| Settings refresh | Compiled and tested in build 10. All of these pages were drawn on the computer at the width of a small phone, in a copy outside the project, with made-up devices. On the phone, check choosing an adapter from Home and from Settings, a long connection log, sharing it, each licence, large text and landscape |
| Build 10 | JDK 21, Gradle 8.9 and SDK 35. Debug Kotlin compiled and 608 JVM tests passed (153 core, 309 engine, 44 vehicle files and 102 app), zero failed. Eleven tests went with the adapter check. One replay skipped because no real log is available. The database tests for the phone compile and were not run. Simulated only. Lint and phone tests were not run |
| Build 11 | Debug Kotlin compiled. JVM tests: 153 passed (1 skipped) in obd-core, 309 passed in scanner-engine, 44 passed in vehicle-files, 104 passed in app. No emulator, physical phone or vehicle run. |
| Phone, real adapter and car | **Not done** |
| Build 12 | Debug Kotlin compiled. JVM tests: 153 passed (1 skipped) in obd-core, 310 passed in scanner-engine, 44 passed in vehicle-files, 105 passed in app. No emulator, physical phone or vehicle run. |
| Build 13 | Debug Kotlin and preview sources compiled. JVM tests: 153 passed (1 skipped) in obd-core, 310 passed in scanner-engine, 44 passed in vehicle-files, 106 passed in app. Includes missing and dated readings and connection states. No emulator or hardware run. |
| Build 14 | Debug Kotlin compiled. JVM tests: 153 passed (1 skipped) in obd-core, 311 passed in scanner-engine, 44 passed in vehicle-files, 107 passed in app. In a copy outside the project, the picker, Home, Garage and Car details were drawn on the computer with made-up devices, and an adapter with an unusual name was chosen. No phone, adapter or vehicle run. |
| Build 15 | Debug Kotlin and preview sources compiled. JVM tests: 153 passed (1 skipped) in obd-core, 311 passed in scanner-engine, 44 passed in vehicle-files, 108 passed in app. Includes inline units, locale grouping and gaps. No emulator, phone or vehicle run. |
| Build 17 | Debug Kotlin compiled. JVM tests: 153 passed (1 skipped) in obd-core, 311 passed in scanner-engine, 44 passed in vehicle-files, 110 passed in app. Includes fuel settings selection and export eligibility. No emulator, phone or vehicle run. |
| Build 18 | Debug Kotlin compiled. JVM tests: 153 passed (1 skipped) in obd-core, 311 passed in scanner-engine, 44 passed in vehicle-files, 110 passed in app. None covers the three layout fixes. In a copy outside the project, Trips, Trip review, Compare with and Compare trips were drawn on the computer with made-up trips, and Trips and Trip review also with large text. No emulator, phone or vehicle run. |
| UI 16 after build 18 | Debug Kotlin compiled. JVM tests: 153 passed (1 skipped) in obd-core, 311 passed in scanner-engine, 44 passed in vehicle-files, 114 passed in app. Includes private-note matching, duplicate names, unassigned cars, comparison exclusion and date searches. No APK, emulator, phone or vehicle run. |
| UI 18 | Kotlin debug compilation passed. JVM results include 153 passed (1 skipped) in obd-core, 311 passed in scanner-engine, 44 passed in vehicle-files, 116 passed in app. Checked reminder replacement, correction input and calibration limits. No APK, emulator, phone or vehicle run. |
| UI 19 | Debug Kotlin compiled. JVM results include 153 passed (1 skipped) in obd-core, 311 passed in scanner-engine, 44 passed in vehicle-files, 118 passed in app. Covers pending and partial replies, repeated fault codes, comparison and report privacy. No APK, emulator, phone or vehicle run. |
| UI 20 | Debug Kotlin compiled. JVM results include 153 passed (1 skipped) in obd-core, 311 passed in scanner-engine, 44 passed in vehicle-files, 123 passed in app. Checked preset keys, contrast, Dashboard isolation, failed and overlapping saves, and shared log redaction. No APK, emulator, phone or vehicle run. |
| UI 21 | Source review only. No compile, tests, APK, emulator or device checks. |
| UI 22 | Static call-site and whitespace review. Compilation and tests not run. No APK, emulator, phone or vehicle run. Check failed saves and retry, rotation, offline file rejection, all review tabs and picker cancellation on a phone. |
| UI 23 | Static reference and whitespace review only. Compilation and tests not run. No APK, emulator, phone or vehicle run. Check Back, rotation, decimal input, calibrated corrections and complete ZIP export on device. |
| UI 24 | Static call-site and whitespace checks only. Compilation and tests not run. No APK, emulator, phone or vehicle run. Verify split layouts at large font scales, group corners, drag and checkbox behavior, and decimal-comma values on a phone. |
| UI 25 | Static references and whitespace checked. Production Kotlin size compared against UI 20 and UI 24. Compilation and tests not run. No APK, emulator, phone, vehicle or performance measurements. Verify large histories, mixed cars and local day boundaries. |
| UI 26 | UI 22–26 debug Kotlin compilation and whitespace checks passed. JVM reports show 644 passed, one real adapter report test skipped, zero failures. Gradle reused up-to-date library results. No APK, emulator, phone or vehicle run. Check TalkBack actions, 320–840 dp, landscape, 1–2× text, keyboard, picker and touch targets on a phone. |
| UI 27 | Checked with UI 28. On a phone verify initial read failure and Reload, conflicting dates, and both note actions during recording and export. |
| UI 28 | Debug Kotlin compilation and whitespace checks passed. JVM reports show 646 passed, one real adapter report test skipped, zero failures. Gradle reused unchanged results. No APK, emulator, phone or vehicle run. Production Kotlin across modules grew by 22 lines and 1,175 bytes from UI 26. |
| #143 | Checked at `acb91ea` with the three rows below. All modules and the Android test sources compile. JVM reports show 782 passed, one real adapter report test skipped, zero failures. A temporary simulation, not in the repository, ran five 90-minute Eon trips with 0.1% loss. The old schedule fell from 15 to 7.0 values per second and stayed there. The new one kept 14.6 to 15.0, with median intervals of 0.20 s for RPM and 0.60 s for MAP and throttle. No APK, emulator, phone or vehicle run. On a drive, compare values per second and the RPM, MAP and throttle intervals across the whole trip. |
| Group composition | JVM tests passed with #143. In its simulation the intake air temperature came every 10 s instead of 30 s. Compare intervals and recorded coverage on fast and slow real adapters. |
| PID combinations | JVM tests passed with #143, for interleaved good groups, reversed order and retry timing. No test covers a skipped set after a reconnect. |
| Polling health | JVM counter tests passed with #143. The database tests compile but need a phone or emulator and were not run. On a phone verify the upgrade of earlier recordings, and the ZIP after a reconnect. |
| Contradicted findings | Checked at `4a014d5` with the row below. All modules and the Android test sources compile. JVM reports show 786 passed, one real adapter report test skipped, zero failures. No APK, emulator, phone or vehicle run. New tests in `FindingsTest`, `ReplyReaderTest` and `LlmPackageTest`: a contradicted finding leaves the known list, enters the export again and can be corrected by a reply, while a Known one stays as it is. |
| Results kept for a meaning | JVM tests passed with the row above. New test in `ScoreTest`: 38 unclear or unchanged results do not bring a contradicted finding back to Known. |
| Build 20 | Debug Kotlin and the Android test sources compiled. JVM tests: 157 passed (1 skipped) in obd-core, 413 passed in scanner-engine, 60 passed in vehicle-files, 156 passed in app. In a copy outside the project, the trip and Playground database tests also passed on the computer (18), with one more for the upgrade from schema 4. No phone, adapter or vehicle run. |
| Car button in the Playground | After build 20. Debug Kotlin compiles and all tests pass on 2 January 2027 (794 tests, one skipped for want of a real adapter report), and no new test, because only Compose screens changed. No APK, emulator, phone or vehicle run. On a phone check the button with two saved cars, with one saved car beside a connected one that is not saved yet, during a recording, and with large text. Check the Garage button too. |
| Connect on the live pages | After build 20. Two new tests in `RecordingControlsTest` cover which button is shown and when Connect works. Debug Kotlin compiles and all tests pass on 2 January 2027 (794 tests, one skipped for want of a real adapter report). No APK, emulator, phone or vehicle run. On a phone check Connect on the dashboard, Live data and Measurement with Bluetooth on and off, a failed try, the change to Record, a link lost during a trip, both orientations and large text. |
| Hatchback picture | After build 20. The Garage page was measured in an HTML copy with the app's fonts at 360 × 780 dp and needs 633 of 636 dp, where the old one needed 675. That is not a run of the app. Debug Kotlin compiles and all tests pass on 2 January 2027 (794 tests, one skipped for want of a real adapter report), and no new test, because only a picture and spacing changed. No APK, emulator or phone run. On a phone check that Garage does not scroll, then Car details, an unknown car, no car, landscape and large text. |
| Full-screen dashboard header | After build 20. New tests: `DashboardHeaderTest` for the status and the place beside or below the camera, and the clock in `TripPresentationTest`. Debug Kotlin compiles and all tests pass on 2 January 2027 (794 tests, one skipped for want of a real adapter report). No APK, emulator, phone or vehicle run. On a phone check that both bars hide and return after leaving, the header beside the camera in every state, 12 and 24 hours, both landscape directions, the options menu, editing, split screen, large text and a phone with the camera in a corner. |

### Reply regression checks (pending)

- Send a prompt containing only zero bytes and whitespace, then a valid reply. Only the second frame should answer the command.
- Start-up text in reply to anything but `ATI` signals a restart. So does an explicit `ERR94` or `LV RESET`.
- A banner alongside an error must yield no firmware identity. A clean `vLinker MC` should remain valid.
- Accept `Adapter 20180815`. Reject a separate line of vehicle data such as `41 00 BE 3E B8 13` or `4100BE3EB813`. Mixed text and digits on one line are accepted to preserve dated names.
- Check that `A6` and `12.4V` decode as protocol 6 and 12.4 volts. Both decoders must reject multiline replies.

### Command executor regression checks (pending)

The 32-frame queue and 16-stray limit are defensive defaults pending validation on the real adapter.

- Queue 33 complete frames before a command. Verify overflow closes the link and no command is sent.
- Feed 17 stray prompts across the initial drain and reply wait. Verify the link closes. Up to 16 are tolerated per command.
- Fail, time out or cancel a write. Verify only a completed write appears as sent. Other attempts get an unconfirmed note.

### Bluetooth regression checks (pending)

- Fail one Bluetooth state read, then request a successful refresh. Verify the same reader publishes the new state.
- Delay socket close and request another connection. Verify the next socket opens only after close returns. Cancel a waiting connection and verify a subsequent attempt can still open.
- Cancel during socket creation and connection. Verify cleanup releases ownership once, even after repeated close calls.

### Step 7 checks on the phone and in the car (pending)

Kotlin compilation passed. Set up and check only while parked.

- Without a car: refuse and grant the permission, turn Bluetooth off during a connection, rotate every screen, and use large text.
- Leave the app while connected and return. It should connect again. Turn Bluetooth off while connected, tap **Open Bluetooth**, turn it on and return. It should connect again too. After **Disconnect**, an unfinished initial connection or a fresh start it should stay disconnected.
- Choose an adapter, close the app and open it. The adapter should still be chosen.
- In the car: note the time to the first reading. Check that the popup names the right car, closes after 8 s and does not return at the next connection.
- Open **Garage**. Check which of `0902`, `0904`, `22F190` and `22F18C` are answered. Rename the car, close the app and reconnect. Check the same garage and trips return.
- Switch the ignition off and on, then unplug the adapter and plug it in again. Readings should return by themselves, and old values should be dimmed or gone.
- Rotate during the selection popup and check that it closes after eight visible seconds in total.
- Share the connection log and check for any VIN, serial fragments or Bluetooth address.

### Phone regression checks (pending)

- On Android 12 or later, deny Nearby devices and rotate. **Open app settings** should remain visible. Grant access and verify the prompt disappears.
- The adapter must still be in the list. Low Energy-only devices are now hidden.
- Share the connection log and confirm the receiving app can open the full text.

### Questions for the real adapter

The app must work with any ELM327 adapter, so no answer about one adapter decides the design. Each question has a choice that is safe for all of them. The results only find mistakes and help with speed. Record them here with the adapter and date.

Builds 1 to 9 had an adapter check that asked them one by one. Now they are answered from normal use. Simulated tests cannot prove that Bluetooth and real replies work.

| Question | Safe choice for every adapter | Result |
|---|---|---|
| Can it connect again without a reset? Does it keep its settings? | Assume that it keeps nothing. Send every setting again after each connection | Open |
| Does it accept settings before a car is found? | Try them first. Repeat any refused one after the car answers, then ask `0100` again | Open |
| Does it accept a protocol hint, and is that faster? | Try the hint. If it is refused, search as usual. Always ask which protocol was found | Open |
| Does it stay in step after an interrupted request? | Assume not. Never interrupt a request, and connect again after a lost prompt ([R07](#decisions)) | Open |
| Does it give the same identity every time? | Never rely on the text alone. See the [conditions](#conditions-for-later-steps) | Open |
| How long do the search and a normal reply take? | Start with generous limits and measure during each connection | Open |

**How to answer them**

1. Park. Plug in the adapter and switch on the ignition. The engine can stay off.
2. Close any other scanner app.
3. Connect in **ELM OBD 2**, wait for readings, then disconnect and connect again.
4. Open **Settings**, then **Connection log**, and share it. It holds the settings, the search, the replies and their times.

The interrupted request can no longer be tried, and the app does not need it. The shared log becomes test data for `AdapterReportTest`. A car reached by the app may put its VIN in the log, so the shared copy leaves it out.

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
| Valid VINs and calibration IDs | [`VehicleIdentity.kt`](../obd-core/src/main/kotlin/com/avirup/elmobd/core/VehicleIdentity.kt) |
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
| Replacing a file safely | [`SafeFile.kt`](../vehicle-files/src/main/kotlin/com/avirup/elmobd/vehicles/SafeFile.kt) |
| Damaged and newer car files | [`CarStore.kt`](../vehicle-files/src/main/kotlin/com/avirup/elmobd/vehicles/CarStore.kt) |
| Recognising a saved car, confirming and forgetting it, and choosing its file | [`CurrentCar.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/CurrentCar.kt) |
| Saved cars in memory, and when they are written | [`SavedCars.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/SavedCars.kt) |
| Known, unknown and provisional cars | [`IdentityResolver.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/IdentityResolver.kt) |
| The key of a value, the selected file and the driver's choices | [`Choices.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/Choices.kt) |
| Which values can be read, combining file and car | [`CapabilityResolver.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/CapabilityResolver.kt) |
| What is asked next, groups, misses and slow readings | [`LiveSchedule.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/LiveSchedule.kt) |
| How urgent each reading is | [`ReadingPriority.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/ReadingPriority.kt) |
| What is asked for the screen and for a trip | [`PollingDemand.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/PollingDemand.kt) |
| The last five minutes of every number | [`LiveHistory.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/LiveHistory.kt) |
| Which limits a gauge uses | [`CarGauges.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/CarGauges.kt) |
| The gear from the ECU or calculated | [`GearResolver.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/GearResolver.kt) |
| Recording status, countdown and compact controls | [`RecordingControls.kt`](../app/src/main/java/com/avirup/elmobd/ui/RecordingControls.kt) |
| Dashboard recording feedback | [`DashboardHeader.kt`](../app/src/main/java/com/avirup/elmobd/dashboard/DashboardHeader.kt) |
| Learning the gearing across drives | [`GearLearner.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/GearLearner.kt) |
| Showing live values, their age and clearing them | [`LiveMonitor.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/LiveMonitor.kt) |
| Trip state, automatic recovery and writing batches | [`TripSession.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/TripSession.kt) |
| Storage interface and trip outcomes | [`TripStore.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/TripStore.kt) |
| Finalise once, then read the summary separately | [`TripDatabase.kt`](../app/src/main/java/com/avirup/elmobd/recording/TripDatabase.kt) |
| What the app can ask for and show, and what is kept between connections | [`ScannerRepository.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/ScannerRepository.kt) |
| Exchange results, link losses and wire events | [`Exchange.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/Exchange.kt) |
| Delivering wire events without holding up a command | [`EventLog.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/EventLog.kt) |
| Retry limits and protocol handoff | [`Recovery.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/Recovery.kt) |
| Connection ownership, logging and socket release | [`ConnectionEngine.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/ConnectionEngine.kt) |
| What a screen can show about the connection | [`ScannerState.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/ScannerState.kt) |
| Fixed waits and connection limits | [`Timing.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/Timing.kt) |
| Bluetooth input, output and socket ownership across reconnects | [`BluetoothTransport.kt`](../app/src/main/java/com/avirup/elmobd/scanner/BluetoothTransport.kt) |
| The chosen adapter, and what leaving and returning does | [`PhoneConnection.kt`](../app/src/main/java/com/avirup/elmobd/scanner/PhoneConnection.kt) |
| The connection log, and leaving the VIN out when it is shared | [`ConnectionLog.kt`](../app/src/main/java/com/avirup/elmobd/scanner/ConnectionLog.kt) |
| Which screens exist and where Back leads | [`ScannerScreens.kt`](../app/src/main/java/com/avirup/elmobd/ui/ScannerScreens.kt) |
| Colours, fonts and shared parts of a screen | [`Theme.kt`](../app/src/main/java/com/avirup/elmobd/ui/Theme.kt) |
| The words and buttons of the connection card, protocol names and the car's name | [`ConnectionPresentation.kt`](../app/src/main/java/com/avirup/elmobd/ui/ConnectionPresentation.kt) |
| Home, its tiles and what its buttons do | [`HomeScreen.kt`](../app/src/main/java/com/avirup/elmobd/ui/HomeScreen.kt) |
| The card on Home, with the connection and the trip | [`HomeCard.kt`](../app/src/main/java/com/avirup/elmobd/ui/HomeCard.kt) |
| Choosing the adapter | [`AdapterPicker.kt`](../app/src/main/java/com/avirup/elmobd/ui/AdapterPicker.kt) |
| Dashboard styles, tiles and grid rules | [`DashGrid.kt`](../app/src/main/java/com/avirup/elmobd/dashboard/DashGrid.kt) |
| The six original layouts | [`Presets.kt`](../app/src/main/java/com/avirup/elmobd/dashboard/Presets.kt) |
| Short labels and general scales of tiles | [`TileValue.kt`](../app/src/main/java/com/avirup/elmobd/dashboard/TileValue.kt) |
| The saved dashboards, damaged and newer ones | [`DashboardFile.kt`](../app/src/main/java/com/avirup/elmobd/dashboard/DashboardFile.kt) |
| What a tile shows for each state | [`TileState.kt`](../app/src/main/java/com/avirup/elmobd/dashboard/TileState.kt) |
| Scales, marks and red zone | [`GaugeScale.kt`](../app/src/main/java/com/avirup/elmobd/dashboard/GaugeScale.kt) |
| Drawing a tile. The four faces are beside it | [`InstrumentFace.kt`](../app/src/main/java/com/avirup/elmobd/dashboard/InstrumentFace.kt) |
| The dashboard, what it asks, and when it may be edited | [`DashboardScreen.kt`](../app/src/main/java/com/avirup/elmobd/dashboard/DashboardScreen.kt) |
| Moving and resizing tiles, undo and reset | [`DashboardEditor.kt`](../app/src/main/java/com/avirup/elmobd/dashboard/DashboardEditor.kt) |
| Settings of a tile and choosing a reading | [`TileSettings.kt`](../app/src/main/java/com/avirup/elmobd/dashboard/TileSettings.kt) |
| The driver's limits for this car | [`LimitsDialog.kt`](../app/src/main/java/com/avirup/elmobd/dashboard/LimitsDialog.kt) |
| Saved reading order and drag handles | [`LiveOrder.kt`](../app/src/main/java/com/avirup/elmobd/ui/LiveOrder.kt) |
| The large graph of one value | [`GraphScreen.kt`](../app/src/main/java/com/avirup/elmobd/ui/GraphScreen.kt) |
| Keeping wishes while the phone turns, and the screen on | [`LiveWishes.kt`](../app/src/main/java/com/avirup/elmobd/ui/LiveWishes.kt) |
| Which live values are asked, and the main ECU question | [`LiveScreen.kt`](../app/src/main/java/com/avirup/elmobd/ui/LiveScreen.kt) |
| Decimals, and words for missing and old values | [`ReadingText.kt`](../app/src/main/java/com/avirup/elmobd/ui/ReadingText.kt) |
| The timed popup | [`SelectionNotice.kt`](../app/src/main/java/com/avirup/elmobd/ui/SelectionNotice.kt) |
| Garage, and which car it shows | [`GarageScreen.kt`](../app/src/main/java/com/avirup/elmobd/ui/GarageScreen.kt) |
| A car's details and choosing its vehicle file | [`CarDetails.kt`](../app/src/main/java/com/avirup/elmobd/ui/CarDetails.kt) |
| The car button of Garage and Playground, and confirming, renaming and forgetting a car | [`GarageCars.kt`](../app/src/main/java/com/avirup/elmobd/ui/GarageCars.kt) |
| Settings, log and licences | [`SettingsScreens.kt`](../app/src/main/java/com/avirup/elmobd/ui/SettingsScreens.kt) |
| What a diagnostic scan may ask, and the layout of each reply | [`DiagnosticCommands.kt`](../obd-core/src/main/kotlin/com/avirup/elmobd/core/DiagnosticCommands.kt) |
| Damaged lines, refusals and lists of codes over several messages | [`DiagnosticDecoder.kt`](../obd-core/src/main/kotlin/com/avirup/elmobd/core/DiagnosticDecoder.kt) |
| How a fault code is read, and which ones belong to a maker | [`FaultCode.kt`](../obd-core/src/main/kotlin/com/avirup/elmobd/core/FaultCode.kt) |
| The description of a standard fault code | [`fault-codes.json`](../obd-core/src/main/resources/fault-codes.json) |
| The warning light and names of the emission checks | [`Readiness.kt`](../obd-core/src/main/kotlin/com/avirup/elmobd/core/Readiness.kt) |
| Names, units and limits of test results | [`MonitorResult.kt`](../obd-core/src/main/kotlin/com/avirup/elmobd/core/MonitorResult.kt) |
| Order, repeats and early end of a scan | [`ScanReader.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/ScanReader.kt) |
| Starting and stopping a scan, and saving it | [`DiagnosticSession.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/DiagnosticSession.kt) |
| When a scan is complete, and its verdict | [`DiagnosticScan.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/DiagnosticScan.kt) |
| What counts as new or no longer reported | [`ScanComparison.kt`](../scanner-engine/src/main/kotlin/com/avirup/elmobd/engine/ScanComparison.kt) |
| The format of saved scans | [`ScanFiles.kt`](../app/src/main/java/com/avirup/elmobd/diagnostics/ScanFiles.kt) |
| Headlines and other words of a scan, and why one cannot start | [`ScanText.kt`](../app/src/main/java/com/avirup/elmobd/diagnostics/ScanText.kt) |
| The shared scan report | [`ScanReport.kt`](../app/src/main/java/com/avirup/elmobd/diagnostics/ScanReport.kt) |
| Trips and distance between two scans | [`Driven.kt`](../app/src/main/java/com/avirup/elmobd/diagnostics/Driven.kt) |
| The Diagnostics screen, its history and pages | [`DiagnosticsScreen.kt`](../app/src/main/java/com/avirup/elmobd/ui/DiagnosticsScreen.kt) |
| What each part of a scan shows | [`ScanContent.kt`](../app/src/main/java/com/avirup/elmobd/ui/ScanContent.kt) |
| Permissions and what Android starts | [`AndroidManifest.xml`](../app/src/main/AndroidManifest.xml) |
| Permission question, sharing and what leaving the app does | [`MainActivity.kt`](../app/src/main/java/com/avirup/elmobd/MainActivity.kt) |
| Preparing a separate cached copy on `Dispatchers.IO` for each share | [`SharedReport.kt`](../app/src/main/java/com/avirup/elmobd/SharedReport.kt) |
| Bluetooth state and paired adapters | [`BluetoothEnvironment.kt`](../app/src/main/java/com/avirup/elmobd/scanner/BluetoothEnvironment.kt) |
| The simulated adapter | [`SimulatedTransport.kt`](../scanner-engine/src/test/kotlin/com/avirup/elmobd/engine/SimulatedTransport.kt) |

## Decisions

Decisions 001 to 032 belong to the old app. These replace them for the rebuild.

| ID | Decision | Reason |
|---|---|---|
| R01 | Rebuild from requirements. No old code, data, database or file format is carried over, except the dashboard (R20) | Moving the old structure would keep its duplication |
| R02 | New application ID, name and version line | Both apps can be installed, and old recordings stay safe |
| R03 | Four modules: `obd-core`, `scanner-engine`, `vehicle-files`, `app` | `vehicle-files` and the engine must share one definition of a protocol |
| R04 | Freeze the old app at 30H4. Fix only crashes and data loss. 30I to 30K are not built | Work there would be thrown away |
| R05 | Keep automated tests in the repository. Replaces 015. No CI yet | The old parsers drifted apart unnoticed |
| R06 | One request queue. Discovery and live readings alternate until discovery ends. Tests can ask for exclusive use | Readings appear early, and neither side starves |
| R07 | A lost prompt always means a new connection, on every adapter. A request is never interrupted | A wrong pairing is worse than a slow recovery, and one adapter that recovers says nothing about the others |
| R08 | Each fact is not asked, not answered, known, unsupported or invalid. A known value records its ECU, time, and whether it came from the vehicle file, the local copy or this connection. For the same car, ECU and fact, a newer complete, valid reply replaces the previous value even if the two differ. No conflict is recorded. An unanswered request never erases a known value. See R15 | In the old app, one lost `0140` reply erased the car's identity |
| R09 | The main ECU is the one that also reports engine-only readings such as fuel trim, ignition timing or manifold pressure. On a tie, ask the driver once and remember it | A gearbox can also report RPM, speed, load and coolant. Never assume `7E8` or the first reply |
| R10 | Requests state the adapter settings they need. The configurator sends only the differences | No separate restore step can be forgotten |
| R11 | Disconnect when the app goes to the background without an active trip. Rotation, theme and language changes keep the connection | Same product behaviour as before, without losing the link when the screen is recreated |
| R12 | Read-only limits belong in `obd-core` | Every command is created there, including later ones from vehicle files |
| R13 | One JSON file for each car. A database comes only with recording. Every file and schema has a format number, and a newer app reads all older ones | Changed by the owner on 28 December 2026. The database is SQLite, used directly. Nothing old is imported |
| R14 | Declare the background service and notification permissions now. The service itself, and the notification question to the user, come with recording | Asked for by the owner. Background behaviour stays as in R11 until then |
| R15 | Each car's data starts as a local copy of its vehicle file, and discoveries are added to it. If the car disagrees with the file, the car's version overwrites that value in the local copy. The vehicle file itself never changes. See [vehicle data](#vehicle-data) | Asked for by the owner. The car is the best source about itself |
| R16 | Standard formulas live in their own data file, `standard-measurements.json`, apart from the code and from vehicle files. The app supplies it, and only an app update changes it | Asked for by the owner. A formula is the same for every car, so one correction fixes all of them |
| R17 | Values on the screen are asked first and most often. During a trip all other standard values are read too, more slowly, so recording never depends on an open screen | Asked for by the owner, as in the old app. A slow adapter should serve what the driver looks at |
| R18 | Zero RPM from the first ECU reporting RPM or loss of communication starts one five-minute countdown. Fresh positive RPM from that ECU cancels it. Otherwise the trip ends at expiry. During a loss, retry in the same vehicle scope every 15 s after the initial three tries. Outside a trip the limit of three stays | Asked for by the owner. A fuel stop or lost Bluetooth should not split a trip |
| R19 | **Design for everyday use.** Do not optimise for hypothetical edge cases. In planning and code review, do not require extra logic, prompts or tests for a vehicle or adapter changing unexpectedly during a session. | The driver connects to the ELM adapter plugged into the vehicle they are in. A temporary loss of communication is an ordinary interruption in that same vehicle. On 29 December 2026 the owner had the older checks for another car removed too |
| R20 | The dashboard is adapted from the old app: its three styles, layouts, grid rules, drawing and editing. Each piece is checked against the rules here before it is taken over. Polling, history, evidence and storage are new. This is an exception to R01 for the dashboard only | Asked for by the owner on 28 December 2026. The old dashboard more or less works |
| R21 | Polling follows one [priority list](#what-is-asked-first-on-the-dashboard) for all screens and adjusts to the adapter before each request. Engine and road speed come first, and every reading has a longest wait. Refines R17 | Asked for by the owner on 28 December 2026. A slow adapter should still give a quick rev counter |
| R22 | Gauge limits and gearing come from the vehicle file and adapt to the car. For the engine speed the file gives only the red line, and the scale ends 1,000 rpm above it. What the driver changes or the app learns is saved with the car. The gear comes from the ECU if it reports one, otherwise it is calculated. The driver never has to enter ratios | Asked for by the owner on 28 December 2026. Limits differ from engine to engine |
| R23 | Diagnostics are one screen with one scan button. The approved list gets services 03, 07 and 0A (codes), 02 (first freeze frame), 06 (test results) and items 06 and 0A of service 09 (check value and name). A scan has exclusive use of the queue, and a trip and a scan exclude each other. Services 04 and 08 stay impossible | Agreed with the owner on 29 December 2026. All of them only read. One screen shows what matters and hides the rest one tap away |
| R24 | VIN wins over engine serial. A unique key can start recording. Format 5 can select only fixed read-only identity retries from `obd-core` | Owner approved simpler recognition and file-guided retries |
| R25 | One service reminder for each car, whatever work was done. Replaces one for each kind of work | Agreed with the owner on 29 December 2026. One date and one distance are enough to act on |
| R26 | The currency follows the phone's country and is never stored or asked | Asked for by the owner on 29 December 2026 |
| R27 | Dates, times and numbers on every page and in the shared scan report follow the phone's language, region and 12 or 24-hour switch, always through `PhoneFormats` or the default locale. Typed numbers are read the same way, so "1,200" is 1200 where a comma separates thousands. A mark that cannot separate thousands, as in "21,4", is a decimal mark. CSV exports, saved files and the connection log keep one fixed format, because other programs read them | Asked for by the owner on 29 December 2026 |

### Vehicle data

| Data | Holds | Changed by |
|---|---|---|
| Standard measurements, one file | Position, size, scaling and unit of each standard reading | An app update |
| Vehicle file, one for each model | Protocol, ECUs, which standard readings the car has, and what is special to it | A new version of the file |
| Local copy, one for each car | The vehicle file's data, replaced and extended by what the car reports | The app |

- **What may overwrite.** A complete, valid reply replaces the corresponding value in the local copy, whether it came from the vehicle file or an earlier reply from the same ECU. A missing, damaged or timed out reply changes nothing (R08).
- **Only the right car.** VIN takes priority over a unique linked serial. Use a single confirmed adapter match only when neither identifier is available.
- **Source.** Each value records whether it came from the file or the car, with the ECU, time and adapter. A new version of the vehicle file therefore replaces only values that the car has not reported.
- **No file.** The local copy starts empty and is filled from the car.
- **Live values** come only from the car, never from a file or a copy.
- **Private details** such as the VIN and serial stay in the local copy, never in a vehicle file.
- **Commands.** No data file can add a kind of request. The approved list in `Commands.kt` still decides (R12).
- **Checked when read.** A file with an error is refused, and the error names the entry. The formula file is part of the app, so the tests catch its errors before a release.

### Still open

| Question | Needed by |
|---|---|
| What the bytes of PID `A4`, the gear in use, mean. The public table gives only a ratio and a note that a bit marks it as supported, not where the gear number is | Before a standard gear reading is added. Until then the gear comes from a vehicle file or is calculated |
| Whether older cars put a part number in their reply to `0900`. `ObdDecoder.vehicleInfoSupport` expects none, and no free source settles it. If they do, the reply counts as damaged and never gives a wrong list | Before `0900` is used on protocols 1 to 5 |
| A permanent signing key. The owner keeps the debug key for now and accepts losing data | Before anyone else uses the app, or its data becomes worth keeping. See below |
| What internet access is for, and how the offline rule changes. The owner plans to add it | Before the `INTERNET` permission is added |
| How data moves from phone to phone. The owner plans to add it | Before that transfer is built |

### What was removed with the adapter check

Removed in build 10. Use `git show 70e22a9:<path>` to see any of it.

- The check, its screen, its runner and their tests.
- The reads that only it sent: `AT@1`, `STI` and `ATIGN`. They are off the approved list too.
- Interrupting a request. No code can do it any more, which makes [R07](#decisions) a property of the app.
- `CommandExecutor.start()`. The reader now starts when the executor is made, so it cannot be forgotten or started twice.

Kept: sharing through `SharedReport.kt` and the `FileProvider`, because the connection log uses them, and the log replay in `AdapterReportTest`, because both logs have the same layout. A report saved by an earlier build stays in the app's private storage, unused, until the app is uninstalled.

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
| Diagnostics | Older cars send several lines of fault codes without numbers, and a damaged line can seem to come from the wrong ECU. So one damaged line makes the list of every ECU in that reply incomplete. An incomplete list is never shown as "no codes". Built in step 11, and still to be proven on such a car |

## Version numbers

The version has one source, [`gradle.properties`](../gradle.properties).

| Part | Example | Rule |
|---|---|---|
| `appVersion` | `2.0.0-alpha08` | The alpha number rises when a step is finished |
| `appBuild` | `1` | Rises by one for every APK handed over. Android uses it to order updates |
| Commit | `1a2b3c4` | Added by the build and shown in the app. `-dirty` means uncommitted changes |

The APK is named after both, for example `elmobd-2.0.0-alpha01-b1-debug.apk`.

**Signing:** builds use the debug key of the computer that made them. An APK from another computer, including a new cloud session, cannot update an installed one. Uninstall the old build first. From step 7 on, this loses the saved cars, their names and choices, and from step 8 on the trips too. The owner accepts this for now. A permanent key must stay out of Git, because the repository is public.

| Build | Version | Contents |
|---|---|---|
| 1 | `2.0.0-alpha01` | Adapter check |
| 2 | `2.0.0-alpha01` | Steps 1 to 8, with trip recording. For the first phone checks |
| 3 | `2.0.0-alpha08` | Automatic trip recovery and step 10, live dashboards |
| 4 | `2.0.0-alpha08` | Trip history (step 9), diagnostics (step 11), garage and fuel (step 12), simpler car checks, and recognition by VIN or engine ECU serial. Built from a side branch |
| 5 | `2.0.0-alpha08` | New Home screen, simplified vehicle recognition, and recording while the car is still being identified |
| 6 | `2.0.0-alpha08` | New Garage, Fuel and Services screens. Saved cars can be edited without a connection |
| 7 | `2.0.0-alpha08` | Clearer Garage card for a 360 dp phone, refreshed Trips and trip review, reorderable Live data with trends |
| 8 | `2.0.0-alpha08` | Dates, times and numbers follow the phone's settings, also when typed |
| 9 | `2.0.0-alpha08` | Simpler fill-up and service forms, one Edit car page and a silver car drawing |
| 10 | `2.0.0-alpha08` | Settings, connection log, licences and adapter choice in the card style. Adapter check removed |
| 11 | `2.0.0-alpha08` | Mint preset, shared page title, actions, flat cards and destination tiles. Instrument screens retain their original theme. |
| 12 | `2.0.0-alpha08` | Adaptive six-tile Home, adapter name, recording controls, automatic silent ECU retry and likely OBD devices in the picker. |
| 13 | `2.0.0-alpha08` | Garage and Car details share a vehicle card with a status dot. Garage shows Last seen and uses the same tiles as Home. Car details shows Last updated. |
| 14 | `2.0.0-alpha08` | Every paired device can be chosen as the adapter, and one steady message while waiting for a silent car |
| 15 | `2.0.0-alpha08` | Live data and Measurement use inline units, compact rows, title-bar recording and a single trend view. |
| 17 | `2.0.0-alpha08` | Trip review, shared Trips and Compare with cards and a single export sheet. Numbered for UI step 17 following build 15. |
| 18 | `2.0.0-alpha08` | Compare trips shows the date and time of both trips again. Long car names and trip times no longer break awkwardly. |
| 19 | `2.0.0-alpha08` | UI steps 16 and 18 to 28 (trips, garage, forms, diagnostics, themes and settings), 52 more standard readings and the Playground of step 13. Tests were not run again for this build. |
| 20 | `2.0.0-alpha08` | Steadier CAN polling after lost replies, polling counters in the trip ZIP, and contradicted Playground findings open again. Trips move to schema 5, which build 19 and older cannot open. |

## Lessons from the old app

Found by running its own classes on simulated replies.

| Fault | Prevented by |
|---|---|
| Several parsers gave different answers to the same reply | Rule 2 |
| One lost `0140` reply erased the car's identity, so a trip could not resume | R08 |
| A second ECU answering `0100` removed identity and saved settings | R08, R09 |
| 18 requests ran before the first live reading, with `ATI` and `0100` each sent twice | R06, step 4 |
| Some logic depended on message text such as "timed out" | Rule 7 |
