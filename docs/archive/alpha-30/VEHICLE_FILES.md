# Vehicle files · format 2

> **Detailed reference, still in use.** The [current documents](../../archive/README.md) win if they disagree with this one.

**State:** the format, checks, matching, import and first two files were built in [30H1](IMPLEMENTATION_PLAN.md#30h1--vehicle-file-format). [30H2](IMPLEMENTATION_PLAN.md#30h2--one-test-runner) reads the listed blocks in tests the driver starts. [30H3](IMPLEMENTATION_PLAN.md#30h3--remove-vehicle-knowledge-and-start-clean) removed all vehicle details from the app's code. Decisions [022 to 031](../../TECHNICAL_DECISIONS.md#decisions-made-on-24-december-2026) set the goal. The owner approved the matching levels and request limits below on 24 December 2026.

## Goal

The app's code contains no knowledge of any particular car. Everything specific to a make, model or ECU comes from a vehicle file. Many files [come with the app](VEHICLE_SELECTION.md#files-that-come-with-the-app), and the driver can import others. The Eon is the first.

| Stays in the app | Moves to a vehicle file |
|---|---|
| Standard OBD readings, fault codes, readiness, freeze frames and monitors | Manufacturer blocks, their lengths and their fields |
| CAN and older protocol framing | Module addresses other than the ECU found by discovery |
| How to run a test, and every safety limit | Which requests a test contains and which standard readings to compare them with |
| Standard names for identification numbers `F180` to `F19F` | Calibration to match |
| Fuel arithmetic | Suggested engine size, cylinders and fuel values |

Without a matching file, every car is treated alike. The app sends standard requests only.

## From pairing to extra readings

| Step | What happens | Vehicle file |
|---|---|---|
| 1. Pair | The app asks every car the same generic questions: protocol, ECUs that answer, supported readings, and the VIN and calibration if the car reports them | Not needed |
| 2. Use | Dashboard, trips, fault codes and the other standard features work | Not needed |
| 3. Add a file | The driver [chooses a vehicle](VEHICLE_SELECTION.md) from the files that came with the app, or imports one, to get more ECU blocks. The app compares it with what step 1 found | Optional |
| 4. Test | The driver starts a test that uses the file | Required |

A missing, removed or refused file never affects steps 1 and 2. If a file is imported before the first pairing, it waits until the car has been read.

## Why the present format is not enough

| Need | Format 1 today | Needed |
|---|---|---|
| Fields | 96 at most | The Eon alone has about 200 |
| Modules | One engine ECU on CAN | Several modules, on CAN or an older protocol |
| Read services | `21` and `22`, for decoding only | `17`, `18`, `19`, `1A`, `21` and `22` |
| Sending requests | Never | Required |
| Cars covered by a file | One calibration | Many calibrations of the same car, and cars that report none |
| Meaning of a reading | Private to the file | A shared name, so a dashboard works on every car |
| Reply layouts | One fixed layout | Variants, repeated records, text and "no data" values |
| Tests | None | Defined in the file |

Format 1 files are not accepted since 30H3. There is no converter in the app.

## One format for every vehicle

A new car should need a new file and no new app code. These are the differences between cars that the format has to describe:

| Cars differ in | How a file describes it |
|---|---|
| Protocol: CAN with 11 or 29 bits, KWP, ISO 9141, J1850 | `protocol` in each match. Address rules depend on it |
| Module addresses. The reply address does not always follow a pattern | `send` and `reply` are both written out, with an optional `extended` address byte |
| Which modules are fitted | Mark a module `optional`. No reply is then normal, not an error |
| Block layouts that change with equipment or software | `when` makes a field apply only if another part of the reply has a given value |
| Many equal items, such as battery cells or cylinders | `repeat` gives a count and a step |
| Codes, switches, text and numbers | `type` is number, status, flags or text |
| Petrol, diesel, gas, hybrid or electric | `vehicle.energy`, with only the values that apply. An electric car has no engine size |
| Names used by each maker | `meaning` links a field to the app's own name, such as `engine.oilTemperature` |

**Shared names.** The app keeps one list of reading names, each with a fixed unit. A field with a `meaning` must use that unit. Fields without one still work in Diagnostics, but a dashboard cannot rely on them. New names are added to the app's list as more kinds of car need them.

**Future versions.** `format` changes only when old apps would misread a file. Smaller additions are listed in `needs`. An app that does not know an entry in `needs` refuses the file and says an app update is required. It never guesses.

### Cars it cannot cover

A file cannot help if the car has no usable OBD connection, needs a session change or security unlock before it answers, hides its data behind a locked gateway, or uses a bus the adapter cannot reach. Some cheap adapters also lack extended addressing. The app says which of these applies where it can tell.

## Structure

```json
{
  "format": 2,
  "needs": [],
  "id": "example.city-car",
  "version": 1,
  "name": "Example City 1.0 petrol",
  "source": "Where the information came from",
  "licence": "CC BY-SA 4.0",
  "tested": "no",
  "covers": [
    { "make": "Example", "model": "City", "years": [2012, 2018], "markets": ["IN"], "engine": "1.0 petrol" }
  ],
  "match": [
    { "protocol": "6", "ecu": "7E9", "calibrations": ["EXAMPLE-001", "EXAMPLE-002"] },
    { "protocol": "6", "ecu": "7E9", "confirm": true, "check": "main" }
  ],
  "vehicle": { "energy": "petrol", "engineCc": 998, "cylinders": 3, "airFuelRatio": 14.7, "fuelKgPerLitre": 0.745 },
  "modules": [
    { "id": "engine", "name": "Engine", "send": "7E1", "reply": "7E9" },
    { "id": "climate", "name": "Climate", "send": "7B3", "reply": "7BB", "optional": true, "flowControl": true }
  ],
  "requests": [
    { "id": "main", "module": "engine", "read": "2101", "name": "Main engine block",
      "length": 38, "blank": [0, 255], "compareWith": ["010C", "010B"] },
    { "id": "cells", "module": "engine", "read": "220105", "name": "Cell voltages", "length": 24 }
  ],
  "fields": [
    { "id": "rpm", "version": 1, "request": "main", "label": "Engine speed", "type": "number",
      "bit": 56, "width": 16, "order": "LE", "signed": false,
      "factor": 1, "divisor": 4, "offset": 0, "unit": "rpm", "min": 0, "max": 8500,
      "missing": [65535], "confidence": "B", "meaning": "engine.rpm",
      "validation": "Compare with 010C at idle and raised speed." },
    { "id": "fan", "version": 1, "request": "main", "label": "Cooling fan", "type": "status",
      "bit": 32, "width": 8, "states": { "0": "Off", "32": "On" },
      "when": { "bit": 0, "width": 8, "equals": 1 }, "confidence": "D",
      "validation": "Watch the fan while parked." },
    { "id": "cell", "version": 1, "request": "cells", "label": "Cell", "type": "number",
      "bit": 0, "width": 16, "order": "BE", "signed": false,
      "factor": 1, "divisor": 1000, "offset": 0, "unit": "V", "min": 0, "max": 5,
      "repeat": { "count": 12, "stepBits": 16 }, "confidence": "D",
      "validation": "Compare the total with pack voltage." }
  ],
  "tests": [
    { "id": "compare", "title": "Main block comparison", "mode": "compare",
      "requests": ["main"], "repeat": 3 }
  ],
  "notes": [ { "title": "Still unknown", "text": "Injector pulse width." } ]
}
```

| Part | Rules |
|---|---|
| `covers` | For searching and display only. It never allows a request |
| `tested` | `no` or `yes`. Yes means every request answered as described on at least one real car |
| `match` | At most 64 entries. An empty list marks a [draft](#the-nexon-petrol-file). See [Matching a car](#matching-a-car) |
| `vehicle` | Suggestions only. The driver confirms them in the [local profile](VEHICLE_SELECTION.md#vehicle-file-and-local-profile). A file never holds a vehicle number or other personal details |
| `modules` | At most 16. Physical addresses only, never a broadcast address |
| `requests` | At most 256. `length` may be left out for an unmapped block, which is then stored as raw bytes. `private` keeps the reply off the screen and out of filtered exports |
| `fields` | At most 1,000, counting each repeated item. A status value that is not listed in `states` is shown as unknown with its number, never as Off. Values up to 32 bits, or text up to 64 bytes. Fixed scaling only |
| `tests` | At most 32. Modes are `once`, `compare`, `markers` and `drive`. `repeat` is 1 to 3 |
| Whole file | 512 KiB, no scripts, formulas, adapter commands or links |

Details settled while building it:

- **Unknown properties are refused**, with the place named. This catches spelling mistakes and stops an older app from ignoring something it does not understand.
- **`flags`** fields list their bits in `flags`, for example `{ "0": "AC request" }`. Bit 0 is the lowest. `states` is for `status` fields.
- **`when`** may give the same `meaning` to several fields, one for each layout. Without `when`, a `meaning` appears once.
- **Addresses.** 11-bit CAN modules must use `700` to `7FF`, except `7DF`. 29-bit modules must use `18DAxxF1` and `18DAF1xx`. This keeps a file away from normal traffic between modules. Cars with other diagnostic addresses are not covered yet.
- **One kind of bus for each file.** 11-bit CAN, 29-bit CAN and older protocols cannot be mixed.
- **`compareWith`** accepts standard readings only. **`check`** needs a request with a length, answered by the matched ECU, that is not private.
- **Private reads** may appear only in a `once` test.

**Checking a file on a computer.** The build uses the same checks.

```bash
bash gradlew :vehicle-files:run --args="check vehicles/hyundai/eon-0.8-petrol.json"
```

Each file is complete on its own and never refers to another file. If several cars share blocks, the shared part is copied in when the files are prepared, not on the phone.

An imported field never starts as trusted. A file may claim class B, but the reading stays experimental on this phone until the evidence checks pass and the driver approves it. This also applies to the Eon readings that the code marks as verified today.

## Matching a car

| Level | What must be true | What it allows |
|---|---|---|
| **Exact** | Protocol, reply address and calibration all equal an entry | Every test in the file |
| **Confirmed** | Protocol and address match, but the calibration is missing or not listed. The file permits this with `confirm`, and the driver picks the car by name | First, one parked check of the request named in `check`. If its address and length are right, parked tests are allowed. Drives are allowed after each block used has passed a parked test |
| **Name only** | The make and model look right | A suggestion to review. Nothing is sent |

A confirmation belongs to one car and adapter. The app asks again if the adapter, ECU address, supported readings or calibration changes. This follows decision 020. Every car still gets standard readings without a file.

A confirmed match replaces the present exact-calibration rule ([decision 028](../../TECHNICAL_DECISIONS.md#decisions-made-on-24-december-2026)). Without it, a file would cover only cars whose exact software version somebody has already recorded.

## What a file may ask the app to send

This replaces the rule that an imported file can never add a request.

1. **Read services only.** The app has a fixed list: `21`, `22`, `1A`, `17`, `18`, and the reading subfunctions of `19` already in use. These are the services the app sends to the Eon now. Anything else makes the whole file invalid. Clearing codes, writing, security access, session changes, resets and actuator control cannot be expressed.
2. **Matched twice.** Once when choosing a test, and again with fresh replies just before the first manufacturer request.
3. **Only in a test the driver starts.** Importing or enabling a file sends nothing to the car. Ordinary trips, Home and Dashboard never use these requests. Alpha 31 needs its own decision before an approved fallback can be requested during a trip.
4. **The app owns the limits.** A file cannot set priority, timing, retries or duration. Discovery keeps its limit of 60 seconds or 30 requests. Other parked tests stop after 10 minutes. On a drive, manufacturer requests get at most one slot in three after the first pass.
5. **Shown before use.** Import lists every module and request. The confirmation before a test lists what will be sent and what will be skipped.
6. **Parked tests stay parked.** Speed is checked from the matched ECU throughout, as now.

A file from someone else is still a risk, because a read can upset a poorly designed ECU. The import screen says so and names the source.

## Importing and updating

Files that come with the app were checked when it was built, so they skip steps 1 to 3. Their requests are still shown before a test.

1. Choose a file on the phone. The app checks all of it before saving anything, and names the first problem it finds.
2. Review the car, source, licence, modules, requests, fields and changes from the installed version.
3. Install. The previous version is kept and can be restored.
4. A field whose meaning changed needs a higher field version and a new approval. The same file imported twice changes nothing. Different content under the same version is refused.

One file is active for each car. If two files match, the better level wins. If they are equal, the driver chooses.

## First two files

Written in 30H1 ([decision 029](../../TECHNICAL_DECISIONS.md#decisions-made-on-24-december-2026)). Both are in the [`vehicles`](../../../vehicles) folder with one folder for each make. The same layout can serve an [online catalogue](VEHICLE_CATALOGUE.md) later.

| | Hyundai Eon | Tata Nexon petrol |
|---|---|---|
| File | `vehicles/hyundai/eon-0.8-petrol.json` | `vehicles/tata/nexon-1.2-petrol.json` |
| Starting point | Recordings from the owner's car | Nothing recorded yet |
| Match | Known protocol, address and calibration | Unknown until a Nexon is paired |
| Manufacturer requests | Ten engine blocks that answered | None until a reliable source is found |
| State after 30H1 | Complete, ready to test | Draft |

### The Eon file

Take everything from the code tables and the recorded evidence in [Eon blocks and polling](../EON_BLOCKS_AND_POLLING.md) and [Eon findings](../EON_FINDINGS.md).

| Part | Contents |
|---|---|
| Match | CAN 11-bit, reply `7E8`, calibration `GSHA-CI48FS04500`. A second entry allows the confirmed path for another 0.8 petrol Eon, with `2101` at 38 bytes as its first check |
| Vehicle values | Petrol, 814 cc, three cylinders, and the fuel values the app uses now |
| Useful blocks | `2101`, `2102`, `2103`, `2104`, `2110`, `2111`, `2112` |
| Read once | `2114`, which never changed, plus `2105` and `2113`, which were always blank |
| Other reads | The ten `1A` identification reads that answered, marked private, and the older fault count `1800FF00` |
| Fields with strong evidence | Engine speed, manifold pressure, coolant, intake air, throttle and road speed. These get a shared name |
| Experimental fields | Supply voltage, idle target, AC, fan, gear candidate, closed throttle, high beam and three raw injection counts. Also three sensor voltages, the upstream oxygen sensor and purge, which the code tables have and nothing has disproved. These get no shared name |
| Tests | Block comparison, labelled switch test, full drive capture and identification |

- **Leave out** the cluster, body, climate, steering and brake modules, all service `22` reads and the other blocks. None gave a usable reply on this car. Name them in the file's `notes`.
- **Leave out** fields already judged wrong: two voltage fields, oil temperature, the downstream oxygen sensor, and every field of `2105`, `2113` and `2114`. Raw bytes are still recorded.
- Keep the existing OBDb attribution and CC BY-SA 4.0 licence, because the present tables are adapted from it. Add no new outside data.
- Leave out the registration number, VIN and vehicle identifier.
- Before removing the tables, decode the same sample replies with the code and with the file. Values, units and rejected replies must agree. Explain every difference.

### The Nexon petrol file

The Nexon proves that a second real car works without new app code. Even without this file, the app pairs with it and shows standard readings.

1. **Pair a Nexon** with the generic questions. Keep the protocol, reply address, calibration and supported readings.
2. **Write the draft** with the car's description and suggested engine values. Published sources give a three-cylinder 1.2 turbo petrol of 1,198 or 1,199 cc. Confirm the size from the registration certificate.
3. **Fill in the match** from step 1. Do not copy it from the Eon or another Tata.
4. **Add a manufacturer request** only when a source names it for this engine and its terms allow use, such as workshop documents. A short search in December 2026 found none. Never guess or scan addresses.
5. **Test each request** while parked, then compare its fields with standard readings. Every field starts as experimental.

- **Covers** the turbo petrol from 2017. Diesel, CNG and electric Nexons need their own files.
- Model years and gearboxes may use different software. Add their calibrations as they are seen. Make a separate file if the block layouts differ.
- The air-based fuel estimate has only been tried on the Eon, which has no turbo. Treat it as unproven on the Nexon.

**Draft files.** A file with an empty `match` list is a draft. The app can show its description and suggest engine values, but it never matches a car and cannot start a test.

## What goes away

| Feature | Afterwards |
|---|---|
| Extended survey of 258 unlisted identifiers | Removed. A file lists known requests, and guessing addresses is against the matching rules |
| Injector fuel estimate | Removed. Its pulse width is unproven, and imported fields may not feed fuel figures. Raw replies are still recorded |
| Air-based fuel estimate | Works on any car with speed, manifold pressure and intake temperature, after the driver enters the engine details |
| AC and fan detection from block `2104` | Becomes two experimental status fields in the Eon file. Their time totals are removed |
| Eon support-map note after discovery | Removed |
| Named surveys | Manufacturer surveys become tests in the Eon file. The standard readings, emissions and standard identification surveys stay in the app for any car, and ask only for what that car says it supports |

## Where each piece of code goes

| Files | Outcome |
|---|---|
| `HyundaiFields`, `ModuleFields`, `Legacy` | Data moves to the Eon file. Delete the files. Keep the shared older-record decoder |
| `Hyundai`, `EonComparison`, `FullCapture`, the block part of `Research` | Replaced by one test runner. Delete |
| `Definitions` | Keep the standard package and derived readings. Remove the Eon package and its calibration |
| `VehicleMatching`, `VehicleKnowledge`, `KnowledgePanel` | Match and import format 2. Remove the fixed Eon target |
| `PollingLab` | Keep the standard timing tests. Block timing uses requests from the matched file. Remove the extended survey |
| `Parked`, `DiagnosticDrive`, `ResponseDecoding`, `ResponseOutcomes`, `RideReplay`, `ReviewStore`, `ResearchStore`, `ResearchArchive` | Use the matched ECU and file instead of `7E8`, the Eon calibration and fixed block sizes |
| `FuelModels`, `FuelUi`, `TripDiagnostics`, `Vehicle` | Use the engine details in the vehicle profile |
| `DriveMonitor`, `RecordedSeries`, `Discovery` | Remove the Eon patterns |
| Diagnostics screens, `History`, `RecordingFiles`, `RecordingWriter`, `MainActivity`, `Launcher`, `Design` | Neutral names, file prefixes and text |

## Done when

1. This search finds only general CAN addressing code, with each remaining line explained in the batch record:

   ```bash
   grep -rniE '\beon|hyundai|D-Lite|GSHA|\b814\b|7E8|7E0|"21[0-9A-F]{2}"|"22[0-9A-F]{4}"' app/src/main
   ```

2. A simulated Eon with its file turned off sends the same requests as any unknown car.
3. Four made-up cars run from their files alone, using the same app: another CAN address and block length, a 29-bit CAN car with an irregular reply address, an older-protocol car, and an electric car with repeated cells and no engine details.
4. A car without a calibration follows the confirmed path, and a wrong block length in its first check stops it.
5. The Eon with its file matches the results recorded before the change, apart from the removals above.
6. Files with a write service, broadcast address, oversized list, unknown `needs` entry or adapter command are refused with nothing saved.
