package software.ulpgc.attendance.schedule.infrastructure.adapters.output;

import software.ulpgc.attendance.decision.application.domain.model.HistoryQuery;
import software.ulpgc.attendance.decision.application.domain.model.PunchDecision.Accepted;
import software.ulpgc.attendance.decision.application.ports.output.WorkdayReader;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.DateTimeException;
import java.util.ArrayList;
import java.util.List;

public final class SqliteWorkdayReader implements WorkdayReader {
    private final Path database;

    public SqliteWorkdayReader(Path database) {
        this.database = database;
    }

    @Override
    public Workdays read(HistoryQuery query) throws IOException {
        try (var connection = ScheduleDatabase.connectReadOnly(database)) {
            connection.setAutoCommit(false);
            var calendars = SqliteAssignmentRepository.calendarsForHistory(connection, query);
            return new Workdays(calendars, acceptedPunches(connection, query));
        } catch (SQLException | IllegalArgumentException | DateTimeException e) {
            throw new IOException("Could not read the attendance workday from SQLite", e);
        }
    }

    private static List<Accepted> acceptedPunches(Connection connection, HistoryQuery query) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT * FROM punch_decisions WHERE work_date BETWEEN ? AND ? AND outcome <> 'REJECTED'
                AND (? IS NULL OR employee_id = ?)
                ORDER BY stored_sequence
                """)) {
            statement.setString(1, query.dates().from().toString());
            statement.setString(2, query.dates().to().toString());
            statement.setString(3, query.employee().orElse(null));
            statement.setString(4, query.employee().orElse(null));
            try (var rows = statement.executeQuery()) {
                var accepted = new ArrayList<Accepted>();
                while (rows.next())
                    accepted.add(PunchDecisionRows.readAccepted(rows));
                return accepted;
            }
        }
    }
}
