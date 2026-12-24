# Local research database

> **Detailed reference, still in use.** The [current documents](../../archive/README.md) win if they disagree with this one.

**Design proposal for 30D.** Keep the existing stores and files. Map logical records onto current keys before adding tables. Keep large payloads in recordings. Use SQLite transactions within a store and repairable references across stores.

## Existing inventory

| Store | Reuse |
|---|---|
| capabilities.db v2 | vehicle, ecu, adapter, pairing, evidence and plans. Retain existing per-command summaries and pairing checks |
| sessions.db v3 | sessions, catalogues, package history, field_stats, assessments and reviews |
| Private files and preferences | Primary CSV and sidecars, diagnostic reports, recovery checkpoint and guided links |

## Three layers

| Layer | Proposed records and keys | Rule |
|---|---|---|
| Reference catalogue | Publisher + package ID + revision, applicability rules, request templates, block and field definitions, measurement IDs and source mapping | Versioned and reversible. Preserve provenance, licence, protocol, address mode, expected service, length, units and decoder version |
| Local observations | Vehicle or provisional scope, ECU and calibration, investigation ID, experiment revision, run ID, original recording key, response outcome, evidence windows and review decisions | Retain original target, observation time, byte layout, reference, skew, labels, counterexamples and missing conditions |
| Communication performance | Pairing + configuration fingerprint + strategy revision + workload, request shape and responder, attempts, latency distribution, valid rate, errors and gaps | Exact combination only. Record fallback and verification date. Changing scanners leaves vehicle evidence intact |

One vehicle can have several ECUs and adapters. A block can expose many fields. A measurement can have several sources, each with its own applicability and interpretation revision. Link both through source records. Separate a block's response history from interpretations of individual bits.

## Investigation and consistency

- Link investigations to candidate blocks and hypotheses. Each run records the frozen plan, identity confidence, definition versions, completion reason and recording reference. Allow many investigations to cite one ride.
- Index by target and request, investigation and date, pairing and workload, and package and version. Deduplicate imports and replay by original session, definition revision and evidence window. A repeated export never increases independent ride count.
- Keep brief outcomes for failed or skipped requests. A last-result summary cannot replace observation history. Preserve unknown fields and raw payload offsets where retained.
- Store user decisions separately from distributed definitions. Bind approval to the exact interpretation and scope. A changed interpretation needs review. Keep rejection reasons.
- If a recording disappears, mark dependent evidence unavailable, recalculate coverage and prevent unsupported promotion. Respect explicit data deletion. Reconcile orphaned indexes at recovery.
- Keep identifiers local. Use opaque references in exports and strip identifying fields from raw data or exclude the affected file. No automatic upload.

See [migration](MIGRATION.md), [matching](VEHICLE_MATCHING.md) and [updates](DEFINITION_UPDATES.md).
