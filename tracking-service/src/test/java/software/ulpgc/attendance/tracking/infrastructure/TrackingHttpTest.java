package software.ulpgc.attendance.tracking.infrastructure;

import com.google.gson.JsonParser;
import io.javalin.Javalin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import software.ulpgc.attendance.application.domain.model.CapturedPunch;
import software.ulpgc.attendance.application.ports.output.RegistrationLookup;
import software.ulpgc.attendance.tracking.application.ports.output.EventPublisher;
import software.ulpgc.attendance.tracking.application.usecases.RegisterPresenceUseCase;
import software.ulpgc.attendance.tracking.application.usecases.SubmitWebPunch;
import software.ulpgc.attendance.tracking.infrastructure.adapters.input.TrackingHttpApi;
import software.ulpgc.attendance.tracking.infrastructure.adapters.output.SqlitePunchSubmissions;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.SocketTimeoutException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static software.ulpgc.attendance.application.ports.output.RegistrationLookup.Status.*;

class TrackingHttpTest {
    private static final String TOKEN = "tracking-test-submission";
    private static final String EMPLOYEE = "employee-001";
    private static final Instant FIRST = Instant.parse("2026-12-14T08:15:00Z");
    private static final Instant LATER = FIRST.plusSeconds(60);

    @TempDir
    Path directory;

    private final HttpClient http = HttpClient.newHttpClient();
    private Javalin server;

    @AfterEach
    void stop() {
        if (server != null)
            server.stop();
        http.close();
    }

    @Test
    void validatesAuthorizationInputAndRegistrationBeforeRecording() throws Exception {
        start(FIRST, employee -> switch (employee) {
            case "employee-inactive" -> INACTIVE;
            case "employee-missing" -> NOT_FOUND;
            case "employee-unreachable" -> throw new IOException("Directory unavailable");
            default -> ACTIVE;
        }, punch -> fail("A rejected punch was published"));
        UUID id = UUID.randomUUID();

        URI configuration = URI.create("http://127.0.0.1:" + server.port() + "/api/punches/configuration");
        var noLogin = http.send(HttpRequest.newBuilder(configuration).GET().build(), HttpResponse.BodyHandlers.ofString());
        var device = http.send(HttpRequest.newBuilder(configuration).header("Authorization", "Bearer " + TOKEN)
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        assertResponse(noLogin, 401, "code", "unauthorized");
        assertResponse(device, 200, "building", "hotel-001");
        assertEquals(1, JsonParser.parseString(device.body()).getAsJsonObject().size());

        assertResponse(send(body(id, EMPLOYEE, "in"), null), 401, "code", "unauthorized");
        assertResponse(send(body(id, EMPLOYEE, "in"), "wrong"), 401, "code", "unauthorized");
        assertResponse(send("{", TOKEN), 400, "code", "invalid_input");
        assertResponse(send(body(id, EMPLOYEE, "invalid"), TOKEN), 400, "code", "invalid_input");
        assertResponse(send(body(id, " ", "in"), TOKEN), 400, "code", "invalid_input");
        assertResponse(send(body(id, EMPLOYEE, "in").replace(id.toString(), "1-2-3-4-5"), TOKEN),
                400, "code", "invalid_input");
        assertResponse(send("""
                {"eventId":"%s","employee":"%s","type":"in","building":"other-hotel"}
                """.formatted(id, EMPLOYEE), TOKEN), 400, "code", "invalid_input");
        assertResponse(send(body(id, "employee-inactive", "in"), TOKEN), 409, "code", "registration_inactive");
        assertResponse(send(body(id, "employee-missing", "in"), TOKEN), 404, "code", "registration_not_found");
        assertResponse(send(body(id, "employee-unreachable", "in"), TOKEN), 503, "code", "tracking_unavailable");
        assertTrue(storage().find(id).isEmpty());
    }

    @Test
    void returnsTheSavedConfirmationAfterRestartAndRejectsChangedContent() throws Exception {
        List<CapturedPunch> published = new CopyOnWriteArrayList<>();
        start(FIRST, employee -> ACTIVE, published::add);
        UUID id = UUID.randomUUID();
        var first = send(body(id, EMPLOYEE, "in"), TOKEN);
        assertResponse(first, 202, "status", "queued");
        assertEquals(id.toString(), JsonParser.parseString(first.body()).getAsJsonObject().get("eventId").getAsString());
        var saved = storage().find(id).orElseThrow();
        assertTrue(saved.queued());
        assertEquals(FIRST, saved.punch().event().ts());
        assertEquals("hotel-001", saved.punch().event().building());
        assertEquals("lobby-01", saved.punch().source());
        server.stop();

        start(LATER, employee -> fail("A saved event must use its recorded validation"), published::add);
        assertResponse(send(body(id, EMPLOYEE, "in"), TOKEN), 202, "status", "queued");
        assertResponse(send(body(id, EMPLOYEE, "out"), TOKEN), 409, "code", "event_id_conflict");
        assertResponse(send(body(id, "employee-002", "in"), TOKEN), 409, "code", "event_id_conflict");
        assertEquals(List.of(saved.punch()), published);
    }

    @Test
    void retriesAnUnconfirmedSendAfterRestartUsingTheOriginalTimestamp() throws Exception {
        List<CapturedPunch> attempts = new CopyOnWriteArrayList<>();
        UUID id = UUID.randomUUID();
        start(FIRST, employee -> ACTIVE, punch -> {
            attempts.add(punch);
            throw new SocketTimeoutException("Broker send timed out");
        });
        assertResponse(send(body(id, EMPLOYEE, "in"), TOKEN), 503, "code", "delivery_unconfirmed");
        var pending = storage().find(id).orElseThrow();
        assertFalse(pending.queued());
        assertEquals(FIRST, pending.punch().event().ts());
        server.stop();

        start(LATER, employee -> fail("A retry must use its recorded validation"), attempts::add);
        assertResponse(send(body(id, EMPLOYEE, "in"), TOKEN), 202, "status", "queued");
        assertEquals(List.of(pending.punch(), pending.punch()), attempts);
        assertTrue(storage().find(id).orElseThrow().queued());
    }

    @Test
    void submitsDifferentIdsConcurrentlyAndCoalescesParallelRequestsForTheSameId() throws Exception {
        var published = new ConcurrentLinkedQueue<CapturedPunch>();
        var publishing = new CountDownLatch(2);
        start(FIRST, employee -> ACTIVE, punch -> {
            published.add(punch);
            publishing.countDown();
            try {
                if (!publishing.await(5, TimeUnit.SECONDS))
                    throw new IOException("Another event did not reach the publisher");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted while awaiting the other event", e);
            }
        });
        UUID entry = UUID.randomUUID();
        UUID exit = UUID.randomUUID();
        var first = http.sendAsync(request(body(entry, EMPLOYEE, "in"), TOKEN), HttpResponse.BodyHandlers.ofString());
        var retry = http.sendAsync(request(body(entry, EMPLOYEE, "in"), TOKEN), HttpResponse.BodyHandlers.ofString());
        var second = http.sendAsync(request(body(exit, EMPLOYEE, "out"), TOKEN), HttpResponse.BodyHandlers.ofString());

        for (var completed : List.of(first, retry, second))
            assertResponse(completed.get(10, TimeUnit.SECONDS), 202, "status", "queued");
        assertEquals(2, published.size());
        assertTrue(storage().find(entry).orElseThrow().queued());
        assertTrue(storage().find(exit).orElseThrow().queued());
    }

    private void start(Instant now, RegistrationLookup employees, EventPublisher publisher) throws IOException {
        var registration = new RegisterPresenceUseCase(employees, id -> ACTIVE, publisher);
        var submissions = new SubmitWebPunch(registration, storage());
        var api = new TrackingHttpApi(submissions, Clock.fixed(now, ZoneOffset.UTC), "hotel-001", "lobby-01", TOKEN);
        server = api.createServer(config -> { }).start("127.0.0.1", 0);
    }

    private SqlitePunchSubmissions storage() throws IOException {
        return SqlitePunchSubmissions.open(directory.resolve("submissions.sqlite"));
    }

    private HttpResponse<String> send(String body, String token) throws IOException, InterruptedException {
        return http.send(request(body, token), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest request(String body, String token) {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + "/api/punches"))
                .header("Content-Type", "application/json").timeout(Duration.ofSeconds(10));
        if (token != null)
            request.header("Authorization", "Bearer " + token);
        return request.POST(HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private static String body(UUID id, String employee, String type) {
        return """
                {"eventId":"%s","employee":"%s","type":"%s"}
                """.formatted(id, employee, type);
    }

    private static void assertResponse(HttpResponse<String> response, int status, String field, String value) {
        assertEquals(status, response.statusCode(), response.body());
        assertEquals(value, JsonParser.parseString(response.body()).getAsJsonObject().get(field).getAsString());
    }
}
