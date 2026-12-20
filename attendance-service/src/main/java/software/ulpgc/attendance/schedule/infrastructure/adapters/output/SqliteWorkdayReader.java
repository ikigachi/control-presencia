package software.ulpgc.attendance.schedule.infrastructure.adapters.output;

import software.ulpgc.attendance.decision.application.domain.model.PunchDecision.Accepted;
import software.ulpgc.attendance.decision.application.ports.output.WorkdayReader;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

public final class SqliteWorkdayReader implements WorkdayReader {
    private final Path database;

    public SqliteWorkdayReader(Path database) {
        this.database = database;
    }

    @Override
    public Workday read(LocalDate date) throws IOException {
        try (var connection = ScheduleDatabase.connectReadOnly(database)) {
            connection.setAutoCommit(false);
            var calendars = SqliteAssignmentRepository.calendarsForWorkday(connection, date);
            return new Workday(calendars, acceptedPunches(connection, date));
        } catch (SQLException | IllegalArgumentException | DateTimeException e) {
            throw new IOException("Could not read the attendance workday from SQLite", e);
        }
    }

    private static List<Accepted> acceptedPunches(Connection connection, LocalDate date) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT * FROM punch_decisions WHERE work_date = ? AND outcome <> 'REJECTED'
                ORDER BY stored_sequence
                """)) {
            statement.setString(1, date.toString());
            try (var rows = statement.executeQuery()) {
                var accepted = new ArrayList<Accepted>();
                while (rows.next())
                    accepted.add(PunchDecisionRows.readAccepted(rows));
                return accepted;
            }
        }
    }
}
