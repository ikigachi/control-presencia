package software.ulpgc.attendance.schedule.infrastructure.adapters.output;

import software.ulpgc.attendance.schedule.application.domain.model.ScheduleException;
import software.ulpgc.attendance.schedule.application.domain.model.WorkPeriod;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

final class SqliteScheduleExceptions {
    static List<ScheduleException> read(Connection connection, UUID assignmentId) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT exception_id, work_date, revision, kind, actor, recorded_at
                FROM schedule_exceptions WHERE assignment_id = ? ORDER BY work_date, revision
                """)) {
            statement.setString(1, assignmentId.toString());
            try (var rows = statement.executeQuery()) {
                var result = new ArrayList<ScheduleException>();
                while (rows.next()) {
                    UUID id = UUID.fromString(rows.getString("exception_id"));
                    var change = new ScheduleException.Change(LocalDate.parse(rows.getString("work_date")),
                            ScheduleException.Kind.valueOf(rows.getString("kind")), periods(connection, id));
                    result.add(new ScheduleException(id, assignmentId, rows.getInt("revision"), change,
                            rows.getString("actor"), Instant.parse(rows.getString("recorded_at"))));
                }
                return List.copyOf(result);
            }
        } catch (IllegalArgumentException | DateTimeException e) {
            throw new SQLException("Invalid schedule exception in SQLite", e);
        }
    }

    static void insert(Connection connection, ScheduleException exception) throws SQLException {
        try (var statement = connection.prepareStatement("""
                INSERT INTO schedule_exceptions (exception_id, assignment_id, work_date, revision, kind, actor, recorded_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """)) {
            statement.setString(1, exception.id().toString());
            statement.setString(2, exception.assignmentId().toString());
            statement.setString(3, exception.change().date().toString());
            statement.setInt(4, exception.revision());
            statement.setString(5, exception.change().kind().name());
            statement.setString(6, exception.actor());
            statement.setString(7, exception.recordedAt().toString());
            statement.executeUpdate();
        }
        try (var statement = connection.prepareStatement("""
                INSERT INTO exception_periods (exception_id, position, start_time, end_time, end_day_offset)
                VALUES (?, ?, ?, ?, ?)
                """)) {
            int position = 0;
            for (WorkPeriod period : exception.change().periods()) {
                statement.setString(1, exception.id().toString());
                statement.setInt(2, position++);
                statement.setString(3, period.start().toString());
                statement.setString(4, period.end().toString());
                statement.setInt(5, period.endDayOffset());
                statement.addBatch();
            }
            statement.executeBatch();
        }
    }

    private static List<WorkPeriod> periods(Connection connection, UUID exceptionId) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT start_time, end_time, end_day_offset
                FROM exception_periods WHERE exception_id = ? ORDER BY position
                """)) {
            statement.setString(1, exceptionId.toString());
            try (var rows = statement.executeQuery()) {
                var periods = new ArrayList<WorkPeriod>();
                while (rows.next())
                    periods.add(new WorkPeriod(LocalTime.parse(rows.getString("start_time")),
                            LocalTime.parse(rows.getString("end_time")), rows.getInt("end_day_offset")));
                return periods;
            }
        }
    }
}
