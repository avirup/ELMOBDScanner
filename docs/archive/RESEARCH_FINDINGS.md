# Research evidence guide

> **Archived.** Kept for history. Start with the [current documents](README.md).

Use [Eon blocks and polling](EON_BLOCKS_AND_POLLING.md) for byte offsets, counts, reference error, timings and retirement guidance. Earlier [catalogue](EON_PARAMETER_CATALOGUE.md), [survey](EON_FINDINGS.md), [Hyundai notes](HYUNDAI.md) and [integration notes](EON_INTEGRATION.md) preserve provenance. Prefer the later field report for interpretations.

The test Eon reported A6, 11-bit CAN at 500 kbit/s, responder 7E8 and 23 advertised standard measurements excluding continuation bits. Advertisement, a usable reply and a validated interpretation are different observations. The adapter reported ELM327 v2.1. That string does not prove hardware identity.

| Request | Evidence and remaining work |
|---|---|
| 2101 | Strong RPM, MAP and temperature equivalents. Retain independent standard references during validation. |
| 2102 | B12 × 1.25 tracks speed. Little-endian words at offsets 22, 24 and 26 agreed in 2,101 of 2,101 payloads. Injection duration, cylinder identity, fuel cut and 0.8192 ms/count remain hypotheses. Seek independent pulse timing. |
| 2103 | B5 mask 0x10 is a high-beam candidate. Repeat labelled off, low and high transitions with other loads fixed. |
| 2104 | Investigate B4 against accessory loads. Fan and AC attribution remains unresolved. |
| 2110 | Gear candidate. Check labelled shifts, neutral and clutch transitions before use. |
| 2111, 2112 | Undecoded. Retain for targeted comparisons. |
| 2105, 2113 | Previously blank. Restrict repeat checks to explicit discovery or full capture. |
| 2114 | Treat as a connection snapshot until variation is demonstrated. |

Offsets are zero-based payload positions as defined in the field report. Standalone 2110, 2101 and 2102 reached 4.29, 3.58 and 3.50 replies/s respectively. These are observed rates on one combination. Compare useful fields per second, reference skew and critical gaps under equal workloads. Never infer a hard ceiling or substitute speed for evidence of meaning.
