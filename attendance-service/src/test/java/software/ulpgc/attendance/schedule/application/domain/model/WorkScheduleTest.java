package software.ulpgc.attendance.schedule.application.domain.model;

import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static java.time.DayOfWeek.*;
import static org.junit.jupiter.api.Assertions.*;
import static software.ulpgc.attendance.schedule.application.domain.model.WorkPeriod.endingNextDay;
import static software.ulpgc.attendance.schedule.application.domain.model.WorkPeriod.sameDay;

class WorkScheduleTest {
    private static final ZoneId CANARY = ZoneId.of("Atlantic/Canary");
    private static final LocalDate MONDAY_DATE = LocalDate.of(2026, 12, 14);

    @Test
    void continuousScheduleRunsOnItsWorkingDays() {
        var schedule = new WorkSchedule("Hotel administration", CANARY, Set.of(MONDAY, TUESDAY),
                List.of(daytime(8, 16)));

        assertEquals(WorkSchedule.Kind.CONTINUOUS, schedule.kind());
        assertEquals(Duration.ofHours(8), schedule.expectedDurationOn(MONDAY_DATE));
        assertEquals(Duration.ZERO, schedule.expectedDurationOn(MONDAY_DATE.plusDays(2)));
    }

    @Test
    void splitScheduleSortsPeriodsAndExcludesTheGap() {
        var schedule = new WorkSchedule("Restaurant", CANARY, Set.of(MONDAY),
                List.of(daytime(18, 22), daytime(10, 14)));
        var periods = schedule.periodsOn(MONDAY_DATE);

        assertEquals(WorkSchedule.Kind.SPLIT, schedule.kind());
        assertEquals(2, periods.size());
        assertEquals(Instant.parse("2026-12-14T10:00:00Z"), periods.getFirst().start());
        assertEquals(Duration.ofHours(4), Duration.between(periods.getFirst().end(), periods.getLast().start()));
        assertEquals(Duration.ofHours(8), schedule.expectedDurationOn(MONDAY_DATE));
    }

    @Test
    void overnightScheduleBelongsToTheDateOnWhichItStarts() {
        var schedule = new WorkSchedule("Reception", CANARY, Set.of(MONDAY),
                List.of(endingNextDay(LocalTime.of(22, 0), LocalTime.of(6, 0))));

        assertEquals(WorkSchedule.Kind.OVERNIGHT, schedule.kind());
        assertEquals(List.of(new ScheduledPeriod(Instant.parse("2026-12-14T22:00:00Z"),
                Instant.parse("2026-12-15T06:00:00Z"))), schedule.periodsOn(MONDAY_DATE));
        assertTrue(schedule.periodsOn(MONDAY_DATE.plusDays(1)).isEmpty());
    }

    @Test
    void rejectsOverlappingPeriodsOnTheSameDate() {
        assertThrows(IllegalArgumentException.class, () -> new WorkSchedule("Restaurant", CANARY, Set.of(MONDAY),
                List.of(daytime(10, 15), daytime(14, 17))));
    }

    @Test
    void rejectsOverlapWithTheNextWorkDateAcrossTheWeeklyBoundary() {
        var periods = List.of(daytime(5, 9), endingNextDay(LocalTime.of(22, 0), LocalTime.of(6, 0)));
        assertThrows(IllegalArgumentException.class,
                () -> new WorkSchedule("Reception", CANARY, Set.of(SUNDAY, MONDAY), periods));
        assertDoesNotThrow(() -> new WorkSchedule("Reception", CANARY, Set.of(SUNDAY, TUESDAY), periods));
    }

    @Test
    void retainsCopiesOfWorkingDaysAndPeriods() {
        var days = EnumSet.of(MONDAY);
        var periods = new ArrayList<>(List.of(daytime(8, 16)));
        var schedule = new WorkSchedule("Hotel administration", CANARY, days, periods);
        days.add(TUESDAY);
        periods.clear();

        assertEquals(Set.of(DayOfWeek.MONDAY), schedule.workingDays());
        assertEquals(List.of(daytime(8, 16)), schedule.periods());
        assertThrows(UnsupportedOperationException.class, () -> schedule.periods().clear());
    }

    private static WorkPeriod daytime(int startHour, int endHour) {
        return sameDay(LocalTime.of(startHour, 0), LocalTime.of(endHour, 0));
    }
}
