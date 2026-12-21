package software.ulpgc.attendance.decision.application.domain.model;

import software.ulpgc.attendance.decision.application.domain.model.PunchDecision.EntryAccepted;
import software.ulpgc.attendance.decision.application.domain.model.PunchDecision.ExitAccepted;
import software.ulpgc.attendance.schedule.application.domain.model.ScheduleAssignment;

import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public record DailyAttendance(ScheduleAssignment assignment, LocalDate workDate, Optional<UUID> exceptionId,
                              List<PeriodAttendance> periods) {
    public DailyAttendance {
        Objects.requireNonNull(assignment, "Schedule assignment is required");
        Objects.requireNonNull(exceptionId, "Exception reference is required");
        if (!assignment.period().contains(workDate))
            throw new IllegalArgumentException("Work date must be within the assignment");
        periods = List.copyOf(periods);
    }

    public Duration expected() {
        return periods.stream().map(period -> period.planned().times().duration())
                .reduce(Duration.ZERO, Duration::plus);
    }

    public Duration worked() {
        return periods.stream().map(PeriodAttendance::worked).reduce(Duration.ZERO, Duration::plus);
    }

    public Duration deviation() {
        return worked().minus(expected());
    }

    public long deviationMinutes() {
        Duration deviation = deviation();
        return deviation.isNegative() ? -deviation.negated().toMinutes() : deviation.toMinutes();
    }

    public boolean provisional() {
        return periods.stream().anyMatch(period -> period.status() != Status.CLOSED && period.status() != Status.ABSENT);
    }

    public record PeriodAttendance(AssignedPeriod planned, Optional<EntryAccepted> entry,
                                   Optional<ExitAccepted> exit, Status status) {
        public PeriodAttendance {
            Objects.requireNonNull(planned, "Planned period is required");
            boolean expectsEntry = switch (status) {
                case OPEN, PENDING_EXIT, CLOSED, MISSING_EXIT -> true;
                case UPCOMING, AWAITING_ENTRY, ABSENT -> false;
            };
            if (entry.isPresent() != expectsEntry || exit.isPresent() != (status == Status.CLOSED))
                throw new IllegalArgumentException("Punches must match the period status");
        }

        public Duration worked() {
            return exit.map(punch -> Duration.between(entry.orElseThrow().punch().event().ts(), punch.punch().event().ts()))
                    .orElse(Duration.ZERO);
        }

        public Duration lateBy() {
            return entry.map(punch -> Duration.between(planned.times().start(), punch.punch().event().ts()))
                    .orElse(Duration.ZERO);
        }

        public Duration leftEarlyBy() {
            return exit.filter(ExitAccepted::earlyDeparture)
                    .map(punch -> Duration.between(punch.punch().event().ts(), planned.times().end()))
                    .orElse(Duration.ZERO);
        }

        public List<Incidence> incidences() {
            var result = new ArrayList<Incidence>(2);
            if (entry.filter(EntryAccepted::lateArrival).isPresent())
                result.add(Incidence.LATE_ARRIVAL);
            if (exit.filter(ExitAccepted::earlyDeparture).isPresent())
                result.add(Incidence.EARLY_DEPARTURE);
            if (status == Status.ABSENT)
                result.add(Incidence.ABSENCE);
            if (status == Status.MISSING_EXIT)
                result.add(Incidence.MISSING_EXIT);
            return List.copyOf(result);
        }
    }

    public enum Incidence {
        LATE_ARRIVAL, EARLY_DEPARTURE, ABSENCE, MISSING_EXIT
    }

    public enum Status {
        UPCOMING, AWAITING_ENTRY, OPEN, PENDING_EXIT, CLOSED, ABSENT, MISSING_EXIT
    }
}
