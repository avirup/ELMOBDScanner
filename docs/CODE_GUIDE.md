# Code guide

A manual for reading the ELMOBDScanner code, written one stop at a time. Each stop explains one file or a small group: what it is for, how it works and why it is built that way. The same files get detailed comments as we reach them. It assumes no knowledge of Kotlin or threads, and explains both as they come up.

New stops are added at the end of [The stops](#the-stops), and new words to the [glossary](#glossary). For what the app does and why, see the [project overview](PROJECT_OVERVIEW.md) and [technical decisions](TECHNICAL_DECISIONS.md).

## The big picture

The app sends short text commands to a Bluetooth adapter plugged into the car. It turns the replies into readings, then shows or records them. This guide follows a reading along that path.

| Part | What it covers | Main files | Progress |
|---|---|---|---|
| **1. Talking to the adapter** | Sending a command and getting a reply | `ScannerExchange`, `ScannerConnection`, `ScannerSettings` | [Stop 1](#stop-1-scannerexchangekt) done |
| **2. Understanding replies** | Turning `41 0C 1A F8` into 1726 rpm | `Telemetry`, `MeasurementCatalogue`, `ResponseDecoding` | |
| **3. Connecting to a car** | Finding out what the car supports | `ConnectionController`, `DiscoveryController`, `AdapterLink` | |
| **4. Live values** | Choosing what to ask for next | `LivePreview`, `Adaptive`, `LiveWindow` | |
| **5. Recording trips** | Saving safely, even after a crash | `CaptureController`, `CapturePipeline`, `RecordingService` | |
| **6. Screens** | What you see and tap | `MainActivity`, `Launcher`, `Dashboard`, `History` | |
| **7. Diagnostics and vehicle files** | Tests and car-specific data | `DiagnosticsController`, `VehicleTestRunner`, the `vehicle-files` module | |

The table names the main files only. There are 98 Kotlin files, and the smaller ones are covered beside the main file they support.

## The stops

### Stop 1: ScannerExchange.kt

[Open the file](../app/src/main/java/com/avirup/elmobdscanner/ScannerExchange.kt)

**Purpose:** describes one question and answer with the adapter. It does not use Bluetooth itself. `ScannerConnection.kt` does that, using the three types defined here.

#### How the conversation works

Asking for engine speed looks like this:

```
App sends:      010C
Adapter sends:  41 0C 1A F8 >
```

The `>` is called the prompt. It means "I'm finished, ask me something else".

Replies do not say which command they belong to, so the app only ever has one question waiting. Much of the design follows from that.

#### The three types

| Type | What it is |
|---|---|
| `ScannerOwner` | Who is using the adapter. Only one owner can have it at a time |
| `PromptSlot` | A question still waiting for its answer |
| `ScannerExchange` | The finished result: what was asked, the raw reply, and when each happened |

The owners are:

| Owner | Used for |
|---|---|
| `IDENTIFICATION` | The first "who are you?" command (`ATI`) after connecting |
| `DISCOVERY` | Finding out which readings the car supports |
| `PREVIEW` | Live values when nothing is being recorded |
| `RECORDING` | An ordinary trip |
| `DIAGNOSTICS` | A test started from the Diagnostics screens |

#### How two threads meet in a PromptSlot

1. The worker thread creates a slot, sends the command and waits on `result`.
2. The reader thread listens to Bluetooth. When it sees `>`, it calls `receive()` with the text that came before it.
3. That completes `result`, which wakes the worker up with a finished `ScannerExchange`.
4. If the link drops or time runs out, `fail()` wakes the worker with an error instead.

Whichever happens first wins. Later attempts to complete the same slot are ignored.

#### What counts as a failure

| What happened | Result |
|---|---|
| The car's data arrives | Success |
| `NO DATA` or `?` arrives | Also success. The adapter did answer, and other code decides what the answer means |
| A prompt arrives with no text | Ignored, and the app keeps waiting. `ATI` is the exception, where a blank answer is accepted |
| The link drops, or the deadline passes | Failure. The app closes the whole connection |

Closing the connection after a timeout may look harsh. The reason is that a late reply could be mistaken for the answer to the next question.

#### How other files use it

This file defines types. On its own it does nothing until other code creates objects from them.

| Type | Who uses it |
|---|---|
| `ScannerOwner` | Any part that wants the adapter names itself with one of these: `DiscoveryController`, `LivePreview`, `CaptureController` and `ConnectionController` |
| `PromptSlot` | Only `ScannerConnection`, which creates one for each command |
| `ScannerExchange` | Created by a `PromptSlot` when the reply arrives, then passed back to whoever sent the command |

#### Kotlin in this file

**A class is a design, and an object is a thing made from it.** `PromptSlot` is written once, but the app makes a new `PromptSlot` object for every command. You *create* an object from a class, and you *call* a function:

```kotlin
val slot = PromptSlot(...)            // create an object
slot.receive("41 0C 1A F8", now)   // call one of its functions
```

- **`val` and `var`:** a `val` is set once and never changes. A `var` can change later. `writeFinished` is a `var` because it starts as false and becomes true.
- **`fun`** starts a function, which is a piece of code with a name.
- **`name: Type`** says what kind of value something holds. `command: String` is text. `sentMs: Long` is a whole number.
- **`enum class`** is a fixed list of choices. A `ScannerOwner` can only be one of the five listed.
- **`data class`** is a class that mainly holds values. `ScannerExchange` is one. `PromptSlot` is an ordinary class because it also does work while it waits.

#### Threads in this file

A thread is a worker that follows instructions one at a time. An app can have several working at once. Waiting for Bluetooth can take seconds, and if the thread that draws the screen did the waiting, the app would freeze. So other threads do it.

Think of a restaurant kitchen. One person places an order and waits by the counter. Another cooks, and puts the plate on the counter when it is ready. `PromptSlot` is the counter:

| Kitchen | Code |
|---|---|
| The person waiting | The worker thread that sent the command |
| The cook | The reader thread listening to Bluetooth |
| The counter | `PromptSlot.result` |
| The plate | The finished `ScannerExchange` |
| "Sorry, we're out" | `fail()` |

#### Details worth remembering

- **Times** count milliseconds since the phone started, not the time of day. That clock never jumps when the phone corrects its date, so `latencyMs` (received minus sent) is always safe to calculate.
- **`raw`** is the text exactly as it arrived. Decoding happens later, in other files.
- **No Android code** is used here, so this file can also run on an ordinary computer.

## Glossary

| Word | Meaning | First seen |
|---|---|---|
| **ELM327** | The type of chip, or a copy of it, inside the adapter. It turns text commands into messages the car understands | Stop 1 |
| **AT command** | A command for the adapter itself, such as `ATI`. Commands such as `010C` go to the car | Stop 1 |
| **Prompt** | The `>` character that ends every reply | Stop 1 |
| **Exchange** | One command and its reply | Stop 1 |
| **Latency** | The time from sending a command to receiving the prompt | Stop 1 |
| **Thread** | A line of work that runs alongside others. One can wait for Bluetooth while another keeps the screen responsive | Stop 1 |
| **Class and object** | A class is a design. An object is one thing made from it | Stop 1 |
| **`val` and `var`** | Kotlin for a value that never changes, and one that can | Stop 1 |
| **`fun`** | Kotlin for a function, a named piece of code that you can call | Stop 1 |
| **`enum class`** | Kotlin for a fixed list of choices, such as `ScannerOwner` | Stop 1 |
| **`data class`** | Kotlin for a class that mainly holds values, such as `ScannerExchange` | Stop 1 |
| **`internal`** | Kotlin for "usable only inside this module", which here means the app | Stop 1 |
| **`CompletableFuture`** | A box that starts empty. One thread waits for it to be filled, and another fills it with a result or an error | Stop 1 |
| **`@Volatile`** | Makes a change by one thread visible to the others straight away | Stop 1 |
