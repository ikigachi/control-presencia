package software.ulpgc.attendance.schedule.infrastructure;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.javalin.Javalin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import software.ulpgc.attendance.schedule.application.domain.model.AssignmentPeriod;
import software.ulpgc.attendance.schedule.application.domain.model.WorkPeriod;
import software.ulpgc.attendance.schedule.application.domain.model.WorkSchedule;
import software.ulpgc.attendance.schedule.application.usecases.AssignmentCatalog;
import software.ulpgc.attendance.schedule.application.usecases.ScheduleCatalog;
import software.ulpgc.attendance.schedule.infrastructure.adapters.input.AssignmentApi;
import software.ulpgc.attendance.schedule.infrastructure.adapters.input.ScheduleApi;
import software.ulpgc.attendance.schedule.infrastructure.adapters.input.ScheduleExceptionApi;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.ScheduleDatabase;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.SqliteAssignmentRepository;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.SqliteScheduleRepository;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static software.ulpgc.attendance.application.ports.output.RegistrationLookup.Status.ACTIVE;

class ScheduleExceptionApiTest {
    private static final String TOKEN = "schedule-exception-test";
    private static final String MONDAY = "2026-12-14";
    private static final String TUESDAY = "2026-12-15";
    private static final String BEFORE_MONDAY = "2026-12-13T21:00:00Z";
    private static final WorkPeriod NIGHT = WorkPeriod.endingNextDay(LocalTime.of(22, 0), LocalTime.of(6, 0));

    @TempDir
    Path directory;

    private final HttpClient http = HttpClient.newHttpClient();
    private Javalin server;
    private ScheduleCatalog schedules;
    private AssignmentCatalog assignments;

    @AfterEach
    void stop() {
        if (server != null)
            server.stop();
        http.close();
    }

    @Test
    void migratesExistingAssignmentsAndPreservesExceptionRevisionsAcrossRestart() throws Exception {
        start(BEFORE_MONDAY);
        String path = assign(NIGHT, MONDAY, TUESDAY);
        server.stop();
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database().toUri().toASCIIString());
             var statement = connection.createStatement()) {
            statement.execute("DROP TABLE punch_decisions");
            statement.execute("DROP TABLE exception_periods");
            statement.execute("DROP TABLE schedule_exceptions");
            statement.execute("PRAGMA user_version = 2");
        }
        start(BEFORE_MONDAY);
        assertEquals(480, workday(path, MONDAY).get("expectedMinutes").getAsLong());
        var first = post(path, """
                {"date":"2026-12-14","kind":"DAY_OFF","actor":"spoofed"}
                """);
        assertEquals(201, first.statusCode(), first.body());
        assertEquals("attendance-admin", object(first).get("actor").getAsString());
        assertEquals(BEFORE_MONDAY, object(first).get("recordedAt").getAsString());
        assertEquals(0, workday(path, MONDAY).get("expectedMinutes").getAsLong());
        assertEquals(480, workday(path, TUESDAY).get("expectedMinutes").getAsLong());

        var second = post(path, replacement("04:00"));
        assertEquals(201, second.statusCode(), second.body());
        assertEquals(2, object(second).get("revision").getAsInt());
        assertEquals(1, object(second).get("previousRevision").getAsInt());
        server.stop();
        start(BEFORE_MONDAY);

        var effective = workday(path, MONDAY);
        assertEquals(360, effective.get("expectedMinutes").getAsLong());
        assertEquals(1, effective.get("scheduleVersion").getAsInt());
        assertEquals(object(second).get("id"), effective.get("exceptionId"));
        assertEquals("2026-12-15T04:00:00Z",
                effective.getAsJsonArray("periods").get(0).getAsJsonObject().get("end").getAsString());
        var history = JsonParser.parseString(get(path + "/exceptions").body()).getAsJsonArray();
        assertEquals(List.of(object(first), object(second)), history.asList());
    }

    @Test
    void rejectsPastStartedAndOutOfRangeChanges() throws Exception {
        start("2026-12-14T22:00:00Z");
        String path = assign(NIGHT, "2026-12-13", TUESDAY);
        assertEquals(409, post(path, dayOff("2026-12-13")).statusCode());
        var started = post(path, dayOff(MONDAY));
        assertEquals(409, started.statusCode());
        assertEquals("workday_already_started", object(started).get("code").getAsString());
        assertEquals(400, post(path, dayOff("2026-12-16")).statusCode());
        assertEquals(400, post(path, """
                {"date":"2026-12-15","kind":"REPLACEMENT","periods":[]}
                """).statusCode());
        assertEquals("[]", get(path + "/exceptions").body());
    }

    @Test
    void validatesReplacementAgainstNeighboringAssignmentsAndKeepsTheDayOff() throws Exception {
        start(BEFORE_MONDAY);
        String night = assign(NIGHT, MONDAY, MONDAY);
        assertEquals(201, post(night, dayOff(MONDAY)).statusCode());
        var early = WorkPeriod.sameDay(LocalTime.of(5, 0), LocalTime.of(10, 0));
        assign(early, TUESDAY, TUESDAY);

        var conflict = post(night, replacement("06:00"));
        assertEquals(409, conflict.statusCode());
        assertEquals("assignment_conflict", object(conflict).get("code").getAsString());
        assertEquals(0, workday(night, MONDAY).get("expectedMinutes").getAsLong());
        assertEquals(1, JsonParser.parseString(get(night + "/exceptions").body()).getAsJsonArray().size());
        assertEquals(201, post(night, replacement("05:00")).statusCode());
    }

    private void start(String now) throws IOException {
        var database = ScheduleDatabase.open(database());
        var clock = Clock.fixed(Instant.parse(now), ZoneOffset.UTC);
        schedules = new ScheduleCatalog(new SqliteScheduleRepository(database), clock);
        assignments = new AssignmentCatalog(new SqliteAssignmentRepository(database), schedules, id -> ACTIVE, id -> ACTIVE, clock);
        server = new ScheduleApi(schedules, TOKEN).createServer(config -> {
            new AssignmentApi(assignments).registerRoutes(config);
            new ScheduleExceptionApi(assignments).registerRoutes(config);
        }).start("127.0.0.1", 0);
    }

    private String assign(WorkPeriod period, String from, String to) throws IOException {
        var definition = new WorkSchedule("Reception", ZoneId.of("Atlantic/Canary"),
                Set.of(DayOfWeek.values()), List.of(period));
        var schedule = schedules.create(definition);
        var dates = new AssignmentPeriod(LocalDate.parse(from), LocalDate.parse(to));
        return "/api/assignments/" + assignments.assign("employee-001", "hotel-001", schedule.id(), 1, dates).id();
    }

    private Path database() {
        return directory.resolve("schedules.sqlite");
    }

    private JsonObject workday(String path, String date) throws Exception {
        var response = get(path + "/workday?date=" + date);
        assertEquals(200, response.statusCode(), response.body());
        return object(response);
    }

    private static String dayOff(String date) {
        return "{\"date\":\"%s\",\"kind\":\"DAY_OFF\"}".formatted(date);
    }

    private static String replacement(String end) {
        return """
                {"date":"2026-12-14","kind":"REPLACEMENT",
                 "periods":[{"start":"22:00","end":"%s","endDayOffset":1}]}
                """.formatted(end);
    }

    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        return http.send(request(path).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String path, String body) throws IOException, InterruptedException {
        return http.send(request(path + "/exceptions").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path))
                .timeout(Duration.ofSeconds(10)).header("Authorization", "Bearer " + TOKEN);
    }

    private static JsonObject object(HttpResponse<String> response) {
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }
}
