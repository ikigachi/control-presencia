package software.ulpgc.attendance.schedule.application.domain.model;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record ScheduleAssignment(UUID id, String employee, String building, ScheduleVersion schedule,
                                 AssignmentPeriod period, Instant createdAt) {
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

    public static void requireDirectoryId(String id, String field) {
        if (id == null || !id.matches("[A-Za-z0-9][A-Za-z0-9._-]*"))
            throw new IllegalArgumentException(field + " id must start with a letter or digit and use only letters, digits, dots, underscores or hyphens");
    }
}
