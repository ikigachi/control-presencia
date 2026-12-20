package software.ulpgc.attendance.schedule.application.domain.model;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record ScheduleAssignment(UUID id, String employee, String building, ScheduleVersion schedule,
                                 AssignmentPeriod period, Instant createdAt) {
    private static final int OVERNIGHT_BOUNDARY_DAYS = 3;

    public ScheduleAssignment {
        Objects.requireNonNull(id, "Assignment id is required");
        Objects.requireNonNull(schedule, "Schedule version is required");
        Objects.requireNonNull(period, "Assignment dates are required");
        Objects.requireNonNull(createdAt, "Creation time is required");
        requireDirectoryId(employee, "Employee");
        requireDirectoryId(building, "Building");
    }

    public List<ScheduledPeriod> periodsStartingOn(LocalDate date) {
        return period.contains(date) ? schedule.schedule().periodsOn(date) : List.of();
    }

    public boolean conflictsWith(ScheduleAssignment other) {
        if (!employee.equals(other.employee))
            return false;
        if (period.overlaps(other.period))
            return true;
        ScheduleAssignment earlier = period.to().isBefore(other.period.from()) ? this : other;
        ScheduleAssignment later = earlier == this ? other : this;
        long gap = ChronoUnit.DAYS.between(earlier.period.to(), later.period.from());
        if (gap > OVERNIGHT_BOUNDARY_DAYS)
            return false;
        var upcoming = later.boundaryPeriods(later.period.from(), 1);
        for (ScheduledPeriod last : earlier.boundaryPeriods(earlier.period.to(), -1)) {
            for (ScheduledPeriod first : upcoming)
                if (last.start().isBefore(first.end()) && first.start().isBefore(last.end()))
                    return true;
        }
        return false;
    }

    private List<ScheduledPeriod> boundaryPeriods(LocalDate boundary, int direction) {
        var periods = new ArrayList<ScheduledPeriod>();
        for (int day = 0; day < OVERNIGHT_BOUNDARY_DAYS; day++)
            periods.addAll(periodsStartingOn(boundary.plusDays((long) direction * day)));
        return periods;
    }

    public static void requireDirectoryId(String id, String field) {
        if (id == null || !id.matches("[A-Za-z0-9][A-Za-z0-9._-]*"))
            throw new IllegalArgumentException(field + " id must start with a letter or digit and use only letters, digits, dots, underscores or hyphens");
    }
}
