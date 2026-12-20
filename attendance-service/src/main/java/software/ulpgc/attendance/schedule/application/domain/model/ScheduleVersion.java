package software.ulpgc.attendance.schedule.application.domain.model;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record ScheduleVersion(UUID id, int version, WorkSchedule schedule, Instant createdAt) {
    public ScheduleVersion {
        Objects.requireNonNull(id, "Schedule id is required");
        Objects.requireNonNull(schedule, "Work schedule is required");
        Objects.requireNonNull(createdAt, "Creation time is required");
        if (version < 1)
            throw new IllegalArgumentException("Schedule version must be positive");
    }
}
