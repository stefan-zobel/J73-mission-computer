package mc.sim;

import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.j73.bus.BusException;
import org.j73.bus.mil1553.Mil1553;
import org.j73.bus.mil1553.Terminal;

/**
 * Everything outside the mission computer: the aircraft, the seven remote terminals on the bus, the
 * pilot's panel and the faults (docs/icd.md gives the messages of each terminal).
 */
final class World {

    static final int INS = 1;
    static final int ADC = 2;
    static final int RALT = 3;
    static final int FUEL = 4;
    static final int FCS = 5;
    static final int CDU = 6;
    static final int MFD = 7;

    /** The radar altimeter measures up to this height above the ground. */
    static final double RADAR_RANGE = 1500.0;
    /** Without a command for this many frames the flight control system levels the wings. */
    static final long COMMAND_TIMEOUT = 10;
    /** A fault without an end is given to the bus in pieces of this many frames. */
    static final long FAULT_PIECE = 25;

    /** The lengths of the messages to the display, by subaddress. */
    private static final int[] MFD_WORDS = {0, 10, 12, 3, 12};

    private static final class ActiveFault {
        String kind;
        long last;
        long given;
    }

    final FlightModel model = new FlightModel();
    final Scenario scenario;
    private final Mil1553 bus;
    long frame;

    /** The pilot's panel. */
    boolean autopilot = true;
    boolean headingMode;
    boolean altitudeMode;
    boolean speedMode;
    double selectedAltitude;
    double selectedHeading;
    double selectedSpeed;

    /** The last message the display received on each subaddress, and the flight plan it was sent. */
    final int[][] pages = new int[MFD_WORDS.length][0];
    final TreeMap<Integer, int[]> plan = new TreeMap<>();

    private long lastCommand;
    private boolean engaged;
    private final ActiveFault[] faults = new ActiveFault[MFD + 1];
    private int next;
    /** Events from outside the scenario, as lines without a time; they happen at the next frame. */
    final Queue<String> pending = new ConcurrentLinkedQueue<>();
    /** The events from outside the scenario as lines of a scenario. */
    final List<String> journal = new ArrayList<>();

    World(Scenario scenario, Mil1553 bus) {
        this.scenario = scenario;
        this.bus = bus;
        model.north = scenario.north;
        model.east = scenario.east;
        model.altitude = scenario.altitude;
        model.speed = scenario.speed;
        model.heading = FlightModel.wrap(Math.toRadians(scenario.heading));
        model.fuelLeft = scenario.fuelLeft;
        model.fuelRight = scenario.fuelRight;
        double from = Math.toRadians(scenario.windFrom);
        model.windNorth = -scenario.windSpeed * StrictMath.cos(from);
        model.windEast = -scenario.windSpeed * StrictMath.sin(from);
        double ratio = scenario.speed / FlightModel.REFERENCE_SPEED;
        model.throttle = FlightModel.DRAG * ratio * ratio / FlightModel.THRUST;
        model.throttleCommand = model.throttle;
        selectedAltitude = scenario.altitude;
        selectedHeading = model.heading;
        selectedSpeed = scenario.speed;
        attach();
    }

    /** One frame: the events that are due, the messages of the bus, then one step of the aircraft. */
    void frame() throws BusException {
        frame++;
        while (next < scenario.events.size() && scenario.events.get(next).frame() <= frame) {
            apply(scenario.events.get(next++).event());
        }
        for (String line = pending.poll(); line != null; line = pending.poll()) {
            try {
                apply(Scenario.event(line.trim().split("\\s+"), 0));
                journal.add(String.format(java.util.Locale.ROOT, "at %.2f %s", (frame - 1) * FlightModel.DT,
                        line.trim()));
            } catch (IllegalArgumentException e) {
                // a malformed event from outside is ignored
            }
        }
        for (int rt = 1; rt < faults.length; rt++) {
            ActiveFault f = faults[rt];
            if (f != null && f.given < frame) {
                if (f.last < frame) {
                    faults[rt] = null;
                    continue;
                }
                f.given = Math.min(f.last, frame + FAULT_PIECE - 1);
                bus.options("FAULT=" + rt + "," + f.kind + "," + frame + "," + f.given);
            }
        }
        bus.frame();
        if (!engaged || frame - lastCommand > COMMAND_TIMEOUT) {
            model.bankCommand = 0.0;
            model.climbCommand = 0.0;
        }
        model.step();
    }

    /** The kind of the fault of a terminal in this frame, or null. */
    String fault(int rt) {
        return faults[rt] == null ? null : faults[rt].kind;
    }

    private void apply(Scenario.Event event) {
        switch (event) {
            case Scenario.Fault f -> {
                ActiveFault a = new ActiveFault();
                a.kind = f.kind();
                a.last = f.frames() == 0 ? Long.MAX_VALUE : frame + f.frames() - 1;
                a.given = frame - 1;
                // a piece already given to the bus stays; the new fault follows it
                if (faults[f.terminal()] != null) {
                    a.given = Math.max(a.given, faults[f.terminal()].given);
                }
                faults[f.terminal()] = a;
            }
            case Scenario.Clear c -> {
                if (faults[c.terminal()] != null) {
                    faults[c.terminal()].last = faults[c.terminal()].given;
                }
            }
            case Scenario.Cdu c -> cdu(c.key(), c.value());
            case Scenario.Leak l -> {
                if (l.left()) {
                    model.leakLeft = l.rate();
                } else {
                    model.leakRight = l.rate();
                }
            }
        }
    }

    private void cdu(String key, String value) {
        switch (key) {
            case "ap" -> autopilot = value.equals("on");
            case "lateral" -> headingMode = value.equals("hdg");
            case "vertical" -> altitudeMode = value.equals("alt");
            case "speed" -> speedMode = value.equals("sel");
            case "altitude" -> selectedAltitude = Double.parseDouble(value);
            case "heading" -> selectedHeading = FlightModel.wrap(Math.toRadians(Double.parseDouble(value)));
            case "selspeed" -> selectedSpeed = Double.parseDouble(value);
            default -> throw new IllegalArgumentException("the panel has no " + key);
        }
    }

    /** A terminal that only transmits. */
    private interface Source extends Terminal {
        @Override
        default boolean receive(int subaddress, int[] words, boolean broadcast) {
            return false;
        }
    }

    private void attach() {
        bus.attach(INS, (Source) (sa, w) -> {
            if (sa != 1 || w.length != 12) {
                return false;
            }
            Words.fixed32(model.north, 11, w, 0);
            Words.fixed32(model.east, 11, w, 2);
            w[4] = Words.fixed(model.groundNorth(), 6);
            w[5] = Words.fixed(model.groundEast(), 6);
            w[6] = Words.fixed(model.altitude, 1);
            w[7] = Words.fixed(model.climb, 8);
            w[8] = Words.angle(model.heading);
            w[9] = Words.angle(model.pitch());
            w[10] = Words.angle(model.bank);
            w[11] = 0x8000;
            return true;
        });
        bus.attach(ADC, (Source) (sa, w) -> {
            if (sa != 1 || w.length != 3) {
                return false;
            }
            w[0] = Words.fixed(model.altitude, 1);
            w[1] = Words.fixed(model.speed, 6);
            w[2] = Words.fixed(model.climb, 8);
            return true;
        });
        bus.attach(RALT, (Source) (sa, w) -> {
            if (sa != 1 || w.length != 2) {
                return false;
            }
            boolean valid = model.height() < RADAR_RANGE;
            w[0] = valid ? Words.fixed(model.height(), 1) : 0;
            w[1] = valid ? 0x8000 : 0;
            return true;
        });
        bus.attach(FUEL, new Terminal() {
            @Override
            public boolean receive(int sa, int[] w, boolean broadcast) {
                if (sa != 2 || w.length != 1 || w[0] > 2) {
                    return false;
                }
                model.crossfeed = w[0];
                return true;
            }

            @Override
            public boolean transmit(int sa, int[] w) {
                if (sa != 1 || w.length != 3) {
                    return false;
                }
                w[0] = Words.fixed(model.fuelLeft, 2);
                w[1] = Words.fixed(model.fuelRight, 2);
                w[2] = Words.fixed(model.fuelFlow(), 12);
                return true;
            }
        });
        bus.attach(FCS, new Terminal() {
            @Override
            public boolean receive(int sa, int[] w, boolean broadcast) {
                if (sa != 1 || w.length != 4) {
                    return false;
                }
                engaged = (w[3] & 0x8000) != 0;
                lastCommand = frame;
                if (engaged) {
                    model.bankCommand = Words.angle(w[0]);
                    model.climbCommand = Words.fixed(w[1], 8);
                    model.throttleCommand = Words.fixed(w[2], 15);
                }
                return true;
            }

            @Override
            public boolean transmit(int sa, int[] w) {
                if (sa != 2 || w.length != 3) {
                    return false;
                }
                w[0] = Words.angle(model.heading);
                w[1] = Words.angle(model.pitch());
                w[2] = Words.angle(model.bank);
                return true;
            }
        });
        bus.attach(CDU, (Source) (sa, w) -> {
            if (sa != 1 || w.length != 4) {
                return false;
            }
            w[0] = (autopilot ? 0x8000 : 0) | (headingMode ? 0x4000 : 0) | (altitudeMode ? 0x2000 : 0)
                    | (speedMode ? 0x1000 : 0);
            w[1] = Words.fixed(selectedAltitude, 1);
            w[2] = Words.angle(selectedHeading);
            w[3] = Words.fixed(selectedSpeed, 6);
            return true;
        });
        bus.attach(MFD, new Terminal() {
            @Override
            public boolean receive(int sa, int[] w, boolean broadcast) {
                if (sa >= MFD_WORDS.length || w.length != MFD_WORDS[sa]) {
                    return false;
                }
                pages[sa] = w.clone();
                if (sa == 4) {
                    plan.put(w[0], w.clone());
                }
                return true;
            }

            @Override
            public boolean transmit(int sa, int[] w) {
                return false;
            }
        });
    }
}
