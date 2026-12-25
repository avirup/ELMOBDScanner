# ELMOBDScanner: idea and capabilities

This document says what the app is for, what it can do today and what is planned. It describes the source through Alpha 30H4 (25 December 2026).

- [Technical decisions and architecture](TECHNICAL_DECISIONS.md) explains how it is built and why.
- [Status, bugs and refactors](BUGS_AND_REFACTORS.md) says what is wrong and what comes next.

## The idea

ELMOBDScanner turns a spare Android phone and a cheap Bluetooth ELM327 adapter into a car dashboard, a trip recorder and a diagnostic scanner. It works offline, without an account or subscription.

The project started with a ₹299 DETACHI adapter and a 2012 Hyundai Eon D-Lite+ (814 cc petrol, five-speed). The car had low mileage per litre, weak acceleration, stalling, vibration with the AC on and a suspected charging problem. The first goal was a measured baseline before refurbishment. The wider goal is a scanner that adapts to an unfamiliar car and a weak adapter, and tells you honestly what it does not know.

**Who it is for.** You first, and other drivers later. The Eon is the first test vehicle, not the definition of the product. Distribution and pricing are undecided.

### What it should achieve

| Goal | Meaning |
|---|---|
| Everyday instrument | Speed, RPM, temperatures, voltage and fuel readings on a phone used as a dashboard |
| Trip recorder | Timestamped data that survives lost connections and app restarts |
| Diagnostic scanner | Fault codes, readiness, freeze frames and a comparison before and after a drive |
| Data source | CSV files that open in Python, MATLAB or a spreadsheet |
| Fuel analysis | Consumption measured where the car reports it, and labelled estimates where it does not |
| Vehicle research | Controlled experiments that work out what undocumented manufacturer data means |

### Principles

1. **Offline.** Nothing is uploaded. Vehicle and location data stay on the phone until you export them.
2. **Read-only.** The app does not clear codes, write to an ECU, unlock security or drive actuators.
3. **Honest readings.** Missing, stale and zero are three different things. A dash means the app does not know.
4. **Evidence before meaning.** A reply from the car proves that bytes arrived, not what they mean.
5. **Originals are kept.** Analysis never rewrites a recorded trip.

## What it can do today

"Built" means the code exists and compiles. The code since Alpha 27 has not been tried in the car with a recorded result, so treat this table as features present rather than features proven on the road.

| Area | Built | Limits |
|---|---|---|
| **Connection** | Pairs with Bluetooth Classic adapters, identifies the adapter, finds the protocol and lists what the ECU says it supports | No BLE or Wi-Fi adapters. Live readings wait until discovery finishes |
| **Polling** | Requests up to three readings at once on CAN cars and adapts to what is on screen and how fast replies arrive. A parked optimizer can find better settings | A group that fails three times in a row is split until the next connection ([B1](BUGS_AND_REFACTORS.md#b1-one-failed-group-slows-polling-permanently)) |
| **Dashboard** | Modern Digital, Motorsport and OEM Classic styles, each with separate portrait and landscape layouts. Widgets can be added, moved and resized | Editing is blocked while moving or recording |
| **Live data** | Values, 60-second graphs, raw replies, pins and ordering | Being replaced by one simpler list in a later release |
| **Trips** | Records with the screen off. Optional GPS and motion sensors, automatic start and stop, reconnection for up to 60 seconds and recovery after a crash | Reconnection needs a car that reports its VIN |
| **History** | Trips listed by car, search, notes, graphs, comparison of two trips, storage management, CSV and ZIP export with filters | Vehicle, fuel and service records have no export |
| **Fault scan** | Stored, pending and permanent codes, readiness, freeze frames, monitor results and ECU identity | Results are listed for each ECU, and a missing reply is never shown as a clean result. Older protocols need hardware checks |
| **Guided diagnosis** | Six steps from identifying the car to a report. The report lists new and disappeared codes, readiness changes, voltage and trip totals. Unfinished sessions are offered again on the Diagnostics screen | Needs a consistent vehicle identity to resume later |
| **ECU research** | Browse the ECU blocks listed in a vehicle file. Read them once, compare them with standard readings, mark switches, or record a drive | Needs a vehicle file that fits. Only the Eon file lists blocks so far, and the tests have not been tried on a car |
| **Vehicle files** | The app recognises cars from files that come with it, and can import more. Replay recordings against a file, review the evidence and share a filtered research ZIP | Approval is off until tolerances are agreed, and an approved reading would not reach the dashboard yet ([B5](BUGS_AND_REFACTORS.md#b5-approved-readings-never-reach-the-dashboard)) |
| **Vehicle and fuel** | Choose your car from one list on Home. Each car keeps its own number, odometer, fuel log with full-tank mileage, service reminders, gear ratios and trips. The app warns if a different car is connected | Dashboard layouts are shared. Two cars of the same model without a VIN cannot be told apart |
| **Fuel estimates** | One experimental air-based model for any car with speed, manifold pressure and intake temperature. Off until you enter the engine details | No tank calibration has been completed, so the figures are not measurements |

### A normal drive

1. Pair the adapter in Android settings, plug it in and switch on the ignition.
2. Choose your car from the name at the top of Home. This is needed once. Then tap **Connect** and wait for discovery.
3. Open **Dashboard** or **Live data** and tap **Record**, or allow automatic start.
4. Stop and save before unplugging the adapter. Open the trip in **Recordings**.

Do all setup while parked. Diagnostics takes over the scanner completely, so a dashboard or normal trip cannot run beside a test.

### What each kind of reading is allowed to do

| Class | Meaning | Where it appears |
|---|---|---|
| A | Standard or adapter reading | Dashboard and Live data |
| B | Verified manufacturer reading | Fallback when a standard reading is missing (see B5) |
| C | Validated calculation, such as manifold vacuum | Dashboard and Live data |
| D | Experimental interpretation | Diagnostics. Your approval can make it a labelled fallback ([decision 017](TECHNICAL_DECISIONS.md#decisions-made-on-24-december-2026)) |
| E | Undecoded bytes | Advanced diagnostics |
| X | Unusable mapping | Survey output only |

## What has been measured on the Eon

These results describe one car, one adapter and the test conditions of December 2026. They are not promises for any other combination.

| Finding | Result |
|---|---|
| Link | CAN, 11-bit, 500 kbit/s. Engine ECU replies as `7E8`, calibration `GSHA-CI48FS04500` |
| Standard readings | 23 advertised, all answered |
| Not available | Air flow, direct fuel rate, long-term fuel trim and tank level |
| RPM + speed + MAP in one request | 80 of 80 complete while parked, 14.8 readings per second, 4.9 Hz each |
| One reading per request | 5.9 readings per second |
| Six readings in one request | Failed both times and stalled the adapter. Not used on this pairing |
| Full research drive | 6.5 standard readings per second. RPM averaged 1.3 Hz, longest gap 3.7 s |
| Hyundai blocks | 2,646 of 2,650 non-blank requests answered |

**Hyundai data with strong evidence** matches standard RPM, MAP, coolant, intake temperature, throttle and moving speed. A gear signal is a strong candidate.

**Still unproven:** injector pulse width, fuel cut, AC and fan flags, high beam and clutch state. The byte-level evidence is in [Eon blocks and polling](archive/EON_BLOCKS_AND_POLLING.md).

## Where it is going

The order below is your decision of 24 December 2026. You later changed Alpha 30H so that no vehicle-specific code remains.

| Stage | What you get | State |
|---|---|---|
| Alpha 27 to 29 | Storage, scanner access and recording separated into clear parts | Built, road checks open |
| Alpha 30A to 30C | Diagnostics separated from everyday driving | Built, device checks open |
| **Alpha 30D** | **Local research database** | Implemented, T06 device checks open |
| Alpha 30E | Vehicle matching and reviewed request shortlist | Implemented, T07 device checks open |
| Alpha 30F | Diagnostic response history and ranked parked comparisons | Implemented, T08 device checks open |
| Alpha 30G | Diagnostics grouped into five destinations, with a guided report | Implemented, T01, T04 and T09 device checks open |
| Alpha 30H | Everything specific to one car moves out of the app into [vehicle files](archive/alpha-30/VEHICLE_FILES.md), with one test runner for all cars. Many files come with the app. You [choose your vehicle on Home](archive/alpha-30/VEHICLE_SELECTION.md), add your own details to it, and are warned if a different one is connected. Recordings from before 30H3 cannot be opened | 30H1 added the file format, import page, Eon file and Nexon draft. 30H1b separated the scanner controllers. 30H2 added the test runner and block browser. 30H3 removed all vehicle details from the code and started new storage. 30H4 added the vehicle list on Home, several cars and the mismatch warning. Device checks open |
| Alpha 30I to 30K | Investigations, vehicle file updates, then stabilisation | Planned |
| Alpha 31 | One rule for which readings may be shown, including approved readings from vehicle files | Planned |
| Alpha 32 | Faster discovery with readings appearing as they are found, and reconnection for cars without a VIN | Planned |
| Alpha 33 | One polling schedule shared by preview and recording | Planned |
| Alpha 34 | Simpler Home, Dashboard and Live data | Planned |
| Beta | Long drives, failure tests, more cars and adapters | Needs field evidence |

**Later:** an [online library](archive/alpha-30/VEHICLE_CATALOGUE.md) of vehicle files.

**Not planned now:** community submissions, AI, automatic formula discovery, accounts, payments, BLE or Wi-Fi adapters, clearing codes, and ABS or airbag diagnostics.
