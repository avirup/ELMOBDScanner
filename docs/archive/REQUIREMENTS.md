# Requirements index

> **Archived.** Kept for history. Start with the [current documents](README.md).

Use this index to resolve overlapping documents. The latest explicit owner decision governs product intent. Record changes in [decisions](DECISIONS.md) and update affected specifications. Source establishes delivery. Device evidence establishes tested behaviour.

| Question | Governing reference |
|---|---|
| How should connection, measurement eligibility, dashboards, Live Data and everyday polling work? | [Revision 5](CONNECTION_AND_LIVE_DATA_REQUIREMENTS.md), including 20 checks |
| Who owns the scanner during diagnostics? | [Backend boundary](BACKEND_ARCHITECTURE_AND_DIAGNOSTICS.md), sections 9–12, and [Alpha 30 requirements](alpha-30/REQUIREMENTS.md) |
| What is present today? | [Status](DEVELOPMENT_STATUS.md), [architecture](ARCHITECTURE.md) and [known gaps](KNOWN_ISSUES.md) |
| What does decoder 1 accept? | [Vehicle knowledge](VEHICLE_KNOWLEDGE.md) and VehicleKnowledge.kt |
| Which vehicle claims have evidence? | [Research findings](RESEARCH_FINDINGS.md) |
| What was the original rationale? | [SRS](SRS.md), [Phase 4F](PHASE_4F_IMPLEMENTATION_PLAN.md) and [refactor sequence](ADAPTERLINK_REFACTOR_PLAN.md) |

## Status vocabulary

**Implemented** requires a source path and revision. **Verified** names the check and environment. **Requires physical verification** means hardware evidence is missing. **Approved** describes a recorded owner requirement. **Proposed** is a design choice awaiting review. **Deferred** excludes work from the current release. **Rejected** or **superseded** preserves the rationale for an abandoned option.

Revision 5 supersedes earlier shared diagnostic demand, Live Data pinning/Graphs targets and hard five-second discovery promises. The five-second target and ten-second maximum apply to progressive discovery after negotiation. Alpha 29 still uses blocking discovery. The latest Alpha 30 proposal replaces earlier batch numbering. Keep implementation and approval status separate.
