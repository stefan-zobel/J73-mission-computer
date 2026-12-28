package mc.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The scenario files. */
class ScenarioTest {

    @TempDir
    Path tmp;

    private Scenario load(String text) throws IOException {
        Path file = tmp.resolve("test.scn");
        Files.writeString(file, text);
        return Scenario.load(file);
    }

    @Test
    void readsAFlight() throws IOException {
        Scenario s = load("""
                # a comment
                start north 100 east -200 altitude 2500 speed 110 heading 90
                wind from 270 speed 15
                fuel left 300 right 310
                duration 120   # two minutes
                at 10 fault RALT noresp 2.5
                at 20.02 fault ins busy
                at 30 clear INS
                at 40 cdu Altitude 3500
                at 50 leak right 0.5
                expect text CAUTION RALT FAIL
                """);
        assertEquals(100.0, s.north);
        assertEquals(-200.0, s.east);
        assertEquals(2500.0, s.altitude);
        assertEquals(110.0, s.speed);
        assertEquals(90.0, s.heading);
        assertEquals(270.0, s.windFrom);
        assertEquals(15.0, s.windSpeed);
        assertEquals(300.0, s.fuelLeft);
        assertEquals(310.0, s.fuelRight);
        assertEquals(6000, s.frames());
        assertEquals(5, s.events.size());
        assertEquals(new Scenario.Timed(501, new Scenario.Fault(World.RALT, "NORESP", 125)), s.events.get(0));
        assertEquals(new Scenario.Timed(1002, new Scenario.Fault(World.INS, "BUSY", 0)), s.events.get(1));
        assertEquals(new Scenario.Clear(World.INS), s.events.get(2).event());
        assertEquals(new Scenario.Cdu("altitude", "3500"), s.events.get(3).event());
        assertInstanceOf(Scenario.Leak.class, s.events.get(4).event());
        assertEquals(java.util.List.of("text CAUTION RALT FAIL"), s.expectations);
    }

    @Test
    void namesTheLineOfAnError() {
        IOException e = assertThrows(IOException.class, () -> load("duration 10\nat 5 fault RADAR noresp\n"));
        assertTrue(e.getMessage().startsWith("test.scn:2: a terminal is one of"), e.getMessage());
        e = assertThrows(IOException.class, () -> load("at 5 fault INS broken\n"));
        assertTrue(e.getMessage().contains("a fault is one of"), e.getMessage());
        e = assertThrows(IOException.class, () -> load("duration soon\n"));
        assertTrue(e.getMessage().endsWith("soon is not a number"), e.getMessage());
        e = assertThrows(IOException.class, () -> load("takeoff now\n"));
        assertTrue(e.getMessage().endsWith("unknown line takeoff"), e.getMessage());
    }
}
