package software.ulpgc.attendance.schedule.application.domain.model;

import java.time.LocalDate;
import java.util.Objects;

public record AssignmentPeriod(LocalDate from, LocalDate to) {
    public AssignmentPeriod {
        Objects.requireNonNull(from, "Start date is required");
        Objects.requireNonNull(to, "End date is required");
        if (to.isBefore(from))
            throw new IllegalArgumentException("The assignment end date must be on or after the start date");
        if (from.getYear() < 1 || to.getYear() > 9999)
            throw new IllegalArgumentException("Assignment dates must have years from 0001 to 9999");
    }

    public boolean contains(LocalDate date) {
        return !date.isBefore(from) && !date.isAfter(to);
    }

    public boolean overlaps(AssignmentPeriod other) {
        return !from.isAfter(other.to) && !to.isBefore(other.from);
    }
}
