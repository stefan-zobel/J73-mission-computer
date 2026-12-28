# J73-mission-computer

An operational flight program in JOVIAL (J73), MIL-STD-1589C: the mission computer of a small,
fictional aircraft. The program is the bus controller of a MIL-STD-1553B data bus. Fifty times a
second it reads the sensors, navigates along a flight plan, flies the aircraft through the
autopilot, manages the fuel, watches the health of the terminals on the bus, and tells the display
and the flight recorder.

The program runs on [J73-jvm](https://github.com/stefan-zobel/J73-jvm), an implementation of J73 on the Java virtual machine,
and uses its virtual bus. The aircraft, its seven remote terminals and the faults are a simulation
in Java; a cockpit page in the browser shows a flight, live or from a record.

[![The cockpit page during the flight sensor-loss](docs/img/cockpit.png)](https://stefan-zobel.github.io/J73-mission-computer/replay/index.html?flight=sensor-loss)

Watch a recorded flight in the browser: [nominal](https://stefan-zobel.github.io/J73-mission-computer/replay/index.html?flight=nominal), in which nothing fails, or
[sensor-loss](https://stefan-zobel.github.io/J73-mission-computer/replay/index.html?flight=sensor-loss), with failed sensors.
Drag the time slider to move through the flight, and select a message in the bus monitor to see its
J73 declaration and its values.

The flight display and the navigation display show only what the J73 program sends to the display
terminal. The bus monitor shows the messages of a major frame; for a selected message the page
shows the J73 declaration of its data words and their values, decoded with that declaration.

## What it shows of the language

| J73 | Where |
|---|---|
| Compools as the interfaces between modules | `ofp/busdef.jov`, `icd.jov`, `state.jov`, `plan.jov`, `procs.jov` |
| Specified tables: every bit of a message has its position | `ofp/icd.jov` |
| An overlay at an absolute address: the bus window has a fixed place in storage, and a table of plain words lies on top of it | `ofp/busdef.jov`, `TELL` of `ofp/busio.jov` |
| Table types reached through typed pointers | `GETINS` and the other decoders of `ofp/busio.jov`, `ofp/display.jov` |
| Fixed-point types with a scaling for each quantity | the types `ANGLE`, `METERS`, `VELOCITY` ... of `ofp/icd.jov`; the conversions of `ofp/util.jov` |
| Status types and case statements | the modes of `ofp/state.jov`, `ofp/modes.jov`, `ofp/guide.jov` |
| Tables with presets | the flight plan `ofp/plan.jov`, the names of the cautions in `ofp/state.jov` |
| Bit and byte pseudo-variables | `SHOWSTAT` of `ofp/display.jov`, `STEER` of `ofp/nav.jov` |
| An abort phrase | the self-test at power-up in `ofp/mc.jov` |
| Separate modules linked into one program | the fourteen files of `ofp/` |

## Running it

You need JDK 25 or later and a checkout of [J73-jvm](https://github.com/stefan-zobel/J73-jvm) next to this folder.

```
# once: build the J73-jvm tool
cd ../J73-jvm && ./mvnw -q package -DskipTests && cd -

# build the simulation
./mvnw -q compile

# fly a flight; the flight recorder goes to standard output
scripts/fly.sh nominal

# fly in real time and watch: open http://localhost:8073/ meanwhile
scripts/fly.sh sensor-loss --live

# look at a recorded flight: open this file in a browser
docs/replay/index.html
```

On Windows without a POSIX shell use `mvnw.cmd` and `scripts\fly.cmd`. A J73-jvm jar elsewhere is
named by the environment variable `J73_JAR` (and by `-Dj73.jar=...` for Maven).

In the live cockpit the pilot's panel and the fault buttons act on the running flight: fail the
radar altimeter on a low leg, or the flight control system, and watch the program react.

## The flights

`flights/` holds eight scenarios: a flight in which nothing fails, one in a crosswind, and flights
with failed sensors, a failed inertial navigation system, a fuel leak, a failed flight control
system, a pilot who takes over, and a self-test that fails. [`docs/flights.md`](docs/flights.md)
describes them and the form of a scenario.

## Tests

```
./mvnw verify
```

flies every flight with the bytecode compiler and with the interpreter of J73-jvm and compares the
flight recorder output of both with the recorded one, byte for byte; it also checks the simulated
aircraft against the expectations of each scenario. `./mvnw verify -Dmc.update=true` records the
outputs anew.

## Documents

| Document | Contents |
|---|---|
| [`docs/design.md`](docs/design.md) | the program and the bus, the modules, the cyclic executive, health of the terminals, navigation, control laws, modes, cautions, the simulation, the record of a flight, the cockpit, the tests |
| [`docs/icd.md`](docs/icd.md) | the interface control document: terminals, the schedule of a major frame, every message word by word |
| [`docs/flights.md`](docs/flights.md) | how to fly, the flights, the flight recorder, scenario files, the system properties of the device |

## Layout

```
ofp/                 the J73 program: five compools, the main program, eight modules
src/main/java/       the device AIRCRAFT: flight model, terminals, scenarios, record, live server
src/test/java/       the tests
flights/             scenarios (*.scn) and the recorded flight recorder outputs (*.out)
web/                 the cockpit page: HTML, CSS and JavaScript without any library
docs/                the documents, and docs/replay: the page with the records of two flights
profiles/            the target machine of the program, a copy of the profile mil1750a of J73-jvm
scripts/             fly.sh, fly.cmd, publish.sh, env.sh
```

## License

Apache License 2.0, see [`LICENSE`](LICENSE).
