# Alpha 30 · Independent Diagnostics

> **Detailed reference, still in use.** The [current documents](../../archive/README.md) win if they disagree with this one.

**Planning baseline** — Alpha 29. The [30A design review](DIAGNOSTICS_UI.md) is complete. [30C](IMPLEMENTATION_PLAN.md#30c--independent-diagnostic-acquisition) is implemented. [30D storage](STORAGE_INVENTORY.md) is implemented. [30E matching](VEHICLE_MATCHING.md) is implemented. [30F outcomes and ranking](VEHICLE_MATCHING.md#30f-implementation) are implemented. The [30G workspace](DIAGNOSTICS_UI.md#30g-implementation) is implemented. [30H1](IMPLEMENTATION_PLAN.md#30h1--vehicle-file-format) is next. Device checks remain open. Start with [current status](../DEVELOPMENT_STATUS.md) and check [decisions](../DECISIONS.md).

| Read when | Document |
|---|---|
| Defining boundaries | [Requirements](REQUIREMENTS.md) and [navigation](DIAGNOSTICS_UI.md) |
| Extracting code | [Ownership and execution](ARCHITECTURE.md) |
| Designing persistence | [Research database](RESEARCH_DATABASE.md) and [migration](MIGRATION.md) |
| Choosing blocks for a new vehicle | [Matching and ranking](VEHICLE_MATCHING.md) |
| Planning a capture | [Experiments](EXPERIMENT_ENGINE.md) |
| Adding or changing a car | [Vehicle files](VEHICLE_FILES.md) |
| Choosing a vehicle on Home | [Vehicle selection](VEHICLE_SELECTION.md) |
| Later, not in Alpha 30 | [Online catalogue](VEHICLE_CATALOGUE.md) |
| Updating interpretations | [Definition updates](DEFINITION_UPDATES.md) |
| Starting or finishing a batch | [Implementation ledger](IMPLEMENTATION_PLAN.md) and [acceptance checks](ACCEPTANCE_CRITERIA.md) |

## Reusable prompts

**Completed 30A review prompt for reference**

> Read AGENTS.md and docs/DEVELOPMENT_STATUS.md. Do 30A as a design review only. Map the current screens and actions to the proposed journeys, identify missing decisions and recommend defaults. Preserve the distinction between approved requirements and proposals. Do not edit application code.

**One implementation batch**

> Read AGENTS.md, the handoff and the Alpha 30 ledger. Implement batch [ID] only. Verify prerequisites in the current source and preserve existing evidence. Run its checks, update status, decisions and the ledger, report pending device checks and stop before the next batch.

**Resume interrupted work**

> Compare the recorded handoff with HEAD and the working tree. Identify the last verified step and remaining checks. Continue the unfinished batch only. Flag contradictions with source paths before relying on them.

Add commit, push, branch or APK instructions as needed. Record owner decisions in the repository so future sessions can resume without the conversation.
