package mc.sim;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Makes {@code web/sources.js} from the J73 sources of the mission computer, so that the cockpit
 * page decodes the messages of the bus with the layouts that the program itself declares.
 *
 * <p>From {@code ofp/icd.jov} come the scalings ({@code TYPE METERS A,R 14,1;}) and the messages:
 * each table type with its items, their positions and comments, and the text of its declaration.
 * From {@code ofp/state.jov} come the names of the terminals and of the cautions.
 *
 * <p>Run it as {@code java -cp target/classes mc.sim.Sources ofp web/sources.js}.
 */
public final class Sources {

    private static final Pattern SCALAR = Pattern.compile("(?m)^TYPE\\s+(\\w+)\\s+([ASUBC])(?:,[RTZ])?\\s+([\\d,]+);");
    private static final Pattern TABLE = Pattern.compile("(?ms)^TYPE\\s+(\\w+)\\s+TABLE\\s+W\\s+(\\d+);.*?^  END$");
    private static final Pattern ITEM = Pattern.compile(
            "ITEM\\s+(\\w+)\\s+([\\w ,]+?)\\s+POS\\((\\d+),\\s*(\\d+)\\);(?:\\s*\"([^\"]*)\")?");

    private Sources() {}

    public static void main(String[] args) throws IOException {
        if (args.length != 2) {
            System.err.println("usage: java mc.sim.Sources OFP-FOLDER OUTPUT.js");
            System.exit(2);
        }
        Files.writeString(Path.of(args[1]), generate(Path.of(args[0])), StandardCharsets.UTF_8);
    }

    /** The text of {@code sources.js} for the sources in a folder. */
    static String generate(Path ofp) throws IOException {
        String icd = Files.readString(ofp.resolve("icd.jov"), StandardCharsets.UTF_8).replace("\r\n", "\n");
        String state = Files.readString(ofp.resolve("state.jov"), StandardCharsets.UTF_8).replace("\r\n", "\n");
        Map<String, String> scalars = new LinkedHashMap<>();
        Matcher m = SCALAR.matcher(icd);
        while (m.find()) {
            scalars.put(m.group(1), m.group(2) + " " + m.group(3));
        }
        StringBuilder s = new StringBuilder();
        s.append("// Generated from ofp/icd.jov and ofp/state.jov by mc.sim.Sources. Do not edit.\n");
        s.append("const ICD = {\n\"messages\": {\n");
        m = TABLE.matcher(icd);
        boolean first = true;
        while (m.find()) {
            s.append(first ? "" : ",\n");
            first = false;
            s.append(quote(m.group(1))).append(": {\"words\": ").append(m.group(2)).append(", \"items\": [");
            Matcher item = ITEM.matcher(m.group());
            boolean firstItem = true;
            while (item.find()) {
                String spec = item.group(2).replaceAll("\\s+", " ").trim();
                String type = scalars.getOrDefault(spec, spec);
                String[] t = type.split("[ ,]+");
                s.append(firstItem ? "\n" : ",\n");
                firstItem = false;
                s.append("  {\"name\": ").append(quote(item.group(1))).append(", \"type\": ").append(quote(spec))
                        .append(", \"kind\": ").append(quote(t[0])).append(", \"bits\": ");
                switch (t[0]) {
                    case "A" -> s.append(1 + Integer.parseInt(t[1]) + Integer.parseInt(t[2])).append(", \"fraction\": ")
                            .append(t[2]);
                    case "S" -> s.append(1 + Integer.parseInt(t[1]));
                    case "U", "B" -> s.append(t[1]);
                    case "C" -> s.append(8 * Integer.parseInt(t[1]));
                    default -> throw new IOException("icd.jov: the item " + item.group(1) + " has the type " + spec
                            + ", which is not A, S, U, B, C or a type declared before");
                }
                s.append(", \"bit\": ").append(item.group(3)).append(", \"word\": ").append(item.group(4))
                        .append(", \"note\": ").append(quote(item.group(5) == null ? "" : item.group(5).trim()))
                        .append('}');
            }
            s.append("],\n \"text\": ").append(quote(m.group())).append('}');
        }
        s.append("\n},\n\"terminals\": ").append(names(state, "RTNAME")).append(",\n\"cautions\": ")
                .append(names(state, "CAUTNAME")).append("\n};\n");
        return s.toString();
    }

    /** The character presets of a table item as a JSON array. */
    private static String names(String source, String item) throws IOException {
        Matcher m = Pattern.compile("ITEM\\s+" + item + "\\s+C\\s+\\d+\\s*=([^;]+);").matcher(source);
        if (!m.find()) {
            throw new IOException("state.jov: no preset of " + item);
        }
        List<String> names = new ArrayList<>();
        Matcher q = Pattern.compile("'([^']*)'").matcher(m.group(1));
        while (q.find()) {
            names.add(quote(q.group(1).trim()));
        }
        return "[" + String.join(", ", names) + "]";
    }

    static String quote(String text) {
        StringBuilder s = new StringBuilder("\"");
        for (char c : text.toCharArray()) {
            switch (c) {
                case '"' -> s.append("\\\"");
                case '\\' -> s.append("\\\\");
                case '\n' -> s.append("\\n");
                default -> s.append(c);
            }
        }
        return s.append('"').toString();
    }
}
