# Code guide

A manual for reading the ELMOBDScanner code, written one stop at a time. Each stop explains one file or a small group: what it is for, how it works and why it is built that way. The source files from stops 1 to 9 also have detailed comments. From stop 10 on, the explanations are only in this guide. It assumes no knowledge of Kotlin or threads, and explains both as they come up.

New stops are added at the end of [The stops](#the-stops), and new words to the [glossary](#glossary). For what the app does and why, see the [project overview](PROJECT_OVERVIEW.md) and [technical decisions](TECHNICAL_DECISIONS.md).

## The big picture

The app sends short text commands to a Bluetooth adapter plugged into the car. It turns the replies into readings, then shows or records them. This guide follows a reading along that path.

| Part | What it covers | Main files | Progress |
|---|---|---|---|
| **1. Talking to the adapter** | Sending a command and getting a reply | `ScannerExchange`, `ScannerConnection`, `ScannerSettings` | [Stop 1](#stop-1-scannerexchangekt) done, [Stop 2](#stop-2-scannerconnectionkt) and [Stop 3](#stop-3-scannersettingskt) done |
| **2. Understanding replies** | Turning `41 0C 1A F8` into 1726 rpm | `Telemetry`, `MeasurementCatalogue`, `ResponseDecoding` | [Stop 4](#stop-4-telemetrykt), [Stop 5](#stop-5-measurementcataloguekt), [Stop 6](#stop-6-monitordatakt) and [Stop 7](#stop-7-responsedecodingkt) done |
| **3. Connecting to a car** | Finding out what the car supports | `Discovery`, `VehicleMatching`, `ConnectionController`, `DiscoveryController`, `AdapterLink` | Stops [8](#stop-8-discoverykt), [9](#stop-9-vehiclematchingkt), [10](#stop-10-connectioncontrollerkt), [11](#stop-11-discoverycontrollerkt) and [12](#stop-12-adapterlinkkt) done |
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

### Stop 2: ScannerConnection.kt

[Open the file](../app/src/main/java/com/avirup/elmobdscanner/ScannerConnection.kt)

**Purpose:** owns the Bluetooth link to the adapter. It is the only file that sends commands or receives replies, so every reading in the app passes through it.

The file does two jobs, so this stop has two parts: opening the connection, then sending commands through it.

#### Part 1: opening the connection

When you tap Connect, `ConnectionController` creates a `ScannerConnection` and calls `open()`. The app can also do this by itself, for example to reconnect during a trip. Then:

1. A new thread starts, and `open()` returns straight away so the screen stays responsive.
2. That thread calls `socket.connect()` and waits. A timer gives up after 15 seconds.
3. Once connected, it starts a second thread, the listener.
4. It sends `ATI`, which asks the adapter who it is, and waits up to 5 seconds.
5. The listener collects the reply and hands it over through a `PromptSlot`, as in Stop 1.
6. The state becomes `READY`, and other parts of the app can use the adapter.

A connection is used once. If the link drops during a trip, the app creates a new `ScannerConnection`, so nothing left over from the old link can cause confusion.

#### The threads and what each one does

| Thread | Job | Lives for |
|---|---|---|
| `ELM-connect` | Connects, then sends `ATI` | A few seconds |
| `ELM-reader` | Listens for letters until it sees `>` | The whole connection |
| `ELM-deadline` (two of them) | Run the timers | As long as the app runs |

After this, commands are sent from whichever part of the app is using the adapter. Part 2 covers that.

#### Blocking, and how a stuck thread is freed

`connect()` and `read()` are *blocking* calls: the thread stops on that line until something happens. That could be forever if the adapter loses power at the wrong moment, and a stuck thread cannot rescue itself.

So another thread closes the socket. The blocked call then fails with an `IOException`, and the stuck thread carries on into its error handling. This is why the timers close the connection instead of only setting a flag.

#### Why the listener is a separate thread

It is easy to think the listener is there to stop the app freezing. It isn't. The screen has its own thread, the main thread, and `open()` already moved the slow work off it. If the connecting thread did the listening, the screen would still work.

The listener is separate for three other reasons:

1. **It has to outlive the connecting thread.** That thread finishes once the adapter has identified itself. Someone must keep listening for the whole connection, whichever thread sends the next command.
2. **It notices a lost link straight away.** The listener is always waiting on `read()`, even when no command is running. If the adapter is unplugged between commands, `read()` fails and the app finds out then, not at the next command.
3. **The sender can wait with a time limit.** `read()` has no time limit of its own. By leaving that to the listener, the sender can wait at the `PromptSlot` instead, where it can give up at the deadline.

| Thread | If it is blocked |
|---|---|
| Main thread | The app freezes. This must never happen |
| `ELM-connect` | Fine. The screen keeps working |
| `ELM-reader` | Fine. Waiting is its whole job |

#### Why there is a lock

The threads share a few variables, such as `state` and `pending`. Suppose the 15 second timer fires at the moment Bluetooth connects. One thread would be marking the connection as failed while the other marks it as connected.

`synchronized(lock) { ... }` prevents this. It works like the only key to a room: a thread takes the key, does its work and gives it back. Any other thread that needs the key waits. Whichever thread gets there second sees what the first one did, and can stop.

The key is held only for quick changes, never while waiting for Bluetooth. Otherwise every other thread would be stuck outside too.

#### Kotlin in this part

- **`?` after a type** means the value may be missing. `PromptSlot?` is a `PromptSlot` or `null`, which means nothing. Kotlin makes you deal with the missing case before using it.
- **`?.`** means "only if it is not null". `pending?.receive(...)` does nothing when no command is waiting.
- **Passing a function:** `connected: () -> Unit` means "give me a function to call later". It takes nothing and returns nothing. This is often called a callback, like leaving your number so someone can ring you with news.
- **`{ ... }` after a call**, as in `thread { ... }`, passes that block of code as a function. Here it becomes the new thread's instructions.
- **`try`, `catch` and `finally`:** try something, catch the error if it fails, and finally do the tidying up either way.
- **`companion object`** holds things shared by all objects of a class, such as the timers.

#### Part 2: sending commands

The listener is always running, so what stops two parts of the app from sending commands at once? Two checks:

1. **Only one part can have the adapter.** That is the *lease*.
2. **Only one command can be waiting.** That is the `pending` slot.

#### Borrowing the adapter

A lease is permission to use the adapter, like a borrowed library book. There is only one copy.

```kotlin
val lease = link.acquire(ScannerOwner.PREVIEW) ?: return   // borrow it, or give up
val reply = lease.exchange("010C", 5_000)                  // ask for engine speed
lease.release()                                            // give it back
```

- **`acquire()`** returns a lease, or `null` if someone else has the adapter. It never waits.
- **`exchange()`** belongs to the lease. Code without a lease has no way to send a command.
- **`release()`** gives the adapter back.

| Who | How long they keep it |
|---|---|
| Live preview | One command at a time. This lets a trip or test get in quickly |
| Discovery | The whole scan |
| A trip or test | Until it ends, or the connection is lost |

#### What `exchange()` does

1. Checks that this lease still holds the adapter and nothing else is waiting. Then it reserves the slot.
2. Starts a deadline timer.
3. Writes the command, followed by `\r`, which works like the Enter key.
4. Waits at the `PromptSlot` until the listener delivers the reply.
5. Empties the slot, ready for the next command, and returns the reply.

If any step after the first fails, the whole connection is closed. The app can no longer be sure what the adapter will say next, so starting again is the only safe choice.

How long it waits depends on the command:

| Command | Limit |
|---|---|
| The first question to the car (`0100`). The adapter may have to try several protocols | 35 seconds |
| Other discovery commands, trips and tests | 10 seconds |
| `ATI`, and live preview | 5 seconds |
| Changing adapter settings | 4 seconds |

#### Does the connection stay open?

Yes, as long as replies arrive in time. One connection normally carries every command of a whole trip.

| What happened | The connection |
|---|---|
| Reply in time | Stays open. The timer is cancelled, the slot is emptied and the next command can go |
| `NO DATA` or `?` in time | Stays open. The adapter did answer |
| No reply by the deadline | Closed. A late reply could be mistaken for the next command's answer |
| Link lost | Closed. There is nothing left to talk to |

Closing the connection and returning the lease are different things. `release()` only lets another part of the app have a turn, on the same open connection.

#### Giving it back

Trips and tests may change the adapter's settings. `release()` puts them back first, so whoever borrows it next finds it as expected. If that fails, the connection is closed.

Live preview skips this step, because it borrows the adapter again a moment later and wants the same settings.

#### How a connection ends

Everything that can end a connection goes through one function, `terminate()`:

| Cause | Called by |
|---|---|
| You disconnect | `close()` |
| The adapter is unplugged | The listener |
| Connecting takes over 15 seconds | The connection timer |
| A reply is too late | The deadline timer, or the sender |

Unplugging the adapter can trigger more than one of these at nearly the same moment. The first to take the lock does the work: it cancels every lease, wakes the waiting sender with an error and closes the socket. The others see that it is done and return.

The first few lines of `terminate()` look odd until you know this. Each one asks whether the call is out of date. For example, a reply may arrive just before its timer fires. The timer must then leave the connection alone.

#### Kotlin in part 2

- **`?: return`** means "if it is null, do this instead". Here, stop if the adapter could not be borrowed.
- **`===` and `!==`** ask whether two names refer to the very same object. An old lease is a different object from the current one, so it is refused.
- **`inner class`** is a class inside another one. A lease can use the private variables of the connection it came from.
- **`private`** means only this class can use it. **`override`** means this function was promised by another type. `Closeable` promises a `close()`.
- **`throw`** reports an error by stopping the function. The nearest matching `catch` handles it.
- **`fun name() = ...`** is a short form for a function that only works out one value.

### Stop 3: ScannerSettings.kt

[Open the file](../app/src/main/java/com/avirup/elmobdscanner/ScannerSettings.kt)

**Purpose:** remembers which settings the adapter has now, and puts them back after a trip or test.

#### The problem it solves

The adapter has settings of its own, such as how long to wait for the car. It keeps each one until it is changed again or reset.

Suppose a test tells the adapter to listen to one ECU only, and nobody undoes it. The next trip asks for engine speed, the engine ECU answers, and the adapter ignores the answer. Readings go missing, and nothing says why.

#### How it works

It is like the checklist a hotel uses for a room:

| Step | Hotel | Code |
|---|---|---|
| Decide what normal looks like | Photograph the tidy room | `discovered()` saves the `baseline` |
| Notice changes | Note what each guest moves | `observe()` updates `values` |
| Put it right | Move back only what differs | `restore()` compares the two and sends commands |

`observe()` is called for every reply by `exchange()` from Stop 2, so no change can be missed. `restore()` is called by `release()`, before the adapter is given back.

#### An example

| Moment | `values["ATST"]` | `baseline["ATST"]` |
|---|---|---|
| After discovery | nothing | `ATST00` (the normal wait) |
| A test sends `ATST0A` and gets `OK` | `ATST0A` (40 ms) | `ATST00` |
| The test ends. They differ, so `restore()` sends `ATST00` | `ATST00` | `ATST00` |

#### The settings it tracks

| Command | What it controls |
|---|---|
| `ATSH` | Which ECU the request is addressed to |
| `ATCRA`, undone by `ATAR` | Listen to one ECU only |
| `ATST` | How long to wait for the car, in steps of 4 ms. `0A` is 10 in hexadecimal, so 40 ms |
| `ATAT` | Let the adapter shorten that wait by itself |
| `ATSP` | Which protocol the car uses |
| `ATFCSM` | How to ask the car for the rest of a long reply |
| `ATH`, `ATE`, `ATL`, `ATS` | How replies look: sender shown, command repeated, extra line breaks, spaces |

`ATZ` restarts the adapter, which clears everything, so the notes are cleared as well.

#### Strategies

`configure()` changes several settings together, as a named *strategy*. "40 ms", for example, sends `ATAT0` and then `ATST0A`. To change strategy it undoes the old one first, then sets up the new one. Strategies are defined in `Adaptive.kt`, which comes in part 4 of the route.

#### Being strict

Every settings command must be answered with `OK`. If one is refused, or a setting's normal value was never learned, the code reports an error instead of guessing. When that happens in `restore()`, the connection is closed, because a fresh connection is better than readings that may be wrong.

#### Why refused commands are not noted

If the adapter refuses a command, the old setting still applies. Noting the refused one would make the notes wrong. `restore()` might then change a setting that never moved. Worse, it might see a match and skip one that does need putting back.

#### Kotlin in this file

- **A map** is a list of pairs, like a phone book. `values["ATST"]` looks up a name, and gives `null` if it is not there. `"ATST" to "ATST00"` makes one pair.
- **`mutableMapOf`** makes a map that can change. **`mapOf`** and **`listOf`** make ones that cannot.
- **`for (key in keys)`** runs the block once for each item. **`continue`** skips to the next item.
- **`it`** is the usual name for the current item when you did not choose one. `keys.firstOrNull { command.startsWith(it) }` means "the first key that the command starts with, or null".
- **`==`** compares values, unlike `===` in Stop 2, which asks whether two things are the same object.
- **`send: (String) -> String`** is a function handed in, which takes a text and returns a text. This file uses it to send commands without knowing about Bluetooth.

That completes part 1. The app can now connect, send commands one at a time, and leave the adapter as it found it.

### Stop 4: Telemetry.kt

[Open the file](../app/src/main/java/com/avirup/elmobdscanner/Telemetry.kt)

**Purpose:** turns the adapter's text into readings, then writes readings to the trip file. This stop has two parts, one for each job.

#### Part 1: from text to a reading

Take the reply to `010C`, engine speed:

| Bytes | Meaning |
|---|---|
| `41` | "Answer to an `01` request" |
| `0C` | Which reading this is. The code is called a PID |
| `1A F8` | The value |

The value is in hexadecimal. Each pair of digits is one byte, a number from 0 to 255:

1. `1A` is 26 and `F8` is 248.
2. Together they are 26 × 256 + 248 = 6904.
3. The car sends engine speed in quarters, so divide by 4: **1726 rpm**.

The names, units and formulas are not in this file. They are in `MeasurementCatalogue.kt`, the next stop.

The adapter can also show who sent the reply. This is the same answer with two extra parts in front:

```
7E8 04 41 0C 1A F8
```

`7E8` is the engine ECU and `04` means 4 bytes follow.

A second example, the reply `41 0D 28` to a speed request (`010D`):

1. `41` is an answer to an `01` request, and `0D` is speed.
2. `28` is 2 × 16 + 8 = 40.
3. Speed is already in km/h, so nothing needs dividing: **40 km/h**.

One byte only goes up to 255. That is enough for speed, but not for engine speed, which is why RPM uses two bytes.

#### What a Reading holds

| Part | Example | Notes |
|---|---|---|
| `signal` | RPM | The name |
| `source` | 7E8 | Who said it |
| `value` | 1726 | Text, and empty if there is no value |
| `unit` | rpm | |
| `quality` | valid | Or the reason there is no value |

#### Zero is not the same as missing

This is one of the most important ideas in the app. These results are from running the real code:

| Reply to `010C` | Value | Quality |
|---|---|---|
| `7E8 04 41 0C 1A F8` | 1726 | valid |
| `7E8 04 41 0C 00 00` | 0 | valid |
| `NO DATA` | empty | NO DATA |
| `7E8 04 41` (cut short) | empty | Invalid response |

The second row means the engine is off. The last two mean the app does not know. If a missing value were saved as 0, you would see engine stalls in your trips that never happened.

#### When there are several answers

| Situation | What the app does |
|---|---|
| Two ECUs answer, each with its address | Keeps both, each with its source |
| Two answers with no address | Uses neither: "Ambiguous responders" |
| One ECU gives two different answers | Uses neither: "Conflicting replies" |

The rule is the same each time: if the app cannot be sure, it says so instead of picking one.

#### The steps in `readings()`

1. Work out the PID from the command, and look up its definition.
2. Split the reply into lines.
3. For battery voltage (`ATRV`), read the text directly. The adapter measures that itself and answers `13.8V`.
4. Otherwise, keep the lines that are a complete answer to this PID. The `frame()` function in `Discovery.kt` checks each one.
5. Refuse ambiguous or conflicting answers.
6. Apply the formula and return the readings.
7. If nothing was usable, return one empty reading with the reason.

#### Kotlin in part 1

- **`List<Reading>`** is a list that holds readings.
- **`map { ... }`** changes every item in a list. **`mapNotNull`** does the same and drops any that turn out to be null.
- **`firstOrNull { ... }`** finds the first item that passes a test.
- **`toIntOrNull(16)`** reads text as a hexadecimal number, or gives null if it is not one.
- **`val quality: String = "valid"`** has a default. If you leave it out when creating a `Reading`, it is "valid".
- **`Regex("...")`** is a pattern for matching text.

#### Part 2: from a reading to a row in your trip file

A trip is saved as a CSV file: plain text, one row per reading, with commas between the columns. Excel, Python and MATLAB can all open it.

#### Transaction

A `ScannerExchange` from Stop 1 is only what travelled over Bluetooth. A `Transaction` adds the meaning:

| | `ScannerExchange` | `Transaction` |
|---|---|---|
| Command, times and raw reply | Yes | Yes |
| Decoded readings | No | Yes, a list of `Reading` |
| Date and time | No | Yes, in UTC |

It is also what the rest of the app passes around, for the screen as well as the file.

#### What the file looks like

Suppose the app asks for engine speed and speed together (`010C0D`), then for coolant temperature, and the car does not answer the last one. These rows come from running the real code, shortened to fit:

| response_utc | request | response | latency | command | signal | value | quality | raw_reply |
|---|---|---|---|---|---|---|---|---|
| 08:30:00.250 | 51200 | 51320 | 120 | 010C | RPM | 1726 | valid | 7E806410C1AF80D28 |
| *empty* | 51200 | 51320 | *empty* | 010D | Speed | 40 | valid | *empty* |
| 08:30:00.340 | 51330 | 51410 | 80 | 0105 | Coolant | *empty* | NO DATA | NO DATA |

The real file also has columns for the source, unit and stage.

- **One reply can fill several rows.** RPM and speed came back together, so they share the same request and response times.
- **Shared details are written once.** The date, latency and raw reply are only on the first row of each reply. Over a long trip this keeps the file much smaller.
- **A missing answer still gets a row.** Later you can see that the app asked and got nothing.

If you open a trip in Python or a spreadsheet, an empty date means "same as the row above". Rows with the same two times came from one reply, so count them as one when working out how fast replies arrive.

#### Taking a grouped reply apart

The first reply in that table, `7E8 06 41 0C 1A F8 0D 28`, holds two readings:

| Bytes | Meaning |
|---|---|
| `7E8` | The sender, the engine ECU |
| `06` | 6 bytes follow |
| `41` | Answer to an `01` request |
| `0C` | The next value is engine speed |
| `1A F8` | 6904, divided by 4 = 1726 rpm |
| `0D` | The next value is the car's speed |
| `28` | 40 km/h |

Nothing in the reply says where one value ends and the next begins. The app has to know already that engine speed takes two bytes and speed takes one. That is in `MeasurementCatalogue.kt`, along with the divide by 4.

Two names that are easy to mix up: `0C` and `0D` are PIDs, which say *what* the value is. `7E8` is the header, which says *who* sent it.

#### Who decides which row is the first

`SessionCsv` does. It is an ordinary text writer with one extra ability: it remembers the last transaction. For each row it is asked "is this a new reply?" If the times and date match the last one, the answer is no, and the shared details are left out.

#### Two details of the CSV format

- **Every value is in quotes.** A raw reply can contain line breaks. Without quotes, each break would look like a new row.
- **Reading the file back** needs care for the same reason. `hasSamplePrefix()` checks whether a line really starts a row or is the rest of a raw reply.

#### Flushing

Text for a file first collects in memory, because many tiny writes are slow. `flush()` pushes it out to the file. A trip flushes after each reply, so if the app is killed, very little is lost.

#### Kotlin in part 2

- **`is`** asks what type something is. `writer is SessionCsv` is true when the writer is a trip file.
- **`for ((index, sample) in samples.withIndex())`** goes through a list and also counts: 0, 1, 2 and so on.
- **`joinToString(",")`** joins a list into one text with a comma between the items.
- **`const val`** is a fixed value that is known before the app even runs, such as the header line.
- **`fun String.hasSamplePrefix()`** is an *extension function*. It adds a new function to a type that already exists, so you can write `line.hasSamplePrefix()` as if it came with Kotlin.

### Stop 5: MeasurementCatalogue.kt

[Open the file](../app/src/main/java/com/avirup/elmobdscanner/MeasurementCatalogue.kt)

**Purpose:** the list of standard readings the app understands. Other files look here for a reading's name, unit, size, formula and how often to ask for it.

#### One line, one reading

```kotlin
Measurement("engine.rpm", "010C", "RPM", "rpm", 2, 300, Scale(divisor = 4.0, word = true), displayName = "Engine speed")
```

| Part | Meaning |
|---|---|
| `"engine.rpm"` | A permanent name for the meaning |
| `"010C"` | What to send |
| `"RPM"`, `"rpm"` | The label and the unit |
| `2` | The value takes two bytes. This is how a grouped reply is split |
| `300` | Ask about every 300 ms |
| `Scale(divisor = 4.0, word = true)` | The formula: join two bytes, then divide by 4 |
| `displayName` | A longer name for lists |

There are 34 of these. All but one come from the public OBD-II standard, so they work in any car that supports them. The exception is `ATRV`, the battery voltage, which the adapter measures itself. Readings that belong to one model are in vehicle files instead.

#### The formula

Every numeric reading uses the same pattern: **multiply, divide, then add an offset**. The OBD standard calls the first byte A and the second B.

| Reading | Formula | Reply bytes | Result |
|---|---|---|---|
| Engine speed | (256A + B) ÷ 4 | `1A F8` | 1726 rpm |
| Speed | A | `28` | 40 km/h |
| Coolant | A − 40 | `7B` = 123 | 83 °C |
| Engine load | A × 100 ÷ 255 | `66` = 102 | 40 % |
| ECU voltage | (256A + B) ÷ 1000 | `35 C0` = 13760 | 13.76 V |

The coolant formula subtracts 40 because a byte cannot be negative. The car adds 40 before sending, so it can report down to −40 °C.

The formula is stored as numbers, not as code. To add a reading you add a line, and nothing else has to change.

Intake temperature uses the same formula as coolant. A reply of `41 0F 46` is `46` = 70, and 70 − 40 = **30 °C**.

#### Readings that are not numbers

Some replies are codes that stand for words. `decode()` handles these. For the fuel system (`0103`), 2 means "Closed loop".

`0101` packs two facts into one byte: the highest part, worth 128, is the engine warning light, and the rest counts the fault codes. So `83` in hexadecimal is 131, which is 128 + 3: **light on, 3 codes**.

#### How often to ask

The adapter handles one command at a time, so asking for one reading delays the others. The app asks more often for readings that change quickly, or that you are looking at:

| Reading | Off screen | On screen | Too old after |
|---|---|---|---|
| Engine speed | 300 ms | 200 ms | 2.5 s |
| Throttle | 1 s | 0.8 s | 8 s |
| Coolant | 4 s | 0.8 s | 13 s |
| Barometer | 60 s | 60 s | 125 s |

"Too old after" is what lets the app tell a stale value from a fresh one. Coolant from 10 seconds ago is still useful. Engine speed from 10 seconds ago is not.

These are targets. A slow adapter may not reach them. `Adaptive.kt`, in part 4, decides what to ask for next.

#### Confidence

Each reading has a grade from A to E, or X. Only A, B and C may appear on the dashboard and Live data. Everything in this list is A, because the standard defines it. The [project overview](PROJECT_OVERVIEW.md#what-each-kind-of-reading-is-allowed-to-do) explains the other grades.

#### Not used yet

`origin`, `priority`, `category`, `vehicles` and `expectedRange` describe a reading, but no other code acts on them at present. You can skip them when reading.

#### Kotlin in this file

- **Named values:** `Scale(divisor = 4.0, word = true)` says which value is which. Anything you leave out keeps its default.
- **`associateBy { it.request }`** turns a list into a map, so `measurements["010C"]` finds the right line.
- **`get()`** after a `val` means the value is worked out each time it is asked for, not stored.
- **`when`** picks one of several cases, like a list of "if this, then that".
- **`copy(...)`** makes a new object that is the same apart from the parts you name.
- **`0x`** at the start of a number means it is written in hexadecimal. `0x0C` is 12.

### Stop 6: MonitorData.kt

[Open the file](../app/src/main/java/com/avirup/elmobdscanner/MonitorData.kt)

**Purpose:** turns three coded replies into words. `decode()` in the catalogue calls it for readings that are not simple numbers.

| Function | Question it answers | Request |
|---|---|---|
| `readiness()` | Which of the car's self-tests have finished? | `0101` |
| `oxygenSensors()` | Which oxygen sensors are fitted? | `0113` |
| `compliance()` | Which emissions rules was the car built to? | `011C` |

#### Eight answers in one byte

A byte is made of eight **bits**, each 0 or 1. Used as a number, they add up to a value from 0 to 255. But a car can also use them as eight separate yes/no answers, like a row of eight light switches.

Bits are counted from the right, starting at 0. Each is worth twice the one before:

| Bit | 7 | 6 | 5 | 4 | 3 | 2 | 1 | 0 |
|---|---|---|---|---|---|---|---|---|
| Worth | 128 | 64 | 32 | 16 | 8 | 4 | 2 | 1 |
| `65` in hexadecimal | 0 | 1 | 1 | 0 | 0 | 1 | 0 | 1 |

`65` is 64 + 32 + 4 + 1 = 101, so bits 6, 5, 2 and 0 are switched on.

`has(bit)` checks one switch. `101.has(2)` is true and `101.has(3)` is false.

#### Readiness, the car's self-tests

The car regularly tests its own emissions equipment. These tests are called **monitors**. When fault codes are cleared or the battery is disconnected, they all start again, and each one finishes after the right kind of driving.

Each monitor needs two answers, and they come from two different bytes:

| Does the car have it? | Still unfinished? | Shown as |
|---|---|---|
| No | | unsupported |
| Yes | Yes | incomplete |
| Yes | No | complete |

Here is the reply `00 07 65 04`, decoded by the real code:

- `65` says the car has the catalyst, evaporative system, oxygen sensor and oxygen heater tests (bits 0, 2, 5 and 6).
- `04` says bit 2 is unfinished, which is the evaporative system.
- So that one shows as **incomplete**, the other three as **complete**, and the rest as **unsupported**.

**Incomplete does not mean broken.** It means not tested yet. If someone clears the codes just before selling a car, many monitors will be incomplete, which is a useful clue.

#### The other two

- **Oxygen sensors** use one bit for each sensor. `03` has bits 0 and 1 on, so the answer is `B1S1, B1S2`: bank 1, sensors 1 and 2.
- **Compliance** is a plain code, not bits. 6 means EOBD, the European standard, and 31 means India's first OBD standard.

#### Walkthrough: from the reply to the words

The app sends `0101` and the car answers `41 01 00 07 65 04`.

**Getting there.** `readings()` from Stop 4 checks the reply and removes `41 01`. `decode()` from Stop 5 receives `00076504`, and passes it to `readiness()`.

**Step 1: name the four bytes.**

```kotlin
val (_, b, c, d) = payload.chunked(2).map { it.toInt(16) }
```

`chunked(2)` cuts the text into `00`, `07`, `65` and `04`. `map` turns each into a number. The first is skipped, because it holds the warning light and code count, which `decode()` has already used.

| Name | Byte | Bits | Holds |
|---|---|---|---|
| `b` | `07` | 0000 0111 | The three tests every engine has, and the engine type |
| `c` | `65` | 0110 0101 | Which other tests the car **has** |
| `d` | `04` | 0000 0100 | Which of those are **unfinished** |

**Step 2: petrol or diesel?**

```kotlin
val compression = b.has(3)
```

Bit 3 of `07` is 0, so this is a petrol engine. The answer decides which list of names to use, because bit 0 of `c` means "catalyst" in a petrol car but "NMHC catalyst" in a diesel.

**Step 3: the three tests every engine has.** Byte `b` holds both answers for these:

| Test | Has it? | Unfinished? | Result |
|---|---|---|---|
| Misfire | bit 0 = 1 | bit 4 = 0 | complete |
| Fuel system | bit 1 = 1 | bit 5 = 0 | complete |
| Components | bit 2 = 1 | bit 6 = 0 | complete |

The second answer is always four bits after the first. That is why the code says `b.has(i)` and `b.has(i + 4)`.

**Step 4: the other eight tests.** Here the same bit number is used in two bytes:

| Bit | Test | `c`: has it? | `d`: unfinished? | Result |
|---|---|---|---|---|
| 0 | Catalyst | 1 | 0 | complete |
| 1 | Heated catalyst | 0 | | unsupported |
| 2 | Evaporative system | 1 | **1** | **incomplete** |
| 3 | Secondary air | 0 | | unsupported |
| 4 | A/C refrigerant | 0 | | unsupported |
| 5 | Oxygen sensor | 1 | 0 | complete |
| 6 | Oxygen heater | 1 | 0 | complete |
| 7 | EGR/VVT | 0 | | unsupported |

**Step 5: join everything into one text**, with ` · ` between the parts:

```
Spark ignition · Misfire: complete · Fuel system: complete · ... · Evaporative system: incomplete · ...
```

`ScanReport.kt` later splits this text up again to compare a scan before a drive with one after it.

#### When this code runs, and who calls it

Nothing in this file runs by itself. It runs each time the car answers one of the three requests, and it is always the last step of the same chain:

```
Something needs a reading      Dashboard or Live data, a trip, or a fault scan
  sends 0101                   Lease.exchange()       ScannerConnection.kt
  the reply is checked         readings()             Telemetry.kt
  the value is decoded         Measurement.decode()   MeasurementCatalogue.kt
    readiness()                                       MonitorData.kt
```

When adapter settings are tuned for the car, `decodeCan()` in `ResponseDecoding.kt` checks the reply first, then calls `readings()`.

What starts the chain:

| What you do | How often `0101` is sent |
|---|---|
| Open the Dashboard or Live data | About every 30 seconds, while the screen is open |
| Record a trip | About every 30 seconds, for the whole trip |
| Run a fault scan, or a before or after scan | Once, near the start |

The 30 seconds comes from the catalogue: `Measurement("emissions.mil", "0101", ..., 30000)`. It is a target, so a busy adapter may take longer.

The sensor list (`0113`) and emissions rules (`011C`) never change. Their interval is 0, so the Dashboard, Live data and trips ask once for each connection and then remember the answer.

If the car does not support a request, or does not answer, this code does not run at all. `readings()` returns a reading with the reason instead.

It never runs on the main thread. Live preview and trips each have their own worker thread for sending commands and decoding replies.

#### How one bit is checked

```kotlin
private fun Int.has(bit: Int) = this and (1 shl bit) != 0
```

Checking bit 2 of `65`:

```
1 shl 2          0000 0100     a number with only bit 2 on
65               0110 0101
both on (and)    0000 0100     not 0, so the answer is yes
```

Checking bit 3 instead:

```
1 shl 3          0000 1000
65               0110 0101
both on (and)    0000 0000     0, so the answer is no
```

It is like holding a card with one hole over the row of switches, so you see only the one you want.

#### What some of the tests check

| Test | What it watches |
|---|---|
| Misfire | Whether every cylinder burns its fuel properly |
| Catalyst | Whether the catalytic converter still cleans the exhaust |
| Evaporative system | Whether petrol vapour leaks from the tank or pipes |
| Oxygen sensor | Whether the sensor reacts quickly enough |
| Oxygen heater | Whether the sensor's heater warms it up |

#### How the oxygen sensor names are made

The code goes through bits 0 to 7, keeps those that are on, and turns each number into a name:

```kotlin
"B${it / 4 + 1}S${it % 4 + 1}"
```

`/` between whole numbers drops the remainder, and `%` gives only the remainder. For bit 5:

- `5 / 4` is 1, plus 1 is **bank 2**.
- `5 % 4` is 1, plus 1 is **sensor 2**.
- The name is **B2S2**.

The "plus 1" is there because computers count from 0 and people count from 1.

#### Kotlin in this file

- **`1 shl bit`** moves a 1 to the left by that many places, which gives 1, 2, 4, 8 and so on.
- **`and`** between two numbers keeps only the bits that are 1 in both.
- **`val (_, b, c, d) = ...`** takes a list apart and names each item in one line. `_` skips one.
- **`chunked(2)`** cuts text into pieces of two letters.
- **`forEachIndexed { i, name -> ... }`** goes through a list, giving the position as well as the item.
- **`0..7`** is a range, every number from 0 to 7.
- **`"B${...}"`** puts a worked-out value inside a text.
- **`/` and `%`** between whole numbers give the result without the remainder, and the remainder alone.

### Stop 7: ResponseDecoding.kt

[Open the file](../app/src/main/java/com/avirup/elmobdscanner/ResponseDecoding.kt)

**Purpose:** decodes the replies that `readings()` cannot handle by itself: fault codes, the VIN, long replies and grouped readings. This stop has two parts.

#### Part 1: fault codes and long replies

#### When it runs, and who calls it

You start a fault scan, or a before or after scan, on the Diagnostics screen. It runs on that test's worker thread:

```
You start a fault scan
  snapshot()               asks for 03, 07, 0A and more    Diagnostics.kt
  request()                sends each one                  CapturePipeline.kt
  diagnosticReadings()     decodes the reply               ResponseDecoding.kt
    payloads()             joins long replies
    describe()             puts the bytes into words
      dtc()                makes each fault code
```

Live preview and ordinary trips do not ask for fault codes.

#### From bytes to P0301

The app sends `03`, "which fault codes are stored?" The car answers:

```
7E8 04 43 01 03 01
```

| Bytes | Meaning |
|---|---|
| `7E8` | The engine ECU |
| `04` | 4 bytes follow |
| `43` | Answer to `03` |
| `01` | One code |
| `03 01` | The code |

`dtc()` turns `0301` into **P0301**, a misfire in cylinder 1. The last three digits stay the same. The first digit becomes a letter and a number:

| First digit | Becomes | Part of the car |
|---|---|---|
| 0 to 3 | P0 to P3 | Powertrain: engine and gearbox |
| 4 to 7 | C0 to C3 | Chassis: brakes, steering |
| 8 to B | B0 to B3 | Body: airbags, doors |
| C to F | U0 to U3 | The network between the computers |

So `4035` is C0035, and `C123` is U0123.

There are three lists of codes: stored (`03`), pending (`07`, seen once and not confirmed yet) and permanent (`0A`, which a scanner cannot clear).

Another example is `7E8 06 43 02 04 20 41 23`. `02` means two codes. `0420` is **P0420**, the catalytic converter, and `4123` is **C0123**, because a first digit of 4 becomes C0.

#### Replies too long for one line

One message in the car's network holds at most 8 bytes. Three fault codes need more, so the ECU sends pieces:

```
7E8 10 08 43 03 03 01 04 20
7E8 21 01 71 00 00 00 00 00
```

The digit after the address says what kind of piece it is:

| First digit | Meaning |
|---|---|
| 0 | The whole reply fits on this line |
| 1 | The first piece. The next three digits (`008`) give the full length: 8 bytes |
| 2 | A later piece. The next digit is its number |

`payloads()` puts them together like pages of a letter:

1. The first line gives `43 03 03 01 04 20`, which is 6 bytes of 8.
2. The second line is piece 1, as expected. Its bytes are added.
3. Now there are more than 8 bytes. The extra zeros are filler and are cut off.
4. The result is `43 03 0301 0420 0171`: three codes, **P0301, P0420, P0171**.

A VIN has 17 letters, so it always arrives this way.

#### "No codes" and "no answer" are different

These results come from the real code:

| Reply to `03` | The app says |
|---|---|
| `7E8 02 43 00` | 0 codes |
| `NO DATA` | Unavailable or incomplete |
| Only the first piece of a long reply | Unavailable or incomplete |
| Pieces in the wrong order | Unavailable or incomplete |

"0 codes" is only shown when the car itself said zero. A lost reply must never look like a healthy car. This is the same idea as zero and missing in Stop 4.

#### Kotlin in part 1

- **`Pair`** holds two values together. `source to body` makes one, and `it.first` and `it.second` read them.
- **`pci shr 4`** moves the bits four places to the right, which leaves only the first hexadecimal digit. **`and 15`** leaves only the second.
- **`%`** gives a remainder. `(sequence + 1) % 16` counts up to 15 and then starts at 0 again.
- **`"PCBU"[n]`** picks one letter out of a text, counting from 0.
- **`String?`** as a result type means the function may answer `null`, here for "this makes no sense".

#### Part 2: grouped replies and older cars

#### When it runs, and who calls it

| Function | Runs when | Called by |
|---|---|---|
| `decodeCan()` | Live preview and trips, several times a second, and some tests | `LivePreview`, `CapturePipeline`, `VehicleTestRunner` |
| `diagnosticReadings()` | A fault scan | `CapturePipeline` |
| `legacyCodes()` | A fault scan on an older car | `diagnosticReadings()` |

Live preview and trips use `decodeCan()` once the app has identified the car's engine ECU on a CAN network. Otherwise they ask for one reading at a time and use `readings()` from Stop 4.

#### Why ask for several readings at once

Each request takes time, whether it asks for one reading or three. On the Eon, asking for RPM, speed and pressure together gave 14.8 readings a second. Asking one at a time gave 5.9.

#### Taking the group apart

You did this by hand in Stop 4. The code works the same way. For `010C0D` and the reply `41 0C 1A F8 0D 28`:

| Step | `rest`, what is left | What happens |
|---|---|---|
| Start | `0C 1A F8 0D 28` | `41` has been checked and removed |
| PID `0C` | `0D 28` | It starts with `0C`, as expected. The catalogue says 2 bytes, so take `1A F8` = 1726 rpm |
| PID `0D` | *empty* | It starts with `0D`. 1 byte, so take `28` = 40 km/h |
| End | *empty* | Nothing left over, so the reply is accepted |

Each piece goes to `readings()`, as if it had been asked for alone. The formulas exist in only one place.

#### All or nothing

These results come from the real code:

| Reply to `010C0D` | Result |
|---|---|
| `7E8 06 41 0C 1A F8 0D 28` | 1726 rpm and 40 km/h |
| `7E8 04 41 0C 1A F8` (speed missing) | Refused: "Incomplete or reordered PIDs" |
| `7E8 06 41 0D 28 0C 1A F8` (wrong order) | Refused: "Incomplete or reordered PIDs" |
| `7E9 06 41 0C 1A F8 0D 28` | Refused: "Wrong ECU" |
| The same reply from two ECUs | Refused: "Malformed or multiple replies" |

In the second row the RPM looks fine, so why refuse it? Something went wrong with that reply, and the app cannot tell what. One wrong step would make it read later bytes in the wrong place, and the values could look believable. The app will ask again in a fraction of a second, so a lost reading costs little. A wrong one could mislead you.

#### What happens when several ECUs answer

A standard request is sent to every ECU at once, like asking a question to a whole room. Any ECU that knows the answer may reply. Often only the engine ECU does, but an automatic gearbox may also know the car's speed.

The app asks the adapter to show who sent each reply, so two answers look like this:

```
7E8 04 41 0C 1A F8      the engine ECU says 1726 rpm
7E9 04 41 0C 1B 00      another ECU says 1728 rpm
```

What happens next depends on where the reading is used:

| Where | What the app does |
|---|---|
| Decoding one reading | Keeps both, each with its ECU's address |
| Trip file | Saves both, as two rows with different sources |
| Dashboard and Live data | Shows a dash, with "Ambiguous" in Live data. The app does not guess which one you want |
| Trip analysis | Uses only the ECU that first gave RPM or speed |
| Fault scan | Keeps every ECU's codes separately. Several answers are normal here |
| Grouped requests and saved polling settings | Switched off if discovery finds more than one ECU, so the app asks for one reading at a time |
| Two answers with no address | Uses neither, because it cannot tell them apart |

The dash on the dashboard is a known limit, listed as [B8](BUGS_AND_REFACTORS.md#smaller-bugs). Choosing which ECU to use is planned for Alpha 32.

Fault scans are the opposite case: you want every answer. If the engine ECU reports 0 codes and another reports P0420, both facts matter, and mixing them up would hide which part has the fault.

#### When the car says no

A reply that starts with `7F` is a refusal: the ECU understood the question but will not answer it. That is different from `NO DATA`, where nobody answered. After a `7F` you know an ECU is there and listening. After `NO DATA` you do not even know that.

#### Fault codes from older cars

Cars from before CAN lay out fault codes differently. There is no count. Every line has exactly three places, and empty ones hold zeros:

```
43 03 01 04 20 00 00      P0301, P0420, and one empty place
```

A CAN reply starts with a count instead. If one were read with the other's rules, the count would become part of a code and the app would report faults that do not exist. So the code checks which protocol the car uses, and the exact length of each line.

#### Kotlin in part 2

- **`var rest`** changes each time round the loop, so it must be a `var`.
- **`?: return bad(...)`** leaves the function straight away if a value is missing. The rest of the code can then rely on having it.
- **A function inside a function**, like `bad()`, saves repeating the same code. Only the outer function can use it.
- **`dropLastWhile { it == "0000" }`** removes items from the end of a list for as long as they match.
- **`getOrPut(source) { ... }`** looks something up in a map, and adds it first if it is not there.

That completes part 2 of the route. You have followed a reading from the adapter's text all the way to a value with a name and unit.

### Stop 8: Discovery.kt

[Open the file](../app/src/main/java/com/avirup/elmobdscanner/Discovery.kt)

**Purpose:** holds the first conversation with a car, and the checks that decide whether a reply can be trusted. This stop has two parts.

#### Part 1: asking a car what it supports

Cars differ. One has a tank level reading and another does not. The app cannot know beforehand, so it asks.

#### When it runs, and who calls it

It runs after every successful connection, including a reconnect during a trip. You can also start it with **Rediscover ECU** in Diagnostics.

```
You connect
  open()               connects, sends ATI                  ScannerConnection.kt
  scan()               borrows the adapter as DISCOVERY     DiscoveryController.kt
    matchVehicle()     works out which car this is          VehicleMatching.kt
      discover()       asks what the car supports           Discovery.kt
```

It has its own thread, `ELM-discovery`. Live readings start when it has finished.

#### The conversation

This is the real code talking to a pretend car:

| App sends | Reply | Why |
|---|---|---|
| `ATZ`, `ATI` | `ELM327 v1.5` | Restart the adapter and ask its name |
| `ATE0`, `ATL0`, `ATS0`, `ATH0` | `OK` | Turn off extras: repeats, line breaks, spaces and addresses |
| `ATSP0` | `OK` | "Work out the car's protocol yourself" |
| `0100` | `4100BE3FA813` | First question to the car |
| `ATDPN` | `A6` | Which protocol was it? 6 is CAN, and A means found automatically |
| `ATRV` | `12.4V` | Battery voltage |
| `ATH1` | `OK` | Show who sends each reply |
| `0100` | `7E8064100BE3FA813` | Ask again, now with the sender: `7E8` |
| `0120` | `7E8064120 80018001` | The next group |
| `0140` | `7E8064140 44000000` | The last group |

The first `0100` can take many seconds, because the adapter tries one protocol after another. This is the command with the 35 second limit in Stop 2.

#### Reading the answer to `0100`

The value `BE 3F A8 13` is 32 bits, one for each PID from 01 to 20 (hexadecimal). These are switches again, as in Stop 6, but **counted from the left**. The first byte, `BE`:

| PID | 01 | 02 | 03 | 04 | 05 | 06 | 07 | 08 |
|---|---|---|---|---|---|---|---|---|
| `BE` in bits | 1 | 0 | 1 | 1 | 1 | 1 | 1 | 0 |
| Supported? | yes | no | yes | yes | yes | yes | yes | no |

So this car has engine load (04) and coolant (05), but not PID 02 or 08.

The second byte covers PIDs 09 to 10. If it were `18`, which is `0001 1000`, only the fourth and fifth would be on: `0C`, engine speed, and `0D`, the car's speed.

#### How it knows when to stop

The last of the 32 bits is not an ordinary reading. It means "there is another group, ask for it":

- `13` ends in 1, so the app asks `0120`.
- That answer also ends in 1, so the app asks `0140`.
- That answer ends in 0, so it stops.

Three questions were enough to learn about 96 PIDs.

#### What happens with the result

The pretend car supports 22 PIDs. The app can show the ones that are also in its catalogue from Stop 5. PID 15, a second oxygen sensor, is on the car's list but not in the catalogue, so it is not shown.

The list decides what the Dashboard, Live data and trips may ask for. Asking for something the car does not have would only waste time.

If nothing answers `0100`, the summary says "Check ignition". The most common cause is that the ignition is off.

#### Kotlin in part 1

- **`MutableSet`** is a collection without duplicates that can grow. The caller passes in an empty one, and `discover()` fills it.
- **`while (true)`** repeats for ever, until **`break`** leaves the loop.
- **`forEach { ask(it) }`** does the same thing for every item in a list.
- **`onMap: (SupportPage) -> Unit = {}`** is a function handed in, with a default that does nothing.
- **`next += source`** adds an item to a collection.

#### Part 2: can this reply be trusted?

A cheap adapter can lose bytes, cut a line short or pass on a line from the wrong ECU. Before any formula is applied, the reply has to pass a check. These three functions do that.

#### When they run, and who calls them

They run for almost every reply from the car, on whichever thread sent the command.

| Function | Checks | Called by |
|---|---|---|
| `frame()` | One line, answering one request | `readings()` in Stop 4, and `discover()` |
| `canMessage()`, also called as `labMessage()` | A whole CAN reply, of one or more lines | `decodeCan()` in Stop 7, and the code that identifies the car |
| `singleFrameBody()` | The length of a one line message | The two above, and `payloads()` |

#### Checking the length

```
04 41 0C 1A F8 AA AA AA
```

`04` promises 4 bytes. `singleFrameBody()` takes exactly those, `41 0C 1A F8`, and ignores the rest. A CAN message is often filled up to 8 bytes, and that filler must not be read as data.

If the line promises more than it holds, it was cut short, and the answer is `null`.

For example, `06 41 0C 1A F8` promises 6 bytes but only 4 follow. It is refused, even though the four look like a good engine speed.

#### One message, one ECU

`canMessage()` asks these questions in order. One "no" is enough to refuse the reply:

1. Does every line look like CAN?
2. Is the sender in the standard range, `7E8` to `7EF`, or the ECU that was asked?
3. Did all lines come from the same sender?
4. If there is one line, is it a whole message?
5. If there are several, is the number of lines right for the length?
6. Are the pieces in order, with none missing?

These results come from the real code:

| Reply | Result |
|---|---|
| `7E8 04 41 0C 1A F8` | Accepted |
| The same with filler at the end | Accepted, filler removed |
| Two pieces in order | Accepted, joined |
| The first piece only | Refused |
| Replies from `7E8` and `7E9` | Refused |
| `SEARCHING...` and then a good line | Refused |

`payloads()` from Stop 7 joins long replies too, but it is made for fault scans, where several ECUs may answer. `canMessage()` is for readings, where exactly one answer is expected.

#### Different layouts for the same answer

`frame()` handles single readings from any car. All four of these give `1AF8`, 1726 rpm:

| Line | Kind |
|---|---|
| `41 0C 1A F8` | No sender shown |
| `7E8 04 41 0C 1A F8` | CAN with a short address |
| `18DAF110 04 41 0C 1A F8` | CAN with a long address |
| `48 6B 10 41 0C 1A F8 C3` | An older car, with a header and a checksum |

It tells them apart by their exact length. It would be easier to look for `410C` anywhere in the line, but those digits can also appear by chance in other data, and the app would then show a made-up value.

#### Why so strict?

A refused reply costs a fraction of a second, because the app asks again. An accepted bad reply shows you a false number that looks real. So whenever there is doubt, these functions say no. It is the same choice you saw in Stops 4 and 7.

#### Kotlin in part 2

- **`?: return null`** gives up at once if something is missing. Most checks here have this form.
- **`lines.any { ... }`** is true if at least one item passes the test. **`all { ... }`** needs every one to pass.
- **`len !in 8..limit`** means "not in this range".
- **`substring(1, 4)`** takes the characters from position 1 up to, but not including, 4.
- **`StringBuilder`** is a text you can keep adding to. It is faster than joining texts again and again.

### Stop 9: VehicleMatching.kt

[Open the file](../app/src/main/java/com/avirup/elmobdscanner/VehicleMatching.kt)

**Purpose:** works out **which** car is connected, so the app can recognise it next time.

#### Why it matters

You may plug the adapter into different cars. Settings and earlier results that belong to one car must not be used for another. So the app needs a way to recognise a car.

#### When it runs, and who calls it

`DiscoveryController.scan()` calls `matchVehicle()` after every connection, on the `ELM-discovery` thread. `matchVehicle()` first runs `discover()` from Stop 8 and then asks two more questions:

| Request | Asks for |
|---|---|
| `0902` | The VIN, the 17-character number that is unique to each car |
| `0904` | The calibration ID, the version of the software in the ECU |

It asks them only if exactly one ECU answered during discovery.

The result, a `VehicleMatch`, is used in many places: to choose your vehicle profile, to load saved polling settings, and to check that a vehicle file fits the car.

#### Scrambling the VIN

A VIN is private, and the app only needs to know "is this the same car as last time?" So it saves a **hash**: a scrambled form made by `digest()`.

```
the VIN  ->  digest()  ->  E92AB386... (64 characters)
```

- The same VIN always gives the same hash, so cars can be compared.
- A slightly different VIN gives a completely different hash.
- It cannot be run backwards to get the VIN.

It is like recognising someone by a fingerprint without knowing their name.

There are two limits. Someone who already has your VIN could scramble it and see that it matches. And the VIN is not hidden everywhere: a fault scan can ask for it openly, so **raw logs and saved reports can contain the readable VIN**. Look through a file before you share it.

#### Not every VIN is believed

The app checks that a VIN has 17 characters, does not use I, O or Q, and has at least three different characters. Real VINs never use those letters, because they look like 1 and 0. The last check refuses blank answers such as all zeros.

#### Two kinds of identity

| Kind | When | What it means |
|---|---|---|
| `Vin` | The car gave a believable VIN | It is certainly this car |
| `Provisional` | No VIN | The app has only a description: ECU address, software version and supported readings |

Another car of the same model can have exactly the same description. That is why a description alone never counts as proof, and the app asks you to confirm.

So if two such cars give no VIN and match in everything else, the app cannot tell them apart. It must not guess. Only you know which one you are sitting in.

#### Two keys

The app joins several facts and scrambles them into one key. If any fact changes, the key changes and the saved information no longer matches.

| Key | Needs a VIN? | Used for |
|---|---|---|
| `Pairing.key` | Yes | Saved polling settings and past request results |
| `scopeKey` | No | Confirmations and results from vehicle files |

Both include the adapter, because a setting that works with one adapter may fail with another.

These results come from the real code with a pretend car:

| Situation | Same car? | Same `Pairing.key`? |
|---|---|---|
| Same car, same adapter | Yes | Yes |
| Same car, different adapter | Yes | No |
| Car does not give its VIN | Cannot be sure | No key |
| Two ECUs answer | Not identified, and the VIN is not asked for | No key |

#### Kotlin in this file

- **`companion object`** holds functions that belong to the class itself. You call `Pairing.identify(...)` without having a `Pairing` first. Here they are the functions that make one.
- **`takeIf { test }`** keeps a value if it passes the test, and gives `null` if not.
- **`chunked(2)`** cuts a text into pieces of 2 characters, one byte each.
- **`sealed interface`** is a fixed list of possibilities, here `Vin` and `Provisional`. The compiler checks that a `when` covers them all.
- **`val single = ....distinct().singleOrNull()`** removes duplicates and then gives the only item, or `null` if there are none or several.

### Stop 10: ConnectionController.kt

[Open the file](../app/src/main/java/com/avirup/elmobdscanner/ConnectionController.kt)

**Purpose:** looks after the connection as a whole. It knows which adapter you chose, starts and ends connections, tells the screens what is happening, and reconnects during a trip.

#### How it differs from ScannerConnection

| | `ScannerConnection` (Stop 2) | `ConnectionController` |
|---|---|---|
| Job | One phone call to the adapter | The person who decides when to call, and calls again if the line drops |
| How many | A new one for each attempt | One, for as long as the app runs |
| After a failure | Closed for good | Still there, ready for the next attempt |

#### When it runs, and who calls it

`AdapterLink` creates it when the app starts. After that:

| Function | Runs when | Called by |
|---|---|---|
| `refresh()` | You open or return to the app, answer the permission question, or Bluetooth goes on or off | `MainActivity` |
| `select()` | You choose an adapter from the list | `Launcher` |
| `connect()` | You tap **Connect** or **Reconnect** | `Launcher` |
| | You open Dashboard or Live data with **Start when engine runs** switched on | `LivePreview` |
| | A trip loses its connection | `recover()`, in this file |
| `disconnect()` | You tap **Disconnect** or **Cancel** | `Launcher` |
| | You leave the app and no trip is being recorded | `MainActivity` |
| | The adapter stops answering live readings | `LivePreview` |
| `recover()` | The connection drops during a trip | `CaptureExecution` |

The screens do not call this file directly. They go through `AdapterLink`, which is [Stop 12](#stop-12-adapterlinkkt).

#### Before connecting: refresh()

It checks these in order and sets the status text you see:

1. Is the app allowed to use Bluetooth? "Allow Nearby devices to list paired adapters."
2. Does the phone have Bluetooth? "Bluetooth unavailable on this phone."
3. Is it on? "Turn on Bluetooth in Settings."
4. Is anything paired? "Pair the scanner in Bluetooth settings first."
5. Was an adapter chosen earlier? If not, "Choose the scanner paired with this phone."

The app remembers the adapter you chose, so you normally choose only once.

#### What happens when you tap Connect

```
connect()
  is an adapter chosen, and not connected yet?       if not, stop here
  create a ScannerConnection
  status: "Connecting via Bluetooth Classic…"
  link.open(...)                                     continues on its own threads

    connected    "Connected · Waiting for ATI…"
    identified   show the adapter's name, then discovery.scan()   Stops 8 and 9
    failed       linkFailed(reason)
```

`open()` receives three functions: `connected`, `identified` and `failed`. They are callbacks, as in Stop 2: "call this when it happens". `connect()` itself finishes at once, so the screen never freezes.

#### Ignoring old news

```kotlin
fun current(action: () -> Unit) {
    main.post { if (connection === link) action() }
}
```

This small function solves two problems.

- **`main.post { ... }`** hands work to the **main thread**, the one that draws the screen. The callbacks arrive on other threads, and the values that the screen shows should be changed in one place.
- **`connection === link`** asks "is this still the connection we are using?" Suppose you tap Connect, then Cancel, then Connect again. A late "failed" from the first attempt must not end the second one. If the app believed it, it would close a connection that is working and show you an error for one you had already cancelled. It no longer matches, so it is ignored.

You will see the same check in many files.

#### When the connection drops

`linkFailed()` treats two situations differently:

| Situation | What happens |
|---|---|
| No trip | Disconnect and show the reason. You can tap Reconnect |
| A trip is being recorded | Close only the connection. The trip stays open while the app tries to reconnect |

#### Reconnecting during a trip: recover()

Bluetooth can drop for a few seconds, and that should not end your trip. The app makes up to four attempts and waits a little longer before each:

| Attempt | Waits first |
|---|---|
| 1 | 1 second |
| 2 | 3 seconds |
| 3 | 6 seconds |
| 4 | 10 seconds |

It gives up after 60 seconds in total. The waits get longer because a connection that did not return after 1 second probably needs more time.

Each attempt is a complete new connection, with discovery and identification. **It must be the same car with the same adapter**, otherwise two cars could end up in one trip file. `CaptureExecution` compares the `Pairing.key` from Stop 9.

| Result | What happens to the trip |
|---|---|
| Same car, same adapter | It continues in the same file, with a gap marked |
| No connection within the limit | It is saved as a partial recording |
| A different car or adapter | It is saved as a partial recording |
| The car gives no VIN | No attempt is made, because the app could not prove it is the same car. A partial recording is saved |
| **Reconnect automatically** is switched off, in the Automation part of the recording options | A partial recording is saved |

The project notes say that reconnecting still has to be checked on a real drive.

#### Two threads working together

`recover()` runs on the recording thread, `ELM-capture`, but the connection is managed on the main thread. They work together through a `CompletableFuture`, the promise from Stop 2:

```
Recording thread                       Main thread
  creates a promise
  asks for a new connection   ----->   connect(), then discovery
  waits, checking every 0.1 s
                              <-----   discoveryFinished() fulfils the promise
  goes on recording
```

Waiting is fine on the recording thread. If the main thread waited like that, the app would freeze.

It checks every tenth of a second, instead of waiting in one go, so that it notices quickly when you tap Stop.

#### Kotlin in this file

- **`var status by mutableStateOf("Disconnected")`** is a value that the screen watches. When it changes, the parts of the screen that show it are drawn again. Nobody has to call "refresh the screen".
- **`private set`** means everyone may read the value, but only this class may change it.
- **`by lazy(...)`** creates something at the moment it is first needed.
- **`===`** asks "is this the very same object?" while `==` asks "are these equal?"
- **`main.postDelayed({ ... }, delay)`** runs something on the main thread later, without waiting for it.

### Stop 11: DiscoveryController.kt

[Open the file](../app/src/main/java/com/avirup/elmobdscanner/DiscoveryController.kt)

**Purpose:** starts discovery and then keeps what the app learned about the connected car, so the rest of the app can look it up.

#### Three files with similar names

| File | Job | Like |
|---|---|---|
| `Discovery.kt` (Stop 8) | Knows which questions to ask a car | The questionnaire |
| `VehicleMatching.kt` (Stop 9) | Works out which car the answers describe | The person who reads the answers |
| `DiscoveryController.kt` | Runs it at the right time and keeps the result | The receptionist who arranges the visit and keeps the file |

`Discovery.kt` knows nothing about Bluetooth or screens. This file connects it to both.

#### When it runs, and who calls it

`AdapterLink` creates one when the app starts.

| Function | Runs when | Called by |
|---|---|---|
| `scan()` | A connection has just opened | `ConnectionController` |
| | You choose **Rediscover ECU** in Diagnostics | `CaptureController` |
| `retryDiscovery()` | You tap **Retry ECU** after the ECU stopped responding | `Launcher` |
| `connecting()`, `clearVehicle()` | A connection starts or ends, so the old facts must go | `ConnectionController` |
| `updateAvailability()` | Each live reading arrives | `LivePreview` |
| `publishEvidence()` | A trip or test has finished | `CaptureController` |
| `carChanged()` | You choose another vehicle, or answer a question about this one | `AdapterLink` |
| `forgetTuning()` | You tap **Restore default polling** | `DiagnosticTools` |

#### What it keeps

| Value | Meaning | Used for |
|---|---|---|
| `scanning` | Is discovery running now? | "Checking ECU…" on Home |
| `targets` | Supported PIDs that the app has a name for | What to ask for |
| `selectable` | `targets` without the ones that keep giving no answer | What you can pick on Dashboard and Live data |
| `match` | The `VehicleMatch` from Stop 9 | Checking the car against your profile and vehicle files |
| `tuning` | How to ask this car quickly | Live readings and trips |
| `evidence` | How well each request has worked before | The report in Diagnostics |
| `report`, `transcript`, `saved` | Text for you to read: the summary, the raw conversation, and the last one saved | Diagnostics and Recordings |

#### scan(), step by step

1. **May it run now?** It needs an open connection. Nothing else may be using the adapter, unless this is a reconnect during a trip. If the answer is no, it returns a `Refusal` with a reason such as "Scanner unavailable. Reconnect and try again."
2. **Borrow the adapter** with a lease (Stop 2), as `DISCOVERY`.
3. **Forget the previous car**, so that old facts are never shown for a new one.
4. **Start the thread** `ELM-discovery`, because the conversation takes seconds.
5. **Talk to the car** with `matchVehicle()`. Before each command the status changes to "Reading 0100…" and so on.
6. **Give the adapter back.**
7. **Look up what is remembered** about this car with this adapter, using the key from Stop 9.
8. **Publish everything on the main thread**, start the live readings, and save the report. If a trip was waiting for a reconnect, tell it to go on.

If something fails on the way, it reports `linkFailed()` to `ConnectionController`, which you know from Stop 10.

#### Keeping the VIN out of the transcript

```kotlin
val raw = response.raw
if (privateId) return raw
log.append("$command ...")
```

`matchVehicle()` marks its VIN and software questions as private. For those, the function returns before it reaches the line that writes to the log. So the saved discovery report does not contain your VIN.

#### Learning that a reading does not work

A car may say it supports a reading and then never give it. `updateAvailability()` counts this:

| What arrives | What happens |
|---|---|
| `NO DATA` three times in a row | The reading is taken off the list you can choose from |
| A good value | The count starts again, and the reading is put back on the list |
| Another problem, such as a damaged reply | The count starts again, because this does not show that the reading is missing |

One `NO DATA` could be chance. Three in a row is a pattern. With `NO DATA`, `NO DATA`, a good value and `NO DATA` again, the reading stays on the list, because the good value restarted the count.

#### If the car does not match your choice

Suppose you chose the Eon on Home, but another car is connected. The app calls this a **mismatch**. It then treats the car as one it has never seen: saved settings and earlier results are put aside, not deleted. If you correct your choice, `carChanged()` brings them back.

#### When results are remembered

`publishEvidence()` runs after a trip. It accepts the results only if the trip was complete and the same car is still connected. A trip that ended with a fault could teach the app something wrong.

#### Kotlin in this file

- **`thread(name = "ELM-discovery") { ... }`** starts a new thread that runs the block. The name helps you find it when you look for a problem.
- **A function inside a function**, such as `update` and `exchange` inside `scan()`, can use the values around it. It exists only there.
- **`try { ... } catch (e: IOException) { ... }`** means "try this, and if this kind of error happens, do that instead".
- **`internal val selectable get() = ...`** is worked out again each time someone reads it, so it is never out of date.
- **`Admission.Started` or `Admission.Denied(reason)`** is an answer with a reason attached. It says more than true or false.

### Stop 12: AdapterLink.kt

[Open the file](../app/src/main/java/com/avirup/elmobdscanner/AdapterLink.kt)

**Purpose:** the front desk of the app. Screens ask here for everything about the adapter, the car and recordings, and it passes each request to the right part.

It does very little itself. At a hotel's front desk you ask for a taxi, a key or breakfast. The person at the desk does not drive or cook, but knows who does.

#### When it runs, and who calls it

There is exactly one `AdapterLink`. The app object creates it the first time anything asks for it, which is normally when you open the app:

```kotlin
class ScannerApp : Application() {
    val link by lazy { AdapterLink(this) }
}
```

Android creates one `ScannerApp` for the whole app, before any screen. Screens come and go, but `ScannerApp` and its `link` stay. That is why a trip continues when you leave the app or Android rebuilds the screen.

Without a trip, leaving the app disconnects the scanner. `MainActivity` does that on purpose. Turning the phone is not affected, because the app tells Android that it handles this itself and the screen is not rebuilt.

Almost every screen uses it: Home, Dashboard, Live data, Recordings, Vehicle and Diagnostics. The recording service uses it too, so a trip with the screen off has the same connection.

#### Who works behind the desk

| Part | Looks after | Stop |
|---|---|---|
| `bluetooth` | The connection | 10 |
| `discovery` | What is known about the car | 11 |
| `preview` | Live values when no trip is running | Part 4 |
| `capture` | Recording trips and running tests | Part 5 |
| `recordings` | Saved files | Part 5 |
| `diagnostics` | Tests and their results | Part 7 |
| `vehicles` | Vehicle files and your vehicle profiles | Part 7 |
| `dispatcher` | Deciding whether something may start now | Below |

#### Mostly one-line answers

Nearly the whole file looks like this:

```kotlin
val status get() = bluetooth.status
fun connect() = bluetooth.connect()
```

"If someone asks for the status, ask `bluetooth`. If someone wants to connect, tell `bluetooth`."

Why not let screens talk to `bluetooth` themselves?

- A screen has to know one object instead of eight.
- The parts behind it can be reorganised without changing any screen. This has happened: all of this code used to be in this one file, and in Alpha 30 it was split up while the screens stayed the same.

A few functions do a little more, because the task concerns several parts. `deleteRecordings()` refuses while something is being recorded. Afterwards it tells `vehicles` and `diagnostics` that the files are gone.

#### Following one tap: Start recording

```
Dashboard        link.startRecording()
AdapterLink        capture.startRecording()
CaptureController    dispatcher.request(Trip)
OperationDispatcher    may this start now?
                         yes: CaptureController begins the trip
                         no:  show the reason
```

#### The gatekeeper: OperationDispatcher.kt

[Open the file](../app/src/main/java/com/avirup/elmobdscanner/OperationDispatcher.kt)

Only one trip or test can run at a time. The `OperationDispatcher` guards that rule. It gives one of three answers:

| Answer | Meaning |
|---|---|
| `Started` | It is running |
| `WaitingForPreview` | A live reading is using the adapter at this moment. It starts as soon as that reading is finished |
| `Denied(reason)` | Not now, and this is why |

The reasons are in the `Refusal` list, each with the message you see. Some of them:

| Reason | Message |
|---|---|
| `ACTIVE` | Stop the current recording or test first. |
| `SCANNING` | Wait for ECU discovery to finish. |
| `CONNECTION` | Connect to the ECU from Home first. |
| `STORAGE` | Low storage · free up space before recording |

It differs from the lease in Stop 2. The lease protects the **adapter**, for one short exchange or for a whole trip. The dispatcher protects the **plan**: what the app as a whole is doing now.

#### Kotlin in this file

- **`val status get() = bluetooth.status`** has no value of its own. Each time someone reads it, it asks `bluetooth`. So there is one true value, never two copies that disagree.
- **`internal var autoStart by capture::autoStart`** does the same for a value that can also be changed. Reading and changing both go to `capture`.
- **`::livePreview`** refers to a function without calling it. `bluetooth` needs `preview`, and `preview` needs `bluetooth`, but one has to be created first. So `bluetooth` gets a function that says "ask me later", and calls it when both exist.
- **`init { ... }`** runs once, when the object is created.
- **`enum class Refusal(val message: String)`** is a fixed list in which every entry carries a value, here its message.

That completes part 3 of the route. You have followed a tap on Connect to the moment the app knows your car and what it can tell.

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
| **Socket** | One end of a connection. The app reads replies from it and writes commands to it | Stop 2 |
| **Serial Port Profile (SPP)** | The Bluetooth mode that acts like a cable carrying text | Stop 2 |
| **Blocking call** | A line where the thread stops and waits until something happens | Stop 2 |
| **Lock, `synchronized`** | Lets only one thread at a time into a piece of code | Stop 2 |
| **Callback** | A function you hand over so that it can be called later with news | Stop 2 |
| **`null`, `?` and `?.`** | Nothing here, may be nothing, and only if there is something | Stop 2 |
| **Exception** | An error that stops the current code and jumps to the nearest matching `catch` | Stop 2 |
| **Main thread** | The thread that draws the screen. It must never be kept waiting | Stop 2 |
| **Lease** | Permission to use the adapter. Only one exists at a time | Stop 2 |
| **Deadline** | The latest moment a reply may arrive | Stop 2 |
| **`?:`** | If the value on the left is null, use what is on the right | Stop 2 |
| **`===`** | The very same object, not just an equal one | Stop 2 |
| **`private`** | Usable only inside its own class or file | Stop 2 |
| **ECU** | A small computer in the car. The engine has one, and others may handle the brakes or airbags | Stop 3 |
| **Protocol** | The set of rules the car's computers use to talk to each other. The adapter supports several | Stop 3 |
| **Baseline** | How the adapter's settings should be when nobody is using it | Stop 3 |
| **Hexadecimal** | Counting in sixteens, with A to F standing for 10 to 15. `0A` is 10 and `10` is 16 | Stop 3 |
| **Map** | A list of pairs. Look up a name to get its value | Stop 3 |
| **`it`** | The current item, when you did not give it a name | Stop 3 |
| **PID** | Parameter ID. The two digit code for a standard reading, such as `0C` for engine speed | Stop 4 |
| **Byte** | A number from 0 to 255, written as two hexadecimal digits | Stop 4 |
| **Raw reply** | The text exactly as the adapter sent it | Stop 4 |
| **Decode** | Turn raw bytes into a value with a meaning | Stop 4 |
| **Regex** | A pattern that describes what some text should look like | Stop 4 |
| **CSV** | A text file of rows, with commas between the columns | Stop 4 |
| **UTC** | The world's standard time, the same in every time zone | Stop 4 |
| **Transaction** | One command with its times, raw reply and decoded readings | Stop 4 |
| **Flush** | Push text that is waiting in memory out to the file | Stop 4 |
| **Extension function** | A function added to a type that already exists | Stop 4 |
| **OBD-II** | The standard that lets a scanner read any modern car | Stop 5 |
| **Scale, offset** | The numbers in a formula: what to multiply or divide by, and what to add | Stop 5 |
| **Stale** | Too old to be shown as the current value | Stop 5 |
| **MIL** | The engine warning light on the instrument panel | Stop 5 |
| **Bit** | The smallest piece of data, 0 or 1. Eight of them make a byte | Stop 6 |
| **Monitor** | One of the car's self-tests for its emissions equipment | Stop 6 |
| **Readiness** | Whether each monitor has finished since the codes were last cleared | Stop 6 |
| **Bank** | One side of an engine. Small engines usually have only bank 1 | Stop 6 |
| **DTC** | Diagnostic trouble code, a fault code such as P0301 | Stop 7 |
| **CAN** | The network that connects the computers in most cars since about 2008 | Stop 7 |
| **VIN** | The car's unique 17 character identity number | Stop 7 |
| **Freeze frame** | Readings the car saved at the moment a fault appeared | Stop 7 |
| **Payload** | The useful part of a message, without the address and length | Stop 7 |
| **Negative reply** | A reply starting with `7F`. The ECU understood but refuses | Stop 7 |
| **Checksum** | An extra byte calculated from the others, used to spot damage | Stop 7 |
| **Header** | The bytes in front of a message that say who sent it | Stop 7 |
| **Discovery** | Asking a newly connected car which readings it supports | Stop 8 |
| **Advertised** | What the car says it supports | Stop 8 |
| **Set** | A collection in which nothing appears twice | Stop 8 |
| **Filler, padding** | Extra bytes that only bring a message up to its full size | Stop 8 |
| **Frame** | One line of a reply, which is one message on the car's network | Stop 8 |
| **Calibration ID** | The version of the software in an ECU | Stop 9 |
| **Hash, digest** | A scrambled form of a text that can be compared but not turned back | Stop 9 |
| **Provisional** | Recognised by its description only, not by a VIN | Stop 9 |
| **Observable state** | A value that the screen watches and redraws itself for | Stop 10 |
| **Partial recording** | A trip that was saved but ended early or has a part missing | Stop 10 |
| **Transcript** | The raw conversation with the adapter, command by command | Stop 11 |
| **Mismatch** | The connected car is not the one you chose | Stop 11 |
| **Evidence** | The app's record of how well each request has worked | Stop 11 |
| **Application object** | The one object Android keeps for as long as the app is running, whatever screen is shown | Stop 12 |
| **Refusal** | The reason why something may not start now | Stop 12 |
