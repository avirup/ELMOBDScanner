# Choosing a vehicle on Home

> **Detailed reference, still in use.** The [current documents](../../archive/README.md) win if they disagree with this one.

**State:** built in [30H4](IMPLEMENTATION_PLAN.md#30h4--choose-a-vehicle-on-home), with the [checks](ACCEPTANCE_CRITERIA.md#30h4-verification) done in simulation only. Decisions [030 and 031](../../TECHNICAL_DECISIONS.md#decisions-made-on-24-december-2026) set the goal. The implementation record lists how the open points were settled.

## Goal

Many vehicle files come with the app. The driver taps the vehicle name on Home and picks a vehicle from the dropdown. The driver's own cars are in that same list. If the connected vehicle does not look like the chosen one, the app warns the driver.

## Vehicle file and local profile

| | Vehicle file | Local profile |
|---|---|---|
| Scope | Global. The same file for everyone | This phone only |
| Holds | Make, model, matching details, requests, fields, suggested engine values | Vehicle number, own name for the car, confirmed engine values, odometer, fuel log, service records, gear ratios, linked identity |
| Comes from | The app, or an import | The driver |
| Changed by | A new file version | The driver, at any time |

A local profile always points to one vehicle file and adds personal details to it. Those details are never written into the file, so an app update can replace the file without touching them. Exporting or sharing a vehicle file never includes them.

## The dropdown

```text
Hyundai Eon  REG 1234  ▾
┌────────────────────────────────┐
│ Search                         │
│ MY VEHICLES                    │
│ ✓ Hyundai Eon 0.8    REG 1234  │
│ ALL VEHICLES                   │
│   Tata Nexon 1.2 petrol        │
│   …                            │
│   Other vehicle                │
└────────────────────────────────┘
```

- It is one list of supported vehicles. Those with a local profile come first, so the driver's own car is quick to find.
- Picking any vehicle uses it at once. There is no form to fill in and no separate step to add a car.
- **Other vehicle** is for a car without a file. It gives standard readings and can also have a local profile.
- Search covers make, model, year, engine, vehicle number and the driver's own name for a car.
- Each entry can show whether its file is a draft, untested or tried on a real car. Imported files appear in the same list.
- The Home header keeps its present look and gains a small arrow. The whole name area is the button, at least 48 dp high, and works with a screen reader and large text.
- Before the first choice it reads **Choose your vehicle**. Connecting and standard readings work without choosing.
- Choosing works offline and sends nothing to the car. If one is already connected, the app compares again with the details it has already read.
- During a trip, a test or a pending start, the list opens but the choice cannot change. It says why.
- Choosing a vehicle does not change the scanner or start a connection.

## Adding personal details

The **Vehicle** screen shows the chosen vehicle. The driver can add the vehicle number and other details there. All of them are optional. Engine values from the file are suggestions to confirm.

The first saved detail, trip or fuel entry creates the local profile. The vehicle then appears under **My vehicles**.

A driver with two cars of the same model can choose **Add another of this model** on the Vehicle screen. Both use the same file, with separate details.

## Remembering the real car

When the connected vehicle exactly matches the chosen file, the app remembers its identity in the local profile without asking. When it can only partly confirm the match, it asks once: **Is this your Hyundai Eon?**

It stores the scrambled form of the VIN that the app already uses, never the VIN itself. It also stores the protocol, ECU address, calibration and supported readings.

## Checking for a mismatch

The check uses only what [generic pairing](VEHICLE_FILES.md#from-pairing-to-extra-readings) already reads. It adds no requests. While a question is open, Home also reads speed to know when the car is parked.

| What the car reports | Result |
|---|---|
| Same VIN, same details | Match. Nothing is shown |
| Same VIN, different calibration | Same car with changed software. A short note, and the file is matched again |
| Exact match with the chosen file, nothing remembered yet | Match. The identity is remembered |
| VIN remembered in another local profile | **Different car.** Offer to switch to it |
| VIN differs from the one remembered here | **Different car.** Offer the vehicle whose file matches, if one is known |
| No VIN, but the protocol, ECU, calibration or supported readings differ from those remembered | **May be a different car** |
| The calibration is listed only in a file for another model | **May be a different car.** Name that model |
| No VIN, same details | Match, marked **confirmed by you** |
| An incomplete reply, or more than one ECU and no clear identity | **Could not check.** This is not a mismatch |

A calibration missing from the chosen file is not a mismatch. The file may simply not list it yet.

Two cars of the same model without a VIN can look identical. The app cannot tell them apart and says so on the Vehicle screen.

## The warning

> **This may not be your Hyundai Eon**
> The connected vehicle looks like a Tata Nexon petrol.
>
> **Switch to Nexon** · **It is my Eon** · **Decide later**

| Choice | Effect |
|---|---|
| Switch | Selects that vehicle, with its local profile if it has one |
| It is my Eon | Remembers the new details after a second confirmation. Needed after an ECU replacement |
| Decide later | Keeps a small **Not confirmed** mark on Home |

Until the driver decides:

- Connection, standard readings, fault scans and trips keep working. A trip is never blocked or lost.
- New trips are saved as **Unassigned**. They can be given to a car later in Recordings. The original trip files do not change.
- No manufacturer request is sent, and tests that use a vehicle file stay unavailable.
- Fuel estimates, gear display and saved polling settings of the chosen car are not used.
- Its odometer, fuel log, approvals and evidence are not changed.

The full warning appears only when speed is known to be zero and no trip is running. Otherwise Home and Dashboard show the small mark, and the question waits.

Choosing a vehicle never unlocks requests by itself. The [matching rules](VEHICLE_FILES.md#matching-a-car) still decide. The choice does count as picking the vehicle by name for a confirmed match.

## Files that come with the app

- Keep them in `vehicles/` at the top of the repository. The build copies them into the app, so the source code itself still names no car.
- The build checks every file with the same checker as the import screen. One invalid file stops the build.
- The build also makes a short list of names and matching details. The app reads that at start and opens a full file only when needed.
- One hundred typical files need about 1 to 5 MB before the app package compresses them. No internet permission is needed.
- An app update can bring newer versions. Approvals stay only for fields whose meaning did not change. An imported file with a higher version stays in use. Older versions remain available to restore.
- A model is added only with a stated source and a licence that allows sharing. With no manufacturer data, a draft can still offer a name and engine values. **Do not fill gaps with guesses to increase the number of cars.**
- Settings lists the source and licence of every file. OBDb asks people to contact them before shipping its data in a product, so do that before giving the app to others.

## What stays separate for each local profile

| Each local profile | Shared by all vehicles |
|---|---|
| Vehicle number, own name, confirmed engine values, odometer | App settings and theme |
| Fuel log, service records, reminders | Paired scanners |
| Gear ratios and fuel calibration | Dashboard layouts |
| Approvals, evidence and polling settings | Vehicle files |
| Trips and tests, by profile ID | |

A dashboard item that a vehicle does not support shows a dash. Separate layouts for each vehicle can come later.

The details already on the phone become the first local profile. The app asks once which vehicle they belong to. Deleting a local profile returns the vehicle to the general list, asks what to do with its trips and keeps them by default. The vehicle file stays.

## Done when

1. With two local profiles, switching changes every item in the left column above and nothing in the right one.
2. Each row of the mismatch table gives the stated result with a simulated car.
3. While a mismatch is open, the requests sent are the same as for an unknown car.
4. A trip started during a mismatch is saved in full, stays unassigned and can be given to a car later.
5. No warning covers the screen while the car is moving or its speed is unknown.
6. The list with 200 made-up files opens and searches without a visible delay on the owner's phone.
7. The build without Diagnostics also remembers vehicles and warns about a mismatch.
8. Replacing a vehicle file with a newer version leaves every local detail unchanged, and an exported file contains none of them.
9. A vehicle can be picked from the list and used without entering anything.
