package software.ulpgc.attendance.schedule.application.domain.model;

import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static software.ulpgc.attendance.schedule.application.domain.model.WorkPeriod.endingNextDay;
import static software.ulpgc.attendance.schedule.application.domain.model.WorkPeriod.sameDay;

class ScheduleAssignmentTest {
    private static final LocalDate MONDAY = LocalDate.of(2026, 12, 14);
    private static final LocalDate TUESDAY = MONDAY.plusDays(1);
    private static final WorkPeriod NIGHT = endingNextDay(LocalTime.of(22, 0), LocalTime.of(6, 0));

    @Test
    void includesFirstAndLastDatesAndKeepsTheLastOvernightExit() {
        var assignment = assignment("employee-001", NIGHT, MONDAY, TUESDAY);
        assertTrue(assignment.periodsStartingOn(MONDAY.minusDays(1)).isEmpty());
        assertEquals(1, assignment.periodsStartingOn(MONDAY).size());
        assertEquals(Instant.parse("2026-12-16T06:00:00Z"),
                assignment.periodsStartingOn(TUESDAY).getFirst().end());
        assertTrue(assignment.periodsStartingOn(TUESDAY.plusDays(1)).isEmpty());
    }

    @Test
    void detectsAnOvernightCollisionBetweenDisjointDateRanges() {
        var night = assignment("employee-001", NIGHT, MONDAY, MONDAY);
        var early = assignment("employee-001", sameDay(LocalTime.of(5, 0), LocalTime.of(10, 0)), TUESDAY, TUESDAY);
        var touching = assignment("employee-001", sameDay(LocalTime.of(6, 0), LocalTime.of(10, 0)), TUESDAY, TUESDAY);

        var calendar = new AssignmentCalendar(night, List.of());
        var earlyCalendar = new AssignmentCalendar(early, List.of());
        assertTrue(calendar.conflictsWith(earlyCalendar));
        assertTrue(earlyCalendar.conflictsWith(calendar));
        assertFalse(calendar.conflictsWith(new AssignmentCalendar(touching, List.of())));
        assertFalse(calendar.conflictsWith(new AssignmentCalendar(assignment("employee-002", NIGHT, MONDAY, MONDAY), List.of())));
    }

    private static ScheduleAssignment assignment(String employee, WorkPeriod period, LocalDate from, LocalDate to) {
        var schedule = new WorkSchedule("Hotel schedule", ZoneId.of("Atlantic/Canary"),
                Set.of(DayOfWeek.values()), List.of(period));
        var version = new ScheduleVersion(UUID.randomUUID(), 1, schedule, Instant.EPOCH);
        return new ScheduleAssignment(UUID.randomUUID(), employee, "hotel-001", version,
                new AssignmentPeriod(from, to), Instant.EPOCH);
    }
}
