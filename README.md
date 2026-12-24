# ELMOBDScanner

An offline Android dashboard, trip recorder and diagnostic scanner for cars, using a low-cost Bluetooth ELM327 adapter. It is being developed on a 2012 Hyundai Eon and designed to adapt to other cars.

**State:** Alpha 30H1b, an intermediate build that still reports version Alpha 29. Expect unfinished parts. It only reads from the car. It does not clear codes or write to an ECU.

## Documents

| Read this | For |
|---|---|
| [Project overview](docs/PROJECT_OVERVIEW.md) | The idea, what works today and what is planned |
| [Technical decisions and architecture](docs/TECHNICAL_DECISIONS.md) | How it is built, why, and what could be better |
| [Status, bugs and refactors](docs/BUGS_AND_REFACTORS.md) | Current state, known problems and the next action |
| [Repository guidance](AGENTS.md) | Rules for people and coding assistants working here |
| [Archive](docs/archive/README.md) | Detailed specifications, Eon evidence and earlier release notes |

## Build

You need JDK 17 or 21, Android SDK Platform 35 and Build Tools 34.0.0. Set `ANDROID_HOME`, or put `sdk.dir` in an untracked `local.properties` file.

```
bash gradlew :app:assembleDebug
```

The app is written to `app/build/outputs/apk/debug/app-debug.apk`. It needs Android 8.0 or later. Add `-Pdiagnostics=false` for a build without Diagnostics.

## First use

1. While parked, pair the adapter in Android's Bluetooth settings. It must be a Bluetooth Classic model. BLE-only and Wi-Fi adapters do not work.
2. Plug it in, switch on the ignition, open the app and tap **Connect**.
3. When discovery finishes, open **Dashboard** or **Live data** and tap **Record**.
4. Stop and save before unplugging the adapter.

Set everything up while parked, and do not use the phone while driving. Exported files can contain your VIN and location, so check them before sharing.

## Licence

[GPLv3](LICENSE). Hyundai field data is adapted from OBDb under CC BY-SA 4.0. See [the data source](docs/HYUNDAI.md).
