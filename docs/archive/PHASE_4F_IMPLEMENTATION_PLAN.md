# Phase 4F — Adaptive diagnostics and updatable vehicle knowledge

> **Archived.** Kept for history. Start with the [current documents](README.md).

Historical plan. Follow [Alpha 30](alpha-30/README.md) for current diagnostic scope and [Revision 5](CONNECTION_AND_LIVE_DATA_REQUIREMENTS.md) for ordinary operation.

**Implementation plan · 21 December 2026 · Baseline 6113a2d**

An ordinary drive must work offline with an unfamiliar vehicle and a low-cost adapter. Advanced diagnostics should improve future drives by collecting evidence across recordings, testing communication strategies and importing reviewed measurement definitions without reinstalling the app.

## Starting point

The [project context](PROJECT_CONTEXT.md) records the Phase 4D implementation and original 4F audit. Its approximate 65% estimate covered the earlier consolidation proposal only. This expanded plan has no completion estimate.

Reuse the existing measurement catalogue, confidence classes, calibration matching, SQLite capability and session stores, parked optimizer, three-step diagnostic drive, recording history and CSV/ZIP tools. Definitions and widget choices are currently compiled into Kotlin. The current evidence store tracks request outcomes, while a field's physical meaning needs independent evidence.

Keep three questions separate throughout the implementation.

| Question | Where the answer belongs | What invalidates it |
|---|---|---|
| How are these bytes interpreted? | Versioned definition package with source and applicability | Changed meaning, layout, units, scaling or dependencies |
| Does that interpretation hold on this car? | Vehicle and ECU evidence linked to recordings and local approvals | Incompatible calibration, contradictory evidence or revised interpretation |
| How should we request it here? | Polling plan for the vehicle, ECU, support map, bus, adapter and firmware | Changed pairing, affected request or deteriorating performance |

An adapter change retains applicable vehicle knowledge and approvals. Recheck communication support and timing on the new pairing. Never infer vehicle identity from a model name alone.

## Delivery sequence

Complete the Phase 4E reliability audit before changing acquisition behaviour. Check interruptions, ignition cycles, process recovery and background recording on the Realme. Keep a single connection, scheduler, measurement processor and active recording throughout 4F.

| Batch | Depends on | Completion check |
|---|---|---|
| 4F-A · Dynamic definitions | 4E audit | A new supported field decodes from a package without recompiling |
| 4F-B · Vehicle evidence | A | Independent rides add evidence once, with traceable decisions |
| 4F-C · Research exchange | A, B | A reviewed update imports, replays and rolls back offline |
| 4F-D · Polling optimization | A, B | A faster verified schedule survives reconnection and falls back safely |
| 4F-E · Guided diagnostics | A–D | A complete diagnostic drive produces a report and an approval queue |
| 4F-F · Feature boundaries | A–E | All demo features work offline and basic driving works independently |

### 4F-A — Dynamic definitions

1. Add an immutable runtime catalogue combining bundled generic OBD definitions with an applicable manufacturer package. Start with the existing Eon calibration GSHA-CI48FS04500. Fall back to generic operation on ambiguous identity.
2. Define a versioned JSON package containing package ID, schema and package versions, minimum decoder version, source, licence, applicable protocol, ECU address, calibration and measurement definitions. Treat external vehicle catalogues as candidate sources. Confirm actual support locally even for standard PIDs.
3. Give each physical measurement a stable ID independent of its request. Each source declares the read service, identifier, responder, response prefix and length, payload bit offset, width, signedness, byte order, scaling, units, range, freshness, dependencies, priority, confidence and validation criteria. Define offset zero as the first data byte after the positive response prefix and identifier.
4. Allow only app-supported read operations and bounded decoding, including bit extraction, lookup tables and arithmetic. Reject scripts, arbitrary adapter commands, writes, unsupported services, impossible offsets, cyclic dependencies and incompatible overrides. Keep new transports and complex algorithms in reviewed application code.
5. Migrate dashboard metrics to stable IDs with aliases for old enum names. Preserve all three designs, both orientations, tile positions, pins and selections. Keep unavailable tiles in place. Compare bundled decoding against existing recordings before switching the default catalogue.

### 4F-B — Evidence and approval

Extend the current databases through additive migrations. Keep existing files and identifiers. Store versioned definitions, the active package per applicable ECU, field evidence per recording and interpretation, and local approval history. Pin the catalogue and calculation settings used for each recording. Keep original and reprocessed results distinguishable.

- Aggregate a session once per field and interpretation. Use a stable recording identifier and content fingerprint to detect duplicate exports. Reprocessing replaces that session's assessment for the same interpretation. Repeated samples or copies of one ride never count as independent rides.
- Track successful and failed reads, changing values, range, coverage, time alignment, reference errors, contradictory observations and source recording IDs. Distinguish missing data, negative replies, blank payloads, timeouts and genuine zeros.
- Record conditions such as cold start, warm idle, raised RPM, accessory changes, acceleration, steady travel and overrun. Use independent references or explicit markers. A suspected AC flag cannot label its own validation data.
- Keep A for standard, B for verified manufacturer, C for validated calculation, D for experimental, E for raw and X for unsupported. Track source reliability, interpretation, freshness, calibration and approval separately.
- For a new proprietary interpretation, require at least three independent recordings across relevant conditions, including a held-out recording, verified meaning and units, a documented reference and tolerance, and no unresolved contradictions. Without an independent reference or applicable tolerance, retain experimental status. Sample count alone cannot establish meaning.

Preserve existing trusted measurements. For every newly eligible dashboard measurement, offer **Approve**, **Keep in Diagnostics** or **Reject**. Imported confidence cannot grant personal approval. Only approved, applicable, fresh A/B/C measurements may populate everyday widgets. Add approved choices to Live Data and the widget picker and automatically fill existing compatible widgets without rearranging layouts. Prefer a valid standard source until an approved alternative has demonstrated an advantage.

Suspend a contradictory source and fall back to a trusted equivalent or show unavailable. Require renewed approval for material interpretation changes. Retain approval for label-only changes. The [Eon findings](EON_FINDINGS.md) illustrate why the three matching 2102 words remain experimental despite agreeing in 277 samples.

### 4F-C — Research export, import and replay

1. Select multiple recordings and produce a research ZIP containing CSV samples, raw blocks where retained, reference pairs, conditions, markers, active definitions, evidence and polling summaries. Include a manifest of versions and missing inputs. Preserve ordinary single-file CSV export.
2. Default to pseudonymous IDs. Exclude VIN, registration, adapter addresses, precise location and motion files. Scrub identifiers from raw identification replies, filenames and notes or omit those entries. Preview the contents before sharing.
3. Continue manual analysis in ChatGPT, Python or MATLAB. Return a reviewed JSON package through Android's file picker. Validation and preview must run offline without sending anything to the ECU.
4. Show changes to fields, formulas, confidence, applicability and approvals. Reject incompatible or malformed packages before activation. Activate only between sessions in a transaction. Keep the previous working version and bundled fallback. Rollback must respect current evidence and approval requirements.
5. Replay selected historical samples against a chosen version. Preserve original files, results, settings and timestamps. Mark missing raw inputs as unavailable. Do not manufacture samples or count replay as another drive.

### 4F-D — Advanced polling optimization

Use **Diagnostics → Polling optimization** for current performance, parked optimization, extended grouping, schedule verification and restoring defaults. Verify identity on connection. Refresh capability discovery on first use, changed configuration or inconsistent support. Offer optimization for a new pairing. Full manufacturer and extended surveys require explicit selection.

- Keep ordinary operation at up to three PIDs on eligible connections, with fallback to pairs and singles. Require verified stationary speed and running engine for performance trials. Stop on motion or loss of the stationary check. Recover a timed-out transport before another request.
- Compare singles, orderings, pairs, triples, response counts, addressing, adaptive timing and fixed waits. Test groups of four through six separately and progressively. Save only specific combinations with complete, correctly attributed replies and repeatable benefit.
- Compare approved manufacturer blocks against equivalent standard requests on the same workload. Share a block among consumers. Include setup, addressing changes and multi-frame time. Keep unknown fields in research capture. Preserve synchronized standard references during validation.
- Benchmark normal dashboard, recording, diagnostic drive and comparison workloads internally. Avoid reintroducing user-facing recording profiles. Measure median and 95th-percentile latency, longest critical gap, deadline misses, valid readings per second, completeness, errors, timeouts and reference skew.
- Prioritize correct responses and critical deadlines over throughput. Retain existing optimizer gain checks, repeat against a fresh control and verify the winning mixed schedule for 30 seconds before activation. Reject new timeouts, increased failure rates or worse critical gaps. Checkpoint the last verified plan and revert on degradation or interrupted testing.

The reference Eon and DETACHI completed 80/80 RPM, speed and MAP triples at about 14.8 readings/s. Both six-PID trials timed out. Shorter waits showed no clear gain. Use these as regression evidence for this pairing only. Confirm mixed driving performance separately.

### 4F-E — Guided diagnostics and reports

Provide Quick fault scan, New diagnostic session, Vehicle knowledge, Polling optimization, Previous sessions and Advanced tools. Keep standalone scans independent of a guided sequence. Advanced tools retain manufacturer diagnostics, surveys, parked markers, raw replies and research exchange.

| Step | Action and saved result |
|---|---|
| Identify | Show vehicle, ECU, calibration, protocol, adapter, firmware and matching prior evidence. Keep unverified identity session-local |
| Discover | Show advertised, responsive and unresolved measurements. Recommend missing tests and allow the driver to skip optional discovery |
| Before drive | Capture stored, pending and permanent faults, readiness, freeze frames, monitors, operating conditions, voltage and selected extras. Save the comparable request set |
| Drive | Use the ordinary dashboard and adaptive recorder. Allow selected diagnostic readings, optional experimental comparisons, events, gaps and markers |
| After drive | Repeat the comparable set against the same ECU. Separate new, resolved, persistent and unknown fault states. Compare readiness, engine and electrical readings with units and conditions |
| Report | Combine vehicle and adapter summary, supported measurements, polling reliability, before/after findings, trip statistics, coverage and events. Separate experimental findings and list missing evidence |

Reuse explicit links between the three recordings. Resume only with verified identity. Retain partial sessions and flag incomplete steps. Never infer that a fault cleared from a missing response. Offer a readable report in the app and as a text export alongside optional source files. Show recommended follow-up observations and pending approvals under Vehicle knowledge.

### 4F-F — Distribution boundaries

Separate standard scanning, guided sessions, manufacturer tools, advanced polling, reports and research behind independent internal capabilities. Keep every feature enabled in the demo. Confirm ordinary operation remains available without advanced tools or saved tuning.

Retain provenance, attribution and redistribution terms. Defer online distribution, package signing infrastructure, community uploads, payments, licensing restrictions, subscriptions and accounts. Keep recoverable CSV, optional ZIP and SQLite. No binary recording migration.

## Acceptance and release evidence

For each batch record the build commit, package versions, fixtures or pairing used, measured results and remaining field checks. Use focused replay checks and manual trials before extended Phase 4I validation.

| Scenario | Required result |
|---|---|
| Upgrade from Phase 4D | Existing layouts, recordings, catalogue references and calibration settings remain usable |
| Unknown car offline | Standard monitoring and recording work without a survey |
| Import, interruption and rollback | Unsupported operations are rejected, active recordings retain their definitions and the previous package remains available |
| Repeated ride, revised formula and replay | Duplicates add no evidence, changed semantics require approval and original results survive |
| Candidate without independent verification | Remains in Diagnostics even with many successful replies |
| Approved new source | Compatible widgets use it without layout changes. A later contradiction suspends it |
| Scanner replacement or failed tuning | Vehicle evidence survives, incompatible settings are excluded and conservative polling continues |
| Full and interrupted diagnostic sessions | Reports link the correct recordings, identify missing observations and separate experiments |
| Research export | Inspect the ZIP and raw payloads for identifying data. Confirm that excluded sensor files stay out |
