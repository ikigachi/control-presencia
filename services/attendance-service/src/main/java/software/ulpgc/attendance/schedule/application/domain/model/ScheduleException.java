package software.ulpgc.attendance.schedule.application.domain.model;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record ScheduleException(UUID id, UUID assignmentId, int revision, Change change,
                                String actor, Instant recordedAt) {
    public ScheduleException {
        Objects.requireNonNull(id, "Exception id is required");
        Objects.requireNonNull(assignmentId, "Assignment id is required");
        Objects.requireNonNull(change, "Schedule change is required");
        Objects.requireNonNull(recordedAt, "Recording time is required");
        if (revision < 1)
            throw new IllegalArgumentException("Exception revision must be positive");
        if (actor == null || actor.isBlank())
            throw new IllegalArgumentException("An authenticated actor is required");
    }

    public record Change(LocalDate date, Kind kind, List<WorkPeriod> periods) {
        public Change {
            Objects.requireNonNull(date, "Exception date is required");
            Objects.requireNonNull(kind, "Exception type is required");
            periods = WorkSchedule.orderedPeriods(periods);
            if (kind == Kind.DAY_OFF && !periods.isEmpty())
                throw new IllegalArgumentException("A day off cannot have working periods");
            if (kind == Kind.REPLACEMENT && periods.isEmpty())
                throw new IllegalArgumentException("A replacement shift needs at least one working period");
        }

        List<ScheduledPeriod> resolve(ZoneId zone) {
            return periods.stream().map(period -> period.on(date, zone)).toList();
        }
    }

    public enum Kind {
        DAY_OFF, REPLACEMENT
    }
}
