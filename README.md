# ELMOBDScanner

An offline Android scanner for cars, using a low-cost Bluetooth ELM327 adapter. It only reads from the car. It does not clear codes or write to an ECU.

**This branch is a rebuild from scratch.** So far it contains one tool, an adapter check. The complete earlier app is on the [`main` branch](https://github.com/avirup/ELMOBDScanner/tree/main).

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

Pair a Bluetooth Classic adapter in Android's settings first. Then follow [how to run the adapter check](docs/TECHNICAL_DECISIONS.md#questions-for-the-real-adapter). Park before you start.

## Licence

[GPLv3](LICENSE)
