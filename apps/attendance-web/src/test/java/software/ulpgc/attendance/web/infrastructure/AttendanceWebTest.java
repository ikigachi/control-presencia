package software.ulpgc.attendance.web.infrastructure;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import software.ulpgc.attendance.web.infrastructure.adapters.input.AttendanceWebServer;
import software.ulpgc.attendance.web.infrastructure.adapters.output.HttpJsonClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class AttendanceWebTest {
    @Test
    void forwardsProtectedHistoryFiltersAsAReadOnlyRequest() throws Exception {
        assertEquals(401, send(request("/history", false).GET().build()).statusCode());
        assertTrue(send(request("/history", true).GET().build()).body().contains("Attendance history"));
        String query = "/api/attendance?from=2026-12-01&to=2026-12-14&employee=employee-001&incidentsOnly=true";
        assertEquals(200, send(request(query, true).GET().build()).statusCode());
        assertEquals(query, forwardedTarget.get());
        assertEquals(405, postAt("/api/attendance", "{}").statusCode());
    }

    @Test
    void forwardsIncidenceHistoryAndJustificationThroughTheProtectedGateway() throws Exception {
        String path = "/api/incidences/11111111-2222-4333-8444-555555555555~2026-12-14~1797235200~0~LATE_ARRIVAL/justifications";
        assertEquals(401, send(request(path, false).GET().build()).statusCode());
        assertEquals(200, send(request(path, true).GET().build()).statusCode());
        assertEquals(path, forwardedTarget.get());
        assertEquals(201, postAt(path, "{\"reason\":\"Transport delay\"}").statusCode());
        assertEquals("Bearer " + TOKEN, authorization.get());
        assertEquals(404, postAt("/api/incidences/other/justifications", "{}").statusCode());
    }

    private static final String TOKEN = "schedule-api-test-token";
    private static final String PASSWORD = "schedule-web-test-password";
    private static final String DIRECTORY_TOKEN = "directory-test-token";
    private static final String TRACKING_TOKEN = "tracking-test-token";
    private static final String ASSIGNMENT = "/api/assignments/11111111-2222-4333-8444-555555555555";
    private final HttpClient http = HttpClient.newHttpClient();
    private final AtomicInteger forwarded = new AtomicInteger();
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private final AtomicReference<String> definition = new AtomicReference<>();
    private final AtomicReference<String> forwardedTarget = new AtomicReference<>();
    private HttpServer upstream;
    private AttendanceWebServer site;
    private boolean upstreamStopped;

    @BeforeEach
    void start() throws IOException {
        upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstream.createContext("/api/", exchange -> {
            try (exchange) {
                forwarded.incrementAndGet();
                authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
                forwardedTarget.set(exchange.getRequestURI().toASCIIString());
                boolean post = "POST".equals(exchange.getRequestMethod());
                if (post)
                    definition.set(new String(exchange.getRequestBody().readAllBytes(), UTF_8));
                boolean rejected = post && "{}".equals(definition.get());
                String json = !post ? "[]" : rejected ? "{\"message\":\"Schedule name is required\"}" : definition.get();
                int status = rejected ? 400 : post ? 201 : 200;
                if (post && exchange.getRequestURI().getPath().endsWith("/exceptions")) {
                    status = 409;
                    json = "{\"code\":\"workday_already_started\",\"message\":\"Workday has already started\"}";
                }
                String path = exchange.getRequestURI().getPath();
                if (post && "/api/punches".equals(path))
                    status = 202;
                if (!post && path.startsWith("/api/punches/")) {
                    if (path.endsWith("/configuration"))
                        json = "{\"building\":\"hotel-001\"}";
                    else {
                        status = 404;
                        json = "{\"code\":\"punch_not_found\"}";
                    }
                }
                byte[] bytes = json.getBytes(UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        upstream.start();
        var uri = URI.create("http://127.0.0.1:" + upstream.getAddress().getPort());
        var client = new HttpJsonClient(http, uri, TOKEN);
        var directory = new HttpJsonClient(http, uri, DIRECTORY_TOKEN);
        var tracking = new HttpJsonClient(http, uri, TRACKING_TOKEN);
        site = new AttendanceWebServer(client, tracking, Map.of("/api/employees", directory), PASSWORD, 0);
        site.start();
    }

    @AfterEach
    void stop() {
        site.close();
        if (!upstreamStopped)
            upstream.stop(0);
        http.close();
    }

    @Test
    void protectsThePageAndServesTheDesignWithoutExposingServiceCredentials() throws Exception {
        assertEquals(401, send(request("/schedules", false).GET().build()).statusCode());
        assertEquals(401, send(request("/api/schedules", false).GET().build()).statusCode());
        var page = send(request("/schedules", true).GET().build());
        assertEquals(200, page.statusCode());
        assertTrue(page.body().contains("Weekly schedules"));
        assertFalse(page.body().contains(TOKEN));
        assertTrue(page.headers().firstValue("Content-Security-Policy").orElseThrow().contains("default-src 'self'"));
        var image = http.send(request("/mediterranean-hotel.webp", true).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
        assertEquals("image/webp", image.headers().firstValue("Content-Type").orElseThrow());
        assertTrue(image.body().length > 0);
        assertEquals(0, forwarded.get());
    }

    @Test
    void servesOnlyPublishedResourcesAndOnlyWithGet() throws Exception {
        assertEquals(401, send(request("/web.js", false).GET().build()).statusCode());
        assertEquals(send(request("/schedules", true).GET().build()).body(),
                send(request("/", true).GET().build()).body());
        for (String file : new String[]{"schedules", "assignments", "punches", "punch-submission",
                "attendance-notifications", "web", "history"}) {
            var script = send(request("/" + file + ".js", true).GET().build());
            assertEquals(200, script.statusCode(), file);
            assertEquals("text/javascript; charset=UTF-8", script.headers().firstValue("Content-Type").orElseThrow());
        }
        assertEquals(404, send(request("/index.html", true).GET().build()).statusCode());
        assertEquals(404, send(request("/missing.js", true).GET().build()).statusCode());
        var refused = postAt("/clock", "{}");
        assertEquals(405, refused.statusCode());
        assertEquals("GET", refused.headers().firstValue("Allow").orElseThrow());
        assertEquals(0, forwarded.get());
    }

    @Test
    void checksTheBodySizeLimitForEachServiceBeforeForwarding() throws Exception {
        String punch = "{\"type\":\"in\"}";
        String padded = punch + " ".repeat(4096 - punch.length());
        assertEquals(202, postAt("/api/punches", padded).statusCode());
        assertEquals(413, postAt("/api/punches", padded + " ").statusCode());
        assertEquals(201, postAt("/api/schedules", padded + " ").statusCode());
        assertEquals(2, forwarded.get());
    }

    @Test
    void reportsAllowedApiMethodsWithoutContactingServices() throws Exception {
        var punches = send(request("/api/punches", true).GET().build());
        assertEquals(405, punches.statusCode());
        assertEquals("POST", punches.headers().firstValue("Allow").orElseThrow());
        var schedules = send(request("/api/schedules", true).DELETE().build());
        assertEquals(405, schedules.statusCode());
        assertEquals("GET, POST", schedules.headers().firstValue("Allow").orElseThrow());
        assertEquals(404, send(request("/api/unknown", true).GET().build()).statusCode());
        assertEquals(0, forwarded.get());
    }

    @Test
    void forwardsDefinitionsAndBackendValidationUsingTheServerToken() throws Exception {
        var list = send(request("/api/schedules", true).GET().build());
        assertEquals(200, list.statusCode());
        assertEquals("[]", list.body());
        assertEquals("Bearer " + TOKEN, authorization.get());

        String payload = "{\"name\":\"Reception\",\"periods\":[{\"start\":\"22:00\",\"end\":\"06:00\",\"endDayOffset\":1}]}";
        assertEquals(201, post(payload, true, "application/json").statusCode());
        assertEquals(payload, definition.get());
        var rejected = post("{}", true, "application/json");
        assertEquals(400, rejected.statusCode());
        assertTrue(rejected.body().contains("Schedule name is required"));
    }

    @Test
    void stopsInvalidBrowserRequestsAndReportsAnUnavailableBackend() throws Exception {
        assertEquals(403, post("{}", false, "application/json").statusCode());
        assertEquals(415, post("{}", true, "text/plain").statusCode());
        assertEquals(413, post(" ".repeat(16_385), true, "application/json").statusCode());
        assertEquals(405, send(request("/api/schedules", true).DELETE().build()).statusCode());
        assertEquals(0, forwarded.get());
        upstream.stop(0);
        upstreamStopped = true;
        assertEquals(503, send(request("/api/schedules", true).GET().build()).statusCode());
    }

    @Test
    void forwardsOnlyTheAssignmentOperationsAndUsesTheConfiguredDirectoryCredentials() throws Exception {
        assertEquals(200, send(request("/api/employees", true).GET().build()).statusCode());
        assertEquals("Bearer " + DIRECTORY_TOKEN, authorization.get());
        var unavailable = send(request("/api/buildings", true).GET().build());
        assertEquals(503, unavailable.statusCode());
        assertTrue(unavailable.body().contains("ATTENDANCE_BUILDING_API_TOKEN"));
        assertEquals(405, postAt("/api/employees", "{\"id\":\"unwanted\"}").statusCode());
        assertEquals(404, send(request(ASSIGNMENT, true).GET().build()).statusCode());
        assertEquals(404, send(request("/api/assignments/other/exceptions", true).GET().build()).statusCode());

        String query = "/api/assignments?employee=employee-001&from=2026-12-14&to=2026-12-15";
        assertEquals(200, send(request(query, true).GET().build()).statusCode());
        assertEquals(query, forwardedTarget.get());
        assertEquals("Bearer " + TOKEN, authorization.get());
        String payload = "{\"employee\":\"employee-001\"}";
        assertEquals(201, postAt("/api/assignments", payload).statusCode());
        assertEquals(payload, definition.get());

        String workday = ASSIGNMENT + "/workday?date=2026-12-14";
        assertEquals(200, send(request(workday, true).GET().build()).statusCode());
        assertEquals(workday, forwardedTarget.get());
        assertEquals(405, postAt(workday, payload).statusCode());
        var refused = postAt(ASSIGNMENT + "/exceptions", "{\"kind\":\"DAY_OFF\"}");
        assertEquals(409, refused.statusCode());
        assertTrue(refused.body().contains("workday_already_started"));
        assertEquals(5, forwarded.get());
    }

    @Test
    void separatesTrackingSubmissionsFromAttendanceLookups() throws Exception {
        assertEquals(401, send(request("/clock", false).GET().build()).statusCode());
        assertTrue(send(request("/clock", true).GET().build()).body().contains("Clock In/Out"));
        assertEquals(405, send(request("/api/punches", true).GET().build()).statusCode());
        var configuration = send(request("/api/punches/configuration", true).GET().build());
        assertEquals(200, configuration.statusCode());
        assertTrue(configuration.body().contains("hotel-001"));
        assertEquals("Bearer " + TRACKING_TOKEN, authorization.get());
        assertEquals(202, postAt("/api/punches", "{\"employee\":\"employee-001\"}").statusCode());
        assertEquals("Bearer " + TRACKING_TOKEN, authorization.get());

        String punch = "/api/punches/11111111-2222-4333-8444-555555555555";
        assertEquals(405, postAt(punch, "{\"unwanted\":true}").statusCode());
        var pending = send(request(punch, true).GET().build());
        assertEquals(404, pending.statusCode());
        assertTrue(pending.body().contains("punch_not_found"));
        assertEquals("Bearer " + TOKEN, authorization.get());
        assertEquals(200, send(request("/api/presence/employee-001", true).GET().build()).statusCode());
        assertEquals("Bearer " + TOKEN, authorization.get());
    }

    private HttpResponse<String> postAt(String path, String body) throws Exception {
        return send(request(path, true).header("Content-Type", "application/json")
                .header("X-Attendance-Request", "schedules").POST(HttpRequest.BodyPublishers.ofString(body)).build());
    }

    private HttpResponse<String> post(String body, boolean browserHeader, String contentType) throws Exception {
        var request = request("/api/schedules", true).header("Content-Type", contentType);
        if (browserHeader)
            request.header("X-Attendance-Request", "schedules");
        return send(request.POST(HttpRequest.BodyPublishers.ofString(body)).build());
    }

    private HttpRequest.Builder request(String path, boolean signedIn) {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + site.port() + path));
        if (signedIn)
            request.header("Authorization", "Basic " + Base64.getEncoder().encodeToString(("admin:" + PASSWORD).getBytes(UTF_8)));
        return request;
    }

    private HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
        return http.send(request, HttpResponse.BodyHandlers.ofString(UTF_8));
    }
}
