package software.ulpgc.attendance.schedule.infrastructure.adapters.output;

import org.sqlite.SQLiteConfig;
import software.ulpgc.attendance.schedule.application.domain.model.ScheduleVersion;
import software.ulpgc.attendance.schedule.application.domain.model.WorkPeriod;
import software.ulpgc.attendance.schedule.application.domain.model.WorkSchedule;
import software.ulpgc.attendance.schedule.application.ports.output.ScheduleRepository;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

public final class SqliteScheduleRepository implements ScheduleRepository {
    private final String url;
    private final SQLiteConfig settings;

    private SqliteScheduleRepository(Path database) {
        url = "jdbc:sqlite:" + database.toUri().toASCIIString();
        settings = new SQLiteConfig();
        settings.enforceForeignKeys(true);
        settings.setBusyTimeout(5000);
        settings.setTransactionMode(SQLiteConfig.TransactionMode.IMMEDIATE);
    }

    public static SqliteScheduleRepository open(Path path) throws IOException {
        Path database = path.toAbsolutePath().normalize();
        if (database.getParent() == null || Files.isDirectory(database))
            throw new IOException("Expected a schedule database file");
        Files.createDirectories(database.getParent());
        var repository = new SqliteScheduleRepository(database);
        repository.inTransaction(ScheduleSchema::initialize);
        return repository;
    }

    @Override
    public void append(ScheduleVersion version) throws IOException {
        inTransaction(connection -> {
            int current = latestVersion(connection, version.id());
            if (current == 0 && version.version() > 1)
                throw new ScheduleNotFoundException();
            if (version.version() - 1 != current)
                throw new ScheduleVersionConflictException();
            insertVersion(connection, version);
            insertPeriods(connection, version);
        });
    }

    @Override
    public List<ScheduleVersion> list(Optional<UUID> id) throws IOException {
        String selection = """
                SELECT schedule_id, version, name, zone, working_days, created_at
                FROM schedule_versions
                """;
        String sql = selection + (id.isPresent() ? "WHERE schedule_id = ? " : "")
                + "ORDER BY schedule_id, version";
        try (var connection = connect(); var statement = connection.prepareStatement(sql)) {
            if (id.isPresent())
                statement.setString(1, id.get().toString());
            try (var rows = statement.executeQuery()) {
                var versions = new ArrayList<ScheduleVersion>();
                while (rows.next())
                    versions.add(readVersion(connection, rows));
                return List.copyOf(versions);
            }
        } catch (SQLException | IllegalArgumentException | DateTimeException e) {
            throw new IOException("Could not read schedule versions", e);
        }
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(url, settings.toProperties());
    }

    private void inTransaction(Write operation) throws IOException {
        try (var connection = connect()) {
            connection.setAutoCommit(false);
            try {
                operation.run(connection);
                connection.commit();
            } catch (SQLException | RuntimeException e) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackError) {
                    e.addSuppressed(rollbackError);
                }
                throw e;
            }
        } catch (SQLException e) {
            throw new IOException("Could not update the SQLite schedule database", e);
        }
    }

    private static int latestVersion(Connection connection, UUID id) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT MAX(version) FROM schedule_versions WHERE schedule_id = ?")) {
            statement.setString(1, id.toString());
            try (var result = statement.executeQuery()) {
                return result.next() ? result.getInt(1) : 0;
            }
        }
    }

    private static void insertVersion(Connection connection, ScheduleVersion version) throws SQLException {
        WorkSchedule schedule = version.schedule();
        try (var statement = connection.prepareStatement("""
                INSERT INTO schedule_versions (schedule_id, version, name, zone, working_days, created_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """)) {
            statement.setString(1, version.id().toString());
            statement.setInt(2, version.version());
            statement.setString(3, schedule.name());
            statement.setString(4, schedule.zone().getId());
            statement.setString(5, schedule.workingDays().stream().sorted().map(DayOfWeek::name)
                    .collect(Collectors.joining(",")));
            statement.setString(6, version.createdAt().toString());
            statement.executeUpdate();
        }
    }

    private static void insertPeriods(Connection connection, ScheduleVersion version) throws SQLException {
        try (var statement = connection.prepareStatement("""
                INSERT INTO schedule_periods (schedule_id, version, position, start_time, end_time, end_day_offset)
                VALUES (?, ?, ?, ?, ?, ?)
                """)) {
            int position = 0;
            for (WorkPeriod period : version.schedule().periods()) {
                statement.setString(1, version.id().toString());
                statement.setInt(2, version.version());
                statement.setInt(3, position++);
                statement.setString(4, period.start().toString());
                statement.setString(5, period.end().toString());
                statement.setInt(6, period.endDayOffset());
                statement.addBatch();
            }
            statement.executeBatch();
        }
    }

    private static ScheduleVersion readVersion(Connection connection, ResultSet row) throws SQLException {
        UUID id = UUID.fromString(row.getString("schedule_id"));
        int version = row.getInt("version");
        Set<DayOfWeek> days = Arrays.stream(row.getString("working_days").split(","))
                .map(DayOfWeek::valueOf).collect(Collectors.toUnmodifiableSet());
        var schedule = new WorkSchedule(row.getString("name"), ZoneId.of(row.getString("zone")),
                days, readPeriods(connection, id, version));
        return new ScheduleVersion(id, version, schedule, Instant.parse(row.getString("created_at")));
    }

    private static List<WorkPeriod> readPeriods(Connection connection, UUID id, int version) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT start_time, end_time, end_day_offset
                FROM schedule_periods WHERE schedule_id = ? AND version = ? ORDER BY position
                """)) {
            statement.setString(1, id.toString());
            statement.setInt(2, version);
            try (var rows = statement.executeQuery()) {
                var periods = new ArrayList<WorkPeriod>();
                while (rows.next())
                    periods.add(new WorkPeriod(LocalTime.parse(rows.getString("start_time")),
                            LocalTime.parse(rows.getString("end_time")), rows.getInt("end_day_offset")));
                return periods;
            }
        }
    }

    @FunctionalInterface
    private interface Write {
        void run(Connection connection) throws SQLException;
    }
}
