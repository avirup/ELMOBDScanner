# Archive

These are the earlier documents, kept as they were on 24 December 2026 (`99f74b7`). Only links and the note at the top of each file changed. If one disagrees with a current document, the current document wins.

**Current documents:** [project overview](../PROJECT_OVERVIEW.md), [technical decisions and architecture](../TECHNICAL_DECISIONS.md), [status, bugs and refactors](../BUGS_AND_REFACTORS.md).

## Detailed references still in use

| Document | Use it for |
|---|---|
| [Alpha 30 batch plan](alpha-30/IMPLEMENTATION_PLAN.md) and the [other Alpha 30 specifications](alpha-30/README.md) | Building and checking 30D to 30K. Update its ledger at each batch |
| [Connection and Live data, Revision 5](CONNECTION_AND_LIVE_DATA_REQUIREMENTS.md) | Target behaviour for Alpha 31 to 34. Decision 017 replaces the publication rule in §3.3, and decision 020 replaces the session-only rule for cars without a VIN |
| [Vehicle files, format 2](alpha-30/VEHICLE_FILES.md) | Format for all vehicle-specific data. Built in 30H1, used by tests since 30H2, and the only source of vehicle details since 30H3 |
| [Choosing a vehicle on Home](alpha-30/VEHICLE_SELECTION.md) | Planned vehicle list, local profiles, mismatch warning and bundled files, built in 30H1 and 30H4 |
| [Online vehicle catalogue](alpha-30/VEHICLE_CATALOGUE.md) | Deferred design note for publishing and downloading vehicle files |
| [Vehicle knowledge](VEHICLE_KNOWLEDGE.md) with [example 1](eon-research.json) and [example 2](eon-research-v2.json) | Historical. The first JSON format, removed in 30H3 |
| [Eon blocks and polling](EON_BLOCKS_AND_POLLING.md) | The latest byte-level evidence for the Eon |

## Eon evidence history

| Document | Contents |
|---|---|
| [Research findings](RESEARCH_FINDINGS.md) | Short guide to the evidence |
| [Eon findings](EON_FINDINGS.md) | Survey and benchmark results through Alpha 26 |
| [Parameter catalogue](EON_PARAMETER_CATALOGUE.md) | Confidence ranking of each signal |
| [Hyundai experiments](HYUNDAI.md) | Requests tried and their sources |
| [Eon integration](EON_INTEGRATION.md) | Early field checklists |

## History

| Document | Replaced by |
|---|---|
| [README through Alpha 30C](README_ALPHA29.md) | The new README and project overview. Still useful for feature-by-feature instructions |
| [Original specification](SRS.md), [project context](PROJECT_CONTEXT.md), [roadmap](ROADMAP.md), [requirements index](REQUIREMENTS.md) | Project overview |
| [Decisions 001 to 013](DECISIONS.md), [implemented architecture](ARCHITECTURE.md), [backend report](BACKEND_ARCHITECTURE_AND_DIAGNOSTICS.md) | Technical decisions and architecture |
| [Development status](DEVELOPMENT_STATUS.md), [known issues](KNOWN_ISSUES.md), [AdapterLink refactor plan](ADAPTERLINK_REFACTOR_PLAN.md) | Status, bugs and refactors |
| [Phase 4F plan](PHASE_4F_IMPLEMENTATION_PLAN.md) | The Alpha 30 plan |
