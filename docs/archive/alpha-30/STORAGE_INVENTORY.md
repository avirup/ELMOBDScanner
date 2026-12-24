# 30D migration baseline at 708dd88

* capabilities.db v1 uses vehicle.id, adapter.id, ecu.id (vehicle|bus|address|calibration), pairing.id and evidence(pair,command). v2 adds evidence.worstMs and plans(pair), importing discovery preferences keyed by pair on first read. Null pairing cannot be reused. Summaries have no reliable origin.
* sessions.db v1 uses sessions.name (primary CSV), definitions → catalogues.id (unique manifest), baseline and followup → filenames. v2 adds packages(id,version) with one active per target and field_stats(session,field). v3 adds bus, assessments(session,field) with fingerprint and held split, and reviews.id ordered by vehicle and interpretation key. Delete triggers clean stats and assessments. Package rollback reselects archived JSON.
* Private sessions/ holds primaries, GPS and accel/gyro CSV (motion may be gzipped). diagnostic-reports/ holds stem.txt, optional filtered primary and events, blocks, pairs, commands and filtered-commands CSV. RecordingRepository.exportParts selects these by stem and filter. Full deletion removes primary last and result metadata. Motion deletion keeps the primary.
* discovery preferences retain openLog, result:<name>, cycle-<pair> (before|drive|after#extras), previous-<experiment> and its -file. Recovery repairs the open file separately from SQL interruption marking. Never infer identity from filename.

## Redacted T06 fixtures

Exercise fresh and incremental installs with an old trip plus motion, before/drive/after, interrupted provisional recording, benchmark, two package revisions, both review decisions and legacy summaries. Compare ordered legacy rows, active flags, manifests, links and file digests across interruption, retry and rollback. Keep real device export and recovery checks open until exercised.

## Implementation and checks

Capabilities v3 retains the mixed evidence table for display and starts ordinary_evidence empty. Only ordinary trip summaries train polling. A failed group still falls back during that connection. It no longer edits the saved plan. Verified optimizer publication keeps its existing completion checks.

Sessions v4 keys runs by sessions.name. The session owns identity, catalogue, times, outcome, gaps and guided filenames. The run adds origin, initial configuration, workload, plan and file availability. Attempt sequence numbers are local to a run. The performance view groups by pairing, configuration, workload, plan, origin, stage, request, responder and outcome. Raw payloads stay in the existing files. With Diagnostics enabled, the worker flushes up to 256 observations per transaction and flushes the remainder on close. Abrupt process death can lose the uncommitted tail of the secondary index. Recovery never fabricates attempts.

Archived package JSON remains authoritative. Source rows index request and field versions within the existing package namespace. Startup fills missing runs by exact primary key and checks primary availability in batches. Each package index commits independently. Legacy runs have unknown origin and no inferred performance. Missing primaries are excluded from approval even before reconciliation finishes. Investigation and citation tables reserve storage for later workflows. No discovery probes or automatic promotions were added.

Temporary host checks used the Kotlin schema SQL in SQLite and compiled app classes on JDK 17.

* Upgraded sessions v1, v2 and v3. Interrupted DDL rolled back. Restoring pre-upgrade SQLite copies reproduced the original dumps. Five fixture sessions linked exactly once across retries. Existing catalogue, linked names, package activation, assessments, stats and decisions matched the baseline where present. Repeated attempts deduplicated, unavailable runs left performance totals and deletion cleared dependent rows. Fixture file hashes stayed stable.
* Checked capabilities v1 and v2 with a legacy timeout. Ordinary summaries started empty. JVM checks confirmed current-connection fallback, no plan write, no restored group rejection and distinct timeout, valid and interrupted attempts.
* JVM recording helpers repaired a truncated CSV with a multiline row and missing sidecars. A second repair removed zero bytes. ZIP export reproduced the primary, decompressed motion CSV and report.

**Open T06 release gate.** Exercise the Android upgrade with real archived package JSON, preference recovery, linked history and export selection. Test low space, cancelled install, process death during indexing, package rollback and coherent backup restoration on a test device. Protect recordings made after backup. Never downgrade in place or clear data. Verify B1 and B2 with scanner hardware and measure capture latency before release.
