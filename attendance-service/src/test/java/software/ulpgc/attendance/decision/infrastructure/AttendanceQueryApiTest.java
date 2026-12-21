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
import software.ulpgc.attendance.application.ports.output.RegistrationLookup;
import software.ulpgc.attendance.archive.application.domain.model.ArchivedPunch;
import software.ulpgc.attendance.archive.application.domain.model.LocatedPunch;
import software.ulpgc.attendance.decision.application.usecases.EvaluatePunch;
import software.ulpgc.attendance.decision.application.usecases.ReadAttendanceStatus;
import software.ulpgc.attendance.decision.application.usecases.SummarizeWorkday;
import software.ulpgc.attendance.decision.application.usecases.JustifyIncidence;
import software.ulpgc.attendance.decision.infrastructure.adapters.input.AttendanceQueryApi;
import software.ulpgc.attendance.decision.infrastructure.adapters.input.IncidenceJustificationApi;
import software.ulpgc.attendance.schedule.application.domain.model.AssignmentPeriod;
import software.ulpgc.attendance.schedule.application.domain.model.ScheduleAssignment;
import software.ulpgc.attendance.schedule.application.domain.model.WorkPeriod;
import software.ulpgc.attendance.schedule.application.domain.model.WorkSchedule;
import software.ulpgc.attendance.schedule.application.usecases.ScheduleCatalog;
import software.ulpgc.attendance.schedule.infrastructure.adapters.input.ScheduleApi;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.ScheduleDatabase;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.SqliteAssignmentRepository;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.SqliteAttendanceStatusReader;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.SqliteJustifications;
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
import static software.ulpgc.attendance.schedule.application.domain.model.WorkPeriod.endingNextDay;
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
        assertEquals(503, get("/api/punches/" + UUID.randomUUID(), TOKEN).statusCode());
        assertEquals(503, get("/api/presence/" + EMPLOYEE, TOKEN).statusCode());
        assertFalse(Files.exists(unavailable));
    }

    @Test
    void reportsAcceptedAndRejectedPunchesAndLeavesUndecidedEventsPending() throws Exception {
        assign(EMPLOYEE, DATE, sameDay(LocalTime.of(8, 0), LocalTime.of(16, 0)));
        UUID entry = decide(EMPLOYEE, "2026-12-14T08:15:00Z", ENTRY);
        UUID duplicate = decide(EMPLOYEE, "2026-12-14T09:00:00Z", ENTRY);
        UUID exit = decide(EMPLOYEE, "2026-12-14T15:45:00Z", EXIT);
        start(databasePath, CLOCK);

        assertEquals(401, get("/api/punches/" + entry, null).statusCode());
        var accepted = get("/api/punches/" + entry, TOKEN);
        assertEquals(200, accepted.statusCode());
        assertEquals("no-store", accepted.headers().firstValue("Cache-Control").orElseThrow());
        var result = JsonParser.parseString(accepted.body()).getAsJsonObject();
        assertEquals("accepted", result.get("status").getAsString());
        assertEquals(CLOCK.instant().toString(), result.get("decidedAt").getAsString());
        assertTrue(result.get("lateArrival").getAsBoolean());

        var rejected = get("/api/punches/" + duplicate, TOKEN);
        assertEquals(200, rejected.statusCode());
        assertEquals("DUPLICATE_ENTRY", JsonParser.parseString(rejected.body()).getAsJsonObject().get("reason").getAsString());
        var matched = JsonParser.parseString(get("/api/punches/" + exit, TOKEN).body()).getAsJsonObject();
        assertEquals(entry.toString(), matched.get("entryId").getAsString());
        assertTrue(matched.get("earlyDeparture").getAsBoolean());
        assertEquals(400, get("/api/punches/1-2-3-4-5", TOKEN).statusCode());
        assertEquals(404, get("/api/punches/" + UUID.randomUUID(), TOKEN).statusCode());
    }

    @Test
    void reportsCurrentPresenceUsingAcceptedPunchesAndTheOvernightWorkDate() throws Exception {
        var morning = sameDay(LocalTime.of(6, 0), LocalTime.of(10, 0));
        assign(EMPLOYEE, DATE, endingNextDay(LocalTime.of(22, 0), LocalTime.of(6, 0)));
        assign(OTHER, DATE.plusDays(1), morning);
        assign("employee-003", DATE.plusDays(1), morning);
        assign("employee-004", DATE.plusDays(1), morning);
        decide(EMPLOYEE, "2026-12-14T22:00:00Z", ENTRY);
        decide(EMPLOYEE, "2026-12-15T06:30:00.125Z", EXIT);
        decide(OTHER, "2026-12-15T06:00:00Z", ENTRY);
        decide(OTHER, "2026-12-15T06:15:00Z", ENTRY);
        decide("employee-004", "2026-12-15T06:00:00Z", ENTRY);
        decide("employee-004", "2026-12-15T06:20:00Z", EXIT);
        var now = Clock.fixed(Instant.parse("2026-12-15T06:30:00Z"), ZoneOffset.UTC);
        start(databasePath, now);
        byte[] before = Files.readAllBytes(databasePath);

        var pending = get("/api/presence/" + EMPLOYEE, TOKEN);
        assertEquals(200, pending.statusCode());
        var result = JsonParser.parseString(pending.body()).getAsJsonObject();
        assertEquals("PENDING_EXIT", result.get("state").getAsString());
        assertEquals("2026-12-14", result.get("workDate").getAsString());
        assertEquals(now.instant().toString(), result.get("calculatedAt").getAsString());
        assertPresence(OTHER, "PRESENT");
        assertPresence("employee-003", "AWAITING_ENTRY");
        assertPresence("employee-004", "OFF_DUTY");
        assertPresence("employee-005", "OFF_DUTY");
        assertEquals(404, get("/api/presence/employee-missing", TOKEN).statusCode());
        assertEquals(503, get("/api/presence/employee-unreachable", TOKEN).statusCode());
        assertEquals(401, get("/api/presence/" + EMPLOYEE, null).statusCode());
        assertArrayEquals(before, Files.readAllBytes(databasePath));
    }

    @Test
    void recordsOneJustificationPerRequestAndPreservesTheOriginalTotalsAfterRestart() throws Exception {
        assign(EMPLOYEE, DATE, sameDay(LocalTime.of(8, 0), LocalTime.of(16, 0)));
        decide(EMPLOYEE, "2026-12-14T08:15:00Z", ENTRY);
        decide(EMPLOYEE, "2026-12-14T16:00:00Z", EXIT);
        start(databasePath, CLOCK);
        String query = HISTORY + "&employee=" + EMPLOYEE;
        String before = get(query, TOKEN).body();
        var day = JsonParser.parseString(before).getAsJsonArray().get(0).getAsJsonObject();
        var period = day.getAsJsonArray("periods").get(0).getAsJsonObject();
        String finding = period.getAsJsonArray("incidenceRefs").get(0).getAsJsonObject().get("id").getAsString();
        String path = "/api/incidences/" + finding + "/justifications";
        assertEquals(465, day.get("workedMinutes").getAsInt());
        assertEquals("[]", get(path, TOKEN).body());
        assertEquals(400, justify(path, UUID.randomUUID(), "  ").statusCode());
        assertEquals(404, justify(path.replace("LATE_ARRIVAL", "ABSENCE"), UUID.randomUUID(), "Delay").statusCode());

        UUID request = UUID.randomUUID();
        var first = justify(path, request, "Transport delay");
        assertEquals(201, first.statusCode(), first.body());
        assertEquals("attendance-admin", JsonParser.parseString(first.body()).getAsJsonObject().get("actor").getAsString());
        server.stop();
        database = ScheduleDatabase.open(databasePath);
        start(databasePath, CLOCK);
        assertEquals(first.body(), justify(path, request, "Transport delay").body());
        assertEquals(409, justify(path, request, "Different reason").statusCode());
        assertEquals(1, JsonParser.parseString(get(path, TOKEN).body()).getAsJsonArray().size());
        assertEquals(before, get(query, TOKEN).body());
    }

    private HttpResponse<String> justify(String path, UUID id, String reason) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path))
                .header("Authorization", "Bearer " + TOKEN).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(
                        "{\"requestId\":\"%s\",\"reason\":\"%s\",\"actor\":\"forged\"}".formatted(id, reason)));
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private void assertPresence(String employee, String state) throws IOException, InterruptedException {
        var response = get("/api/presence/" + employee, TOKEN);
        assertEquals(200, response.statusCode());
        assertEquals(state, JsonParser.parseString(response.body()).getAsJsonObject().get("state").getAsString());
    }

    private void start(Path source, Clock clock) {
        var summaries = new SummarizeWorkday(new SqliteWorkdayReader(source), clock);
        var status = new ReadAttendanceStatus(new SqliteAttendanceStatusReader(source), employee -> switch (employee) {
            case "employee-missing" -> RegistrationLookup.Status.NOT_FOUND;
            case "employee-unreachable" -> throw new IOException("Directory unavailable");
            default -> RegistrationLookup.Status.ACTIVE;
        }, clock);
        var api = new AttendanceQueryApi(summaries, status);
        var justifications = new JustifyIncidence(new SqliteAssignmentRepository(database), summaries,
                new SqliteJustifications(database), clock);
        server = new ScheduleApi(schedules, TOKEN).createServer(config -> {
            api.registerRoutes(config);
            new IncidenceJustificationApi(justifications).registerRoutes(config);
        }).start("127.0.0.1", 0);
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
