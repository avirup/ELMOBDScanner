# Focused experiments and evidence

> **Detailed reference, still in use.** The [current documents](../../archive/README.md) win if they disagree with this one.
>
> **Revised plan:** tests, blocks and references come from [vehicle files](VEHICLE_FILES.md). The runner contains no vehicle details.

## Plan before acquisition

Save a versioned template with purpose, target applicability, selected blocks and fields, independent references, order, time and request budgets, required labels, maximum reference skew, safety checks, retention and stop rules. On start freeze the template and resolved request list into a run. Show unmatched items before proceeding.

| Mode | Acquisition | Evaluate |
|---|---|---|
| Discovery | One bounded pass over eligible candidates, explicit retries only | Valid, negative, unknown, static and skipped counts |
| Focused block | Repeat one block or rotate a short list | Complete payloads/s, changes and gaps. No interpretation claim without a reference |
| Synchronized comparison | Bracket candidate reads with selected references where practical | Timestamp skew, comparable pairs, disagreements and missing regimes |
| Labelled drive | Chosen blocks and references with parked setup and event markers | Independent trips, operating conditions and conflicts |
| Performance comparison | Alternate baseline and candidate strategies under comparable conditions | Valid independent values/s, latency, critical gaps, errors and fallback |

Use the existing scanner safety envelope. Test prerequisites and safety checks may add mandatory requests, which must be disclosed even in focused mode. Refuse a plan that cannot satisfy them. Bound retries and adjust optional slots using measured cost. Never add ordinary background polling. A slow scanner may leave uncovered items. Report actual coverage.

## From hypothesis to source

1. Create an investigation against a block, byte layout and hypothesis. Record expected behaviour and what would contradict it.
2. Capture data across distinct conditions. For example, compare 2103 B5 bit 4 with repeated labelled light states while parked. Control other loads. An unlabelled change is insufficient.
3. Link recordings and replay eligible raw responses locally. Exclude stale reference pairs. Store sample counts, independent ride counts, contradictory examples and missing conditions. Repeating one ride does not create independence.
4. Let the owner defer, approve or reject each supported interpretation revision. Record rationale. A rejection keeps evidence available. Missing evidence remains visible. No universal ride count establishes physical meaning.
5. Compare approved equivalent sources on the same pairing and workload. Verify units, coverage and agreement before comparing speed. For grouped requests require all expected fields and responder validation. Compare individual fallback and record failures. Retain the last safe plan when a candidate fails.

An optimization result is scoped to the tested configuration. It cannot silently add experimental traffic to an ordinary drive. Future automatic source selection must meet [eligibility requirements](REQUIREMENTS.md) and ordinary freshness targets.
