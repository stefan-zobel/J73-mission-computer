package mc.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;

/**
 * Flies every flight of the folder {@code flights} with the mission computer, once with the
 * bytecode compiler of J73-jvm and once with its interpreter.
 *
 * <p>Both runs must print the flight recorder output of {@code flights/NAME.out}, byte for byte,
 * and write nothing to standard error; in particular the compiler must not hand the program to the
 * interpreter. The lines of the scenario that begin with {@code expect} say what else must hold:
 *
 * <pre>
 * expect exit 3                    the exit status (0 without this line)
 * expect text CAUTION RALT FAIL    a text in the output
 * expect reach 700                 the aircraft comes within 700 meters of every waypoint
 * expect final altitude 1500 30    its last altitude is 1500 meters, give or take 30
 * </pre>
 *
 * <p>The last two are checked against the true state of the simulated aircraft, which the device
 * writes when the system property {@code mc.truth} names a file; the waypoints come from
 * {@code ofp/plan.jov}. With {@code -Dmc.update=true} the test writes the output of the compiled
 * program to {@code flights/NAME.out} instead of comparing it.
 */
class FlightTest {

    private static final long TIMEOUT_SECONDS = 300;

    private static final Path ROOT = Path.of(System.getProperty("mc.source", ".")).toAbsolutePath().normalize();

    private record Run(int exit, String out, String err) {
    }

    @TempDir
    Path tmp;

    @TestFactory
    Stream<DynamicTest> flights() throws IOException {
        List<String> names = new ArrayList<>();
        try (Stream<Path> files = Files.list(ROOT.resolve("flights"))) {
            files.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".scn")).sorted()
                    .forEach(n -> names.add(n.substring(0, n.length() - 4)));
        }
        assertTrue(!names.isEmpty(), "no flights in " + ROOT.resolve("flights"));
        return names.stream().map(n -> DynamicTest.dynamicTest(n, () -> fly(n)));
    }

    private void fly(String name) throws Exception {
        Scenario scenario = Scenario.load(ROOT.resolve("flights").resolve(name + ".scn"));
        Path truth = tmp.resolve(name + ".csv");
        Run compiled = run(name, false, truth);
        Run interpreted = run(name, true, null);
        Path recorded = ROOT.resolve("flights").resolve(name + ".out");
        if (Boolean.getBoolean("mc.update")) {
            Files.writeString(recorded, compiled.out, StandardCharsets.UTF_8);
        }
        assertTrue(Files.exists(recorded), "no recorded output " + recorded + "; record it with -Dmc.update=true");
        String expected = Files.readString(recorded, StandardCharsets.UTF_8);
        assertEquals("", compiled.err, name + ": standard error of the compiled program");
        assertEquals("", interpreted.err, name + ": standard error of the interpreted program");
        assertEquals(expected, compiled.out, name + ": output of the compiled program");
        assertEquals(expected, interpreted.out, name + ": output of the interpreted program");

        int exit = 0;
        for (String e : scenario.expectations) {
            String[] w = e.split("\\s+");
            switch (w[0]) {
                case "exit" -> exit = Integer.parseInt(w[1]);
                case "text" -> assertTrue(compiled.out.contains(e.substring(4).trim()),
                        name + ": the output lacks " + e.substring(4).trim());
                case "reach" -> reach(name, truth, Double.parseDouble(w[1]));
                case "final" -> {
                    assertEquals("altitude", w[1], name + ": expect final altitude METERS TOLERANCE");
                    List<double[]> rows = truth(truth);
                    double last = rows.getLast()[3];
                    assertEquals(Double.parseDouble(w[2]), last, Double.parseDouble(w[3]),
                            name + ": the last altitude");
                }
                default -> fail(name + ": unknown expectation " + e);
            }
        }
        assertEquals(exit, compiled.exit, name + ": exit status of the compiled program");
        assertEquals(exit, interpreted.exit, name + ": exit status of the interpreted program");
    }

    /** The aircraft comes within a distance of every waypoint. */
    private void reach(String name, Path truth, double meters) throws IOException {
        String plan = Files.readString(ROOT.resolve("ofp").resolve("plan.jov"), StandardCharsets.UTF_8);
        double[] north = preset(plan, "WPNORTH");
        double[] east = preset(plan, "WPEAST");
        assertEquals(north.length, east.length, "the waypoints of ofp/plan.jov");
        List<double[]> rows = truth(truth);
        for (int i = 0; i < north.length; i++) {
            double best = Double.MAX_VALUE;
            for (double[] r : rows) {
                best = Math.min(best, Math.hypot(r[1] - north[i], r[2] - east[i]));
            }
            assertTrue(best <= meters, name + ": waypoint " + (i + 1) + " is missed by " + Math.round(best) + " m");
        }
    }

    /** The values of the preset of a table item in a J73 source. */
    private static double[] preset(String source, String item) {
        Matcher m = Pattern.compile("ITEM\\s+" + item + "\\s+F\\s*=([^;]+);").matcher(source);
        assertTrue(m.find(), "no preset of " + item);
        return Stream.of(m.group(1).split(",")).mapToDouble(s -> Double.parseDouble(s.trim())).toArray();
    }

    private static List<double[]> truth(Path file) throws IOException {
        List<double[]> rows = new ArrayList<>();
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (!line.isEmpty() && (Character.isDigit(line.charAt(0)) || line.charAt(0) == '-')) {
                rows.add(Stream.of(line.split(",")).mapToDouble(Double::parseDouble).toArray());
            }
        }
        assertTrue(!rows.isEmpty(), "the simulation wrote no state to " + file);
        return rows;
    }

    private Run run(String flight, boolean interpreter, Path truth) throws Exception {
        List<String> argv = new ArrayList<>();
        argv.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        if (truth != null) {
            argv.add("-Dmc.truth=" + truth);
        }
        argv.add("-cp");
        argv.add(Path.of(System.getProperty("j73.jar", "../J73-jvm/target/j73-jvm.jar")) + System.getProperty(
                "path.separator") + ROOT.resolve("target").resolve("classes"));
        argv.add("org.j73.cli.J73");
        argv.add("run");
        argv.add("--profile");
        argv.add("profiles/mil1750a.properties");
        if (interpreter) {
            argv.add("--backend");
            argv.add("interp");
        }
        argv.add("ofp/mc.jov");
        try (Stream<Path> files = Files.list(ROOT.resolve("ofp"))) {
            files.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".jov") && !n.equals("mc.jov"))
                    .sorted().forEach(n -> argv.add("ofp/" + n));
        }
        argv.add("--");
        argv.add(flight);
        Path out = tmp.resolve(flight + (interpreter ? ".interp" : ".jvm") + ".out");
        Path err = tmp.resolve(flight + (interpreter ? ".interp" : ".jvm") + ".err");
        Process p = new ProcessBuilder(argv).directory(ROOT.toFile()).redirectOutput(out.toFile())
                .redirectError(err.toFile()).start();
        p.getOutputStream().close();
        if (!p.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            fail(flight + ": timed out");
        }
        return new Run(p.exitValue(), text(out), text(err));
    }

    private static String text(Path file) throws IOException {
        return Files.readString(file, StandardCharsets.UTF_8).replace("\r\n", "\n");
    }
}
