package software.ulpgc.attendance.decision.infrastructure;

import com.google.gson.JsonParser;
import io.javalin.Javalin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import software.ulpgc.attendance.application.domain.model.CapturedPunch;
import software.ulpgc.attendance.application.domain.model.TrackingEvent;
import software.ulpgc.attendance.application.domain.model.TrackingType;
import software.ulpgc.attendance.archive.application.domain.model.ArchivedPunch;
import software.ulpgc.attendance.archive.application.domain.model.LocatedPunch;
import software.ulpgc.attendance.decision.application.usecases.EvaluatePunch;
import software.ulpgc.attendance.decision.application.usecases.SummarizeWorkday;
import software.ulpgc.attendance.decision.infrastructure.adapters.input.AttendanceQueryApi;
import software.ulpgc.attendance.schedule.application.domain.model.AssignmentPeriod;
import software.ulpgc.attendance.schedule.application.domain.model.ScheduleAssignment;
import software.ulpgc.attendance.schedule.application.domain.model.WorkPeriod;
import software.ulpgc.attendance.schedule.application.domain.model.WorkSchedule;
import software.ulpgc.attendance.schedule.application.usecases.ScheduleCatalog;
import software.ulpgc.attendance.schedule.infrastructure.adapters.input.ScheduleApi;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.ScheduleDatabase;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.SqliteAssignmentRepository;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.SqlitePunchDecisions;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.SqliteScheduleRepository;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.SqliteWorkdayReader;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static java.time.DayOfWeek.MONDAY;
import static java.time.DayOfWeek.TUESDAY;
import static org.junit.jupiter.api.Assertions.*;
import static software.ulpgc.attendance.application.domain.model.TrackingType.ENTRY;
import static software.ulpgc.attendance.application.domain.model.TrackingType.EXIT;
import static software.ulpgc.attendance.schedule.application.domain.model.WorkPeriod.sameDay;

class AttendanceQueryApiTest {
    private static final LocalDate DATE = LocalDate.of(2026, 12, 14);
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-16T08:00:00Z"), ZoneOffset.UTC);
    private static final String HOTEL = "hotel-001";
    private static final String EMPLOYEE = "employee-001";
    private static final String OTHER = "employee-002";
    private static final String TOKEN = "attendance-query-test";
    private static final String HISTORY = "/api/attendance?from=2026-12-14&to=2026-12-15";

    @TempDir
    Path directory;

    private final HttpClient http = HttpClient.newHttpClient();
    private Javalin server;
    private Path databasePath;
    private ScheduleDatabase database;
    private ScheduleCatalog schedules;
    private int sequence;

    @BeforeEach
    void openDatabase() throws IOException {
        databasePath = directory.resolve("attendance.sqlite");
        database = ScheduleDatabase.open(databasePath);
        schedules = new ScheduleCatalog(new SqliteScheduleRepository(database), CLOCK);
    }

    @AfterEach
    void stop() {
        if (server != null)
            server.stop();
        http.close();
    }

    @Test
    void readsInclusiveDatesAndFiltersEmployeeAndIncidentsWithoutWriting() throws Exception {
        assign(EMPLOYEE, DATE.plusDays(1), sameDay(LocalTime.of(8, 0), LocalTime.of(16, 0)));
        assign(OTHER, DATE, sameDay(LocalTime.of(8, 0), LocalTime.of(16, 0)));
        decide(EMPLOYEE, "2026-12-14T08:15:00Z", ENTRY);
        decide(EMPLOYEE, "2026-12-14T16:00:00Z", EXIT);
        decide(EMPLOYEE, "2026-12-15T08:00:00Z", ENTRY);
        decide(EMPLOYEE, "2026-12-15T16:00:00Z", EXIT);
        start(databasePath, CLOCK);
        byte[] before = Files.readAllBytes(databasePath);

        var all = get(HISTORY, TOKEN);
        assertEquals(200, all.statusCode());
        var days = JsonParser.parseString(all.body()).getAsJsonArray();
        assertEquals(3, days.size());
        assertEquals("2026-12-15", days.get(2).getAsJsonObject().get("workDate").getAsString());
        var selected = get(HISTORY + "&employee=" + EMPLOYEE + "&incidentsOnly=true", TOKEN);
        assertEquals(200, selected.statusCode());
        var matches = JsonParser.parseString(selected.body()).getAsJsonArray();
        assertEquals(1, matches.size());
        var day = matches.get(0).getAsJsonObject();
        assertEquals(EMPLOYEE, day.get("employee").getAsString());
        assertEquals(465, day.get("workedMinutes").getAsInt());
        assertEquals(-15, day.get("deviationMinutes").getAsInt());
        var period = day.getAsJsonArray("periods").get(0).getAsJsonObject();
        assertEquals("LATE_ARRIVAL", period.getAsJsonArray("incidences").get(0).getAsString());
        assertArrayEquals(before, Files.readAllBytes(databasePath));
    }

    @Test
    void distinguishesEmptyResultsInvalidInputAndUnavailableStorage() throws Exception {
        start(databasePath, CLOCK);
        assertEquals(401, get(HISTORY, null).statusCode());
        assertEquals("[]", get(HISTORY, TOKEN).body());
        assertEquals(400, get("/api/attendance?from=2026-12-14", TOKEN).statusCode());
        assertEquals(400, get("/api/attendance?from=2026-02-30&to=2026-03-01", TOKEN).statusCode());
        assertEquals(400, get("/api/attendance?from=2026-12-15&to=2026-12-14", TOKEN).statusCode());
        assertEquals(400, get(HISTORY + "&incidentsOnly=yes", TOKEN).statusCode());
        assertEquals(400, get(HISTORY + "&employee=..", TOKEN).statusCode());

        server.stop();
        Path unavailable = directory.resolve("missing.sqlite");
        start(unavailable, CLOCK);
        var failure = get(HISTORY, TOKEN);
        assertEquals(503, failure.statusCode());
        assertTrue(failure.body().contains("attendance_unavailable"));
        assertFalse(Files.exists(unavailable));
    }

    private void start(Path source, Clock clock) {
        var summaries = new SummarizeWorkday(new SqliteWorkdayReader(source), clock);
        var api = new AttendanceQueryApi(summaries);
        server = new ScheduleApi(schedules, TOKEN).createServer(api::registerRoutes).start("127.0.0.1", 0);
    }

    private void assign(String employee, LocalDate through, WorkPeriod period) throws IOException {
        var schedule = schedules.create(new WorkSchedule(employee, ZoneId.of("Atlantic/Canary"),
                Set.of(MONDAY, TUESDAY), List.of(period)));
        var assignment = new ScheduleAssignment(UUID.randomUUID(), employee, HOTEL, schedule,
                new AssignmentPeriod(DATE, through), CLOCK.instant());
        new SqliteAssignmentRepository(database).add(assignment);
    }

    private UUID decide(String employee, String timestamp, TrackingType type) throws IOException {
        var punch = new CapturedPunch(UUID.randomUUID(), "lobby-01",
                new TrackingEvent(Instant.parse(timestamp), employee, HOTEL, type));
        var archived = new LocatedPunch(new ArchivedPunch(punch, ++sequence), "test/14.jsonl", sequence);
        var evaluator = new EvaluatePunch();
        new SqlitePunchDecisions(database, CLOCK).recordNext(archived,
                (calendars, latest) -> evaluator.evaluate(punch, calendars, latest));
        return punch.eventId();
    }

    private HttpResponse<String> get(String path, String token) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path));
        if (token != null)
            request.header("Authorization", "Bearer " + token);
        return http.send(request.GET().build(), HttpResponse.BodyHandlers.ofString());
    }
}
