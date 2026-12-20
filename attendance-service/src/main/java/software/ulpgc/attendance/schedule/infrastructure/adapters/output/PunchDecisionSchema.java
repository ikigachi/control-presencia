package software.ulpgc.attendance.schedule.infrastructure.adapters.output;

import java.sql.Connection;
import java.sql.SQLException;

final class PunchDecisionSchema {
    static void create(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE punch_decisions (
                        stored_sequence INTEGER PRIMARY KEY CHECK (stored_sequence > 0),
                        event_id TEXT NOT NULL UNIQUE,
                        archive_file TEXT NOT NULL,
                        archive_line INTEGER NOT NULL CHECK (archive_line > 0),
                        occurred_at TEXT NOT NULL,
                        employee_id TEXT NOT NULL,
                        building_id TEXT NOT NULL,
                        device_source TEXT NOT NULL,
                        event_type TEXT NOT NULL,
                        decided_at TEXT NOT NULL,
                        outcome TEXT NOT NULL CHECK (outcome IN ('ENTRY_ACCEPTED', 'EXIT_ACCEPTED', 'REJECTED')),
                        reason TEXT,
                        assignment_id TEXT REFERENCES schedule_assignments (assignment_id),
                        schedule_id TEXT,
                        schedule_version INTEGER,
                        work_date TEXT,
                        scheduled_start TEXT,
                        scheduled_end TEXT,
                        exception_id TEXT REFERENCES schedule_exceptions (exception_id),
                        related_entry_id TEXT REFERENCES punch_decisions (event_id),
                        FOREIGN KEY (schedule_id, schedule_version) REFERENCES schedule_versions (schedule_id, version)
                    )
                    """);
            statement.execute("""
                    CREATE INDEX accepted_punch_by_employee ON punch_decisions (employee_id, stored_sequence)
                    WHERE outcome <> 'REJECTED'
                    """);
        }
    }
}
