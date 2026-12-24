# Online vehicle catalogue

> **Detailed reference, still in use.** The [current documents](../../archive/README.md) win if they disagree with this one.

**State:** deferred on 24 December 2026. This is a design note for later, not work for Alpha 30. Nothing here has a batch, and the app gets no network code or internet permission. [Decision 025](../../TECHNICAL_DECISIONS.md#decisions-made-on-24-december-2026) only asks that the file format does not stand in the way. For now, files [come with the app](VEHICLE_SELECTION.md#files-that-come-with-the-app) instead. The catalogue supplies [vehicle files](VEHICLE_FILES.md) and nothing else.

## Aim

The owner keeps files for many cars in one public place. A driver connects, finds the file for that car and downloads only that one. The app keeps working offline with the files already installed.

## Two stages

| Stage | How a file reaches the phone | Internet permission |
|---|---|---|
| 1 | The driver opens the catalogue page in a browser, downloads a file and imports it | None |
| 2 | The app reads the list and downloads the chosen file | Needed |

The app has no internet permission today, so it cannot send anything online even by mistake. Stage 2 gives up that guarantee and relies on the rules below instead. Stage 1 needs only the import screen from 30H1 and a place to publish the files. Stage 2 can wait or be dropped.

## Layout

The catalogue is a set of plain files on ordinary web hosting. It needs no server program, database or account.

```text
index.json              list of all cars and files
index.sig               signature of index.json
vehicles/<make>/<file>.json
history/<id>/<version>.json
```

Start with a `vehicles` folder in this repository. Move it to its own public repository before stage 2. That keeps the data licence apart from the app licence, and lets a car be added without an app release.

Each entry in the list holds the file's ID, version, name, cars covered, match details, format, `needs`, size, SHA-256 checksum, licence, test status and download path. Test status is one of:

| Status | Meaning |
|---|---|
| Untested | Prepared from other sources, never tried by the owner |
| Tried | Every request answered as described on at least one real car |
| Withdrawn | Do not use. A reason is given |

## Finding the right file

1. After connecting, the driver opens **Vehicle capabilities → Vehicle file → Look online**.
2. The app downloads the whole list and compares it with the car on the phone.
3. Exact matches come first, then files that need confirmation, then name-only suggestions. The driver can also search by make, model and year.
4. The driver sees the size, status, source and licence, and downloads one file.
5. The usual [checks and review](VEHICLE_FILES.md#importing-and-updating) follow. A download never installs itself.

If nothing matches, the app says so and continues with standard readings.

## Rules for the app

- **Only when asked.** No request at start, in the background, on a drive or during a test. Checking for updates is also a button.
- **Nothing about the car is sent.** Matching happens on the phone. The VIN, calibration, adapter, location and recordings never leave it. The host can still see the phone's network address and which file was downloaded, and the screen says so.
- **One fixed address.** Encrypted connections only, no redirects to other hosts. Limits are 2 MB for the list and 512 KiB for a file.
- **Signed list.** The owner signs `index.json` with a private key kept off the internet. The app holds the public key and a spare. Checksums in the signed list protect each file. Use ECDSA P-256, which Android 8 supports.
- **No going back.** The list has a rising number. The app refuses an older list than the last one it accepted, and shows the date of the list.
- **Safe failure.** A lost connection, wrong checksum or bad signature changes nothing that is installed.
- **Updates.** The app shows the differences. Approvals stay only for fields whose meaning did not change.
- **Withdrawn files.** On the next check the app explains the reason and stops tests that use the file. Recordings remain.

Files chosen from the phone's storage are still accepted. They are marked **Not from the catalogue**, so the owner can test a file before publishing it.

## Preparing and publishing a file

1. Write or convert the file. Record where each part came from and its licence.
2. Run the checker. It is a small desktop command that uses the same checking code as the app, so both always agree.
3. Try it on the car while parked, then on a drive. Set the status.
4. Raise the version, rebuild the list, sign it and publish. Keep earlier versions in `history`.

A published version is never changed. A correction gets a new version. Public vehicle data under other licences can only be used if its terms allow it.

## Left for later

Contributions from other people, automatic reports from the app, paid files and a server program. Each needs its own decision.

## Done when

1. With the network off, every installed file and test works as before.
2. A changed file, wrong signature, older list, oversized reply, redirect and interrupted download are all refused, with the installed version intact.
3. A recorded network trace shows only the list and the chosen file, and no detail read from the car.
4. A new car is added and used without a new app build.
5. A withdrawn file stops its tests after the next check.
