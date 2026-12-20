package software.ulpgc.attendance.schedule.infrastructure.adapters.output;

import software.ulpgc.attendance.archive.application.domain.model.LocatedPunch;
import software.ulpgc.attendance.decision.application.domain.model.PunchDecision;
import software.ulpgc.attendance.decision.application.ports.output.PunchDecisionRepository;

import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.DateTimeException;
import java.util.Optional;

public final class SqlitePunchDecisions implements PunchDecisionRepository {
    private final ScheduleDatabase database;
    private final Clock clock;

    public SqlitePunchDecisions(ScheduleDatabase database, Clock clock) {
        this.database = database;
        this.clock = clock;
    }

    @Override
    public Optional<LocatedPunch> checkpoint() throws IOException {
        try (var connection = database.connect();
             var statement = connection.prepareStatement("SELECT * FROM punch_decisions ORDER BY stored_sequence DESC LIMIT 1");
             var row = statement.executeQuery()) {
            return row.next() ? Optional.of(PunchDecisionRows.readSource(row)) : Optional.empty();
        } catch (SQLException | IllegalArgumentException | DateTimeException e) {
            throw new IOException("Could not read the punch checkpoint", e);
        }
    }

    @Override
    public boolean recordNext(LocatedPunch source, Evaluation evaluation) throws IOException {
        return database.inTransaction(connection -> {
            long current = lastSequence(connection);
            if (source.sequence() <= current) {
                checkExisting(connection, source);
                return false;
            }
            if (source.sequence() != current + 1)
                throw new SQLException("A prior archived punch must be decided first");
            String employee = source.record().punch().event().employee();
            var decision = evaluation.decide(SqliteAssignmentRepository.calendars(connection, employee),
                    lastAccepted(connection, employee));
            if (!source.record().punch().equals(decision.punch()))
                throw new IllegalArgumentException("The decision must refer to the captured punch");
            PunchDecisionRows.insert(connection, source, decision, clock.instant());
            return true;
        });
    }

    private static long lastSequence(Connection connection) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT COALESCE(MAX(stored_sequence), 0) FROM punch_decisions");
             var row = statement.executeQuery()) {
            return row.next() ? row.getLong(1) : 0L;
        }
    }

    private static void checkExisting(Connection connection, LocatedPunch source) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT * FROM punch_decisions WHERE stored_sequence = ?")) {
            statement.setLong(1, source.sequence());
            try (var row = statement.executeQuery()) {
                if (!row.next() || !source.equals(PunchDecisionRows.readSource(row)))
                    throw new SQLException("The archived punch differs from the saved decision");
            }
        }
    }

    private static Optional<PunchDecision.Accepted> lastAccepted(Connection connection, String employee) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT * FROM punch_decisions WHERE employee_id = ? AND outcome <> 'REJECTED'
                ORDER BY stored_sequence DESC LIMIT 1
                """)) {
            statement.setString(1, employee);
            try (var row = statement.executeQuery()) {
                return row.next() ? Optional.of(PunchDecisionRows.readAccepted(row)) : Optional.empty();
            }
        }
    }
}
