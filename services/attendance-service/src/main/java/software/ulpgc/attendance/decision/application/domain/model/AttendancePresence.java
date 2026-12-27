package software.ulpgc.attendance.decision.application.domain.model;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;

public record AttendancePresence(String employee, State state, Optional<LocalDate> workDate,
                                 Optional<String> building, Instant calculatedAt) {
    public AttendancePresence {
        Objects.requireNonNull(employee, "Employee id is required");
        Objects.requireNonNull(state, "Presence state is required");
        Objects.requireNonNull(calculatedAt, "Calculation time is required");
        if (workDate.isPresent() != building.isPresent() || (state != State.OFF_DUTY && workDate.isEmpty()))
            throw new IllegalArgumentException("Presence must identify the work date and building together");
    }

    public enum State {
        OFF_DUTY, AWAITING_ENTRY, PRESENT, PENDING_EXIT
    }
}
