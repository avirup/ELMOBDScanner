# New vehicle selection and ranking

> **Detailed reference, still in use.** The [current documents](../../archive/README.md) win if they disagree with this one.
>
> **Revised plan:** the fixed Eon target described below is replaced by the match in a [vehicle file](VEHICLE_FILES.md) during 30H.

The catalogue answers which reviewed requests might apply. Local observations establish what this ECU answered. Pairing evidence describes how efficiently this scanner obtained those answers. Keep all three questions separate.

## Build a shortlist

1. Reuse the current standard discovery snapshot. Record protocol, responder addresses, support maps and available identity such as VIN-derived vehicle key, ECU name and calibration. Missing identity stays unknown. Keep ambiguous responders separate.
2. Start with supported standard references. Match reviewed catalogue entries by protocol, addressing, module, hardware and calibration constraints. Exclude any explicit contradiction even when the model name matches.
3. Prefer exact ECU and calibration matches, then explicitly compatible ECU families. Make/model/year hints can suggest an investigation but cannot authorize a request alone. A device name, generic firmware string or common CAN address is insufficient.
4. If no applicable manufacturer definition exists, offer standard discovery and show missing evidence. Do not try Eon requests on an unknown car. A later reviewed catalogue can add candidates without changing the app when the existing runner supports them.
5. For eligible candidates, prioritize the user's goal, useful independent references, unanswered questions, relevant previous successes and low expected cost. Deprioritize repeated blanks, static blocks already sampled, recent failures and expensive redundant sources. Use stable request ID for ties. Display the reasons and exclusions.
6. Present the exact scope and budget before an explicit parked scan. Limit commands to reviewed read-only operations supported by the runner. No address sweeping, writes, security access or changing sessions. Recheck the target at execution.

Example — a previously successful 2102 on a matching Eon can rank highly for injection research. A replacement adapter needs fresh timing evidence. A different calibration requires an applicability check. Neither case proves that a word is injector duration.

## Classify each observation

| Result | Treatment |
|---|---|
| Expected service, responder and structure | Record positive support. Preserve legitimate zero and constant values |
| Repeated filler or unchanged payload | Flag as possibly blank or static. Sample again under relevant changed conditions |
| Negative ECU reply | Store service and reason separately. Distinguish temporary conditions from explicit unsupported responses |
| NO DATA, busy or unavailable | Record uncertainty, bounded backoff and explicit retry eligibility |
| Wrong responder, truncated, malformed or ambiguous | Retain evidence, exclude from decoding and positive counts |
| Missing prompt or transport loss | End live test safely, mark communication failure and require recovery before retry |
| Budget exhausted or missing prerequisites | Mark skipped with reason. No negative capability inference |

Maintain distinct **definition confidence** A standard, B validated manufacturer, C validated calculation, D experimental, E undecoded and X unusable, alongside **observed support**, **local decision**, **freshness** and **polling cost**. Ranking a research candidate highly cannot promote its confidence. Keep X scoped to the demonstrated limitation. Reconsider on relevant vehicle, protocol, definition or condition changes.

## 30E implementation

VehicleMatching.kt consumes accepted support pages by responder and keeps the ordinary discovery union for existing callers. A VIN-derived vehicle identity survives adapter replacement. Provisional matches can identify an exact ECU calibration for research while vehicle-specific approvals, saved polling plans and reconnect still require their own keys. Confirmation details stay in memory pending the Alpha 32 workflow.

The current comparison runner supports the reviewed Eon active blocks. No additional family mappings are documented. VehicleKnowledge shares the target checks and remains passive. The Capabilities report shows standard references by source, the eligible comparison blocks and default references, or a reason for exclusion. The parked confirmation uses the same block limit as the runner. Selection order and execution checks remain in the existing runner.

See [T07 host checks and device follow-up](ACCEPTANCE_CRITERIA.md#30e-verification).

## 30F implementation

The existing Capabilities report explains the shortlist. The parked benchmark confirmation shows the selected subset in execution order with references and read limits. Selecting standard references prioritizes blocks whose automatic references match those selections. Manual overrides still apply to sampling. The runner rechecks stationary idle and calibration. No new commands, permissions or discovery writes are required.

The ranking uses up to 12 recent attempts per block from available, ended diagnostic sessions for the same VIN-derived vehicle, protocol, ECU and calibration. Provisional connections use catalogue information alone. Only default-configured parked block trials on the exact pairing contribute timing. History refreshes at discovery and after diagnostics.

The initial weights are a scheduling heuristic. Each matching goal adds 100 points, each available independent reference adds 3 and untested blocks get 8. A structurally usable reply adds 5 up to 15 total. Each unchanged reply costs 3, each filler costs 6 and other unsuccessful replies cost 5 each. Mean cost deducts one point per 10 ms up to 20. Command ID breaks ties. Verify these weights on hardware before tuning them.

Diagnostic transactions retain the existing CSV and attempt keys. The outcome column stores the class and, for negative replies, the service and reason as separate hex tokens. Unchanged data compares successive usable payloads within one capture and responder. Standard zero is valid. All-zero or all-FF manufacturer payloads are possible filler. Raw unknown data stays in the recording. No ranking changes a field definition, approval, or ordinary polling plan.

Skipped coverage uses a zero-cost SKIPPED row with the reason in the stage column. Skips and interruptions are excluded from ranking. Explicit unsupported replies end that block, other failures back off within the original budget and three consecutive failures stop sampling the block. A transport failure ends the test. Retry requires a new start.
