package software.ulpgc.attendance.web.infrastructure;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import software.ulpgc.attendance.web.infrastructure.adapters.input.AttendanceWebServer;
import software.ulpgc.attendance.web.infrastructure.adapters.output.HttpScheduleClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class AttendanceWebTest {
    private static final String TOKEN = "schedule-api-test-token";
    private static final String PASSWORD = "schedule-web-test-password";
    private final HttpClient http = HttpClient.newHttpClient();
    private final AtomicInteger forwarded = new AtomicInteger();
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private final AtomicReference<String> definition = new AtomicReference<>();
    private HttpServer upstream;
    private AttendanceWebServer site;
    private boolean upstreamStopped;

    @BeforeEach
    void start() throws IOException {
        upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstream.createContext("/api/schedules", exchange -> {
            try (exchange) {
                forwarded.incrementAndGet();
                authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
                boolean post = "POST".equals(exchange.getRequestMethod());
                if (post)
                    definition.set(new String(exchange.getRequestBody().readAllBytes(), UTF_8));
                boolean rejected = post && "{}".equals(definition.get());
                String json = !post ? "[]" : rejected ? "{\"message\":\"Schedule name is required\"}" : definition.get();
                byte[] bytes = json.getBytes(UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(rejected ? 400 : post ? 201 : 200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        upstream.start();
        var client = new HttpScheduleClient(http, URI.create("http://127.0.0.1:" + upstream.getAddress().getPort()), TOKEN);
        site = new AttendanceWebServer(client, PASSWORD, 0);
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
    void protectsThePageAndServesTheBundledDesignWithoutCredentials() throws Exception {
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
