package software.ulpgc.attendance.web.infrastructure.adapters.input;

import com.sun.net.httpserver.BasicAuthenticator;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import software.ulpgc.attendance.web.infrastructure.adapters.output.HttpJsonClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.security.MessageDigest;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.UTF_8;

public final class AttendanceWebServer implements AutoCloseable {
    private static final String JSON = "application/json";
    private static final int REQUEST_LIMIT = 16_384;
    private static final String UUID_PATH = "[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}";
    private static final Pattern ASSIGNMENT_ACTION = Pattern.compile("/api/assignments/" + UUID_PATH + "/(workday|exceptions)");
    private static final Pattern ATTENDANCE_LOOKUP = Pattern.compile("/api/punches/" + UUID_PATH
            + "|/api/presence/[A-Za-z0-9][A-Za-z0-9._-]*");
    private static final Pattern JUSTIFICATIONS = Pattern.compile("/api/incidences/" + UUID_PATH
            + "~[0-9]{4}-[0-9]{2}-[0-9]{2}~-?[0-9]+~[0-9]+~[A-Z_]+/justifications");
    private static final Map<String, String> ASSETS = Map.of(
            "/styles.css", "text/css; charset=UTF-8",
            "/schedules.js", "text/javascript; charset=UTF-8",
            "/assignments.js", "text/javascript; charset=UTF-8",
            "/punches.js", "text/javascript; charset=UTF-8",
            "/punch-submission.js", "text/javascript; charset=UTF-8",
            "/attendance-notifications.js", "text/javascript; charset=UTF-8",
            "/web.js", "text/javascript; charset=UTF-8",
            "/history.js", "text/javascript; charset=UTF-8",
            "/mediterranean-hotel.webp", "image/webp",
            "/icons.svg", "image/svg+xml");

    private final HttpServer server;
    private final ExecutorService requests;
    private final HttpJsonClient attendance;
    private final HttpJsonClient tracking;
    private final Map<String, HttpJsonClient> directories;

    public AttendanceWebServer(HttpJsonClient attendance, HttpJsonClient tracking, Map<String, HttpJsonClient> directories,
                               String password, int port) throws IOException {
        this(attendance, tracking, directories, password, "127.0.0.1", port);
    }

    public AttendanceWebServer(HttpJsonClient attendance, HttpJsonClient tracking, Map<String, HttpJsonClient> directories,
                               String password, String host, int port) throws IOException {
        if (password == null || password.isBlank())
            throw new IllegalArgumentException("ATTENDANCE_ADMIN_WEB_PASSWORD must be set");
        this.attendance = attendance;
        this.tracking = tracking;
        this.directories = Map.copyOf(directories);
        var expected = password.getBytes(UTF_8);
        server = HttpServer.create(new InetSocketAddress(host, port), 0);
        requests = Executors.newVirtualThreadPerTaskExecutor();
        server.setExecutor(requests);
        server.createContext("/", this::handle).setAuthenticator(new BasicAuthenticator("Hotel Staff", UTF_8) {
            @Override
            public boolean checkCredentials(String username, String suppliedPassword) {
                return "admin".equals(username) && MessageDigest.isEqual(expected, suppliedPassword.getBytes(UTF_8));
            }
        });
    }

    public void start() {
        server.start();
    }

    public int port() {
        return server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
        requests.shutdownNow();
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            var headers = exchange.getResponseHeaders();
            headers.set("Cache-Control", "no-store");
            headers.set("Content-Security-Policy",
                    "default-src 'self'; base-uri 'none'; frame-ancestors 'none'; form-action 'self'");
            headers.set("X-Content-Type-Options", "nosniff");
            String path = exchange.getRequestURI().getPath();
            switch (path) {
                case "/", "/schedules" -> asset(exchange, "/index.html", "text/html; charset=UTF-8");
                case "/clock" -> asset(exchange, "/clock.html", "text/html; charset=UTF-8");
                case "/history" -> asset(exchange, "/history.html", "text/html; charset=UTF-8");
                case "/api/schedules", "/api/assignments" -> forward(exchange, attendance, path, Methods.CREATE);
                case "/api/attendance" -> forward(exchange, attendance, path, Methods.READ);
                case "/api/employees", "/api/buildings" -> forward(exchange, directories.get(path), path, Methods.READ);
                case "/api/punches" -> forward(exchange, tracking, path, Methods.QUEUE);
                case "/api/punches/configuration" -> forward(exchange, tracking, path, Methods.READ);
                default -> {
                    if (ASSETS.containsKey(path))
                        asset(exchange, path, ASSETS.get(path));
                    else
                        dynamicRoute(exchange, path);
                }
            }
        }
    }

    private void dynamicRoute(HttpExchange exchange, String path) throws IOException {
        var action = ASSIGNMENT_ACTION.matcher(path);
        if (action.matches())
            forward(exchange, attendance, path, "exceptions".equals(action.group(1)) ? Methods.CREATE : Methods.READ);
        else if (ATTENDANCE_LOOKUP.matcher(path).matches())
            forward(exchange, attendance, path, Methods.READ);
        else if (JUSTIFICATIONS.matcher(path).matches())
            forward(exchange, attendance, path, Methods.CREATE);
        else
            error(exchange, 404, "Page not found.");
    }

    private void forward(HttpExchange exchange, HttpJsonClient client, String path, Methods methods) throws IOException {
        String method = exchange.getRequestMethod();
        if (!methods.allows(method)) {
            methodNotAllowed(exchange, methods.allowed);
            return;
        }
        if (client == null) {
            String configuration = path.startsWith("/api/punches") ? "TRACKING_SUBMISSION_TOKEN"
                    : "the employee and building API tokens";
            error(exchange, 503, "Configure " + configuration + " in attendance-web.");
            return;
        }
        byte[] body = null;
        if ("POST".equals(method)) {
            String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
            if (!"schedules".equals(exchange.getRequestHeaders().getFirst("X-Attendance-Request"))) {
                error(exchange, 403, "Use the web form to submit changes.");
                return;
            }
            if (contentType == null || !JSON.equalsIgnoreCase(contentType.split(";", 2)[0].strip())) {
                error(exchange, 415, "The form must be sent as JSON.");
                return;
            }
            body = exchange.getRequestBody().readNBytes(REQUEST_LIMIT + 1);
            if (body.length > REQUEST_LIMIT) {
                error(exchange, 413, "The request is too large.");
                return;
            }
        }
        String query = exchange.getRequestURI().getRawQuery();
        String target = query == null ? path : path + "?" + query;
        HttpJsonClient.Reply reply;
        try {
            reply = body == null ? client.get(target) : client.post(target, body, methods.postStatus);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            error(exchange, 503, "The requested service is temporarily unavailable.");
            return;
        } catch (IOException e) {
            error(exchange, 503, "The requested service is unavailable. Check that it is running.");
            return;
        }
        send(exchange, reply.status(), JSON, reply.body().getBytes(UTF_8));
    }

    private static void asset(HttpExchange exchange, String path, String contentType) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) {
            methodNotAllowed(exchange, "GET");
            return;
        }
        try (var stream = AttendanceWebServer.class.getResourceAsStream("/attendance-web" + path)) {
            if (stream == null)
                throw new IOException("Missing attendance web resource " + path);
            send(exchange, 200, contentType, stream.readAllBytes());
        }
    }

    private static void methodNotAllowed(HttpExchange exchange, String allowed) throws IOException {
        exchange.getResponseHeaders().set("Allow", allowed);
        error(exchange, 405, "This request method is not allowed.");
    }

    private static void error(HttpExchange exchange, int status, String message) throws IOException {
        send(exchange, status, "text/plain; charset=UTF-8", message.getBytes(UTF_8));
    }

    private static void send(HttpExchange exchange, int status, String contentType, byte[] body) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
    }

    private enum Methods {
        READ("GET", 0), CREATE("GET, POST", 201), QUEUE("POST", 202);

        private final String allowed;
        private final int postStatus;

        Methods(String allowed, int postStatus) {
            this.allowed = allowed;
            this.postStatus = postStatus;
        }

        boolean allows(String method) {
            return ("GET".equals(method) && this != QUEUE) || ("POST".equals(method) && this != READ);
        }
    }
}
