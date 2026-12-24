# Status, bugs and refactors

This document says where the project stands, what is wrong, and what I suggest cleaning up. The original audit covered Alpha 30C. Storage status reflects 30D.

See also the [project overview](PROJECT_OVERVIEW.md) and [technical decisions](TECHNICAL_DECISIONS.md).

## Status

| Item | State |
|---|---|
| Latest code | Alpha 30D on `work`. The app still reports `0.1.0-alpha29`, code 29 |
| Next action | Complete [T06 device checks](archive/alpha-30/STORAGE_INVENTORY.md) before enabling discovery writes. 30E covers vehicle matching |
| Normal build | Compiles |
| Diagnostics-disabled build | Compiles |
| Android lint | Fails with 10 errors and 22 warnings ([B11](#smaller-bugs)) |
| Automated tests | None, by [decision 015](TECHNICAL_DECISIONS.md#decisions-made-on-24-december-2026) |
| Phone, adapter and car checks | Open for everything since Alpha 27 |

I built and linted a scratch copy with JDK 21. The project documents JDK 17, which batch 30C used for its own builds.

## Bugs

**How sure each one is**

- **Reproduced**: I ran the app's own classes on a computer with simulated replies and saw the problem.
- **Read**: the code shows it, but I have not made it happen.

None has been checked on a phone or car. "Fix with" is the batch that reaches the area, following your decision to keep the current order. Where I would act sooner, the text says so.

| ID | Problem | Impact | Sure | Fix with | Size |
|---|---|---|---|---|---|
| B1 | One failed group slows polling permanently | High | Storage fixed | Alpha 33 for the schedule | Small |
| B2 | A diagnostic drive can slow later trips | High | Fixed in code | Verify on device | Small |
| B3 | Some valid CAN replies are rejected during discovery | High for other cars | Reproduced | 30E | Small |
| B4 | Fault codes are decoded on CAN cars only | High for older cars | Reproduced | 30F | Medium |
| B5 | Approved readings never reach the dashboard | Medium | Read | Alpha 31 | Medium |
| B6 | The vehicle profile has a car-specific default | Medium | Read | Next code change | Small |
| B7 | A recording that ends at once may crash the app | Medium | Read | 30K at the latest | Small |

### B1. One failed group slows polling permanently

Before 30D, when one combined request such as `010C0D0B` fails once, the app never used that group again with that car and adapter, including on later trips.

| Simulated 200 ms triple and 170 ms single | RPM updates | All readings |
|---|---|---|
| No failures | 3.65 per second | 13.1 per second |
| After one lost reply | 2.05 per second | 8.3 per second |
| Next two trips, no failures | 2.05 per second | 8.3 per second |

- **30D:** Rejection lasts for the connection. It leaves the stored plan intact and Restore defaults clears it. The first failure still triggers immediate fallback.
- **Original cause:** `TuneSession.failed()` rejects on the first failure (`Adaptive.kt:101`). The result is saved, and `PollMemory.restore()` rejects the group again on the next connection.
- **Old workaround:** a successful **Optimize polling** run clears groups in its plan. **Restore default polling** does not clear them, although its name suggests it should.
- **Suggestion:** reject after three failures in a row. Never carry a rejection from a single failure into the next connection. Make **Restore default polling** clear rejections too.
- **Done when:** one lost reply leaves later trips at full speed, and a group that always fails still falls back.

### B2. A diagnostic drive can slow later trips

30C gave diagnostic drives their own schedule, but their request results went into the same saved record (`CapturePipeline.kt:116`). If a group's last result in a completed diagnostic drive was a failure, B1 then applies it to ordinary trips.

- **30D:** Only completed ordinary trips update polling summaries and live exclusions. Legacy summaries remain visible separately. Verified optimizer plans retain their own save path.
- **Done when:** a failed group in a diagnostic drive does not change the next ordinary trip.

### B3. Some valid CAN replies are rejected during discovery

Some CAN replies carry filler bytes after the data. Discovery accepts only exact lengths (`frame()` in `Discovery.kt:18`), so it treats those replies as unreadable and turns headers off. Basic readings can still work one at a time, but grouping, vehicle identity and automatic reconnection are lost.

Another decoder in the app, `labMessage()` in `PollingLab.kt:27`, already accepts these replies. The Eon and DETACHI pairing is not affected. How common this is among real adapters is my expectation, not something I measured.

- **Suggestion:** use one frame decoder everywhere.
- **Done when:** the same reply with and without filler gives the same result.

### B4. Fault codes are decoded on CAN cars only

On older KWP, ISO 9141 and J1850 cars the fault scan shows **Unavailable or incomplete** even when the car reports codes. It never shows a false "no faults", which is the safe way to fail.

- **Suggestion:** add decoding for these reply formats. Until then, say "This car's fault code format is not supported yet".
- **Done when:** sample replies from each protocol give the right codes, and an unreadable reply still says so.

### B5. Approved readings never reach the dashboard

Research review says approval "authorizes a fallback". In practice:

- `CapturePipeline.kt:154` works out the fallback values and then discards them.
- Ordinary trips do not request Hyundai blocks or load your approved definitions.
- The functions that would display them in `LiveWindow.kt` are never called.

[Decision 017](TECHNICAL_DECISIONS.md#decisions-made-on-24-december-2026) says approval should work, so this is a missing feature rather than wrong wording.

- **Suggestion:** build the single route described in the [suggested architecture](TECHNICAL_DECISIONS.md#suggested-architecture). Until Alpha 31, change the dialog to say the reading stays in Diagnostics for now.
- **Done when:** an approved reading appears with a label when the standard one is missing, and disappears when the standard one returns or conflicts.

### B6. The vehicle profile has a car-specific default

A new install can start with details of the development car instead of an empty profile.

- **Suggestion:** make every default in the vehicle profile empty, and keep whatever is already saved on the phone. Do this in the very next code change. It is a two-line fix and needs no batch.
- **Done when:** a fresh install shows an empty profile, and an upgraded phone keeps its own.
- See [decision 018](TECHNICAL_DECISIONS.md#decisions-made-on-24-december-2026).

### B7. A recording that ends at once may crash the app

Android requires a foreground service to show its notification soon after it starts. If capture fails first, for example because storage is unavailable, `RecordingService` stops without doing so (`RecordingService.kt:57`). Android can then close the app.

- **Suggestion:** always show the notification first, then stop.
- **Done when:** a forced failure at start shows a message and the app stays open.

### Smaller bugs

| ID | Problem | Sure | Fix with |
|---|---|---|---|
| B8 | If two ECUs answer, grouping and identity are switched off, and a reading both send shows as "Ambiguous" | Reproduced | 30E, Alpha 32 |
| B9 | The Vehicle screen always says "D-Lite+ · October 2012" (`Vehicle.kt:94`) and 814 cc, whichever car is connected | Read | Alpha 32, or with B6 |
| B10 | The Diagnostics-disabled build cannot reconnect during a trip because it has no saved identity (`AdapterLink.kt:395`) | Read | Alpha 32, check in 30K |
| B11 | Lint fails on 10 `produceState` calls. The ones I read are correct, so these look like false alarms from the lint rule | Reproduced | 30K |
| B12 | The Home screen shows the old label "Phase 3C" (`Launcher.kt:294`) | Read | 30G, or with B6 |
| B13 | Vehicle details, fuel log and service records cannot be exported or backed up | Read | Not planned. I suggest Alpha 32 |

### Already fixed

| Problem | Fixed in |
|---|---|
| Starting an unavailable test did nothing and gave no reason | 30B |
| Diagnostic drives used the ordinary GPS and motion settings | 30C |
| Diagnostic drives used the ordinary polling loop | 30C, apart from B2 |

I also fed 200,000 malformed replies to the main decoders. None caused a crash.

## Refactors

These are suggestions. Do each one inside the batch that already changes that code, and keep moves separate from behaviour changes.

| ID | Refactor | Why | Do with | Size |
|---|---|---|---|---|
| R1 | One frame decoder for discovery, polling and research | Removes B3 and stops the decoders drifting apart | 30E | Small |
| R2 | Mark stored request results by source | Removes B2 | 30D | Small |
| R3 | Move shared decoding out of `PollingLab.kt` and `Diagnostics.kt` | Everyday polling depends on files named for tests | 30F | Small |
| R4 | Replace text-based navigation in `DiagnosticWorkspace.kt` (566 lines) and remove duplicate benchmark and experiment routes | Back leads to fixed places, and one task has several entrances | 30G, already planned | Medium |
| R5 | Split `CapturePipeline.request()` into decode, record and publish | One long function handles every mode, so a change for one test can affect a normal trip | Alpha 31 | Medium |
| R6 | Remove unused code such as `finishDiagnostics` in `LiveWindow` | It suggests features that do not exist. Keep the fallback functions if Alpha 31 will use them | Alpha 31 | Small |
| R7 | Move the Eon constants, engine size and names into the vehicle definition | Needed for other cars | Alpha 32 | Medium |
| R8 | Take discovery and preview out of `AdapterLink.kt` (843 lines) | It is the file most changes collide in | Alpha 32 and 33 | Large |
| R9 | Give the core its own package with no Android imports | Makes the rules in the architecture enforceable | As files move | Medium |
| R10 | Break up the 300 lines longer than 120 characters when touching them | Easier to review | As files change | Small |

## Checks that need the phone, adapter or car

These remain open. The steps are in the [acceptance matrix](archive/alpha-30/ACCEPTANCE_CRITERIA.md) and [Revision 5 checks](archive/CONNECTION_AND_LIVE_DATA_REQUIREMENTS.md#7-acceptance-checks). Do them parked unless a step needs driving, and never operate the phone while driving.

| Priority | Check | What proves it |
|---|---|---|
| 1 | Record a normal trip with the screen off | Continuous timestamps, one trip, no duplicates |
| 2 | Unplug the adapter, then turn Bluetooth off and on during a recording | A marked gap, then the same trip resumes or a partial trip is saved |
| 3 | Start a diagnostic drive with different dashboard and sensor settings | The file contains only the requests that test chose |
| 4 | Stop from the screen and from the notification, quickly and twice | One saved file, and preview returns |
| 5 | Move the car, or lose the speed reading, during a parked test | The test stops and says why |
| 6 | Force-close the app while recording a disposable trip | The trip is recovered when the app reopens |
| 7 | Another adapter, and another car | Readings appear, with no Eon data or settings reused |
| 8 | Compare estimated fuel with full-tank fills | At least two tanks before trusting a correction |

## Suggested next steps

These follow the order you chose.

1. Fix B6 on its own, before anyone else installs the app.
2. Verify T06 and B1/B2 on a device.
3. Do checks 1 to 4 on the phone before 30G rebuilds the Diagnostics screens. Problems found later will be harder to trace.
4. Fix B3 with the vehicle matching work in 30E.

**After each batch:** update this file with what was fixed, what was actually checked, what remains open and the next action. Move fixed bugs to "Already fixed" with the batch name.
