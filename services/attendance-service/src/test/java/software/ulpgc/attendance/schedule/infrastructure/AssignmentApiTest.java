package software.ulpgc.attendance.schedule.infrastructure;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import io.javalin.Javalin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import software.ulpgc.attendance.schedule.application.domain.model.WorkSchedule;
import software.ulpgc.attendance.schedule.application.usecases.AssignmentCatalog;
import software.ulpgc.attendance.schedule.application.usecases.ScheduleCatalog;
import software.ulpgc.attendance.schedule.infrastructure.adapters.input.AssignmentApi;
import software.ulpgc.attendance.schedule.infrastructure.adapters.input.ScheduleApi;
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
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static software.ulpgc.attendance.application.ports.output.RegistrationLookup.Status.*;
import static software.ulpgc.attendance.schedule.application.domain.model.WorkPeriod.sameDay;

class AssignmentApiTest {
    private static final String ASSIGNMENTS = "/api/assignments";
    private static final String TOKEN = "assignment-test-token";
    private static final String EMPLOYEE = "employee-001";
    private static final String BUILDING = "hotel-001";
    private static final String MONDAY = "2026-12-14";
    private static final String TUESDAY = "2026-12-15";

    @TempDir
    Path directory;

    private final HttpClient http = HttpClient.newHttpClient();
    private Javalin server;
    private ScheduleCatalog schedules;
    private SqliteAssignmentRepository assignments;

    @AfterEach
    void stop() {
        if (server != null)
            server.stop();
        http.close();
    }

    @Test
    void migratesTheExistingDatabaseAndKeepsAnAssignmentPinnedAcrossRestart() throws Exception {
        var first = new ScheduleCatalog(SqliteScheduleRepository.open(database()), Clock.systemUTC())
                .create(schedule("Administration"));
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database().toUri().toASCIIString());
             var statement = connection.createStatement()) {
            statement.execute("DROP TABLE punch_decisions");
            statement.execute("DROP TABLE exception_periods");
            statement.execute("DROP TABLE schedule_exceptions");
            statement.execute("DROP TABLE schedule_assignments");
            statement.execute("PRAGMA user_version = 1");
        }
        start();
        var created = send(post(EMPLOYEE, BUILDING, first.id(), MONDAY, TUESDAY));
        assertEquals(201, created.statusCode(), created.body());
        String location = created.headers().firstValue("Location").orElseThrow();
        UUID assignmentId = UUID.fromString(location.substring(location.lastIndexOf('/') + 1));
        assertEquals(2, schedules.revise(first.id(), 1, schedule("Administration revised")).version());
        server.stop();
        start();

        assertEquals(created.body(), get(location).body());
        assertEquals(first, assignments.find(assignmentId).orElseThrow().schedule());
        assertEquals(1, listOn(MONDAY).size());
        assertEquals(1, listOn(TUESDAY).size());
        assertEquals(0, listOn("2026-12-16").size());
    }

    @Test
    void rejectsInvalidDatesAndUnusableDirectoryRecords() throws Exception {
        start();
        UUID id = schedules.create(schedule("Administration")).id();
        assertEquals(400, send(post(EMPLOYEE, BUILDING, id, TUESDAY, MONDAY)).statusCode());
        assertEquals(404, send(post("employee-missing", BUILDING, id, MONDAY, TUESDAY)).statusCode());
        assertEquals(409, send(post(EMPLOYEE, "hotel-inactive", id, MONDAY, TUESDAY)).statusCode());
        assertEquals(503, send(post("employee-unreachable", BUILDING, id, MONDAY, TUESDAY)).statusCode());
        assertEquals(0, listOn(MONDAY).size());
    }

    @Test
    void acceptsOnlyOneOfTwoConcurrentOverlappingAssignments() throws Exception {
        start();
        UUID id = schedules.create(schedule("Administration")).id();
        var first = http.sendAsync(post(EMPLOYEE, BUILDING, id, MONDAY, TUESDAY), HttpResponse.BodyHandlers.ofString());
        var second = http.sendAsync(post(EMPLOYEE, "hotel-002", id, TUESDAY, TUESDAY), HttpResponse.BodyHandlers.ofString());
        assertEquals(List.of(201, 409), List.of(first.join().statusCode(), second.join().statusCode()).stream().sorted().toList());
        assertEquals(1, listOn(TUESDAY).size());
    }

    private void start() throws IOException {
        var database = ScheduleDatabase.open(database());
        Clock clock = Clock.systemUTC();
        schedules = new ScheduleCatalog(new SqliteScheduleRepository(database), clock);
        assignments = new SqliteAssignmentRepository(database);
        var catalog = new AssignmentCatalog(assignments, schedules, employee -> switch (employee) {
            case EMPLOYEE -> ACTIVE;
            case "employee-unreachable" -> throw new IOException("Test connection failure");
            default -> NOT_FOUND;
        }, building -> building.equals("hotel-inactive") ? INACTIVE : ACTIVE, clock);
        server = new ScheduleApi(schedules, TOKEN).createServer(new AssignmentApi(catalog)::registerRoutes)
                .start("127.0.0.1", 0);
    }

    private Path database() {
        return directory.resolve("assignments.sqlite");
    }

    private static WorkSchedule schedule(String name) {
        return new WorkSchedule(name, ZoneId.of("Atlantic/Canary"), Set.of(DayOfWeek.values()),
                List.of(sameDay(LocalTime.of(8, 0), LocalTime.of(16, 0))));
    }

    private HttpRequest post(String employee, String building, UUID scheduleId, String from, String to) {
        var body = new Gson().toJson(Map.of("employee", employee, "building", building, "scheduleId", scheduleId,
                "scheduleVersion", 1, "from", from, "to", to));
        return request(ASSIGNMENTS).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private JsonArray listOn(String date) throws IOException, InterruptedException {
        return JsonParser.parseString(get(ASSIGNMENTS + "?employee=" + EMPLOYEE + "&from=" + date + "&to=" + date).body())
                .getAsJsonArray();
    }

    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        return send(request(path).GET().build());
    }

    private HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path))
                .timeout(Duration.ofSeconds(10)).header("Authorization", "Bearer " + TOKEN);
    }
}
