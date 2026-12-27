package software.ulpgc.attendance.decision.infrastructure;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import software.ulpgc.attendance.application.domain.model.CapturedPunch;
import software.ulpgc.attendance.application.domain.model.TrackingEvent;
import software.ulpgc.attendance.application.domain.model.TrackingType;
import software.ulpgc.attendance.archive.infrastructure.adapters.output.JsonlPunchReader;
import software.ulpgc.attendance.archive.infrastructure.adapters.output.JsonlPunchStore;
import software.ulpgc.attendance.archive.infrastructure.json.PunchJson;
import software.ulpgc.attendance.decision.application.usecases.EvaluatePunch;
import software.ulpgc.attendance.decision.application.usecases.ImportArchivedPunches;
import software.ulpgc.attendance.schedule.application.domain.model.AssignmentPeriod;
import software.ulpgc.attendance.schedule.application.domain.model.ScheduleAssignment;
import software.ulpgc.attendance.schedule.application.domain.model.WorkPeriod;
import software.ulpgc.attendance.schedule.application.domain.model.WorkSchedule;
import software.ulpgc.attendance.schedule.application.usecases.ScheduleCatalog;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.ScheduleDatabase;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.SqliteAssignmentRepository;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.SqlitePunchDecisions;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.SqliteScheduleRepository;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static java.nio.file.StandardOpenOption.APPEND;
import static org.junit.jupiter.api.Assertions.*;
import static software.ulpgc.attendance.application.domain.model.TrackingType.ENTRY;
import static software.ulpgc.attendance.application.domain.model.TrackingType.EXIT;

class PunchImportTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-15T00:00:00Z"), ZoneOffset.UTC);
    private static final String EMPLOYEE = "employee-001";
    private static final String BUILDING = "hotel-001";
    private static final LocalDate DATE = LocalDate.of(2026, 12, 14);

    @TempDir
    Path directory;

    @Test
    void resumesFromTheSavedEntryAndAuditsRejectedAndAcceptedPunchesOnlyOnce() throws Exception {
        var assignment = scheduleEmployee();
        executeSql("DROP TABLE punch_decisions", "PRAGMA user_version = 3");
        var first = punch("08:10:00", ENTRY);
        var duplicate = punch("09:00:00", ENTRY);
        var exit = punch("16:00:00", EXIT);
        var writer = JsonlPunchStore.open(lake());
        writer.save(first);
        assertEquals(1, importer().importAvailable());

        writer.save(duplicate);
        writer.save(exit);
        assertEquals(2, importer().importAvailable());
        assertEquals(0, importer().importAvailable());

        var saved = decisions();
        assertEquals(3, saved.size());
        assertEquals(new DecisionRow(1, first.eventId().toString(), "ENTRY_ACCEPTED", null,
                "in/202612/14.jsonl", 1, null, assignment.id().toString(), 1), saved.getFirst());
        assertEquals(new DecisionRow(2, duplicate.eventId().toString(), "REJECTED", "DUPLICATE_ENTRY",
                "in/202612/14.jsonl", 2, null, null, 0), saved.get(1));
        assertEquals(new DecisionRow(3, exit.eventId().toString(), "EXIT_ACCEPTED", null,
                "out/202612/14.jsonl", 1, first.eventId().toString(), assignment.id().toString(), 1), saved.getLast());
    }

    @Test
    void waitsForTheMissingSequenceAndResumesWithoutSkippingRecords() throws Exception {
        scheduleEmployee();
        Path in = lake().resolve("in/202612/14.jsonl");
        Path out = lake().resolve("out/202612/14.jsonl");
        Files.createDirectories(in.getParent());
        Files.createDirectories(out.getParent());
        Files.writeString(in, PunchJson.encodeStored(punch("08:00:00", ENTRY), 1) + "\n");
        Files.writeString(out, PunchJson.encodeStored(punch("16:00:00", EXIT), 3) + "\n");
        var importer = importer();

        assertEquals(1, importer.importAvailable());
        assertEquals(0, importer.importAvailable());
        assertEquals(List.of(1L), decisions().stream().map(DecisionRow::sequence).toList());

        Files.writeString(in, PunchJson.encodeStored(punch("09:00:00", ENTRY), 2) + "\n", APPEND);
        assertEquals(2, importer.importAvailable());
        assertEquals(List.of(1L, 2L, 3L), decisions().stream().map(DecisionRow::sequence).toList());
    }

    @Test
    void preservesThePreviousDecisionWhenTheNextInsertFailsAndRetriesItAfterRestart() throws Exception {
        scheduleEmployee();
        var writer = JsonlPunchStore.open(lake());
        var first = punch("08:00:00", ENTRY);
        writer.save(first);
        writer.save(punch("16:00:00", EXIT));
        executeSql("""
                CREATE TRIGGER reject_second BEFORE INSERT ON punch_decisions WHEN NEW.stored_sequence = 2
                BEGIN
                    SELECT RAISE(ABORT, 'Test write failure');
                END
                """);

        assertThrows(IOException.class, () -> importer().importAvailable());
        assertEquals(List.of("ENTRY_ACCEPTED"), decisions().stream().map(DecisionRow::outcome).toList());
        executeSql("DROP TRIGGER reject_second");

        assertEquals(1, importer().importAvailable());
        assertEquals(first.eventId().toString(), decisions().getLast().relatedEntry());
    }

    @Test
    void refusesToContinueWithAnArchiveThatDisagreesWithTheCheckpoint() throws Exception {
        var writer = JsonlPunchStore.open(lake());
        var original = punch("08:00:00", ENTRY);
        writer.save(original);
        assertEquals(1, importer().importAvailable());
        var before = decisions();

        Files.writeString(lake().resolve("in/202612/14.jsonl"), PunchJson.encodeStored(punch("08:10:00", ENTRY), 1) + "\n");
        IOException error = assertThrows(IOException.class, () -> importer().importAvailable());
        assertTrue(error.getMessage().contains("does not match"));
        assertEquals("NO_ASSIGNMENT", before.getFirst().reason());
        assertEquals(before, decisions());
    }

    private ScheduleAssignment scheduleEmployee() throws IOException {
        var database = ScheduleDatabase.open(database());
        var schedules = new ScheduleCatalog(new SqliteScheduleRepository(database), CLOCK);
        var schedule = schedules.create(new WorkSchedule("Hotel administration", ZoneId.of("Atlantic/Canary"),
                Set.of(DayOfWeek.MONDAY), List.of(WorkPeriod.sameDay(LocalTime.of(8, 0), LocalTime.of(16, 0)))));
        var assignment = new ScheduleAssignment(UUID.randomUUID(), EMPLOYEE, BUILDING, schedule,
                new AssignmentPeriod(DATE, DATE), CLOCK.instant());
        new SqliteAssignmentRepository(database).add(assignment);
        return assignment;
    }

    private ImportArchivedPunches importer() throws IOException {
        var reader = new JsonlPunchReader(lake());
        var storage = new SqlitePunchDecisions(ScheduleDatabase.open(database()), CLOCK);
        return new ImportArchivedPunches(reader::readContiguousPrefix, storage, new EvaluatePunch());
    }

    private void executeSql(String... commands) throws SQLException {
        try (var connection = connect(); var sql = connection.createStatement()) {
            for (String command : commands)
                sql.execute(command);
        }
    }

    private List<DecisionRow> decisions() throws SQLException {
        try (var connection = connect(); var sql = connection.createStatement();
             var rows = sql.executeQuery("SELECT * FROM punch_decisions ORDER BY stored_sequence")) {
            var result = new ArrayList<DecisionRow>();
            while (rows.next())
                result.add(new DecisionRow(rows.getLong("stored_sequence"), rows.getString("event_id"),
                        rows.getString("outcome"), rows.getString("reason"), rows.getString("archive_file"),
                        rows.getInt("archive_line"), rows.getString("related_entry_id"),
                        rows.getString("assignment_id"), rows.getInt("schedule_version")));
            return result;
        }
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection("jdbc:sqlite:" + database().toUri().toASCIIString());
    }

    private Path database() {
        return directory.resolve("attendance.sqlite");
    }

    private Path lake() {
        return directory.resolve("datalake");
    }

    private static CapturedPunch punch(String time, TrackingType type) {
        return new CapturedPunch(UUID.randomUUID(), "lobby-01",
                new TrackingEvent(Instant.parse(DATE + "T" + time + "Z"), EMPLOYEE, BUILDING, type));
    }

    private record DecisionRow(long sequence, String eventId, String outcome, String reason, String file, int line,
                               String relatedEntry, String assignmentId, int scheduleVersion) {
    }
}
