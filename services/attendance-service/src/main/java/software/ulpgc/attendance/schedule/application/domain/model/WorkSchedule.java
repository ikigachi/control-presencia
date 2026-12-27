package software.ulpgc.attendance.schedule.application.domain.model;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public record WorkSchedule(String name, ZoneId zone, Set<DayOfWeek> workingDays, List<WorkPeriod> periods) {
    public WorkSchedule {
        if (name == null || name.isBlank())
            throw new IllegalArgumentException("Schedule name is required");
        Objects.requireNonNull(zone, "Schedule time zone is required");
        workingDays = Set.copyOf(workingDays);
        if (workingDays.isEmpty())
            throw new IllegalArgumentException("Select at least one working day");
        periods = orderedPeriods(periods);
        if (periods.isEmpty())
            throw new IllegalArgumentException("A schedule requires at least one working period");
        validateOvernightOverlap(workingDays, periods);
    }

    public Kind kind() {
        if (periods.getLast().endsNextDay())
            return Kind.OVERNIGHT;
        return periods.size() == 1 ? Kind.CONTINUOUS : Kind.SPLIT;
    }

    public List<ScheduledPeriod> periodsOn(LocalDate workDate) {
        if (!workingDays.contains(workDate.getDayOfWeek()))
            return List.of();
        return periods.stream().map(period -> period.on(workDate, zone)).toList();
    }

    public Duration expectedDurationOn(LocalDate workDate) {
        return periodsOn(workDate).stream().map(ScheduledPeriod::duration).reduce(Duration.ZERO, Duration::plus);
    }

    static List<WorkPeriod> orderedPeriods(List<WorkPeriod> periods) {
        var sorted = List.copyOf(periods).stream().sorted(Comparator.comparing(WorkPeriod::start)).toList();
        for (int i = 1; i < sorted.size(); i++) {
            WorkPeriod previous = sorted.get(i - 1);
            if (previous.endsNextDay() || previous.end().isAfter(sorted.get(i).start()))
                throw new IllegalArgumentException("Working periods must not overlap");
        }
        return sorted;
    }

    private static void validateOvernightOverlap(Set<DayOfWeek> workingDays, List<WorkPeriod> periods) {
        WorkPeriod last = periods.getLast();
        if (last.endsNextDay() && last.end().isAfter(periods.getFirst().start())
                && workingDays.stream().anyMatch(day -> workingDays.contains(day.plus(1))))
            throw new IllegalArgumentException("The overnight period overlaps the next working day");
    }

    public enum Kind {
        CONTINUOUS, SPLIT, OVERNIGHT
    }
}
