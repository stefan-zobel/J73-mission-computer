# Flights

A flight is a scenario: a text file `flights/NAME.scn` that says where the aircraft starts, what the
weather and the fuel are, and what happens on the way. The mission computer flies the same flight
plan in every scenario ([`ofp/plan.jov`](../ofp/plan.jov)); the scenarios differ in what goes wrong.
A flight is deterministic: the same scenario gives the same flight recorder output, byte for byte,
on every run and with both engines of J73-jvm.

## Flying

```
scripts/fly.sh nominal              # as fast as possible; the flight recorder goes to standard output
scripts/fly.sh sensor-loss --live   # in real time, with the cockpit on http://localhost:8073/
scripts/fly.sh nominal --interp     # with the interpreter of J73-jvm instead of its compiler
scripts/publish.sh nominal ins-loss # records for the replay page of docs/replay
```

On Windows without a POSIX shell, `scripts\fly.cmd` takes the same arguments. Both need JDK 25 or
later (`JAVA_HOME`, or `java` on the path), the classes of this project (`./mvnw -q compile`) and
the J73-jvm tool, whose jar is `../J73-jvm/target/j73-jvm.jar` or the file named by `J73_JAR`.

The exit status of the mission computer is 0 after a flight, 2 when the bus does not open (no such
scenario, say), and 3 when the self-test at power-up fails.

## The flights

| Flight | What happens | What to look for |
|---|---|---|
| `nominal` | Still air, nothing fails. | Seven waypoints; a climb, a descent, and two legs flown at 450 m above the ground with the radar altimeter (mode `RHT`). |
| `crosswind` | A wind of 25 m/s from the northwest. | The autopilot holds the track of each leg, so the heading differs from the track by the drift angle. |
| `sensor-loss` | The air data computer is silent for 30 s, later busy for a moment; the radar altimeter is silent for 40 s on a low leg. | `ADC FAIL`: the flight goes on with the inertial altitude. Busy answers are no failure. `RALT FAIL`: the autopilot leaves `RHT` and climbs to the safe altitude of the leg. |
| `ins-loss` | The inertial navigation system is silent for a minute, through a turn. | `INS FAIL` and `DEAD RECK`: the position comes from the standby heading, the airspeed and the wind found before. When the INS is back, the position jumps to the true one. |
| `low-fuel` | Little fuel; the right tank leaks for two and a half minutes. | `BINGO` while the fuel does not last for the rest of the plan, the crossfeed valve that levels the tanks, `FUEL LOW`. |
| `fcs-loss` | The flight control system is silent for 30 s. | `FCS FAIL` and `AP DISC`: the autopilot disconnects and stays off until the pilot sets its switch to off and on again. |
| `pilot` | Nothing fails; the pilot selects a heading and an altitude for a while, later a speed. | The modes `HDG` and `ALT`, and the return to the flight plan. |
| `no-go` | The flight control system does not answer at power-up. | The self-test finds it; the mission computer ends with `NO-GO` and exit status 3. |

## The flight recorder

The mission computer writes a line each second and a line for each event:

```
   TIME AP LAT  VERT TO     NORTH    EAST    ALT   SPD   HDG  ROLL    VS  FUEL
  429.0 ON NAV  RHT  FOXTR     3722   19748    682 110.8 234.4   1.0  -3.2  1748
  430.0 ON NAV  RHT  FOXTR     3667   19661    679 110.9 234.5   0.6  -3.1  1748
 430.22 CAUTION RALT FAIL
  431.0 ON NAV  VNAV FOXTR     3612   19575    677 110.8 234.6   0.3   0.9  1747
  432.0 ON NAV  VNAV FOXTR     3558   19488    680 110.2 234.6   0.0   5.2  1747
```

These lines are from the flight `sensor-loss`. `AP` is `ON` while the autopilot is engaged. `LAT` is `NAV` (the flight plan) or `HDG` (the selected
heading); `VERT` is `VNAV` (the altitude of the plan), `ALT` (the selected altitude) or `RHT` (radar
height). `TO` is the waypoint the aircraft flies to. Positions and the altitude are in meters, the
speed and the rate of climb `VS` in meters per second, heading and roll in degrees, the fuel in
kilograms.

## Scenario files

Blank lines are ignored, and so is the rest of a line after `#`.

| Line | Meaning | Default |
|---|---|---|
| `start north N east E altitude A speed S heading H` | Where the aircraft starts: meters, meters per second, degrees. Any of the pairs may be left out. | 0, 0, 3000, 180, 0 |
| `wind from DEGREES speed SPEED` | A constant wind. | none |
| `fuel left KG right KG` | The fuel in the two tanks. | 900 and 900 |
| `duration SECONDS` | The simulation ends the run after this time. | 600 |
| `at SECONDS EVENT` | An event at a time. | |
| `expect ...` | What the test `FlightTest` checks; the simulation ignores it. | |

| Event | Meaning |
|---|---|
| `fault TERMINAL KIND [SECONDS]` | The terminal (`INS`, `ADC`, `RALT`, `FUEL`, `FCS`, `CDU`, `MFD`) fails for a time, or until the end of the flight. `KIND` is `noresp` (no answer), `merr` (message error), `busy`, `ssf` (subsystem flag) or `tf` (terminal flag). |
| `clear TERMINAL` | The fault of the terminal ends, within half a second. |
| `cdu ap on` or `off` | The autopilot switch. |
| `cdu lateral nav` or `hdg` | Fly the plan, or the selected heading. |
| `cdu vertical plan` or `alt` | Hold the altitude of the plan, or the selected altitude. |
| `cdu speed plan` or `sel` | Hold the speed of the plan, or the selected speed. |
| `cdu heading DEGREES`, `cdu altitude METERS`, `cdu selspeed SPEED` | The selected values. |
| `leak left RATE` or `leak right RATE` | A tank loses fuel, in kilograms per second; a rate of 0 ends the leak. |

| Expectation | Meaning |
|---|---|
| `expect exit N` | The exit status; 0 without this line. |
| `expect text TEXT` | The flight recorder output contains the text. |
| `expect reach METERS` | The simulated aircraft comes within this distance of every waypoint. A turn starts before its waypoint, so the distance is not zero. |
| `expect final altitude METERS TOLERANCE` | The last altitude of the simulated aircraft. |

## System properties of the device

They go to the `java` command, which `scripts/fly.sh` passes on: `scripts/fly.sh nominal -Dmc.log=x.js`.

| Property | Meaning |
|---|---|
| `mc.flights=FOLDER` | The folder of the scenarios; default `flights`. |
| `mc.truth=FILE` | The true state of the aircraft once a second, as comma-separated values. |
| `mc.log=FILE` | A record of the flight for the cockpit page. |
| `mc.http=PORT` | The live cockpit on `http://localhost:PORT/`; 0 takes any free port. The server listens on this computer only. |
| `mc.web=FOLDER` | The folder of the page; default `web`. |
| `mc.pace=FACTOR` | Run at this many times real time; default 1 with `mc.http`, otherwise as fast as possible. |
| `mc.journal=FILE` | The events that the live cockpit asked for, as lines of a scenario. Added to the scenario, they give the same flight again. |
