# Definition lifecycle

> **Detailed reference, still in use.** The [current documents](../../archive/README.md) win if they disagree with this one.
>
> **Revised plan:** format 2 [vehicle files](VEHICLE_FILES.md) replace decoder 1 in 30H. The rules here that prevent a package from adding requests are replaced by the [request limits](VEHICLE_FILES.md#what-a-file-may-ask-the-app-to-send) once the owner agrees them. The deferred [online catalogue](VEHICLE_CATALOGUE.md) note replaces "Later distribution" below. The review, version and approval rules still apply.

## Compatibility baseline

Alpha 29 [decoder 1](../VEHICLE_KNOWLEDGE.md) accepts reviewed JSON with schema 1, compatible minDecoder, up to 128 KiB, nesting depth 12 and 1–96 fields. Existing 21xx and 22xxxx identifiers select replies already acquired. A package cannot schedule traffic. Imported B claims are limited to experimental treatment pending review. Preserve the existing parser as the authority on exact limits.

## Proposed update path

1. Export selected evidence using the privacy-filtered research path. Review the archive before sharing. External analysis is optional. Return a declarative definition file with target, provenance, version, units, scaling and confidence rationale.
2. Stage locally. Validate size, structure, supported decoder, target, field identifiers, byte bounds, finite transforms, allowed operations and version conflicts. Reject incompatible files before activation. Preserve original bytes and tolerated unknown metadata. Never execute unknown content.
3. Show a diff of additions, removals, changed formulas, scope, confidence and affected decisions. Require an explicit install. Keep the previous version available. Reimport of identical content is idempotent. Reject conflicting content under the same revision.
4. Activate transactionally per target. Recheck current match. Keep historical assessments tied to their original version. Require renewed approval for changed interpretations. Disable or roll back without rewriting rides or promoting rejected fields.
5. Replay selected compatible raw recordings into a separately versioned result. Explain missing raw payloads, identity gaps, unknown fields and unsupported decoders. Compare revisions using the same windows.

Research candidate catalogues and decoder packages have different permissions. A future catalogue may reference reviewed built-in request templates only. New transport operations require explicit code review. Never treat a decoder identifier as permission to transmit.

## Later distribution

An online provider may stage the same payload behind the same validation and review path. Require authenticated origin, integrity verification, version compatibility, revocation and rollback handling. Cache the last usable local catalogue. Keep network errors outside driving and capture. No automatic evidence upload, remote approval override, AI service or online implementation in Alpha 30.
