# Known gaps and verification queue

> **Archived.** Kept for history. Start with the [current documents](README.md).

Updated through 30C at 1755b6c. Priorities indicate sequencing. Each row distinguishes a code observation from a pending trial.

| Priority | Observation | Next check or change |
|---|---|---|
| High | 30C separated sensor options and drive scheduling. [Simulated checks](alpha-30/ACCEPTANCE_CRITERIA.md#30c-verification) passed. | Compare real wire traces and sidecars with different dashboards and ordinary settings. Check GPS denial, motion rate, stop, restore and disconnect on the Realme. |
| High | 30B added typed admission outcomes and visible refusal messages. [JVM checks](alpha-30/ACCEPTANCE_CRITERIA.md#30b-verification) covered conflicts and prerequisite failures. | Verify messages, one on-device file set and uninterrupted trip ownership during rapid taps and preview handoff. |
| High | Scanner restoration, process death, rapid Stop and unplug during capture require hardware verification. | Test screen-off on Android 13. Check one final file, no duplicated sample, explicit interruption and a clean next connection. |
| High | Pairing.identify needs strong, consistent identity for persistent reuse. A model or CAN address alone is ambiguous. | 30E. Trial missing VIN, multiple responders, replacement adapter and changed calibration. Keep weak evidence separate. |
| Done | DiagnosticWorkspace mixed string routes, repeated benchmark entry points and string-based Back targets. | Replaced in 30G. [Locations](alpha-30/DIAGNOSTICS_UI.md#30g-implementation) and [open device checks](alpha-30/ACCEPTANCE_CRITERIA.md#30g-verification). |
| Medium | CapturePipeline checks imported alternatives for suspension. A review decision alone does not establish ordinary widget substitution. | Verify the entire source path before claiming display. Revisit in the ordinary eligibility phase. |
| Medium | AdapterLink.scan waits for discovery. The diagnostics-disabled path skips pairing persistence and passes an empty address for identification. | Both configurations built in 30B. Confirm basic operation independently on hardware. Progressive ordinary discovery belongs to a later phase. |
| Medium | Preview and recording construct separate schedules. Alpha 29 still has older Live Data controls. | Follow [roadmap](ROADMAP.md). Keep this work outside the diagnostic extraction. |

Update each resolved item with its change and verification evidence. [Acceptance checks](alpha-30/ACCEPTANCE_CRITERIA.md) are planned checks.
