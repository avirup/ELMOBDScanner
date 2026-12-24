# Acceptance matrix

**30A completed the [T01 design walkthrough](DIAGNOSTICS_UI.md#t01-walkthrough)** by inspecting Alpha 29 source at 00af46c. The standalone snapshot path preserves guided progress and history uses local files. All Alpha 30 runtime checks remain pending, including T01 in 30G and 30K. Record build, revision, environment, steps, observed result, evidence and unresolved limitations for each trial. Hardware behaviour requires a device trial. Use the smallest relevant subset for each batch.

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

For code changes run `bash gradlew :app:assembleDebug`. For the alternate build use `bash gradlew :app:assembleDebug -Pdiagnostics=false`. Keep output identities clear and restore the default build before distributing an APK. No new test infrastructure is required for this plan.
