# Decision record

> **Archived.** Kept for history. Start with the [current documents](README.md).

These are product constraints for future work. Check [implementation status](DEVELOPMENT_STATUS.md) separately. Preserve decisions when superseded and link the replacement with its rationale.

| ID | Decision | Reason and consequence |
|---|---|---|
| 001 | Offline Android with local history and exports | An inexpensive adapter and spare phone must work without a subscription or network. |
| 002 | Generic engine with scoped vehicle definitions | Eon observations cannot establish support on another ECU. Match applicability before use. |
| 003 | One physical scanner owner and one exchange at a time | Prevent interleaved replies, competing readers and late responses entering a new operation. |
| 004 | Exclusive diagnostic acquisition | Supersedes the shared-drive design. Every test controls traffic. Ordinary preview, dashboard, Live Data, recording and auto-start cannot run alongside it. Show text results and stop controls. |
| 005 | Keep ordinary discovery short | Revision 5 supersedes the hard five-second cutoff. Show working data progressively. Keep extended surveys and benchmarks opt-in. |
| 006 | Separate confidence, support, approval and freshness | A positive reply proves little about its units. Each newly interpreted dashboard measurement requires owner approval and eligibility checks. Preserve compatible layouts. |
| 007 | Preserve original samples, timestamps and decoder versions | Replay produces derived evidence. Keep recoverable files, CSV and ZIP compatibility and explicit gaps. |
| 008 | Separate vehicle knowledge from pairing performance | A different scanner can change grouping, timing and recovery. Revalidate optimizations on the actual combination. |
| 009 | Reviewed offline definitions first | Import data through a bounded decoder. Plan for online distribution later. Local review decisions stay local. |
| 010 | Keep the demo open | Separate basic faults, advanced diagnostics, research, reporting and optimization by responsibility. Commercial packaging remains undecided. |
| 011 | Simplify ordinary screens | Preserve Home layout, three dashboards and missing widgets. Use ordered Live Data with inline trends and tap for detail. GPS alone defaults on among optional phone sensors with permission. |
| 012 | [30A Diagnostics journeys](alpha-30/DIAGNOSTICS_UI.md) | Keep quick scanning independent of guided work. Consolidate duplicate routes and reuse Recordings for offline history. |
| 013 | [30A acquisition defaults](alpha-30/REQUIREMENTS.md#30a-design-decisions) | Make cancellation explicit, retain local replay evidence by default, opt into each diagnostic phone stream separately and bound parked discovery. Validate the initial budget on hardware. |

See [Revision 5](CONNECTION_AND_LIVE_DATA_REQUIREMENTS.md) and [Alpha 30](alpha-30/REQUIREMENTS.md). Database layout and ranking rules remain subject to review.
