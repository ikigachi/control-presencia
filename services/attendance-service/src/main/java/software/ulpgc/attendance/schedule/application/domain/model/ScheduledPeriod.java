package software.ulpgc.attendance.schedule.application.domain.model;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

public record ScheduledPeriod(Instant start, Instant end) {
    public ScheduledPeriod {
        Objects.requireNonNull(start, "Start instant is required");
        Objects.requireNonNull(end, "End instant is required");
        if (!end.isAfter(start))
            throw new IllegalArgumentException("The end instant must follow the start instant");
    }

    public Duration duration() {
        return Duration.between(start, end);
    }

    public boolean overlaps(ScheduledPeriod other) {
        return start.isBefore(other.end) && other.start.isBefore(end);
    }
}
