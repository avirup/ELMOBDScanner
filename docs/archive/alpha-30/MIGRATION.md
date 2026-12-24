# Migration and rollback

> **Detailed reference, still in use.** The [current documents](../../archive/README.md) win if they disagree with this one.
>
> **Revised plan:** [30H3](IMPLEMENTATION_PLAN.md#30h3--remove-vehicle-knowledge-and-start-clean) starts clean instead of migrating. This page applies again to data created after 30H3.

## Before changing storage

Inventory CapabilityStore, SessionStore, KnowledgeStore, ReviewStore, RecordingRepository and DiagnosticCycle. Trace schema creation and every upgrade path, preference keys, file names, review identity, export selection and deletion. Document actual schema versions before assigning new ones. Use private copies or redacted fixtures. Never commit VINs, locations, credentials or raw customer logs.

Capture a baseline with an empty install, an older ordinary trip with motion sidecars, a linked diagnostic cycle, an interrupted recording, two package revisions, approval and rejection, a saved benchmark and an uncertain vehicle. Record row counts, file checksums, active versions and example history queries.

## Proposed sequence

1. Preserve legacy readers. Introduce additive tables or nullable columns and indexes in the owning database. Upgrade inside transactions. Avoid renaming original files or changing the recovery checkpoint format.
2. Backfill links only where original keys resolve uniquely. Preserve provisional identity and missing links. Treat earlier per-command summaries as summaries. Never synthesize historical attempts or approval.
3. Reconcile references across databases and files using an idempotent checkpoint. On interruption, rerun from the last confirmed step. Keep active capture recovery independent of bulk research indexing.
4. Read new associations with legacy fallbacks. Compare linked reports, export manifests, package activation, field reviews and ordinary pairing reuse against baseline. Open old files and repeat migration to check duplicates.
5. Exercise low storage, cancelled install, missing sidecar and interrupted backfill. Keep the old active package on failure. Surface a recoverable error with preserved files.

## Rollback gate

A package rollback restores a compatible archived version. A database rollback requires a verified compatible reader or restoration of a coherent pre-upgrade backup on a test device. An older APK may reject newer SQLite versions. Do not rely on reinstall, destructive downgrade or clearing app data. Protect new recordings separately before restoring a backup. Block release on unexplained data loss, changed approvals or cross-vehicle associations.
