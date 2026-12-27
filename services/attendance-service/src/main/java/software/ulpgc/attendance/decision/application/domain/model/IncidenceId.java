package software.ulpgc.attendance.decision.application.domain.model;

import software.ulpgc.attendance.decision.application.domain.model.DailyAttendance.Incidence;
import software.ulpgc.attendance.decision.application.domain.model.DailyAttendance.PeriodAttendance;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

public record IncidenceId(UUID assignment, LocalDate date, Instant periodStart, Incidence kind) {
    public IncidenceId {
        Objects.requireNonNull(assignment);
        Objects.requireNonNull(date);
        Objects.requireNonNull(periodStart);
        Objects.requireNonNull(kind);
    }

    public static IncidenceId of(PeriodAttendance period, Incidence kind) {
        var planned = period.planned();
        return new IncidenceId(planned.assignmentId(), planned.workDate(), planned.times().start(), kind);
    }

    public static IncidenceId parse(String text) {
        String[] parts = text.split("~", -1);
        if (parts.length != 5)
            throw new IllegalArgumentException("Invalid incidence id");
        var id = new IncidenceId(UUID.fromString(parts[0]), LocalDate.parse(parts[1]),
                Instant.ofEpochSecond(Long.parseLong(parts[2]), Integer.parseInt(parts[3])), Incidence.valueOf(parts[4]));
        if (!id.toString().equals(text))
            throw new IllegalArgumentException("Invalid incidence id");
        return id;
    }

    @Override
    public String toString() {
        return assignment + "~" + date + "~" + periodStart.getEpochSecond() + "~" + periodStart.getNano() + "~" + kind;
    }
}
