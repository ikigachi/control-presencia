package software.ulpgc.attendance.decision.application.domain.model;

import software.ulpgc.attendance.schedule.application.domain.model.AssignmentPeriod;
import software.ulpgc.attendance.schedule.application.domain.model.ScheduleAssignment;

import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;

public record HistoryQuery(AssignmentPeriod dates, Optional<String> employee, boolean incidentsOnly) {
    public HistoryQuery {
        Objects.requireNonNull(dates, "Date range is required");
        employee.ifPresent(id -> ScheduleAssignment.requireDirectoryId(id, "Employee"));
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private AssignmentPeriod dates;
        private String employee;
        private boolean incidentsOnly;

        private Builder() {
        }

        public Builder between(LocalDate from, LocalDate to) {
            dates = new AssignmentPeriod(from, to);
            return this;
        }

        public Builder forEmployee(String id) {
            employee = Objects.requireNonNull(id, "Employee id is required");
            return this;
        }

        public Builder onlyIncidents() {
            incidentsOnly = true;
            return this;
        }

        public HistoryQuery build() {
            if (dates == null)
                throw new IllegalArgumentException("Start and end dates are required");
            return new HistoryQuery(dates, Optional.ofNullable(employee), incidentsOnly);
        }
    }
}
