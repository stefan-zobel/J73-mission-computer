package mc.sim;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import org.j73.bus.BusDevice;
import org.j73.bus.BusException;
import org.j73.bus.Window;
import org.j73.bus.mil1553.Mil1553;

/**
 * AIRCRAFT: the device of the mission computer. It is a MIL-STD-1553B bus with seven remote
 * terminals and the simulated aircraft behind them; a frame is 20 milliseconds.
 *
 * <p>The option {@code FLIGHT=name} names the scenario {@code name.scn} in the folder of the
 * system property {@code mc.flights} (default {@code flights}); the faults of the bus may follow
 * (docs/flights.md). Other system properties:
 *
 * <pre>
 * mc.truth=FILE    the true state of the aircraft once a second, as comma-separated values
 * mc.log=FILE      a record of the flight for the cockpit page
 * mc.http=PORT     the live cockpit on http://localhost:PORT/ (0: any free port)
 * mc.web=FOLDER    the folder of the page (default web)
 * mc.pace=FACTOR   run at FACTOR times real time (default 1 with mc.http, else as fast as possible)
 * mc.journal=FILE  the events that the live cockpit asked for, as lines of a scenario
 * </pre>
 */
public final class Aircraft implements BusDevice {

    @Override
    public String name() {
        return "AIRCRAFT";
    }

    @Override
    public Connection open(String options, Window window) throws BusException {
        Mil1553 bus = new Mil1553(window);
        String rest = bus.options(options);
        if (!rest.toUpperCase(Locale.ROOT).startsWith("FLIGHT=") || rest.indexOf(' ') >= 0) {
            throw new BusException(BusException.Kind.OPTION, "AIRCRAFT needs FLIGHT=name, not " + rest);
        }
        String name = rest.substring(7);
        Scenario scenario;
        try {
            scenario = Scenario.load(Path.of(System.getProperty("mc.flights", "flights"), name + ".scn"));
        } catch (IOException e) {
            throw new BusException(BusException.Kind.OPTION, "no flight " + name + ": " + e.getMessage());
        }
        World world = new World(scenario, bus);
        Recorder recorder = new Recorder(window, world);
        String head = Recorder.head(name, scenario, world);
        try {
            return new Flight(world, recorder, head);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** An open connection: one flight. */
    private static final class Flight implements Connection {

        private final World world;
        private final Recorder recorder;
        private final PrintWriter truth;
        private final PrintWriter log;
        private final Cockpit cockpit;
        private final double pace;
        private final long start = System.nanoTime();
        private boolean firstLogged = true;

        Flight(World world, Recorder recorder, String head) throws IOException {
            this.world = world;
            this.recorder = recorder;
            truth = writer("mc.truth");
            if (truth != null) {
                truth.print("time,north,east,altitude,speed,heading,bank,climb,throttle,left,right,height\n");
            }
            log = writer("mc.log");
            if (log != null) {
                log.print("const FLIGHT = " + head + ",\n\"record\": [\n");
            }
            String http = System.getProperty("mc.http");
            cockpit = http == null ? null
                    : new Cockpit(Integer.parseInt(http), Path.of(System.getProperty("mc.web", "web")), head,
                            world.pending);
            if (cockpit != null) {
                System.err.println("AIRCRAFT: the cockpit is on http://localhost:" + cockpit.port() + "/");
            }
            pace = Double.parseDouble(System.getProperty("mc.pace", cockpit == null ? "0" : "1"));
        }

        @Override
        public boolean frame() {
            try {
                world.frame();
            } catch (BusException e) {
                throw new IllegalStateException(e.getMessage());
            }
            if (truth != null && world.frame % 50 == 0) {
                FlightModel m = world.model;
                truth.printf(Locale.ROOT, "%.2f,%.1f,%.1f,%.1f,%.2f,%.2f,%.2f,%.2f,%.3f,%.1f,%.1f,%.1f\n",
                        world.frame * FlightModel.DT, m.north, m.east, m.altitude, m.speed,
                        Math.toDegrees(m.heading), Math.toDegrees(m.bank), m.climb, m.throttle, m.fuelLeft,
                        m.fuelRight, m.height());
            }
            String brief = log != null || cockpit != null ? recorder.frame(false) : null;
            if (log != null) {
                String frame = brief;
                if (frame != null) {
                    log.print(firstLogged ? "" : ",\n");
                    log.print(frame);
                    firstLogged = false;
                }
            }
            if (cockpit != null) {
                cockpit.frame(recorder.frame(true), brief);
            }
            if (pace > 0) {
                long due = start + (long) (world.frame * FlightModel.DT / pace * 1e9);
                long wait = due - System.nanoTime();
                if (wait > 0) {
                    try {
                        Thread.sleep(wait / 1_000_000, (int) (wait % 1_000_000));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
            }
            return world.frame < world.scenario.frames() && !world.model.crashed;
        }

        @Override
        public void close() {
            if (truth != null) {
                truth.close();
            }
            if (log != null) {
                log.print("\n]};\n");
                log.close();
            }
            if (cockpit != null) {
                cockpit.close();
            }
            String journal = System.getProperty("mc.journal");
            if (journal != null) {
                try {
                    Files.write(Path.of(journal), world.journal, StandardCharsets.UTF_8);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        }

        private static PrintWriter writer(String property) throws IOException {
            String file = System.getProperty(property);
            return file == null ? null
                    : new PrintWriter(Files.newBufferedWriter(Path.of(file), StandardCharsets.UTF_8));
        }
    }
}
