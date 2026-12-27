package software.ulpgc.attendance.schedule.infrastructure.adapters.output;

import java.sql.Connection;
import java.sql.SQLException;

final class ScheduleSchema {
    private static final int VERSION = 5;

    static void initialize(Connection connection) throws SQLException {
        int existing = version(connection);
        if (existing == VERSION)
            return;
        if (existing < 0 || existing > VERSION)
            throw new SQLException("Unsupported attendance database schema version " + existing);
        if (existing == 0)
            createScheduleTables(connection);
        if (existing < 2)
            createAssignmentTables(connection);
        if (existing < 3)
            createExceptionTables(connection);
        if (existing < 4)
            PunchDecisionSchema.create(connection);
        try (var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS incidence_justifications (
                        request_id TEXT PRIMARY KEY NOT NULL,
                        incidence_id TEXT NOT NULL,
                        reason TEXT NOT NULL,
                        actor TEXT NOT NULL,
                        recorded_at TEXT NOT NULL
                    )
                    """);
            statement.execute("CREATE INDEX IF NOT EXISTS justifications_by_incidence ON incidence_justifications(incidence_id)");
            statement.execute("PRAGMA user_version = " + VERSION);
        }
    }

    private static void createAssignmentTables(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE schedule_assignments (
                        assignment_id TEXT PRIMARY KEY NOT NULL,
                        employee_id TEXT NOT NULL,
                        building_id TEXT NOT NULL,
                        schedule_id TEXT NOT NULL,
                        schedule_version INTEGER NOT NULL,
                        valid_from TEXT NOT NULL,
                        valid_to TEXT NOT NULL CHECK (valid_to >= valid_from),
                        assigned_at TEXT NOT NULL,
                        FOREIGN KEY (schedule_id, schedule_version) REFERENCES schedule_versions (schedule_id, version)
                    )
                    """);
            statement.execute("CREATE INDEX assignment_by_employee_and_dates ON schedule_assignments (employee_id, valid_from, valid_to)");
        }
    }

    private static void createExceptionTables(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE schedule_exceptions (
                        exception_id TEXT PRIMARY KEY NOT NULL,
                        assignment_id TEXT NOT NULL REFERENCES schedule_assignments (assignment_id),
                        work_date TEXT NOT NULL,
                        revision INTEGER NOT NULL CHECK (revision > 0),
                        kind TEXT NOT NULL CHECK (kind IN ('DAY_OFF', 'REPLACEMENT')),
                        actor TEXT NOT NULL,
                        recorded_at TEXT NOT NULL,
                        UNIQUE (assignment_id, work_date, revision)
                    )
                    """);
            statement.execute("""
                    CREATE TABLE exception_periods (
                        exception_id TEXT NOT NULL REFERENCES schedule_exceptions (exception_id),
                        position INTEGER NOT NULL CHECK (position >= 0),
                        start_time TEXT NOT NULL,
                        end_time TEXT NOT NULL,
                        end_day_offset INTEGER NOT NULL CHECK (end_day_offset IN (0, 1)),
                        PRIMARY KEY (exception_id, position)
                    )
                    """);
        }
    }

    private static void createScheduleTables(Connection connection) throws SQLException {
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
