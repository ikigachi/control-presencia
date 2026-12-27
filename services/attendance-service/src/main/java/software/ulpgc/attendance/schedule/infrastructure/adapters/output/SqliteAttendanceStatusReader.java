package software.ulpgc.attendance.schedule.infrastructure.adapters.output;

import software.ulpgc.attendance.decision.application.ports.output.AttendanceStatusReader;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public final class SqliteAttendanceStatusReader implements AttendanceStatusReader {
    private final Path database;

    public SqliteAttendanceStatusReader(Path database) {
        this.database = database;
    }

    @Override
    public Optional<SavedDecision> findDecision(UUID eventId) throws IOException {
        try (var connection = ScheduleDatabase.connectReadOnly(database);
             var statement = connection.prepareStatement("SELECT * FROM punch_decisions WHERE event_id = ?")) {
            statement.setString(1, eventId.toString());
            try (var row = statement.executeQuery()) {
                return row.next() ? Optional.of(new SavedDecision(PunchDecisionRows.readDecision(row),
                        Instant.parse(row.getString("decided_at")))) : Optional.empty();
            }
        } catch (SQLException | IllegalArgumentException | DateTimeException e) {
            throw new IOException("Could not read the punch decision from SQLite", e);
        }
    }

    @Override
    public PresenceInputs readPresence(String employee, Instant asOf) throws IOException {
        try (var connection = ScheduleDatabase.connectReadOnly(database)) {
            connection.setAutoCommit(false);
            return new PresenceInputs(SqliteAssignmentRepository.calendars(connection, employee),
                    PunchDecisionRows.latestAccepted(connection, employee, asOf));
        } catch (SQLException | IllegalArgumentException | DateTimeException e) {
            throw new IOException("Could not read employee presence from SQLite", e);
        }
    }
}
