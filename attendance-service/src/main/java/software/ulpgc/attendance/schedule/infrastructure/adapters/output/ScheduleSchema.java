package software.ulpgc.attendance.schedule.infrastructure.adapters.output;

import java.sql.Connection;
import java.sql.SQLException;

final class ScheduleSchema {
    private static final int VERSION = 1;

    static void initialize(Connection connection) throws SQLException {
        int existing = version(connection);
        if (existing == VERSION)
            return;
        if (existing != 0)
            throw new SQLException("Unsupported attendance database schema version " + existing);

        try (var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE schedule_versions (
                        schedule_id TEXT NOT NULL,
                        version INTEGER NOT NULL CHECK (version > 0),
                        name TEXT NOT NULL,
                        zone TEXT NOT NULL,
                        working_days TEXT NOT NULL,
                        created_at TEXT NOT NULL,
                        PRIMARY KEY (schedule_id, version)
                    )
                    """);
            statement.execute("""
                    CREATE TABLE schedule_periods (
                        schedule_id TEXT NOT NULL,
                        version INTEGER NOT NULL,
                        position INTEGER NOT NULL CHECK (position >= 0),
                        start_time TEXT NOT NULL,
                        end_time TEXT NOT NULL,
                        end_day_offset INTEGER NOT NULL CHECK (end_day_offset IN (0, 1)),
                        PRIMARY KEY (schedule_id, version, position),
                        FOREIGN KEY (schedule_id, version) REFERENCES schedule_versions (schedule_id, version)
                    )
                    """);
            statement.execute("PRAGMA user_version = " + VERSION);
        }
    }

    private static int version(Connection connection) throws SQLException {
        try (var statement = connection.createStatement();
             var result = statement.executeQuery("PRAGMA user_version")) {
            if (!result.next())
                throw new SQLException("Could not read the schedule schema version");
            return result.getInt(1);
        }
    }
}
