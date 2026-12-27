package software.ulpgc.attendance.schedule.application.domain.model;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

public record AssignmentCalendar(ScheduleAssignment assignment, List<ScheduleException> exceptions) {
    private static final int OVERLAP_WINDOW_DAYS = 3;

    public AssignmentCalendar {
        exceptions = List.copyOf(exceptions);
        for (ScheduleException exception : exceptions)
            if (!assignment.id().equals(exception.assignmentId()) || !assignment.period().contains(exception.change().date()))
                throw new IllegalArgumentException("Exception must belong to this assignment and its dates");
    }

    public Optional<ScheduleException> exceptionOn(LocalDate date) {
        return exceptions.stream().filter(exception -> exception.change().date().equals(date))
                .max(Comparator.comparingInt(ScheduleException::revision));
    }

    public List<ScheduledPeriod> periodsStartingOn(LocalDate date) {
        return exceptionOn(date).map(exception -> exception.change().resolve(zone()))
                .orElseGet(() -> assignment.periodsStartingOn(date));
    }

    public void validateChange(ScheduleException.Change change, Instant now) {
        LocalDate date = change.date();
        if (!assignment.period().contains(date))
            throw new IllegalArgumentException("Exception date must be within the assignment");
        LocalDate today = LocalDate.ofInstant(now, zone());
        if (date.isBefore(today) || (date.equals(today) && hasStarted(periodsStartingOn(date), now))
                || hasStarted(change.resolve(zone()), now))
            throw new WorkdayAlreadyStartedException();
    }

    public boolean conflictsWith(ScheduleException.Change change, AssignmentCalendar other) {
        var replacement = change.resolve(zone());
        if (replacement.isEmpty() || !assignment.employee().equals(other.assignment.employee()))
            return false;
        for (int offset = -OVERLAP_WINDOW_DAYS; offset <= OVERLAP_WINDOW_DAYS; offset++) {
            if (offset == 0 && assignment.id().equals(other.assignment.id()))
                continue;
            if (overlaps(replacement, other.periodsStartingOn(change.date().plusDays(offset))))
                return true;
        }
        return false;
    }

    public boolean conflictsWith(AssignmentCalendar other) {
        if (!assignment.employee().equals(other.assignment.employee()))
            return false;
        var period = assignment.period();
        var otherPeriod = other.assignment.period();
        if (period.overlaps(otherPeriod))
            return true;
        AssignmentCalendar earlier = period.to().isBefore(otherPeriod.from()) ? this : other;
        AssignmentCalendar later = earlier == this ? other : this;
        LocalDate end = earlier.assignment.period().to();
        LocalDate start = later.assignment.period().from();
        if (ChronoUnit.DAYS.between(end, start) > OVERLAP_WINDOW_DAYS)
            return false;
        return overlaps(earlier.boundaryPeriods(end, -1), later.boundaryPeriods(start, 1));
    }

    private List<ScheduledPeriod> boundaryPeriods(LocalDate boundary, int direction) {
        var periods = new ArrayList<ScheduledPeriod>();
        for (int day = 0; day < OVERLAP_WINDOW_DAYS; day++)
            periods.addAll(periodsStartingOn(boundary.plusDays((long) direction * day)));
        return periods;
    }

    private ZoneId zone() {
        return assignment.schedule().schedule().zone();
    }

    private static boolean overlaps(List<ScheduledPeriod> left, List<ScheduledPeriod> right) {
        for (ScheduledPeriod period : left)
            if (right.stream().anyMatch(period::overlaps))
                return true;
        return false;
    }

    private static boolean hasStarted(List<ScheduledPeriod> periods, Instant now) {
        return periods.stream().anyMatch(period -> !period.start().isAfter(now));
    }

    public static final class WorkdayAlreadyStartedException extends RuntimeException {
        private WorkdayAlreadyStartedException() {
            super("A schedule exception cannot change a workday or period that has already started");
        }
    }
}
