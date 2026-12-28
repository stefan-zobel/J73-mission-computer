package mc.sim;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A flight: where the aircraft starts, the wind, the fuel, how long the simulation runs, and the
 * events on the way (docs/flights.md).
 *
 * <pre>
 * start north 0 east 0 altitude 3000 speed 180 heading 45
 * wind from 270 speed 15
 * fuel left 900 right 900
 * duration 420
 * at 60.0 fault RALT noresp 20
 * at 90.0 cdu altitude 3500
 * expect text CAUTION RALT FAIL
 * </pre>
 */
final class Scenario {

    /** Something that happens at the start of a frame. */
    sealed interface Event {
    }

    /** A terminal fails in a way; a duration of 0 frames means until the end of the flight. */
    record Fault(int terminal, String kind, long frames) implements Event {
    }

    /** The faults of a terminal end. */
    record Clear(int terminal) implements Event {
    }

    /** The pilot sets a switch or a value on the control and display unit. */
    record Cdu(String key, String value) implements Event {
    }

    /** A tank starts to lose fuel at a rate in kilograms per second. */
    record Leak(boolean left, double rate) implements Event {
    }

    /** An event with the frame before which it happens; frames count from 1. */
    record Timed(long frame, Event event) {
    }

    static final List<String> TERMINALS = List.of("", "INS", "ADC", "RALT", "FUEL", "FCS", "CDU", "MFD");
    private static final List<String> KINDS = List.of("NORESP", "MERR", "BUSY", "SSF", "TF");

    double north;
    double east;
    double altitude = 3000.0;
    double speed = 180.0;
    double heading;
    double windFrom;
    double windSpeed;
    double fuelLeft = 900.0;
    double fuelRight = 900.0;
    double duration = 600.0;
    final List<Timed> events = new ArrayList<>();
    /** What a test expects of the flight: the lines that begin with {@code expect}, without that word. */
    final List<String> expectations = new ArrayList<>();

    static Scenario load(Path file) throws IOException {
        Scenario s = new Scenario();
        int number = 0;
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            number++;
            try {
                s.line(line);
            } catch (IllegalArgumentException e) {
                throw new IOException(file.getFileName() + ":" + number + ": " + e.getMessage());
            }
        }
        return s;
    }

    /** The number of frames of the flight. */
    long frames() {
        return Math.round(duration / FlightModel.DT);
    }

    private void line(String line) {
        int hash = line.indexOf('#');
        String[] w = (hash < 0 ? line : line.substring(0, hash)).trim().split("\\s+");
        if (w[0].isEmpty()) {
            return;
        }
        switch (w[0]) {
            case "start" -> {
                for (int i = 1; i + 1 < w.length; i += 2) {
                    double v = number(w[i + 1]);
                    switch (w[i]) {
                        case "north" -> north = v;
                        case "east" -> east = v;
                        case "altitude" -> altitude = v;
                        case "speed" -> speed = v;
                        case "heading" -> heading = v;
                        default -> throw new IllegalArgumentException("start has no " + w[i]);
                    }
                }
            }
            case "wind" -> {
                need(w, 5, "wind from DEGREES speed SPEED");
                windFrom = number(w[2]);
                windSpeed = number(w[4]);
            }
            case "fuel" -> {
                need(w, 5, "fuel left KILOGRAMS right KILOGRAMS");
                fuelLeft = number(w[2]);
                fuelRight = number(w[4]);
            }
            case "duration" -> {
                need(w, 2, "duration SECONDS");
                duration = number(w[1]);
            }
            case "at" -> {
                if (w.length < 3) {
                    throw new IllegalArgumentException("an event is: at SECONDS EVENT");
                }
                long frame = Math.round(number(w[1]) / FlightModel.DT) + 1;
                events.add(new Timed(frame, event(w, 2)));
            }
            case "expect" -> expectations.add(String.join(" ", w).substring(6).trim());
            default -> throw new IllegalArgumentException("unknown line " + w[0]);
        }
    }

    /** Parses the words of an event from an index on: the form of a line after its time. */
    static Event event(String[] w, int at) {
        String usage = "fault TERMINAL KIND [SECONDS], clear TERMINAL, cdu KEY VALUE or leak left|right RATE";
        if (w.length - at < 2) {
            throw new IllegalArgumentException("an event is " + usage);
        }
        switch (w[at]) {
            case "fault" -> {
                if (w.length - at < 3) {
                    throw new IllegalArgumentException("an event is " + usage);
                }
                String kind = w[at + 2].toUpperCase(Locale.ROOT);
                if (!KINDS.contains(kind)) {
                    throw new IllegalArgumentException("a fault is one of " + KINDS + ", not " + w[at + 2]);
                }
                long frames = w.length - at > 3 ? Math.max(1, Math.round(number(w[at + 3]) / FlightModel.DT)) : 0;
                return new Fault(terminal(w[at + 1]), kind, frames);
            }
            case "clear" -> {
                return new Clear(terminal(w[at + 1]));
            }
            case "cdu" -> {
                if (w.length - at < 3) {
                    throw new IllegalArgumentException("an event is " + usage);
                }
                return new Cdu(w[at + 1].toLowerCase(Locale.ROOT), w[at + 2].toLowerCase(Locale.ROOT));
            }
            case "leak" -> {
                if (w.length - at < 3 || !(w[at + 1].equals("left") || w[at + 1].equals("right"))) {
                    throw new IllegalArgumentException("an event is " + usage);
                }
                return new Leak(w[at + 1].equals("left"), number(w[at + 2]));
            }
            default -> throw new IllegalArgumentException("an event is " + usage);
        }
    }

    private static int terminal(String name) {
        int rt = TERMINALS.indexOf(name.toUpperCase(Locale.ROOT));
        if (rt < 1) {
            throw new IllegalArgumentException("a terminal is one of " + TERMINALS.subList(1, TERMINALS.size())
                    + ", not " + name);
        }
        return rt;
    }

    private static void need(String[] w, int n, String form) {
        if (w.length != n) {
            throw new IllegalArgumentException("the line is: " + form);
        }
    }

    private static double number(String text) {
        try {
            return Double.parseDouble(text);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(text + " is not a number");
        }
    }
}
