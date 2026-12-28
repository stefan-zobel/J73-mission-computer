package mc.sim;

import java.util.Locale;
import org.j73.bus.Window;
import org.j73.bus.mil1553.Mil1553;

/**
 * Writes down what happened in a frame, for the cockpit page: the messages on the bus and, now and
 * then, the true state of the aircraft (docs/design.md, "The record of a flight").
 *
 * <p>A frame is a JSON array: the number of the frame, the bus time in microseconds, the true state
 * (or 0), and one string for each message. A message is its words in hexadecimal: the block status,
 * the command word, the status word and the data words.
 */
final class Recorder {

    /** Frames in a major frame. */
    static final int MAJOR = 8;
    /** The true state goes into every frame whose number is a multiple of this. */
    static final int TRUTH_EVERY = 8;
    /** In a short record, one major frame in this many keeps all its messages. */
    static final int FULL_EVERY = 12;

    private final Window window;
    private final World world;

    Recorder(Window window, World world) {
        this.window = window;
        this.world = world;
    }

    /**
     * The frame just past.
     *
     * @param all whether to keep all messages; otherwise only those to the display are kept,
     *     except in the frames of power-up and in one major frame in {@link #FULL_EVERY}
     * @return the frame, or null if a short record has nothing to keep of it
     */
    String frame(boolean all) {
        long k = world.frame;
        boolean full = all || k <= MAJOR || (k - 1) / MAJOR % FULL_EVERY == 0;
        boolean truth = k % TRUTH_EVERY == 0;
        StringBuilder s = new StringBuilder(256);
        s.append('[').append(k).append(',').append(window.get(2)).append(',');
        if (truth) {
            truth(s);
        } else {
            s.append('0');
        }
        int kept = 0;
        int blocks = (int) window.get(1);
        for (int b = 0; b < blocks; b++) {
            int base = Mil1553.HEADER_WORDS + b * Mil1553.BLOCK_WORDS;
            int command = (int) window.get(base);
            if (!full && command >>> 11 != World.MFD) {
                continue;
            }
            s.append(",\"");
            hex(s, (int) window.get(base + 3));
            hex(s, command);
            hex(s, (int) window.get(base + 4));
            for (int i = 0, n = dataWords(command); i < n; i++) {
                hex(s, (int) window.get(base + 6 + i));
            }
            s.setLength(s.length() - 1);
            s.append('"');
            kept++;
        }
        s.append(']');
        return kept > 0 || truth ? s.toString() : null;
    }

    /** The number of data words of a message, from its command word. */
    static int dataWords(int command) {
        int subaddress = command >>> 5 & 31;
        int count = command & 31;
        if (subaddress == 0 || subaddress == 31) {
            return count >= 16 ? 1 : 0;
        }
        return count == 0 ? 32 : count;
    }

    private void truth(StringBuilder s) {
        FlightModel m = world.model;
        int faults = 0;
        for (int rt = 1; rt <= World.MFD; rt++) {
            if (world.fault(rt) != null) {
                faults |= 1 << rt;
            }
        }
        s.append(String.format(Locale.ROOT, "[%.0f,%.0f,%.0f,%.1f,%.1f,%.1f,%.1f,%.0f,%.0f,%.0f,%d]", m.north, m.east,
                m.altitude, m.speed, Math.toDegrees(m.heading), Math.toDegrees(m.bank), m.climb, m.fuelLeft,
                m.fuelRight, m.height(), faults));
    }

    private static void hex(StringBuilder s, int word) {
        String h = Integer.toHexString(word & 0xFFFF).toUpperCase(Locale.ROOT);
        s.append("0000", h.length(), 4).append(h).append(' ');
    }

    /** The head of a record: the name of the flight and what the page needs to know about the world. */
    static String head(String name, Scenario scenario, World world) {
        return String.format(Locale.ROOT,
                "{\"name\":\"%s\",\"dt\":%s,\"frames\":%d,\"wind\":[%.2f,%.2f],\"radarRange\":%.0f",
                name, FlightModel.DT, scenario.frames(), world.model.windNorth, world.model.windEast,
                World.RADAR_RANGE);
    }
}
