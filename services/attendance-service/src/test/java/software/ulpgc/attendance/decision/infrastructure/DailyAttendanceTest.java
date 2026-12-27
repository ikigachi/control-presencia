package software.ulpgc.attendance.decision.infrastructure;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import software.ulpgc.attendance.application.domain.model.CapturedPunch;
import software.ulpgc.attendance.application.domain.model.TrackingEvent;
import software.ulpgc.attendance.application.domain.model.TrackingType;
import software.ulpgc.attendance.archive.infrastructure.adapters.output.JsonlPunchReader;
import software.ulpgc.attendance.archive.infrastructure.adapters.output.JsonlPunchStore;
import software.ulpgc.attendance.decision.application.domain.model.DailyAttendance;
import software.ulpgc.attendance.decision.application.domain.model.DailyAttendance.PeriodAttendance;
import software.ulpgc.attendance.decision.application.usecases.EvaluatePunch;
import software.ulpgc.attendance.decision.application.usecases.ImportArchivedPunches;
import software.ulpgc.attendance.decision.application.usecases.SummarizeWorkday;
import software.ulpgc.attendance.schedule.application.domain.model.AssignmentPeriod;
import software.ulpgc.attendance.schedule.application.domain.model.ScheduleAssignment;
import software.ulpgc.attendance.schedule.application.domain.model.ScheduleException;
import software.ulpgc.attendance.schedule.application.domain.model.WorkPeriod;
import software.ulpgc.attendance.schedule.application.domain.model.WorkSchedule;
import software.ulpgc.attendance.schedule.application.usecases.ScheduleCatalog;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.ScheduleDatabase;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.SqliteAssignmentRepository;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.SqlitePunchDecisions;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.SqliteScheduleRepository;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.SqliteWorkdayReader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static software.ulpgc.attendance.application.domain.model.TrackingType.ENTRY;
import static software.ulpgc.attendance.application.domain.model.TrackingType.EXIT;
import static software.ulpgc.attendance.decision.application.domain.model.DailyAttendance.Status.*;
import static software.ulpgc.attendance.schedule.application.domain.model.WorkPeriod.endingNextDay;
import static software.ulpgc.attendance.schedule.application.domain.model.WorkPeriod.sameDay;

class DailyAttendanceTest {
    private static final LocalDate DATE = LocalDate.of(2026, 12, 14);
    private static final Clock BEFORE_WORKDAY = clockAt("2026-12-13T00:00:00Z");
    private static final Clock AFTER_WORKDAY = clockAt("2026-12-15T08:00:00Z");
    private static final String HOTEL = "hotel-001";

    @TempDir
    Path directory;

    private Path databasePath;
    private ScheduleDatabase database;
    private SqliteAssignmentRepository assignments;
    private ScheduleCatalog schedules;

    @BeforeEach
    void openDatabase() throws IOException {
        databasePath = directory.resolve("attendance.sqlite");
        database = ScheduleDatabase.open(databasePath);
        assignments = new SqliteAssignmentRepository(database);
        schedules = new ScheduleCatalog(new SqliteScheduleRepository(database), BEFORE_WORKDAY);
    }

    @Test
    void summarizesTheHotelExamplesAndIncludesAnEmployeeWithoutPunches() throws IOException {
        var administration = assign("employee-001", daytime(8, 16));
        assign("employee-002", daytime(10, 14), daytime(18, 22));
        var reception = assign("employee-003", endingNextDay(LocalTime.of(22, 0), LocalTime.of(6, 0)));
        assign("employee-004", daytime(8, 16));
        var nightEntry = punch("employee-003", DATE, "22:00:00", ENTRY);
        var nightExit = punch("employee-003", DATE.plusDays(1), "06:00:00", EXIT);
        importPunches(punch("employee-001", "08:15:00", ENTRY),
                punch("employee-001", "09:00:00", ENTRY), punch("employee-001", "16:00:00", EXIT),
                punch("employee-002", "10:00:00", ENTRY), punch("employee-002", "14:00:00", EXIT),
                punch("employee-002", "18:00:00", ENTRY), punch("employee-002", "21:45:00", EXIT),
                nightEntry, nightExit);

        var result = summaryAt(AFTER_WORKDAY).summarize(DATE);

        assertEquals(4, result.size());
        var office = result.getFirst();
        assertEquals(administration, office.assignment());
        assertTotals(office, 480, 465, -15);
        assertEquals(Duration.ofMinutes(15), office.periods().getFirst().lateBy());
        var restaurant = result.get(1);
        assertTotals(restaurant, 480, 465, -15);
        assertEquals(List.of(CLOSED, CLOSED), restaurant.periods().stream().map(PeriodAttendance::status).toList());
        assertEquals(Duration.ofMinutes(15), restaurant.periods().getLast().leftEarlyBy());
        var night = result.get(2);
        assertEquals(reception, night.assignment());
        assertEquals(DATE, night.workDate());
        assertTotals(night, 480, 480, 0);
        var overnight = night.periods().getFirst();
        assertEquals(nightEntry.eventId(), overnight.entry().orElseThrow().punch().eventId());
        assertEquals(nightExit.eventId(), overnight.exit().orElseThrow().punch().eventId());
        var absent = result.getLast();
        assertTotals(absent, 480, 0, -480);
        assertEquals(ABSENT, absent.periods().getFirst().status());
        assertTrue(result.stream().noneMatch(DailyAttendance::provisional));
        assertTrue(summaryAt(AFTER_WORKDAY).summarize(DATE.plusDays(1)).isEmpty());

        byte[] before = Files.readAllBytes(databasePath);
        assertEquals(result, summaryAt(AFTER_WORKDAY).summarize(DATE));
        assertArrayEquals(before, Files.readAllBytes(databasePath));
    }

    @Test
    void countsOnlyTheClosedPeriodWhenTheNextShiftStartsWithoutAnExit() throws IOException {
        String employee = "employee-001";
        assign(employee, daytime(10, 14), sameDay(LocalTime.of(14, 30), LocalTime.of(18, 0)));
        importPunches(punch(employee, "10:00:00", ENTRY), punch(employee, "14:30:00", ENTRY),
                punch(employee, "18:00:00", EXIT));

        var beforeSecond = summaryAt(clockAt("2026-12-14T14:29:00Z")).summarize(DATE).getFirst();
        assertEquals(List.of(PENDING_EXIT, UPCOMING), beforeSecond.periods().stream().map(PeriodAttendance::status).toList());
        assertTotals(beforeSecond, 450, 0, -450);
        assertTrue(beforeSecond.provisional());

        var atSecond = summaryAt(clockAt("2026-12-14T14:30:00Z")).summarize(DATE).getFirst();
        assertEquals(List.of(MISSING_EXIT, OPEN), atSecond.periods().stream().map(PeriodAttendance::status).toList());

        var finished = summaryAt(AFTER_WORKDAY).summarize(DATE).getFirst();
        assertEquals(List.of(MISSING_EXIT, CLOSED), finished.periods().stream().map(PeriodAttendance::status).toList());
        assertTotals(finished, 450, 210, -240);
        assertTrue(finished.provisional());
    }

    @Test
    void keepsAnExitPendingThroughTheCutoffAndMarksAbsenceAtScheduledEnd() throws IOException {
        assign("employee-001", daytime(8, 16));
        assign("employee-002", daytime(8, 16));
        importPunches(punch("employee-001", "08:00:00", ENTRY));

        var atStart = summaryAt(clockAt("2026-12-14T08:00:00Z")).summarize(DATE);
        assertEquals(OPEN, atStart.getFirst().periods().getFirst().status());
        assertEquals(AWAITING_ENTRY, atStart.getLast().periods().getFirst().status());

        var atEnd = summaryAt(clockAt("2026-12-14T16:00:00Z")).summarize(DATE);
        assertEquals(ABSENT, atEnd.getLast().periods().getFirst().status());

        var atCutoff = summaryAt(clockAt("2026-12-14T17:00:00Z")).summarize(DATE);
        assertEquals(PENDING_EXIT, atCutoff.getFirst().periods().getFirst().status());

        var expired = summaryAt(clockAt("2026-12-14T17:00:00.001Z")).summarize(DATE).getFirst();
        assertEquals(MISSING_EXIT, expired.periods().getFirst().status());
        assertTotals(expired, 480, 0, -480);
    }

    @Test
    void closesTheOvernightExitWindowWhenTheNextAssignmentStarts() throws IOException {
        String employee = "employee-001";
        assign(employee, endingNextDay(LocalTime.of(22, 0), LocalTime.of(6, 0)));
        assignOn(DATE.plusDays(1), employee, sameDay(LocalTime.of(6, 30), LocalTime.of(10, 0)));
        importPunches(punch(employee, "22:00:00", ENTRY));

        var before = summaryAt(clockAt("2026-12-15T06:29:00Z")).summarize(DATE).getFirst();
        var after = summaryAt(clockAt("2026-12-15T06:30:00Z")).summarize(DATE).getFirst();

        assertEquals(PENDING_EXIT, before.periods().getFirst().status());
        assertEquals(MISSING_EXIT, after.periods().getFirst().status());
        assertTotals(after, 480, 0, -480);
    }

    @Test
    void usesTheLatestDatedExceptionForExpectedHours() throws IOException {
        var dayOff = assign("employee-001", daytime(8, 16));
        var shortened = assign("employee-002", daytime(8, 16));
        var rest = new ScheduleException.Change(DATE, ScheduleException.Kind.DAY_OFF, List.of());
        var replacement = new ScheduleException.Change(DATE, ScheduleException.Kind.REPLACEMENT, List.of(daytime(10, 12)));
        var off = assignments.recordException(dayOff, rest, "admin", BEFORE_WORKDAY.instant());
        assignments.recordException(shortened, rest, "admin", BEFORE_WORKDAY.instant());
        var shift = assignments.recordException(shortened, replacement, "admin", BEFORE_WORKDAY.instant());
        importPunches(punch("employee-002", "10:00:00", ENTRY), punch("employee-002", "12:00:00", EXIT));

        var result = summaryAt(AFTER_WORKDAY).summarize(DATE);

        assertEquals(off.id(), result.getFirst().exceptionId().orElseThrow());
        assertTrue(result.getFirst().periods().isEmpty());
        assertTotals(result.getFirst(), 0, 0, 0);
        assertEquals(shift.id(), result.getLast().exceptionId().orElseThrow());
        assertEquals(shift.id(), result.getLast().periods().getFirst().planned().exceptionId().orElseThrow());
        assertTotals(result.getLast(), 120, 120, 0);
    }

    @Test
    void addsElapsedTimeBeforeConvertingTotalsToMinutes() throws IOException {
        String employee = "employee-001";
        assign(employee, daytime(10, 14), daytime(18, 22));
        importPunches(punch(employee, "10:00:20.250", ENTRY), punch(employee, "14:00:00", EXIT),
                punch(employee, "18:00:20.250", ENTRY), punch(employee, "22:00:00", EXIT));

        var result = summaryAt(AFTER_WORKDAY).summarize(DATE).getFirst();

        assertEquals(479, result.worked().toMinutes());
        assertEquals(Duration.ofMillis(-40500), result.deviation());
        assertEquals(Duration.ofMillis(20250), result.periods().getFirst().lateBy());
    }

    @Test
    void reportsAnUnavailableDatabaseWithoutCreatingIt() {
        Path missing = directory.resolve("missing.sqlite");
        var summary = new SummarizeWorkday(new SqliteWorkdayReader(missing), AFTER_WORKDAY);

        assertThrows(IOException.class, () -> summary.summarize(DATE));
        assertFalse(Files.exists(missing));
    }

    private ScheduleAssignment assign(String employee, WorkPeriod... periods) throws IOException {
        return assignOn(DATE, employee, periods);
    }

    private ScheduleAssignment assignOn(LocalDate date, String employee, WorkPeriod... periods) throws IOException {
        var schedule = schedules.create(new WorkSchedule(employee, ZoneId.of("Atlantic/Canary"),
                Set.of(date.getDayOfWeek()), List.of(periods)));
        var assignment = new ScheduleAssignment(UUID.randomUUID(), employee, HOTEL, schedule,
                new AssignmentPeriod(date, date), BEFORE_WORKDAY.instant());
        assignments.add(assignment);
        return assignment;
    }

    private void importPunches(CapturedPunch... punches) throws IOException {
        Path lake = directory.resolve("lake");
        var archive = JsonlPunchStore.open(lake);
        for (var punch : punches)
            archive.save(punch);
        var importer = new ImportArchivedPunches(new JsonlPunchReader(lake)::readContiguousPrefix,
                new SqlitePunchDecisions(database, AFTER_WORKDAY), new EvaluatePunch());
        assertEquals(punches.length, importer.importAvailable());
    }

    private SummarizeWorkday summaryAt(Clock clock) {
        return new SummarizeWorkday(new SqliteWorkdayReader(databasePath), clock);
    }

    private static CapturedPunch punch(String employee, String time, TrackingType type) {
        return punch(employee, DATE, time, type);
    }

    private static CapturedPunch punch(String employee, LocalDate date, String time, TrackingType type) {
        return new CapturedPunch(UUID.randomUUID(), "lobby-01",
                new TrackingEvent(Instant.parse(date + "T" + time + "Z"), employee, HOTEL, type));
    }

    private static WorkPeriod daytime(int start, int end) {
        return sameDay(LocalTime.of(start, 0), LocalTime.of(end, 0));
    }

    private static Clock clockAt(String instant) {
        return Clock.fixed(Instant.parse(instant), ZoneOffset.UTC);
    }

    private static void assertTotals(DailyAttendance summary, int expected, int worked, int deviation) {
        assertEquals(Duration.ofMinutes(expected), summary.expected());
        assertEquals(Duration.ofMinutes(worked), summary.worked());
        assertEquals(Duration.ofMinutes(deviation), summary.deviation());
    }
}
