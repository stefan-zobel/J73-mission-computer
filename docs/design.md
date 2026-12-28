# Design

The mission computer is an operational flight program: the program of the computer that sits in
the middle of an aircraft's avionics. It is written in JOVIAL (J73), MIL-STD-1589C, and runs on
J73-jvm under the profile `mil1750a`, a machine with 16-bit words. Everything around it is a
simulation in Java.

```
            J73 program (ofp/)                      Java (src/main/java/mc/sim)
  +-------------------------------+        +----------------------------------------+
  | MC        cyclic executive    |        | AIRCRAFT  the device                   |
  | BUSIO     bus controller      | window | Mil1553   the bus of J73-jvm           |
  | NAV       navigation          |<======>| World     seven remote terminals,      |
  | GUIDE     control laws        | of the |           the pilot's panel, faults    |
  | MODES     autopilot modes     | bus    | FlightModel  the aircraft              |
  | FUEL      fuel management     |        | Scenario  what happens in a flight     |
  | DISPLAY   display messages    |        | Recorder  the record for the page      |
  | RECORDER  flight recorder     |        | Cockpit   the live web server          |
  +-------------------------------+        +----------------------------------------+
        | standard output                         | record, or frames over HTTP
        v                                         v
   flights/NAME.out                          web/ (the cockpit page)
```

## The program and the bus

The program is the bus controller of a simulated MIL-STD-1553B bus (the bus library of J73-jvm:
its compool J73BUS and its device interface). The two share a window of the program's storage,
which the compool [`ofp/busdef.jov`](../ofp/busdef.jov) declares: a header of four words and eight
message blocks of 38 words. An overlay-declaration gives the window a fixed address, word 61440,
the way the shared memory of a bus interface has a fixed place in the storage of a computer:

```
OVERLAY POS(BUSBASE) : HDR, MSG : WINDOW;
```

The blocks follow the header without a gap, and the table `WINDOW` lies on top of both, so the
program can also address the window as 308 plain words. In each minor frame the program

1. writes the command words of the frame's messages, and the data words it sends, into the blocks
   (`BUILD`),
2. calls `BUSFRAME`: the device sends the messages to its terminals, writes their status words and
   data words back, and advances the aircraft by 20 milliseconds,
3. reads the answers (`UNPACK`) and computes.

The program and the device never run at the same time, so a flight is deterministic. The program
needs no rule beyond the language for the window: its words change only while an external procedure
runs that the program called.

The data words of each message are a table type of the compool [`ofp/icd.jov`](../ofp/icd.jov);
the program reaches them through a pointer to the first data word of a block:

```
INS = (* P INSMSG *)(LOC(DATA1(BLK)));
INSN = (* F *)(INSNORTH @ INS);
```

[`icd.md`](icd.md) lists the messages and the schedule.

## Modules

| File | Kind | Contents |
|---|---|---|
| `busdef.jov` | compool | the window of the bus, terminal addresses, mode codes |
| `icd.jov` | compool | the messages as table types, the scalings as types |
| `state.jov` | compool | the data all modules share: time, health, cautions, sensor values, navigation solution, modes, commands |
| `plan.jov` | compool | the flight plan, a table with presets |
| `procs.jov` | compool | the procedures the modules offer to each other |
| `mc.jov` | main program | power-up, the cyclic executive, the end of the flight |
| `busio.jov` | module | the schedule of the messages, their decoding, the health of the terminals |
| `nav.jov` | module | navigation solution, dead reckoning, wind, the legs of the flight plan |
| `guide.jov` | module | the three control laws |
| `modes.jov` | module | the modes of the autopilot |
| `fuel.jov` | module | crossfeed, range, fuel cautions |
| `display.jov` | module | the messages to the display |
| `recorder.jov` | module | the flight recorder and the cautions |
| `util.jov` | module | limits, angles, conversions to the scalings of the bus |

## The cyclic executive

One pass of the main loop is a minor frame; the number of the minor frame, 0 to 7, selects the
slower tasks.

| Rate | Minor frames | Tasks |
|---|---|---|
| 50 Hz | all | `BUILD`, the frame, `UNPACK`, `NAVIGATE`, `LATERALLAW` |
| 12.5 Hz | 0, 4 | `STEER`, `VERTICALLAW`, `SPEEDLAW` |
| 6.25 Hz | 1 | `FUELMGT` |
| 6.25 Hz | 3 | `SETMODES` |
| 1 Hz | every 50th frame | a line of the flight recorder |

At power-up the program asks each terminal for its built-in-test word. A terminal that does not
answer has failed; without the INS or the flight control system the program does not fly: the
procedure `POWERUP` ends with `ABORT`, and the abort phrase of its call leads to `NO-GO`.

## Health of the terminals

`JUDGE` in `busio.jov` looks at the block status of every message. An answer that does not come,
or has the message error bit, weighs 8; an answer with the busy bit weighs 1; a good answer sets
the weight of a terminal back to 0. At a weight of 24 the terminal has failed: after three missing
answers in a row, or 24 busy ones. A failed terminal gets no messages but one poll in each major
frame, the mode command transmit status word; after three answers to the poll it is good again.
Each change raises or clears the caution of the terminal.

| Terminal fails | What the program does |
|---|---|
| INS | Dead reckoning: the heading from the standby reference of the flight control system, the airspeed, and the wind estimated before give the velocity; the position is its sum. Caution `DEAD RECK`. |
| ADC | Altitude and rate of climb from the INS; the airspeed from the ground velocity and the last wind. |
| RALT | No radar height: a low leg is flown at its safe altitude instead (mode `VNAV`). |
| FUEL | The fuel on board is counted down with the last rate of use, and the program asks for no crossfeed. |
| FCS | The autopilot disconnects, caution `AP DISC`, until the pilot cycles its switch. |
| CDU | The last switches and selected values stay. |
| MFD | The display gets no messages until it answers the poll. |

## Navigation

While the INS works, its position, velocity and attitude are the navigation solution, and the
difference between the ground velocity and the air velocity (airspeed along the heading) feeds a
slow estimate of the wind.

`STEER` works on the leg from the last waypoint to the next. With the course of the leg, it finds
the distance flown along the leg and the cross-track error, positive to the right. The track to
fly is the course, turned toward the leg by the cross-track error divided by 1500 m, at most 0.8
radians. The turn to the next leg starts before the waypoint, at the distance
`R * tan(turn / 2)`, where `R` is the radius of a turn with 25 degrees of bank at the present
ground speed; the aircraft so flies by a waypoint on the inside of the turn, not over it.

## Control laws

| Law | Rate | Formula | Limits |
|---|---|---|---|
| `LATERALLAW` | 50 Hz | bank = 1.5 * (track to fly - track), or 1.5 * (selected heading - heading) | +/-30 degrees |
| `VERTICALLAW` | 12.5 Hz | climb = 0.2 /s * (altitude to hold - altitude) | +10, -15 m/s |
| `VERTICALLAW`, mode `RHT` | 12.5 Hz | climb = 0.2 /s * (450 m - radar height) + rate at which the ground rises | +10, -15 m/s |
| `SPEEDLAW` | 12.5 Hz | thrust = 0.04 * error + integral; integral grows by 0.0008 * error each period | 0 to 1 |

The rate at which the ground rises is the rate of climb minus the rate of the radar height,
smoothed; with it the aircraft follows the terrain without lagging behind it. The integral part of
the speed law stops while the thrust lever is at a limit, so it does not wind up.

## Modes

| Mode | Values | Set by |
|---|---|---|
| autopilot | on, off | the switch of the panel; off after `FCS FAIL` until the switch is cycled |
| lateral | `NAV`, `HDG` | the panel |
| vertical | `VNAV`, `ALT`, `RHT` | the panel selects `ALT`; otherwise `RHT` on a low leg while the radar height is valid, else `VNAV` |
| speed | plan, selected | the panel |

## Cautions

| Number | Name | Condition |
|---|---|---|
| 1 to 7 | `INS FAIL` ... `MFD FAIL` | the terminal with this address has failed |
| 8 | `AP DISC` | the autopilot has disconnected |
| 9 | `FUEL LOW` | less than 200 kg on board |
| 10 | `BINGO` | the fuel lasts for less than 1.1 times the rest of the plan; cleared above 1.3 times |
| 11 | `IMBALANCE` | the tanks differ by more than 100 kg |
| 12 | `ALT LOW` | radar height below 250 m; without a radar height, altitude below 600 m |
| 13 | `DEAD RECK` | the position is dead reckoning |

## The simulation

`FlightModel` is a point mass. The flight control system reaches a commanded bank angle and rate of
climb with first-order lags (0.6 s and 1.5 s; the roll rate is at most 30 degrees per second), and
the engine follows the thrust lever with a lag of 2 s. The heading turns at `g * tan(bank) / speed`,
a coordinated turn. Thrust, drag (which grows with the square of the speed) and the rate of climb
change the speed. The wind is constant. The ground is a smooth surface of hills between 50 m and
350 m. Fuel flows to the engine from both tanks; a tank may leak, and the crossfeed valve moves
1 kg/s from one tank to the other. Without fuel the aircraft glides down.

The model computes with `double` and `StrictMath`, so a flight is the same on every platform.

## The record of a flight

With `-Dmc.log=FILE` the device writes a record for the cockpit page, a JavaScript file that
defines `FLIGHT`. Its array `record` holds frames:

```
[k, t, state, "message", "message", ...]
```

`k` is the number of the frame, `t` the bus time in microseconds, `state` the true state of the
simulated aircraft or 0, and each message its words in hexadecimal: block status, command word,
status word, data words. To keep a record small, most frames hold only the messages to the
display; the frames of power-up and one major frame in twelve hold all messages (that major frame
is what the bus monitor shows), and every eighth frame holds the true state: north, east,
altitude, speed, heading and bank in degrees, rate of climb, fuel left and right, height above the
ground, and a bit for each terminal that the simulation makes fail.

## The cockpit page

The page (`web/`) is plain HTML, CSS and JavaScript with no library. It reads frames and shows

- the flight display and the navigation display, drawn only from the messages that the program
  sent to terminal 7, the display;
- the cautions, the failed terminals and the events, from the same messages;
- a recorder chart of altitude, heading and speed, with the true state of the simulated aircraft
  as a gray line for comparison;
- the bus monitor: the messages of a major frame;
- for a selected message, its J73 declaration and the values of its items.

`web/sources.js` gives the page the layouts of the messages. `mc.sim.Sources` makes it from
`ofp/icd.jov` and `ofp/state.jov`, and the test `SourcesTest` fails when it is stale. The page
therefore decodes the bus with the declarations of the J73 program itself.

`scripts/publish.sh` copies the page to `docs/replay` and adds the records of some flights; that
folder is a static site and can be opened from the disk or served by any web server.

## The live cockpit

With `-Dmc.http=PORT` the device starts the HTTP server of the JDK on the loopback address, serves
the page, and paces the flight to real time. The page gets every frame as a server-sent event;
a page that begins to listen later first gets the flight so far. The page posts events (a fault,
a switch of the pilot's panel) as lines of a scenario without a time; the server takes an event
only from a page it served, and the event happens at the next frame. With `-Dmc.journal=FILE` the
events are written down with their times: added to the scenario, they give the same flight again.

## Tests

`./mvnw verify` runs:

| Test | What it checks |
|---|---|
| `FlightTest` | Each flight of `flights/`, flown with the bytecode compiler and with the interpreter of J73-jvm: both print the recorded flight recorder output byte for byte, nothing goes to standard error (so the compiler did not hand the program to the interpreter), the exit status is the expected one, and the expectations of the scenario hold for the simulated aircraft. |
| `FlightModelTest` | The simulated aircraft: trim, turn rate, limits, climb, wind, fuel, glide. |
| `ScenarioTest` | The scenario files and their error messages. |
| `WordsTest` | The encodings of the data words. |
| `SourcesTest` | `web/sources.js` fits the J73 sources; `docs/replay` has the page of `web`. |

There is no independent model that computes the expected output of a flight. The evidence is: two
engines of J73-jvm that agree, recorded outputs that a change must not alter unnoticed, and the
expectations about the simulated aircraft (it comes near every waypoint, it ends at the altitude of
the plan, a fault raises its caution). `-Dmc.update=true` records the outputs anew.
