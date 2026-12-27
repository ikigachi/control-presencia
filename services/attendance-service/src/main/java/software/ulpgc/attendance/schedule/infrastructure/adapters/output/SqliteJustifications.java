package software.ulpgc.attendance.schedule.infrastructure.adapters.output;

import software.ulpgc.attendance.decision.application.domain.model.IncidenceId;
import software.ulpgc.attendance.decision.application.domain.model.IncidenceJustification;
import software.ulpgc.attendance.decision.application.ports.output.JustificationRepository;

import java.io.IOException;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class SqliteJustifications implements JustificationRepository {
    private final ScheduleDatabase database;

    public SqliteJustifications(ScheduleDatabase database) {
        this.database = database;
    }

    @Override
    public IncidenceJustification save(IncidenceJustification attempt, FindingCheck check) throws IOException {
        return database.inTransaction(connection -> {
            var previous = find(connection, attempt.requestId());
            if (previous != null)
                return previous;
            try {
                check.verify();
            } catch (IOException e) {
                throw new SQLException("Could not verify the incidence", e);
            }
            try (var statement = connection.prepareStatement("""
                    INSERT INTO incidence_justifications(request_id, incidence_id, reason, actor, recorded_at)
                    VALUES (?, ?, ?, ?, ?)
                    """)) {
                statement.setString(1, attempt.requestId().toString());
                statement.setString(2, attempt.incidence().toString());
                statement.setString(3, attempt.reason());
                statement.setString(4, attempt.actor());
                statement.setString(5, attempt.recordedAt().toString());
                statement.executeUpdate();
            }
            return attempt;
        });
    }

    @Override
    public List<IncidenceJustification> list(IncidenceId incidence) throws IOException {
        try (var connection = database.connect();
             var statement = connection.prepareStatement("""
                     SELECT * FROM incidence_justifications WHERE incidence_id = ? ORDER BY rowid
                     """)) {
            statement.setString(1, incidence.toString());
            try (var rows = statement.executeQuery()) {
                var history = new ArrayList<IncidenceJustification>();
                while (rows.next())
                    history.add(read(rows));
                return List.copyOf(history);
            }
        } catch (SQLException e) {
            throw new IOException("Could not read incidence justifications", e);
        }
    }

    private static IncidenceJustification find(Connection connection, UUID request) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT * FROM incidence_justifications WHERE request_id = ?")) {
            statement.setString(1, request.toString());
            try (var rows = statement.executeQuery()) {
                return rows.next() ? read(rows) : null;
            }
        }
    }

    private static IncidenceJustification read(ResultSet row) throws SQLException {
        return new IncidenceJustification(UUID.fromString(row.getString("request_id")),
                IncidenceId.parse(row.getString("incidence_id")), row.getString("reason"), row.getString("actor"),
                Instant.parse(row.getString("recorded_at")));
    }
}
