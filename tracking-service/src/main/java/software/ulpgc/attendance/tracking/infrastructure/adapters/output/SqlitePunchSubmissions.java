package software.ulpgc.attendance.tracking.infrastructure.adapters.output;

import org.sqlite.SQLiteConfig;
import software.ulpgc.attendance.application.domain.model.CapturedPunch;
import software.ulpgc.attendance.application.domain.model.TrackingEvent;
import software.ulpgc.attendance.application.domain.model.TrackingType;
import software.ulpgc.attendance.tracking.application.ports.output.PunchSubmissions;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public final class SqlitePunchSubmissions implements PunchSubmissions {
    private final String url;
    private final SQLiteConfig settings = new SQLiteConfig();

    private SqlitePunchSubmissions(Path path) {
        url = "jdbc:sqlite:" + path.toUri().toASCIIString();
        settings.setBusyTimeout(5000);
        settings.setSynchronous(SQLiteConfig.SynchronousMode.FULL);
    }

    public static SqlitePunchSubmissions open(Path path) throws IOException {
        Path database = path.toAbsolutePath().normalize();
        if (database.getParent() == null || Files.isDirectory(database))
            throw new IOException("Expected a punch submissions database file");
        Files.createDirectories(database.getParent());
        var storage = new SqlitePunchSubmissions(database);
        try (var connection = storage.connect(); var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS tracking_submissions (
                        event_id TEXT PRIMARY KEY NOT NULL,
                        occurred_at TEXT NOT NULL,
                        employee_id TEXT NOT NULL,
                        building_id TEXT NOT NULL,
                        device_source TEXT NOT NULL,
                        event_type TEXT NOT NULL CHECK (event_type IN ('ENTRY', 'EXIT')),
                        queued INTEGER NOT NULL DEFAULT 0 CHECK (queued IN (0, 1))
                    )
                    """);
        } catch (SQLException e) {
            throw new IOException("Could not initialize the punch submissions database", e);
        }
        return storage;
    }

    @Override
    public Optional<Submission> find(UUID eventId) throws IOException {
        try (var connection = connect()) {
            return find(connection, eventId);
        } catch (SQLException | IllegalArgumentException | DateTimeException e) {
            throw new IOException("Could not read the punch submission", e);
        }
    }

    @Override
    public Submission saveIfMissing(CapturedPunch punch) throws IOException {
        try (var connection = connect();
             var statement = connection.prepareStatement("""
                     INSERT INTO tracking_submissions (event_id, occurred_at, employee_id, building_id, device_source, event_type)
                     VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT(event_id) DO NOTHING
                     """)) {
            var event = punch.event();
            UUID id = punch.eventId();
            statement.setString(1, id.toString());
            statement.setString(2, event.ts().toString());
            statement.setString(3, event.employee());
            statement.setString(4, event.building());
            statement.setString(5, punch.source());
            statement.setString(6, event.type().name());
            statement.executeUpdate();
            return find(connection, id).orElseThrow(() -> new SQLException("Punch submission was not saved"));
        } catch (SQLException | IllegalArgumentException | DateTimeException e) {
            throw new IOException("Could not save the punch submission", e);
        }
    }

    @Override
    public void confirmQueued(UUID eventId) throws IOException {
        try (var connection = connect();
             var statement = connection.prepareStatement("UPDATE tracking_submissions SET queued = 1 WHERE event_id = ?")) {
            statement.setString(1, eventId.toString());
            if (statement.executeUpdate() != 1)
                throw new SQLException("Punch submission was not found");
        } catch (SQLException e) {
            throw new IOException("Could not record queue confirmation", e);
        }
    }

    private static Optional<Submission> find(Connection connection, UUID eventId) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT occurred_at, employee_id, building_id, device_source, event_type, queued
                FROM tracking_submissions WHERE event_id = ?
                """)) {
            statement.setString(1, eventId.toString());
            try (var row = statement.executeQuery()) {
                if (!row.next())
                    return Optional.empty();
                var event = new TrackingEvent(Instant.parse(row.getString("occurred_at")), row.getString("employee_id"),
                        row.getString("building_id"), TrackingType.valueOf(row.getString("event_type")));
                return Optional.of(new Submission(new CapturedPunch(eventId, row.getString("device_source"), event),
                        row.getBoolean("queued")));
            }
        }
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(url, settings.toProperties());
    }
}
