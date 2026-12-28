package mc.sim;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * The live cockpit: a web server on this computer only, made with the HTTP server of the JDK. It
 * serves the page of the folder {@code web}, sends every frame of the flight to the pages that
 * listen, and takes the events that a page asks for (docs/design.md, "The live cockpit").
 *
 * <pre>
 * GET  /            the page and its files
 * GET  /live.js     tells the page that the flight is live, and its head
 * GET  /events      the frames, as server-sent events
 * POST /event       an event as a line of a scenario without its time: fault RALT noresp 10
 * </pre>
 */
final class Cockpit {

    private static final Map<String, String> TYPES = Map.of("html", "text/html; charset=utf-8", "js",
            "text/javascript; charset=utf-8", "css", "text/css; charset=utf-8");
    /** A listener that falls this many frames behind is dropped. */
    private static final int BACKLOG = 5000;

    private final HttpServer server;
    private final Path web;
    private final String head;
    private final Queue<String> events;
    private final List<LinkedBlockingQueue<String>> listeners = new CopyOnWriteArrayList<>();
    /** The flight so far in its short form, for a page that begins to listen later. */
    private final List<String> past = new ArrayList<>();
    private volatile boolean closed;

    Cockpit(int port, Path web, String head, Queue<String> events) throws IOException {
        this.web = web.toAbsolutePath().normalize();
        this.head = head;
        this.events = events;
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
        server.createContext("/", this::file);
        server.createContext("/live.js", x -> send(x, 200, "js", "const LIVE = " + head + "};\n"));
        server.createContext("/events", this::stream);
        server.createContext("/event", this::event);
        server.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "cockpit");
            t.setDaemon(true);
            return t;
        }));
        server.start();
    }

    int port() {
        return server.getAddress().getPort();
    }

    /**
     * Sends a frame to every page that listens.
     *
     * @param frame the frame with all its messages
     * @param brief the frame as a short record keeps it, or null if that keeps nothing of it
     */
    synchronized void frame(String frame, String brief) {
        if (brief != null) {
            past.add(brief);
        }
        for (LinkedBlockingQueue<String> q : listeners) {
            if (q.size() > BACKLOG + past.size()) {
                listeners.remove(q);
            } else {
                q.add(frame);
            }
        }
    }

    void close() {
        closed = true;
        frame("end", null);
        server.stop(1);
    }

    private void file(HttpExchange x) throws IOException {
        String path = x.getRequestURI().getPath();
        Path file = web.resolve(path.equals("/") ? "index.html" : path.substring(1)).normalize();
        String name = file.getFileName().toString();
        String type = TYPES.get(name.substring(name.lastIndexOf('.') + 1));
        if (!x.getRequestMethod().equals("GET") || !file.startsWith(web) || type == null
                || !Files.isRegularFile(file)) {
            send(x, 404, "html", "not found");
            return;
        }
        byte[] body = Files.readAllBytes(file);
        x.getResponseHeaders().set("Content-Type", type);
        x.getResponseHeaders().set("Cache-Control", "no-store");
        x.sendResponseHeaders(200, body.length);
        try (OutputStream out = x.getResponseBody()) {
            out.write(body);
        }
    }

    private void stream(HttpExchange x) throws IOException {
        x.getResponseHeaders().set("Content-Type", "text/event-stream");
        x.getResponseHeaders().set("Cache-Control", "no-store");
        x.sendResponseHeaders(200, 0);
        LinkedBlockingQueue<String> q = new LinkedBlockingQueue<>();
        synchronized (this) {
            q.addAll(past);
            listeners.add(q);
        }
        try (OutputStream out = x.getResponseBody()) {
            while (!closed) {
                String frame = q.take();
                StringBuilder s = new StringBuilder("data: ").append(frame).append("\n\n");
                // several frames in one write when the page is behind
                for (String more = q.poll(); more != null; more = q.poll()) {
                    s.append("data: ").append(more).append("\n\n");
                }
                out.write(s.toString().getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            // the page has gone
        } finally {
            listeners.remove(q);
        }
    }

    private void event(HttpExchange x) throws IOException {
        // Only a page that this server sent may ask for an event.
        String origin = x.getRequestHeaders().getFirst("Origin");
        boolean own = origin == null || origin.equals("http://localhost:" + port())
                || origin.equals("http://127.0.0.1:" + port());
        if (!x.getRequestMethod().equals("POST") || !own) {
            send(x, 403, "html", "refused");
            return;
        }
        String line = new String(x.getRequestBody().readNBytes(200), StandardCharsets.UTF_8).trim();
        try {
            Scenario.event(line.split("\\s+"), 0);
        } catch (IllegalArgumentException e) {
            send(x, 400, "html", e.getMessage());
            return;
        }
        events.add(line);
        send(x, 200, "html", "ok");
    }

    private static void send(HttpExchange x, int status, String type, String text) throws IOException {
        byte[] body = text.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().set("Content-Type", TYPES.get(type));
        x.getResponseHeaders().set("Cache-Control", "no-store");
        x.sendResponseHeaders(status, body.length);
        try (OutputStream out = x.getResponseBody()) {
            out.write(body);
        }
    }
}
