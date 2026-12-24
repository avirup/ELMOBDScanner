# Diagnostics interface and journeys

**30A proposal for review.** Preserve Home and ordinary navigation. Opening Diagnostics displays stored context and available actions without transmitting commands.

| Destination | Contents | Current actions to retain or move |
|---|---|---|
| Vehicle diagnostics | Quick fault scan and new or resumed guided session | Fault scan, Before drive, Record drive, After drive and report |
| Vehicle capabilities | Identity, match quality, responder maps, observed support and last verified date | Discovery results, saved capabilities and scanner details. Explicit refresh only |
| ECU research | Discover blocks, inspect a block, design a test, review evidence and manage definitions | ECU research, manufacturer scans, targeted experiments, raw inspection, marked drives, Research review and Vehicle knowledge |
| Polling optimization | Pairing, previous benchmark, baseline comparison and safe fallback | Scanner tools timing tests and group verification. Link to the same result from other screens |
| Diagnostic history | Past sessions, partial results, comparisons and export | Filter existing Recordings by diagnostic links. Maintain a single copy of each file |

Offer **Continue investigation** only if a relevant unfinished investigation exists. Display vehicle match, last result and next missing evidence. For another vehicle, allow offline reading and require a match before running.

## Quick and guided journeys

Quick scan shows supported fault information by ECU with time, status and missing replies. It cannot advance the guided session. Provide a concise empty result only after successful reads.

| Guided step | Output and next action |
|---|---|
| Identify | Confirm current scanner, vehicle evidence, ECU and protocol. Show uncertainties |
| Verify capabilities | Reuse applicable evidence, display gaps and offer optional discovery |
| Before drive | Save stationary faults, readiness, freeze frames, supported operating and electrical values |
| Drive | Review the test plan while parked. Start explicit capture. Display only test text and Stop |
| After drive | Verify target, repeat comparable checks and distinguish missing evidence from changed results |
| Report | Show identity, new or disappeared codes, readiness changes, conditions, trip totals, coverage, interruptions and separate experimental findings. Link originals and export |

## Research journey

Discover → inspect responses and costs → select blocks and references → save experiment → collect labelled runs → review conflicts and missing conditions → approve or reject a versioned interpretation → compare eligible sources. Each stage can be revisited without repeating the full scan.

## Running and recovery states

Before Start show purpose, identity, required conditions, data retained, duration or stop rule, skipped items and why Start may be disabled. During acquisition show operation name, progress, current text results, errors, last reply, optional marker and Stop. Keep interaction minimal while moving. No live gauges or charts. Back must never silently abandon an active test. After completion distinguish saved, partial, failed and cancelled. Offer View results, Export or Retry when applicable.

## Decisions for 30A

Review the five labels, placement of quick scan, whether Back minimizes or prompts to stop, default raw retention for research, limits for parked discovery, and which phone streams a diagnostic drive offers. Recommended defaults are a direct quick scan, explicit exit choice, clearly disclosed raw capture for replay, bounded parked tests and opt-in diagnostic phone streams. Confirm before treating these as requirements. Mockups can follow this review.
