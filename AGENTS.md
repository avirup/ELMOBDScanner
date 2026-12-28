# Working on the ELMOBDScanner rebuild

This branch, `rebuild`, is a fresh start. The old app is on `main` and is a reference only.

## Before you change anything

1. Read [design, decisions and progress](docs/TECHNICAL_DECISIONS.md). It is the only planning document on this branch.
2. Check git status, branch and the relevant code. A plan or an earlier report is not proof that something was built.
3. Follow the user's current request. Work on one step at a time, and do not start the next one unasked.
4. To see how the old app behaved, use `git show 9eb7e0f:<path>`. Do not copy its code without checking it against the new design. The rules in its `AGENTS.md` do not apply here.

## Engineering rules

- The [seven rules](docs/TECHNICAL_DECISIONS.md#rules) and the [decision table](docs/TECHNICAL_DECISIONS.md#decisions) are binding. Ask before changing one, then record the change.
- The app works offline and only reads from the car. Never add a way to clear codes, write, unlock or drive anything.
- `obd-core` and `scanner-engine` never import Android. No source file outside `vehicle-files` data names a particular car.
- Keep missing, stale and zero apart. Never invent ECU data or requirements.
- Privacy applies to what leaves the app. Exports, shared reports, tests and documents never hold a VIN, Bluetooth address or location. The app's own logs and storage may hold them, so add no hiding there unless the user asks.
- Keep files small and comments short. Explain why, not what.

## Finish and hand off

- Run tests and compile checks only when the user asks. The commands are `bash gradlew :obd-core:test :scanner-engine:test :vehicle-files:test` and, for `app`, `:app:compileDebugKotlin`, which makes no APK. JDK 17 or 21 and Android SDK 35 are needed.
- When they were not run, say so plainly in the reply, the commit and the check table.
- Build an APK only when the user asks for one. Do not run emulators or test the APK. The user does that on a phone.
- Add or update tests for changed behaviour. A simulated pass is not a hardware pass, so report the two separately.
- When an APK is requested, raise `appBuild` in `gradle.properties` first and add the build to the build table.
- Update the progress, file and check tables in the design document in the same commit.
- Commit and push when asked. Do not merge into `main` without permission.
