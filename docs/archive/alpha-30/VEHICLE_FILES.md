# Vehicle files · format 2

> **Detailed reference, still in use.** The [current documents](../../archive/README.md) win if they disagree with this one.

**State:** planned for [30H](IMPLEMENTATION_PLAN.md#30h--vehicle-files-and-experiment-engine), not built. Decisions [022 to 024](../../TECHNICAL_DECISIONS.md#decisions-made-on-24-december-2026) set the goal. The request limits below are a proposal and need the owner's agreement before 30H1 starts.

## Goal

The app contains no knowledge of any particular car. Everything specific to a make, model or ECU comes from a vehicle file that the driver imports. The Eon becomes the first such file. It is kept in this repository and is not packed in the app.

| Stays in the app | Moves to a vehicle file |
|---|---|
| Standard OBD readings, fault codes, readiness, freeze frames and monitors | Manufacturer blocks, their lengths and their fields |
| CAN and older protocol framing | Module addresses other than the ECU found by discovery |
| How to run a test, and every safety limit | Which requests a test contains and which standard readings to compare them with |
| Standard names for identification numbers `F180` to `F19F` | Calibration to match |
| Fuel arithmetic | Suggested engine size, cylinders and fuel values |

Without a matching file, every car is treated alike. The app sends standard requests only.

## Why the present format is not enough

| Need | Format 1 today | The Eon tables in the code |
|---|---|---|
| Fields | 96 at most | About 200 |
| Modules | One engine ECU | Seven request addresses |
| Read services | `21` and `22`, for decoding only | `17`, `18`, `19`, `1A`, `21` and `22` |
| Sending requests | Never | Required |
| Values that mean "no data" | One fill byte for a whole reply | Also single values inside a field |
| Tests | None | Thirteen named surveys |

Format 1 files are not accepted after 30H3. There is no converter in the app.

## Structure

```json
{
  "format": 2,
  "id": "example.car",
  "version": 1,
  "name": "Example car, 1.0 petrol",
  "source": "Where the information came from",
  "licence": "CC BY-SA 4.0",
  "match": { "protocol": "6", "ecu": "7E9", "calibration": "EXAMPLE-001" },
  "vehicle": { "engineCc": 998, "cylinders": 3, "airFuelRatio": 14.7, "fuelKgPerLitre": 0.745 },
  "modules": [
    { "id": "engine", "name": "Engine", "send": "7E1", "reply": "7E9" }
  ],
  "requests": [
    { "id": "main", "module": "engine", "read": "2101", "name": "Main engine block",
      "length": 38, "blank": [0, 255], "compareWith": ["010C", "010B"] }
  ],
  "fields": [
    { "id": "rpm", "version": 1, "request": "main", "label": "Engine speed",
      "bit": 56, "width": 16, "order": "LE", "signed": false,
      "factor": 1, "divisor": 4, "offset": 0, "unit": "rpm", "min": 0, "max": 8500,
      "missing": [65535], "confidence": "B", "equivalent": "010C",
      "validation": "Compare with 010C at idle and raised speed." }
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
| `match` | Protocol, reply address and calibration must all equal what the car reports. A model name never matches |
| `vehicle` | Suggestions only. The driver confirms them in the vehicle profile |
| `modules` | At most 8. Physical addresses only, never the broadcast address. `flowControl` is a yes or no option |
| `requests` | At most 128. `length` may be left out for an unmapped block, which is then stored as raw bytes. `private` keeps the reply off the screen and out of filtered exports |
| `fields` | At most 256. Same bit, scaling and lookup rules as format 1, plus `missing` values. `equivalent` names the standard reading it could stand in for |
| `tests` | At most 16. Modes are `once`, `compare`, `markers` and `drive`. `repeat` is 1 to 3 |
| Whole file | 256 KiB, no scripts, formulas, adapter commands or links |

An imported field never starts as trusted. A file may claim class B, but the reading stays experimental on this phone until the evidence checks pass and the driver approves it. This now also applies to the Eon readings that the code marks as verified today.

## What a file may ask the app to send

This replaces the rule that an imported file can never add a request.

1. **Read services only.** The app has a fixed list: `21`, `22`, `1A`, `17`, `18`, and the reading subfunctions of `19` already in use. These are the services the app sends to the Eon now. Anything else makes the whole file invalid. Clearing codes, writing, security access, session changes, resets and actuator control cannot be expressed.
2. **Exact match, checked twice.** Once when choosing a test, and again with fresh replies just before the first manufacturer request.
3. **Only in a test the driver starts.** Importing or enabling a file sends nothing. Ordinary trips, Home and Dashboard never use these requests. Alpha 31 needs its own decision before an approved fallback can be requested during a trip.
4. **The app owns the limits.** A file cannot set priority, timing, retries or duration. Discovery keeps its limit of 60 seconds or 30 requests. Other parked tests stop after 10 minutes. On a drive, manufacturer requests get at most one slot in three after the first pass.
5. **Shown before use.** Import lists every module and request. The confirmation before a test lists what will be sent and what will be skipped.
6. **Parked tests stay parked.** Speed is checked from the matched ECU throughout, as now.

A file from someone else is still a risk, because a read can upset a poorly designed ECU. The import screen says so and names the source. There is no signature check in this phase.

## Importing and updating

1. Choose a file. The app checks all of it before saving anything, and names the first problem it finds.
2. Review the car, source, licence, modules, requests, fields and changes from the installed version.
3. Install. The previous version is kept and can be restored.
4. A field whose meaning changed needs a higher field version and a new approval. The same file imported twice changes nothing. Different content under the same version is refused.

One file is active for each car. Two files that match the same car need the driver to choose.

## The Eon file

Create `docs/vehicles/hyundai-eon-gsha-ci48fs04500.json` in 30H1 from the tables in the code.

- Include requests with a recorded reply on the Eon. Take the evidence from [Eon blocks and polling](../EON_BLOCKS_AND_POLLING.md) and [Eon findings](../EON_FINDINGS.md). List anything left out in the file's `notes`.
- Keep the OBDb attribution and CC BY-SA 4.0 licence with the file.
- Leave out the registration number, VIN and vehicle identifier.
- Before removing the tables, decode the same sample replies with the code and with the file. Values, units and rejected replies must agree. Explain every difference.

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

2. A simulated Eon with no file sends the same requests as any unknown car.
3. A made-up car with another ECU address, calibration and block length runs every test mode from its file, using the same app.
4. The Eon with its file matches the results recorded before the change, apart from the removals above.
5. Files with a write service, broadcast address, oversized list, wrong length or adapter command are refused with nothing saved.
