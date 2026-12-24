# Working on ELMOBDScanner

## Resume from evidence

1. Read [status, bugs and refactors](docs/BUGS_AND_REFACTORS.md). Inspect git status, branch, HEAD, pending changes and the relevant code. A fresh checkout of main may predate work. Establish the intended base before editing. Preserve unrelated edits.
2. Read the [project overview](docs/PROJECT_OVERVIEW.md) and [technical decisions and architecture](docs/TECHNICAL_DECISIONS.md). Suggestions there are not decisions. The [archive index](docs/archive/README.md) lists the detailed specifications still in use. The three current documents win if they disagree with the archive. For Alpha 30, follow the [batch plan](docs/archive/alpha-30/IMPLEMENTATION_PLAN.md) and only the linked specifications needed for the task.
3. Check prerequisites and the implementation behind each claim. Report material discrepancies. A proposed design, mockup, estimate or previous completion report is insufficient evidence of implementation. Avoid inventing missing requirements or ECU data.
4. Follow the current user request. Planning, audits and documentation changes leave app code alone. For implementation, complete the assigned batch and its integration without silently changing product policy. Record unresolved decisions and keep conservative existing behaviour.

## Engineering constraints

- Preserve offline Kotlin/Compose operation and existing application identity. Keep Android UI state responsive. One physical scanner owner, one outstanding exchange. Use ScannerConnection and its lease for every command.
- Separate ordinary monitoring from live Diagnostics. A test owns its schedule, sensor choices, results and evidence. A running or pending trip blocks tests. Keep generic modules vehicle-independent.
- Preserve CSV, compressed sidecars, exports, history, recovery checkpoints, definition versions and local decisions. Never rewrite original rides during analysis. Preserve missing, stale and zero as distinct cases. This covers all storage created since 30H3. Recordings from earlier versions are never opened, and are deleted only when the driver chooses.
- Keep experiments read-only and bounded. Vehicle files may list read requests only within the [fixed request limits](docs/archive/alpha-30/VEHICLE_FILES.md#what-a-file-may-ask-the-app-to-send): approved read services, a matching car, tests the driver starts, and timing set by the app. No other imported commands, executable formulas or automatic promotion of hypotheses. Protect identifiers, raw recordings, location and secrets. Keep the demo open. No accounts, payments, uploads or new infrastructure without an explicit scope change.

## Finish and hand off

- For code changes, build with JDK 17, Android SDK 35 and `bash gradlew :app:assembleDebug` from the repository root. Use compatible local Gradle 8.9 if necessary. Review the diff and run focused checks for affected behaviour. Follow the [acceptance matrix](docs/archive/alpha-30/ACCEPTANCE_CRITERIA.md). Keep testing lean. Report build blockers and outstanding device checks accurately.
- For documentation only, validate links, paths and consistency. Avoid unrelated version bumps or APK builds.
- At batch boundaries update status, the batch ledger, relevant decisions and outstanding checks. Record actual evidence and next action. Commit and push when requested, verify the intended remote branch, and report the commit. Do not silently merge work into main.
