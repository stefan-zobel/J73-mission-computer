# Interface Control Document

This note lists every message on the bus of the mission computer: which terminal sends or receives
it, when, and what each data word means. The compool [`ofp/icd.jov`](../ofp/icd.jov) is the
authority: there each message is a table type whose items have positions, and the program reads
and writes the words through these declarations. The cockpit page decodes the bus with the same
declarations (`web/sources.js` is made from the compool).

## Conventions

- A word has 16 bits. Bit 0 is the most significant bit, as in the positions of specified tables
  (MIL-STD-1589C 2.1.2.4): `POS(5,0)` is bit 5 of word 0.
- A fixed item `A s,f` is a two's complement number with `s` integer bits and `f` fraction bits,
  so its value is the integer in the word divided by 2**f. The attribute `R` (`A,R s,f`) rounds a
  value to the nearest step when it is converted to the type; the simulated terminals also round
  their words to the nearest step.
- An item of two words has its more significant word first.

| Type | Declaration | Unit | One step |
|---|---|---|---|
| `ANGLE` | `A,R 0,15` | half circles, -1 up to 1; the value times 180 is degrees | 0.0055 degrees |
| `METERS` | `A,R 14,1` | meters | 0.5 m |
| `VELOCITY` | `A,R 9,6` | meters per second | 1/64 m/s |
| `CLIMB` | `A,R 7,8` | meters per second | 1/256 m/s |
| `KILOS` | `A,R 13,2` | kilograms | 0.25 kg |
| `FLOWRATE` | `A,R 3,12` | kilograms per second | 1/4096 kg/s |
| `RATIO` | `A,R 0,15` | 0 up to 1 | 1/32768 |
| `POSITION` | `A,R 20,11` | meters, in two words | 1/2048 m |

An angle is measured from north toward east; it wraps around at 180 degrees, so the word 8000
(hexadecimal) is -180 degrees. Positions are meters north and east of an origin on a flat earth.

## Terminals

| Address | Name | Terminal |
|---|---|---|
| 1 | INS | inertial navigation system |
| 2 | ADC | air data computer |
| 3 | RALT | radar altimeter |
| 4 | FUEL | fuel system |
| 5 | FCS | flight control system |
| 6 | CDU | control and display unit: the pilot's panel |
| 7 | MFD | multifunction display |

## Frames

A minor frame is 20 milliseconds; eight minor frames, numbered 0 to 7, are a major frame. The
procedure `BUILD` of [`ofp/busio.jov`](../ofp/busio.jov) holds the schedule.

| Minor frame | Messages |
|---|---|
| every | INS transmits 1; FCS receives 1 |
| 0 | broadcast mode command synchronize with data word (the number of the major frame); ADC transmits 1 |
| 1 | FUEL transmits 1; MFD receives 1 |
| 2 | RALT transmits 1; FCS transmits 2 |
| 3 | CDU transmits 1; FUEL receives 2 |
| 4 | ADC transmits 1 |
| 5 | MFD receives 1; MFD receives 2 |
| 6 | RALT transmits 1; FCS transmits 2 |
| 7 | MFD receives 3; each failed terminal: mode command transmit status word |

The first frame after power-up carries the mode command transmit built-in-test word to each
terminal; the next frames carry the flight plan to the display, one waypoint in a frame. A terminal
that has failed gets none of its messages, only the poll of minor frame 7.

## Messages

### INS, terminal 1, transmits subaddress 1: `INSMSG`

Position, velocity and attitude from the inertial navigation system. 12 data words; sent in every minor frame.

| Item | Word | Bits | Type | Meaning |
|---|---|---|---|---|
| `INSNORTH` | 0 to 1 | all | `POSITION` | position north of the origin, m |
| `INSEAST` | 2 to 3 | all | `POSITION` | position east of the origin, m |
| `INSVELN` | 4 | all | `VELOCITY` | velocity over the ground, north, m/s |
| `INSVELE` | 5 | all | `VELOCITY` | velocity over the ground, east, m/s |
| `INSALT` | 6 | all | `METERS` | inertial altitude, m |
| `INSVS` | 7 | all | `CLIMB` | vertical velocity, m/s |
| `INSHDG` | 8 | all | `ANGLE` | true heading |
| `INSPITCH` | 9 | all | `ANGLE` |  |
| `INSROLL` | 10 | all | `ANGLE` |  |
| `INSVALID` | 11 | 0 | `B 1` | the platform is aligned |

### ADC, terminal 2, transmits subaddress 1: `ADCMSG`

Air data. 3 data words; sent in minor frames 0 and 4.

| Item | Word | Bits | Type | Meaning |
|---|---|---|---|---|
| `ADCALT` | 0 | all | `METERS` | barometric altitude, m |
| `ADCTAS` | 1 | all | `VELOCITY` | true airspeed, m/s |
| `ADCVS` | 2 | all | `CLIMB` | rate of climb, m/s |

### RALT, terminal 3, transmits subaddress 1: `RALTMSG`

The radar altimeter. The height is valid up to 1500 m above the ground. 2 data words; sent in minor frames 2 and 6.

| Item | Word | Bits | Type | Meaning |
|---|---|---|---|---|
| `RALTHGT` | 0 | all | `METERS` | height above the ground, m |
| `RALTVALID` | 1 | 0 | `B 1` | the ground is in range |

### FUEL, terminal 4, transmits subaddress 1: `FUELMSG`

The quantities in the two tanks and the flow to the engine. 3 data words; sent in minor frame 1.

| Item | Word | Bits | Type | Meaning |
|---|---|---|---|---|
| `FUELLEFT` | 0 | all | `KILOS` | kg |
| `FUELRIGHT` | 1 | all | `KILOS` | kg |
| `FUELFLOW` | 2 | all | `FLOWRATE` | flow to the engine, kg/s |

### FUEL, terminal 4, receives subaddress 2: `FUELCMD`

The crossfeed valve. 1 data word; sent in minor frame 3.

| Item | Word | Bits | Type | Meaning |
|---|---|---|---|---|
| `FUELXFEED` | 0 | 14 to 15 | `U 2` | 0 off, 1 left to right, 2 right to left |

### FCS, terminal 5, receives subaddress 1: `FCSCMD`

The commands of the autopilot. Without a command for ten frames, or with the engage bit off, the flight control system levels the wings and holds the altitude. 4 data words; sent in every minor frame.

| Item | Word | Bits | Type | Meaning |
|---|---|---|---|---|
| `FCSROLL` | 0 | all | `ANGLE` | commanded bank angle |
| `FCSCLIMB` | 1 | all | `CLIMB` | commanded rate of climb, m/s |
| `FCSTHRUST` | 2 | all | `RATIO` | commanded thrust lever, 0 to 1 |
| `FCSENGAGE` | 3 | 0 | `B 1` | the autopilot is engaged |

### FCS, terminal 5, transmits subaddress 2: `FCSMSG`

The standby attitude reference, used when the INS has failed. 3 data words; sent in minor frames 2 and 6.

| Item | Word | Bits | Type | Meaning |
|---|---|---|---|---|
| `SBYHDG` | 0 | all | `ANGLE` | standby attitude reference |
| `SBYPITCH` | 1 | all | `ANGLE` |  |
| `SBYROLL` | 2 | all | `ANGLE` |  |

### CDU, terminal 6, transmits subaddress 1: `CDUMSG`

The switches and selected values of the pilot's panel. 4 data words; sent in minor frame 3.

| Item | Word | Bits | Type | Meaning |
|---|---|---|---|---|
| `CDUAP` | 0 | 0 | `B 1` | autopilot switch |
| `CDUHDG` | 0 | 1 | `B 1` | lateral: selected heading |
| `CDUALT` | 0 | 2 | `B 1` | vertical: selected altitude |
| `CDUSPD` | 0 | 3 | `B 1` | speed: selected speed |
| `CDUSELALT` | 1 | all | `METERS` | m |
| `CDUSELHDG` | 2 | all | `ANGLE` |  |
| `CDUSELSPD` | 3 | all | `VELOCITY` | m/s |

### MFD, terminal 7, receives subaddress 1: `MFDATT`

The flight display. 10 data words; sent in minor frames 1 and 5.

| Item | Word | Bits | Type | Meaning |
|---|---|---|---|---|
| `DPITCH` | 0 | all | `ANGLE` |  |
| `DROLL` | 1 | all | `ANGLE` |  |
| `DHDG` | 2 | all | `ANGLE` |  |
| `DALT` | 3 | all | `METERS` | m |
| `DSPD` | 4 | all | `VELOCITY` | m/s |
| `DVS` | 5 | all | `CLIMB` | m/s |
| `DTGTALT` | 6 | all | `METERS` | m |
| `DTGTHDG` | 7 | all | `ANGLE` |  |
| `DTGTSPD` | 8 | all | `VELOCITY` | m/s |
| `DAPON` | 9 | 0 | `B 1` | autopilot engaged |
| `DLAT` | 9 | 1 to 2 | `U 2` | lateral mode |
| `DVERT` | 9 | 3 to 4 | `U 2` | vertical mode |
| `DSPDSEL` | 9 | 5 | `B 1` | selected speed |
| `DDEADRK` | 9 | 6 | `B 1` | dead reckoning |
| `DRVALID` | 9 | 7 | `B 1` | radar height valid |

### MFD, terminal 7, receives subaddress 2: `MFDNAV`

The navigation display. 12 data words; sent in minor frame 5.

| Item | Word | Bits | Type | Meaning |
|---|---|---|---|---|
| `DNORTH` | 0 to 1 | all | `POSITION` | m |
| `DEAST` | 2 to 3 | all | `POSITION` | m |
| `DTRACK` | 4 | all | `ANGLE` |  |
| `DGSPD` | 5 | all | `VELOCITY` | m/s |
| `DWPT` | 6 | all | `U 16` | waypoint the aircraft flies to |
| `DNWPT` | 7 | all | `U 16` | waypoints in the plan |
| `DDIST` | 8 | all | `U 16` | distance to it, steps of 10 m |
| `DXTE` | 9 | all | `METERS` | cross-track error, right positive, m |
| `DFUEL` | 10 | all | `KILOS` | fuel on board, kg |
| `DRHGT` | 11 | all | `METERS` | radar height, m |

### MFD, terminal 7, receives subaddress 3: `MFDSTAT`

Cautions and failed terminals. Bit n of DCAUTION, counted from the most significant bit, is caution n; bit n of DFAILED is terminal n. 3 data words; sent in minor frame 7.

| Item | Word | Bits | Type | Meaning |
|---|---|---|---|---|
| `DCAUTION` | 0 | all | `B 16` | one bit for each caution |
| `DFAILED` | 1 | all | `B 16` | bit n: terminal n has failed |
| `DRANGE` | 2 | all | `U 16` | range with the fuel, kilometers |

### MFD, terminal 7, receives subaddress 4: `MFDPLAN`

The flight plan. 12 data words; sent at power-up, one waypoint in a frame.

| Item | Word | Bits | Type | Meaning |
|---|---|---|---|---|
| `DPINDEX` | 0 | all | `U 16` |  |
| `DPCOUNT` | 1 | all | `U 16` |  |
| `DPNORTH` | 2 to 3 | all | `POSITION` | m |
| `DPEAST` | 4 to 5 | all | `POSITION` | m |
| `DPALT` | 6 | all | `METERS` | m |
| `DPSPD` | 7 | all | `VELOCITY` | m/s |
| `DPLOW` | 8 | 0 | `B 1` | flown at radar height |
| `DPNAME` | 9 to 11 | all | `C 6` | its name, two characters in a word |
