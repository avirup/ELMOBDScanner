# Status, bugs and refactors

This document says where the project stands, what is wrong, and what I suggest cleaning up. The original audit covered Alpha 30C. Implementation status includes 30H2.

See also the [project overview](PROJECT_OVERVIEW.md) and [technical decisions](TECHNICAL_DECISIONS.md).

## Status

| Item | State |
|---|---|
| Latest code | Alpha 30H2 on `work`. The app still reports `0.1.0-alpha29`, code 29 |
| Next action | Complete [T06 device checks](archive/alpha-30/STORAGE_INVENTORY.md) before enabling discovery writes, and [T01, T04 and T09](archive/alpha-30/ACCEPTANCE_CRITERIA.md#30g-verification) for the new Diagnostics screens. Import a [vehicle file](archive/alpha-30/ACCEPTANCE_CRITERIA.md#30h1-verification) once on the phone. Run the [30H2 checks](archive/alpha-30/ACCEPTANCE_CRITERIA.md#30h2-verification) on the parked Eon and compare them with the earlier Eon tests. Verify reconnection on a real drive. Then start [30H3](archive/alpha-30/IMPLEMENTATION_PLAN.md#30h3--remove-vehicle-knowledge-and-start-clean) |
| Normal build | Compiles |
| Diagnostics-disabled build | Compiles |
| Android lint | Fails with 10 errors and 21 warnings ([B11](#smaller-bugs)) |
| Automated tests | None, by [decision 015](TECHNICAL_DECISIONS.md#decisions-made-on-24-december-2026) |
| Phone, adapter and car checks | Open for everything since Alpha 27 |

The lint figures above come from the earlier JDK 21 review. [30H1b verification](archive/alpha-30/ACCEPTANCE_CRITERIA.md#30h1b-verification) used JDK 17 for both builds and simulated scanner checks.

## Bugs

**How sure each one is**

- **Reproduced**: I ran the app's own classes on a computer with simulated replies and saw the problem.
- **Read**: the code shows it, but I have not made it happen.

None has been checked on a phone or car. "Fix with" is the batch that reaches the area, following your decision to keep the current order. Where I would act sooner, the text says so.

| ID | Problem | Impact | Sure | Fix with | Size |
|---|---|---|---|---|---|
| B1 | One failed group slows polling permanently | High | Storage fixed | Alpha 33 for the schedule | Small |
| B2 | A diagnostic drive can slow later trips | High | Fixed in code | Verify on device | Small |
| B4 | Fault codes are decoded on CAN cars only | High for older cars | Fixed in code | Verify on device | Medium |
| B5 | Approved readings never reach the dashboard | Medium | Read | Alpha 31 | Medium |
| B6 | The vehicle profile has a car-specific default | Low | Read | 30H3 | Small |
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

### B4. Fault codes are decoded on CAN cars only

30F decodes three-slot KWP, ISO 9141 and J1850 replies, including optional checksum bytes and headerless fallback. Test real adapters and compare stored, pending and permanent codes with a known scanner.

- **Done when:** sample replies from each protocol give the right codes, and an unreadable reply still says so.

### B5. Approved readings never reach the dashboard

You can approve a reading in Research review, but in practice:

- `CapturePipeline.kt:154` works out the fallback values and then discards them.
- Ordinary trips do not request Hyundai blocks or load your approved definitions.
- The functions that would display them in `LiveWindow.kt` are never called.

[Decision 017](TECHNICAL_DECISIONS.md#decisions-made-on-24-december-2026) says approval should work, so this is a missing feature rather than wrong wording.

- **30G:** the approval dialog now says the reading stays in Diagnostics for now.
- **Suggestion:** build the single route described in the [suggested architecture](TECHNICAL_DECISIONS.md#suggested-architecture).
- **Done when:** an approved reading appears with a label when the standard one is missing, and disappears when the standard one returns or conflicts.

### B6. The vehicle profile has a car-specific default

**Corrected on 24 December 2026.** A fresh install already starts with an empty profile. The development car's details appear only on a phone that has Eon recordings and has never saved its profile. One Eon-only recording option also falls back to them.

- **Fix:** 30H3 removes these defaults with the other Eon code. Save the vehicle profile once before that update, or its name and registration will be blank afterwards.
- **Done when:** the source has no vehicle details, and a saved profile is unchanged by the update.
- See [decision 018](TECHNICAL_DECISIONS.md#decisions-made-on-24-december-2026).

### B7. A recording that ends at once may crash the app

Android requires a foreground service to show its notification soon after it starts. If capture fails first, for example because storage is unavailable, `RecordingService` stops without doing so (`RecordingService.kt:57`). Android can then close the app.

- **Suggestion:** always show the notification first, then stop.
- **Done when:** a forced failure at start shows a message and the app stays open.

### Smaller bugs

| ID | Problem | Sure | Fix with |
|---|---|---|---|
| B8 | If two ECUs answer, grouping and identity are switched off, and a reading both send shows as "Ambiguous" | 30E separates support by responder and keeps automatic pairing off | Alpha 32 for ECU selection |
| B9 | The Vehicle screen always says "D-Lite+ · October 2012" (`Vehicle.kt:94`) and 814 cc, whichever car is connected | Read | 30H3 |
| B10 | The Diagnostics-disabled build cannot reconnect during a trip because it has no saved identity (`DiscoveryController.scan()`) | Read | 30H4, check in 30K |
| B11 | Lint fails on 10 `produceState` calls. The ones I read are correct, so these look like false alarms from the lint rule | Reproduced | 30K |
| B13 | Vehicle details, fuel log and service records cannot be exported or backed up | Read | Not planned. I suggest Alpha 32 |
| B15 | Request history has no size limit. A simulated 30,000 rows took about 5 MB | Reproduced | 30I |

### Already fixed

| Problem | Fixed in |
|---|---|
| B3 · Valid padded CAN replies lost identity and grouping during discovery | 30E · shared single-frame decoding. [T07 checks](archive/alpha-30/ACCEPTANCE_CRITERIA.md#30e-verification) passed on JVM |
| Starting an unavailable test did nothing and gave no reason | 30B |
| Diagnostic drives used the ordinary GPS and motion settings | 30C |
| Diagnostic drives used the ordinary polling loop | 30C, apart from B2 |
| When two ECUs answered a fault scan, readiness and the warning light were discarded as a conflict | 30G. Each ECU's reply is kept if every reading names its source. Comparisons and timing tests still need one ECU |
| Every partial scan or parked test reported "CSV recovery failed", because the repair accepted only trips. An incomplete last row was left in place | 30G. The repair covers every recording type |
| An optimizer run that found nothing better reported "Optimization complete · null" | 30G |
| B14 · VIN, freeze frame and monitor replies from older protocols showed as unavailable | 30H2, for protocols 3 to 5. Checked with simulated replies. J1850 cars (1 and 2) remain |
| B12 · Settings showed the old label "Phase 3C" | 30G |

I also fed 200,000 malformed replies to the main decoders. None caused a crash.

## Refactors

These are suggestions. Do each one inside the batch that already changes that code, and keep moves separate from behaviour changes.

| ID | Refactor | Why | Do with | Size |
|---|---|---|---|---|
| R2 | Mark stored request results by source | Removes B2 | 30D | Small |
| R3 | Move shared decoding out of `PollingLab.kt` and `Diagnostics.kt` | Shared code now lives in `ResponseDecoding.kt` | Done in 30F | Small |
| R4 | Replace text-based navigation in `DiagnosticWorkspace.kt` and remove duplicate benchmark and experiment routes | Each task now has one page, and Back returns to the screen that opened it | Done in 30G | Medium |
| R5 | Split `CapturePipeline.request()` into decode, record and publish | One long function handles every mode, so a change for one test can affect a normal trip | Alpha 31 | Medium |
| R6 | Remove unused code such as `finishDiagnostics` in `LiveWindow` | It suggests features that do not exist. Keep the fallback functions if Alpha 31 will use them | Alpha 31 | Small |
| R7 | Move the Eon constants, engine size and names into the vehicle definition | Needed for other cars. Extended by decision 022 to every vehicle detail | 30H | Large |
| R8 | Extract discovery, preview, capture and Bluetooth connection management from `AdapterLink.kt`. See the [plan](archive/alpha-30/IMPLEMENTATION_PLAN.md#30h1b--finish-the-adapterlink-refactor) | Screens and the service keep one entry point while each controller owns its state | Done in 30H1b | Large |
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

1. Save your vehicle profile once on the phone.
2. Verify T06 and B1/B2 on a device.
3. Do checks 1 to 4 on the phone. They have not been done, and 30G has since rebuilt the Diagnostics screens. If a check fails, compare with the 30F build to see which batch caused it.
4. Walk through the [30G checks](archive/alpha-30/ACCEPTANCE_CRITERIA.md#30g-verification) with one real before, drive and after session.
5. Check T07 on a second adapter and a different car, ideally a petrol Nexon so its [vehicle file](archive/alpha-30/VEHICLE_FILES.md#the-nexon-petrol-file) can be filled in, and T08 on the car. Record the Eon results you want to compare with. Compare connection, preview and recording with 30H1. Verify that a reconnect resumes the same trip before starting 30H3.

**After each batch:** update this file with what was fixed, what was actually checked, what remains open and the next action. Move fixed bugs to "Already fixed" with the batch name.
