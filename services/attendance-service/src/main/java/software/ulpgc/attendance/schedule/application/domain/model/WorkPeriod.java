package software.ulpgc.attendance.schedule.application.domain.model;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Objects;

public record WorkPeriod(LocalTime start, LocalTime end, int endDayOffset) {
    public WorkPeriod {
        Objects.requireNonNull(start, "Start time is required");
        Objects.requireNonNull(end, "End time is required");
        if (endDayOffset < 0 || endDayOffset > 1)
            throw new IllegalArgumentException("The end must be on the start date or the following date");
        if (endDayOffset == 0 && !end.isAfter(start))
            throw new IllegalArgumentException("A same-day period must end after it starts");
        if (endDayOffset == 1 && end.isAfter(start))
            throw new IllegalArgumentException("A period cannot span more than one local day");
    }

    public static WorkPeriod sameDay(LocalTime start, LocalTime end) {
        return new WorkPeriod(start, end, 0);
    }

    public static WorkPeriod endingNextDay(LocalTime start, LocalTime end) {
        return new WorkPeriod(start, end, 1);
    }

    public boolean endsNextDay() {
        return endDayOffset == 1;
    }

    public ScheduledPeriod on(LocalDate date, ZoneId zone) {
        return new ScheduledPeriod(resolve(date.atTime(start), zone),
                resolve(date.plusDays(endDayOffset).atTime(end), zone));
    }

    private static Instant resolve(LocalDateTime local, ZoneId zone) {
        var offsets = zone.getRules().getValidOffsets(local);
        if (offsets.isEmpty())
            throw new IllegalArgumentException("Local time " + local + " does not exist in " + zone);
        if (offsets.size() != 1)
            throw new IllegalArgumentException("Local time " + local + " is ambiguous in " + zone);
        return local.toInstant(offsets.getFirst());
    }
}
