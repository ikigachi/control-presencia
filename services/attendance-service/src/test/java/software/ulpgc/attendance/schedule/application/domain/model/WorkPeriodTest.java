package software.ulpgc.attendance.schedule.application.domain.model;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkPeriodTest {
    private static final ZoneId CANARY = ZoneId.of("Atlantic/Canary");

    @ParameterizedTest
    @CsvSource({"08:00,08:00,0", "16:00,08:00,0", "08:00,09:00,1", "08:00,09:00,-1", "08:00,09:00,2"})
    void rejectsInvalidLocalPeriods(String start, String end, int offset) {
        assertThrows(IllegalArgumentException.class,
                () -> new WorkPeriod(LocalTime.parse(start), LocalTime.parse(end), offset));
    }

    @ParameterizedTest
    @CsvSource({"2026-03-28,7", "2026-10-24,9"})
    void countsElapsedHoursAcrossClockChanges(String date, int hours) {
        var overnight = WorkPeriod.endingNextDay(LocalTime.of(22, 0), LocalTime.of(6, 0));
        assertEquals(Duration.ofHours(hours), overnight.on(LocalDate.parse(date), CANARY).duration());
    }

    @ParameterizedTest
    @CsvSource({"2026-03-29,does not exist", "2026-10-25,is ambiguous"})
    void rejectsUnresolvedLocalBoundaries(String date, String reason) {
        var period = WorkPeriod.sameDay(LocalTime.of(1, 30), LocalTime.of(4, 0));
        var error = assertThrows(IllegalArgumentException.class, () -> period.on(LocalDate.parse(date), CANARY));
        assertTrue(error.getMessage().contains(reason));
    }
}
