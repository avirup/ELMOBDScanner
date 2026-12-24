# Vehicle knowledge · decoder 1

> **Detailed reference, still in use.** The [current documents](README.md) win if they disagree with this one.
>
> **Revised plan:** this format works until 30H3. [Vehicle files, format 2](alpha-30/VEHICLE_FILES.md) then replace it.

In **Diagnostics → Vehicle knowledge**, import [the Eon example](eon-research.json) from Android Files. Review the source, licence, target, changes, scaling and confidence. Select **Install and enable**. Reconnect from Home if Files disconnected Bluetooth. Confirm the selected package under Vehicle knowledge. Archived versions can be restored, disabled or saved as their original JSON.

In Alpha 29, open **Diagnostics → ECU research**, select **Compare Hyundai readings on diagnostic drives** on a matched Eon and choose **Record research drive**. Preserve raw responses. A compatible parked engine test also works. The package reads matching responses already requested by the test. It cannot add a command, change timing or request access to another module. A package for a request absent from the test produces no samples. A regular drive without research traffic keeps its existing schedule.

## Writing a package

Use a UTF-8 JSON object up to 128 KiB with the required properties in the example. Schema and minimum decoder are both 1. Unknown metadata is archived verbatim and is never evaluated. Use a new schema for new decoder semantics. The app has no online registry and does not authenticate a file's author. Review files before enabling them.

- Package and field IDs are stable, 2–64 characters, beginning with a lowercase ASCII letter and continuing with lowercase letters, digits, dots, underscores or hyphens. Increase the package version for every update. Supply the complete field list, up to 96 fields. Increase a changed field's version even after rollback. Use a new package ID if applicability changes.
- Match the CAN protocol digit, exact responder and calibration from the connection. Optionally set vehicleId to the displayed uppercase SHA-256 vehicle identifier. Treat this as private information. An exact vehicle match takes precedence over a calibration-wide package. Missing calibration leaves only bundled definitions. Switching adapters does not change field definitions.
- request is uppercase 21xx or 22xxxx. The positive prefix is 61xx or 62xxxx. length counts only bytes following that prefix, up to 64 bytes including the prefix. bit starts at zero on the most significant bit of the first payload byte. width is 1–32 bits. BE supports arbitrary bit positions. LE requires aligned whole bytes. signed enables two's complement.
- Output equals the extracted integer times factor divided by divisor plus offset. min and max are inclusive. Optional lookup maps decimal integer strings to labels with identity scaling. Unmapped codes retain the numeric value. Optional blankFill specifies a byte value from 0 to 255 identifying a completely filled blank response. Omit it when zero or another uniform payload can be meaningful. Fields on one request must agree on length and blankFill.
- freshnessMs records the intended freshness window. validation describes the independent reference required. Neither schedules a poll nor verifies meaning. B claims are capped at D experimental. E retains unscaled counts. X suppresses field decoding. Standard and calculated confidence are reserved for built-in definitions. Imported fields never feed fuel calculations. Display fallback requires independent evidence and explicit approval.

## Evidence and recovery

Each capture pins a package and records its versions in the session catalogue. CSV commands such as DEF.2104 share the original transaction timestamps. The signal contains the namespaced field ID and version, and the stage contains the package ID and version. With raw retention enabled, Payload preserves the complete positive data including unknown bytes and unexpected layouts. The original wire response is still stored once. Keep raw retention on for reinterpretation.

Completed sessions store per-field counts and numeric ranges. Expand a saved package while connected to see totals for that verified vehicle and field version. These are observations, not independent validation or approval. Interrupted files can retain rows without a final summary. Existing files are unchanged. The review workflow below separately assesses the original wire replies.


## Milestone 4 · Research review

1. Preserve raw replies during research drives. In **Diagnostics → Research review** choose **Export recorded telemetry only** to share samples before writing a definition. Select recordings from one vehicle. Select **Prepare ZIP preview**, inspect the counts and choose **Save research ZIP**. Share the file manually if desired.
2. After external analysis, review the proposed changes. In **Diagnostics → Vehicle knowledge**, import the complete JSON package. [Version 2 of the Eon example](eon-research-v2.json) works as a first install or an update to version 1. Its RPM comparison uses an illustrative ±100 rpm tolerance within 350 ms. These are trial limits. Its example does not validate injector duration or accessory activity.
3. In **Research review**, choose an enabled or archived version. Select matching recordings, reserving a separately collected drive for validation before first processing it. Tap **Reprocess selected recordings**. This runs locally against retained raw replies, with no ECU traffic. The role of each recording is fixed on first assessment per field version. Choose a previously unseen drive for validation after refining a definition.
4. Expand a field to inspect each ride, missing conditions, errors and decisions. **Approve interpretation** requires personal confirmation of meaning, units and reference quality. **Keep in Diagnostics** and **Reject** prevent ordinary use. A rejected field remains inspectable. Changing a field's interpretation requires a new field version and new evidence. A display-label-only edit can retain the field version.
5. Repeat the ZIP preview after replay to include updated evidence. Relative timestamps in samples.csv are measured from the first request. The manifest separates original catalogue versions and the selected replay version. Use definitions.json to match F1, F2 and subsequent field numbers to their order in the selected JSON. For editing, keep the original reviewed JSON locally. The redacted definition summary cannot be reimported directly.

### How evidence is counted

The optional reference object specifies a numeric standard PID of the same unit, an absolute tolerance, maximum preceding sample age in milliseconds (1–1000), and at least two required conditions. Supported conditions are cold, warm-idle, raised-rpm, moving, acceleration, steady, overrun and accessory. These are heuristic classifications from independent standard signals and preset accessory markers. Overrun is inferred from low MAP at elevated RPM while moving. No candidate can supply its own reference. Lookups, raw counts and candidates without a numeric standard equivalent remain research-only.

Replay reads the app's local recording history. Preserve the originals. Legacy files can use their setup replies to identify a compatible ECU. Unverified sessions can be previewed and exported but do not establish vehicle-specific approval. Missing, rejected, misaligned and out-of-range readings are distinguished. Reprocessing the same recording and field version replaces its assessment. A fingerprint of timed telemetry prevents duplicate copies from counting twice.

The initial threshold is two development drives and a separate validation drive on the same identified vehicle. Each must be complete, exceed 5 km/h and contain at least three aligned comparisons and a requested condition. Together they must cover all requested conditions, show variation and have no outstanding contradictions. Sample counts alone cannot verify physical meaning. Review unexpected differences against the original time series and adjust the experiment or version the interpretation when warranted.

**Display target.** A matching approved alternative may eventually fill a compatible channel while fresh and consistent. In Alpha 29, CapturePipeline checks alternatives for suspension. Approval alone does not demonstrate ordinary dashboard substitution. Diagnostic drives remain text-only.

### Sharing limits

The ZIP uses ride numbers, relative times and numbered field IDs. It includes standard numeric readings, results for permitted Eon blocks, paired reference values, timing errors, preset markers, evidence and reconstructed polling summaries. Raw payloads are restricted to known-size Eon engine telemetry blocks on the matching calibration. Other payloads, GPS, motion, personal identifiers, custom markers, original filenames and arbitrary JSON metadata are omitted. Vehicle telemetry can still be sensitive. Inspect the ZIP before sharing.
