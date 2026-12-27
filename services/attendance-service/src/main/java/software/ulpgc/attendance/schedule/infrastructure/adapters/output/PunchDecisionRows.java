package software.ulpgc.attendance.schedule.infrastructure.adapters.output;

import software.ulpgc.attendance.application.domain.model.CapturedPunch;
import software.ulpgc.attendance.application.domain.model.TrackingEvent;
import software.ulpgc.attendance.application.domain.model.TrackingType;
import software.ulpgc.attendance.archive.application.domain.model.ArchivedPunch;
import software.ulpgc.attendance.archive.application.domain.model.LocatedPunch;
import software.ulpgc.attendance.decision.application.domain.model.AssignedPeriod;
import software.ulpgc.attendance.decision.application.domain.model.PunchDecision;
import software.ulpgc.attendance.decision.application.domain.model.PunchDecision.Accepted;
import software.ulpgc.attendance.decision.application.domain.model.PunchDecision.EntryAccepted;
import software.ulpgc.attendance.decision.application.domain.model.PunchDecision.ExitAccepted;
import software.ulpgc.attendance.decision.application.domain.model.PunchDecision.Rejected;
import software.ulpgc.attendance.schedule.application.domain.model.ScheduledPeriod;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

final class PunchDecisionRows {
    static PunchDecision readDecision(ResultSet row) throws SQLException {
        if ("REJECTED".equals(row.getString("outcome")))
            return new Rejected(readSource(row).record().punch(), PunchDecision.Reason.valueOf(row.getString("reason")));
        return readAccepted(row);
    }

    static Optional<Accepted> latestAccepted(Connection connection, String employee, Instant asOf) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT * FROM punch_decisions WHERE employee_id = ? AND outcome <> 'REJECTED'
                ORDER BY stored_sequence DESC
                """)) {
            statement.setString(1, employee);
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    if (!Instant.parse(rows.getString("occurred_at")).isAfter(asOf))
                        return Optional.of(readAccepted(rows));
                }
                return Optional.empty();
            }
        }
    }

    static LocatedPunch readSource(ResultSet row) throws SQLException {
        var event = new TrackingEvent(Instant.parse(row.getString("occurred_at")), row.getString("employee_id"),
                row.getString("building_id"), TrackingType.valueOf(row.getString("event_type")));
        var punch = new CapturedPunch(UUID.fromString(row.getString("event_id")), row.getString("device_source"), event);
        return new LocatedPunch(new ArchivedPunch(punch, row.getLong("stored_sequence")),
                row.getString("archive_file"), row.getInt("archive_line"));
    }

    static Accepted readAccepted(ResultSet row) throws SQLException {
        var source = readSource(row);
        var period = new AssignedPeriod(UUID.fromString(row.getString("assignment_id")),
                UUID.fromString(row.getString("schedule_id")), row.getInt("schedule_version"),
                LocalDate.parse(row.getString("work_date")), row.getString("building_id"),
                new ScheduledPeriod(Instant.parse(row.getString("scheduled_start")), Instant.parse(row.getString("scheduled_end"))),
                optionalId(row.getString("exception_id")));
        var related = optionalId(row.getString("related_entry_id"));
        return switch (row.getString("outcome")) {
            case "ENTRY_ACCEPTED" -> new EntryAccepted(source.record().punch(), period, related);
            case "EXIT_ACCEPTED" -> new ExitAccepted(source.record().punch(), period,
                    related.orElseThrow(() -> new SQLException("Accepted exit has no entry reference")));
            default -> throw new SQLException("Expected an accepted punch after querying attendance state");
        };
    }

    static void insert(Connection connection, LocatedPunch source, PunchDecision decision, Instant decidedAt)
            throws SQLException {
        var punch = source.record().punch();
        var event = punch.event();
        AssignedPeriod period = decision instanceof Accepted accepted ? accepted.period() : null;
        var outcome = switch (decision) {
            case EntryAccepted entry -> "ENTRY_ACCEPTED";
            case ExitAccepted exit -> "EXIT_ACCEPTED";
            case Rejected rejected -> "REJECTED";
        };
        var related = switch (decision) {
            case EntryAccepted entry -> entry.missingExitFor().map(UUID::toString).orElse(null);
            case ExitAccepted exit -> exit.entryId().toString();
            case Rejected rejected -> null;
        };
        try (var row = connection.prepareStatement("""
                INSERT INTO punch_decisions (
                    stored_sequence, event_id, archive_file, archive_line, occurred_at,
                    employee_id, building_id, device_source, event_type, decided_at, outcome, reason,
                    assignment_id, schedule_id, schedule_version, work_date, scheduled_start, scheduled_end,
                    exception_id, related_entry_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """)) {
            row.setLong(1, source.sequence());
            row.setString(2, punch.eventId().toString());
            row.setString(3, source.file());
            row.setInt(4, source.line());
            row.setString(5, event.ts().toString());
            row.setString(6, event.employee());
            row.setString(7, event.building());
            row.setString(8, punch.source());
            row.setString(9, event.type().name());
            row.setString(10, decidedAt.toString());
            row.setString(11, outcome);
            row.setString(12, decision instanceof Rejected rejected ? rejected.reason().name() : null);
            row.setString(13, period == null ? null : period.assignmentId().toString());
            row.setString(14, period == null ? null : period.scheduleId().toString());
            row.setObject(15, period == null ? null : period.scheduleVersion());
            row.setString(16, period == null ? null : period.workDate().toString());
            row.setString(17, period == null ? null : period.times().start().toString());
            row.setString(18, period == null ? null : period.times().end().toString());
            row.setString(19, period == null ? null : period.exceptionId().map(UUID::toString).orElse(null));
            row.setString(20, related);
            row.executeUpdate();
        }
    }

    private static Optional<UUID> optionalId(String value) {
        return Optional.ofNullable(value).map(UUID::fromString);
    }
}
