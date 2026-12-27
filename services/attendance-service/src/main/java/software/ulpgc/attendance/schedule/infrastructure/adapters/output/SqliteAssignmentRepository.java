package software.ulpgc.attendance.schedule.infrastructure.adapters.output;

import software.ulpgc.attendance.decision.application.domain.model.HistoryQuery;
import software.ulpgc.attendance.schedule.application.domain.model.AssignmentPeriod;
import software.ulpgc.attendance.schedule.application.domain.model.AssignmentCalendar;
import software.ulpgc.attendance.schedule.application.domain.model.ScheduleAssignment;
import software.ulpgc.attendance.schedule.application.domain.model.ScheduleException;
import software.ulpgc.attendance.schedule.application.ports.output.AssignmentRepository;

import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public final class SqliteAssignmentRepository implements AssignmentRepository {
    private static final String SELECTION = """
            SELECT a.assignment_id, a.employee_id, a.building_id, a.valid_from, a.valid_to, a.assigned_at,
                   s.schedule_id, s.version, s.name, s.zone, s.working_days, s.created_at
            FROM schedule_assignments a
            JOIN schedule_versions s ON s.schedule_id = a.schedule_id AND s.version = a.schedule_version
            """;

    private final ScheduleDatabase database;

    public SqliteAssignmentRepository(ScheduleDatabase database) {
        this.database = database;
    }

    @Override
    public void add(ScheduleAssignment assignment) throws IOException {
        database.inTransaction(connection -> {
            var calendar = new AssignmentCalendar(assignment, List.of());
            if (calendars(connection, assignment.employee()).stream().anyMatch(calendar::conflictsWith))
                throw new AssignmentConflictException();
            insert(connection, assignment);
            return null;
        });
    }

    @Override
    public ScheduleException recordException(ScheduleAssignment assignment, ScheduleException.Change change,
                                             String actor, Instant now) throws IOException {
        return database.inTransaction(connection -> {
            var calendar = loadCalendar(connection, assignment);
            calendar.validateChange(change, now);
            if (calendars(connection, assignment.employee()).stream().anyMatch(other -> calendar.conflictsWith(change, other)))
                throw new AssignmentConflictException();
            int revision = calendar.exceptionOn(change.date()).map(ScheduleException::revision).orElse(0) + 1;
            var recorded = new ScheduleException(UUID.randomUUID(), assignment.id(), revision, change, actor, now);
            SqliteScheduleExceptions.insert(connection, recorded);
            return recorded;
        });
    }

    @Override
    public List<ScheduleException> exceptions(UUID assignmentId) throws IOException {
        try (var connection = database.connect()) {
            return SqliteScheduleExceptions.read(connection, assignmentId);
        } catch (SQLException e) {
            throw new IOException("Could not read schedule exceptions", e);
        }
    }

    @Override
    public List<ScheduleAssignment> list(String employee, AssignmentPeriod period) throws IOException {
        try (var connection = database.connect();
             var statement = connection.prepareStatement(SELECTION + """
                     WHERE a.employee_id = ? AND a.valid_from <= ? AND a.valid_to >= ?
                     ORDER BY a.valid_from, a.assignment_id
                     """)) {
            statement.setString(1, employee);
            statement.setString(2, period.to().toString());
            statement.setString(3, period.from().toString());
            return readAssignments(connection, statement);
        } catch (SQLException e) {
            throw new IOException("Could not read schedule assignments", e);
        }
    }

    @Override
    public Optional<ScheduleAssignment> find(UUID id) throws IOException {
        try (var connection = database.connect();
             var statement = connection.prepareStatement(SELECTION + "WHERE a.assignment_id = ?")) {
            statement.setString(1, id.toString());
            return readAssignments(connection, statement).stream().findFirst();
        } catch (SQLException e) {
            throw new IOException("Could not read schedule assignment", e);
        }
    }

    static List<AssignmentCalendar> calendars(Connection connection, String employee) throws SQLException {
        try (var statement = connection.prepareStatement(SELECTION + "WHERE a.employee_id = ?")) {
            statement.setString(1, employee);
            return readCalendars(connection, statement);
        }
    }

    static List<AssignmentCalendar> calendarsForHistory(Connection connection, HistoryQuery query) throws SQLException {
        try (var statement = connection.prepareStatement(SELECTION + """
                WHERE a.employee_id IN (
                    SELECT employee_id FROM schedule_assignments WHERE valid_from <= ? AND valid_to >= ?
                    AND (? IS NULL OR employee_id = ?)
                )
                ORDER BY a.employee_id, a.valid_from
                """)) {
            statement.setString(1, query.dates().to().toString());
            statement.setString(2, query.dates().from().toString());
            statement.setString(3, query.employee().orElse(null));
            statement.setString(4, query.employee().orElse(null));
            return readCalendars(connection, statement);
        }
    }

    private static List<AssignmentCalendar> readCalendars(Connection connection, PreparedStatement statement)
            throws SQLException {
        var calendars = new ArrayList<AssignmentCalendar>();
        for (ScheduleAssignment assignment : readAssignments(connection, statement))
            calendars.add(loadCalendar(connection, assignment));
        return calendars;
    }

    private static AssignmentCalendar loadCalendar(Connection connection, ScheduleAssignment assignment) throws SQLException {
        return new AssignmentCalendar(assignment, SqliteScheduleExceptions.read(connection, assignment.id()));
    }

    private static List<ScheduleAssignment> readAssignments(Connection connection, PreparedStatement statement)
            throws SQLException {
        try (var rows = statement.executeQuery()) {
            var assignments = new ArrayList<ScheduleAssignment>();
            while (rows.next()) {
                var period = new AssignmentPeriod(LocalDate.parse(rows.getString("valid_from")),
                        LocalDate.parse(rows.getString("valid_to")));
                assignments.add(new ScheduleAssignment(UUID.fromString(rows.getString("assignment_id")),
                        rows.getString("employee_id"), rows.getString("building_id"),
                        SqliteScheduleRepository.readVersion(connection, rows), period,
                        Instant.parse(rows.getString("assigned_at"))));
            }
            return List.copyOf(assignments);
        } catch (IllegalArgumentException | DateTimeException e) {
            throw new SQLException("Invalid schedule assignment in SQLite", e);
        }
    }

    private static void insert(Connection connection, ScheduleAssignment assignment) throws SQLException {
        try (var statement = connection.prepareStatement("""
                INSERT INTO schedule_assignments
                    (assignment_id, employee_id, building_id, schedule_id, schedule_version, valid_from, valid_to, assigned_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """)) {
            statement.setString(1, assignment.id().toString());
            statement.setString(2, assignment.employee());
            statement.setString(3, assignment.building());
            statement.setString(4, assignment.schedule().id().toString());
            statement.setInt(5, assignment.schedule().version());
            statement.setString(6, assignment.period().from().toString());
            statement.setString(7, assignment.period().to().toString());
            statement.setString(8, assignment.createdAt().toString());
            statement.executeUpdate();
        }
    }
}
