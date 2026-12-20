package software.ulpgc.attendance.decision.application.usecases;

import software.ulpgc.attendance.decision.application.domain.model.AssignedPeriod;
import software.ulpgc.attendance.schedule.application.domain.model.AssignmentCalendar;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.Stream;

final class EffectiveCalendar {
    private static final Duration EXIT_GRACE = Duration.ofHours(1);

    private final List<AssignmentCalendar> assignments;

    EffectiveCalendar(String employee, List<AssignmentCalendar> assignments) {
        this.assignments = assignments.stream()
                .filter(calendar -> calendar.assignment().employee().equals(employee))
                .toList();
    }

    boolean isEmpty() {
        return assignments.isEmpty();
    }

    List<AssignmentCalendar> assignmentsOn(Instant instant) {
        return assignments.stream().filter(calendar -> calendar.assignment().period().contains(localDate(instant, calendar)))
                .toList();
    }

    List<AssignedPeriod> periodsContaining(Instant instant) {
        return assignments.stream().flatMap(calendar -> {
            LocalDate date = localDate(instant, calendar);
            return Stream.concat(periodsOn(calendar, date.minusDays(1)), periodsOn(calendar, date));
        }).filter(period -> period.contains(instant)).toList();
    }

    boolean exitWindowExpired(AssignedPeriod period, Instant time) {
        return time.isAfter(period.times().end().plus(EXIT_GRACE))
                || startsAnotherPeriodBy(period.times().start(), time);
    }

    private boolean startsAnotherPeriodBy(Instant previousStart, Instant exitTime) {
        return assignments.stream()
                .flatMap(calendar -> periodsBetween(calendar, previousStart, exitTime))
                .map(period -> period.times().start())
                .anyMatch(start -> start.isAfter(previousStart) && !start.isAfter(exitTime));
    }

    private static Stream<AssignedPeriod> periodsBetween(AssignmentCalendar calendar, Instant start, Instant end) {
        LocalDate first = localDate(start, calendar);
        LocalDate last = localDate(end, calendar);
        if (last.isBefore(first))
            return last.datesUntil(first.plusDays(1)).flatMap(date -> periodsOn(calendar, date));
        return first.datesUntil(last.plusDays(1)).flatMap(date -> periodsOn(calendar, date));
    }

    private static Stream<AssignedPeriod> periodsOn(AssignmentCalendar calendar, LocalDate date) {
        return calendar.periodsStartingOn(date).stream()
                .map(period -> AssignedPeriod.of(calendar, date, period));
    }

    private static LocalDate localDate(Instant instant, AssignmentCalendar calendar) {
        return LocalDate.ofInstant(instant, calendar.assignment().schedule().schedule().zone());
    }
}
