package software.ulpgc.attendance.schedule.infrastructure;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.javalin.Javalin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import software.ulpgc.attendance.schedule.application.usecases.ScheduleCatalog;
import software.ulpgc.attendance.schedule.infrastructure.adapters.input.ScheduleApi;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.SqliteScheduleRepository;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ScheduleApiTest {
    private static final String SCHEDULES = "/api/schedules";
    private static final String TOKEN = "schedule-test-token";
    private static final String DEFINITION = """
            {
                "name": "Reception",
                "zone": "Atlantic/Canary",
                "workingDays": ["MONDAY", "TUESDAY"],
                "periods": [{"start": "22:00", "end": "06:00", "endDayOffset": 1}]
            }
            """;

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
    void retainsEarlierVersionsAndTheirPeriodsAcrossRestart() throws Exception {
        start();
        var first = create();
        String id = first.get("id").getAsString();
        assertEquals(1, first.get("version").getAsInt());
        assertEquals("OVERNIGHT", first.get("kind").getAsString());
        assertEquals("2026-12-14T08:00:00Z", first.get("createdAt").getAsString());

        var second = http.send(revision(id, 1, "Reception revised"), HttpResponse.BodyHandlers.ofString());
        assertEquals(201, second.statusCode());
        String newLocation = second.headers().firstValue("Location").orElseThrow();
        assertEquals(SCHEDULES + "/" + id + "/versions/2", newLocation);

        server.stop();
        start();

        assertEquals(first, object(get(SCHEDULES + "/" + id + "/versions/1")));
        assertEquals("Reception revised", object(get(newLocation)).get("name").getAsString());
        var history = JsonParser.parseString(get(SCHEDULES + "?id=" + id).body()).getAsJsonArray();
        assertEquals(2, history.size());
        assertEquals(1, history.get(0).getAsJsonObject().get("version").getAsInt());
        assertEquals(2, history.get(1).getAsJsonObject().get("version").getAsInt());
        assertEquals(history, JsonParser.parseString(get(SCHEDULES).body()));
    }

    @Test
    void rejectsUnauthorizedInvalidAndUnknownSchedules() throws Exception {
        start();
        var unauthenticated = HttpRequest.newBuilder(url(SCHEDULES)).GET().build();
        var response = http.send(unauthenticated, HttpResponse.BodyHandlers.ofString());
        assertEquals(401, response.statusCode());
        assertEquals("Bearer", response.headers().firstValue("WWW-Authenticate").orElseThrow());
        assertEquals(400, send(SCHEDULES, DEFINITION.replace("\"06:00\"", "\"23:00\"")).statusCode());
        assertEquals(404, get(SCHEDULES + "?id=" + UUID.randomUUID()).statusCode());
        assertEquals(404, http.send(revision(UUID.randomUUID().toString(), 1, "Missing"), HttpResponse.BodyHandlers.ofString()).statusCode());
        assertEquals("[]", get(SCHEDULES).body());
    }

    @Test
    void acceptsOnlyOneRevisionOfTheSameVersion() throws Exception {
        start();
        String id = create().get("id").getAsString();
        var first = http.sendAsync(revision(id, 1, "First proposal"), HttpResponse.BodyHandlers.ofString());
        var second = http.sendAsync(revision(id, 1, "Second proposal"), HttpResponse.BodyHandlers.ofString());
        var statuses = List.of(first.join().statusCode(), second.join().statusCode()).stream().sorted().toList();
        assertEquals(List.of(201, 409), statuses);
        assertEquals(2, JsonParser.parseString(get(SCHEDULES + "?id=" + id).body()).getAsJsonArray().size());
        var stale = http.send(revision(id, 1, "Stale edit"), HttpResponse.BodyHandlers.ofString());
        assertEquals(409, stale.statusCode());
        assertEquals("schedule_version_conflict", object(stale).get("code").getAsString());
    }

    @Test
    void rollsBackTheNewVersionIfItsPeriodsCannotBeSaved() throws Exception {
        start();
        var original = create();
        String id = original.get("id").getAsString();
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database().toUri().toASCIIString());
             var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TRIGGER reject_revision BEFORE INSERT ON schedule_periods WHEN NEW.version = 2
                    BEGIN
                        SELECT RAISE(ABORT, 'Test write failure');
                    END
                    """);
        }

        var failed = http.send(revision(id, 1, "Failed revision"), HttpResponse.BodyHandlers.ofString());
        assertEquals(500, failed.statusCode());
        assertEquals("storage_error", object(failed).get("code").getAsString());
        var stored = JsonParser.parseString(get(SCHEDULES + "?id=" + id).body()).getAsJsonArray();
        assertEquals(1, stored.size());
        assertEquals(original, stored.get(0));
    }

    private Path database() {
        return directory.resolve("hotel schedules.sqlite");
    }

    private void start() throws IOException {
        var clock = Clock.fixed(Instant.parse("2026-12-14T08:00:00Z"), ZoneOffset.UTC);
        var catalog = new ScheduleCatalog(SqliteScheduleRepository.open(database()), clock);
        server = new ScheduleApi(catalog, TOKEN).createServer().start("127.0.0.1", 0);
    }

    private JsonObject create() throws IOException, InterruptedException {
        var response = send(SCHEDULES, DEFINITION);
        assertEquals(201, response.statusCode(), response.body());
        return object(response);
    }

    private HttpRequest revision(String id, int version, String name) {
        var body = JsonParser.parseString(DEFINITION).getAsJsonObject();
        body.addProperty("name", name);
        body.addProperty("previousVersion", version);
        return post(SCHEDULES + "/" + id + "/versions", body.toString());
    }

    private HttpResponse<String> send(String path, String json) throws IOException, InterruptedException {
        return http.send(post(path, json), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        return http.send(request(path).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest post(String path, String json) {
        return request(path).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json)).build();
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(url(path)).timeout(Duration.ofSeconds(10)).header("Authorization", "Bearer " + TOKEN);
    }

    private URI url(String path) {
        return URI.create("http://127.0.0.1:" + server.port() + path);
    }

    private static JsonObject object(HttpResponse<String> response) {
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }
}
