package mc.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * The files of the cockpit page that are made from others: {@code web/sources.js} must fit the J73
 * sources, and the page of {@code docs/replay} must be the page of {@code web}. With
 * {@code -Dmc.update=true} the test writes {@code web/sources.js} anew.
 */
class SourcesTest {

    private static final Path ROOT = Path.of(System.getProperty("mc.source", ".")).toAbsolutePath().normalize();

    private static String text(Path file) throws IOException {
        return Files.readString(file, StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    @Test
    void sourcesFitTheProgram() throws IOException {
        String made = Sources.generate(ROOT.resolve("ofp"));
        Path file = ROOT.resolve("web").resolve("sources.js");
        if (Boolean.getBoolean("mc.update")) {
            Files.writeString(file, made, StandardCharsets.UTF_8);
        }
        assertEquals(made, text(file), "web/sources.js is stale: make it with -Dmc.update=true");
        for (String type : new String[] {"INSMSG", "ADCMSG", "RALTMSG", "FUELMSG", "FUELCMD", "FCSCMD", "FCSMSG",
            "CDUMSG", "MFDATT", "MFDNAV", "MFDSTAT", "MFDPLAN"}) {
            assertTrue(made.contains("\"" + type + "\": {\"words\": "), "the message " + type);
        }
        assertTrue(made.contains("{\"name\": \"INSNORTH\", \"type\": \"POSITION\", \"kind\": \"A\", \"bits\": 32, "
                + "\"fraction\": 11, \"bit\": 0, \"word\": 0, \"note\": \"position north of the origin\"}"), made);
        assertTrue(made.contains("{\"name\": \"DLAT\", \"type\": \"U 2\", \"kind\": \"U\", \"bits\": 2, \"bit\": 1, "
                + "\"word\": 9, \"note\": \"lateral mode\"}"), made);
        assertTrue(made.contains("\"terminals\": [\"INS\", \"ADC\", \"RALT\", \"FUEL\", \"FCS\", \"CDU\", \"MFD\"]"));
    }

    @Test
    void replayHasThePage() throws IOException {
        Path replay = ROOT.resolve("docs").resolve("replay");
        for (String name : new String[] {"index.html", "style.css", "cockpit.js", "sources.js", "live.js"}) {
            assertEquals(text(ROOT.resolve("web").resolve(name)), text(replay.resolve(name)),
                    "docs/replay/" + name + " is stale: make the replay with scripts/publish.sh");
        }
    }

    @Test
    void recordCountsTheDataWordsOfACommand() {
        assertEquals(12, Recorder.dataWords(1 << 11 | 1 << 10 | 1 << 5 | 12));
        assertEquals(32, Recorder.dataWords(7 << 11 | 1 << 5));
        assertEquals(0, Recorder.dataWords(3 << 11 | 1 << 10 | 2), "transmit status word");
        assertEquals(1, Recorder.dataWords(31 << 11 | 17), "synchronize with data word");
        assertEquals(1, Recorder.dataWords(3 << 11 | 1 << 10 | 31 << 5 | 19), "transmit built-in-test word");
    }
}
