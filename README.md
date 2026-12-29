# ELMOBDScanner

An offline Android scanner for cars, using a low-cost Bluetooth ELM327 adapter. It only reads from the car. It does not clear codes or write to an ECU.

**This branch is a rebuild from scratch.** It now includes connection and discovery, live readings, saved cars, an adapter check, dashboards, offline trip recording, history and export. Phone and car validation is pending. The complete earlier app is on the [`main` branch](https://github.com/avirup/ELMOBDScanner/tree/main).

| Read this | For |
|---|---|
| [Design, decisions and progress](docs/TECHNICAL_DECISIONS.md) | What is being built, why, and how far it has got |
| [Repository guidance](AGENTS.md) | Rules for people and coding assistants working here |

## Build

You need JDK 17 or 21 and Android SDK Platform 35. Set `ANDROID_HOME`, or put `sdk.dir` in an untracked `local.properties` file.

```
bash gradlew :obd-core:test :scanner-engine:test :vehicle-files:test :app:assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/`. It needs Android 8.0 or later, and installs beside the earlier app.

## Use

Park before you start. Pair a Bluetooth Classic adapter in Android’s settings, choose it on Home and tap **Connect**. Open **Live data** for readings or **Garage** for saved cars, fuel and services. Garage also works without a connection. The [adapter check](docs/TECHNICAL_DECISIONS.md#questions-for-the-real-adapter) is under **Settings** and ends the current connection.

After discovery finishes, tap **Record** on Home or Live data. Recording continues with the screen off. Tap **Stop** in the notification or on either screen. Zero RPM or a lost connection starts a five-minute countdown. Fresh positive RPM from the same engine ECU cancels it. Expand **Last trip** on Home to check what was saved.

Open **Trip history** on Home to search by car, date or note. Select a trip to review its graphs, inspect interruptions or compare two summaries. Distance and average speed depend on speed coverage. Save all readings or just the selected channel as CSV or choose ZIP to include a summary. Notes and car details stay on the phone. Stop recording before adding notes or deleting trips.

## Licence

[GPLv3](LICENSE) for the app. Each vehicle file names its own source and licence. The [Hyundai Eon file](vehicle-files/src/main/resources/vehicles/hyundai.eon-0.8-petrol.json) is adapted from [OBDb Hyundai-i10](https://github.com/OBDb/Hyundai-i10) by OBDb contributors and is under [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/).
