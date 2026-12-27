package software.ulpgc.attendance.schedule.infrastructure;

import software.ulpgc.attendance.schedule.application.domain.model.WorkSchedule;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;

import static java.time.DayOfWeek.*;
import static software.ulpgc.attendance.schedule.application.domain.model.WorkPeriod.endingNextDay;
import static software.ulpgc.attendance.schedule.application.domain.model.WorkPeriod.sameDay;

public final class HotelSchedules {
    public static final ZoneId ZONE = ZoneId.of("Atlantic/Canary");
    private static final Set<DayOfWeek> EVERY_DAY = Set.of(DayOfWeek.values());

    private HotelSchedules() {}

    public static List<WorkSchedule> definitions() {
        return List.of(administration(), restaurant(), reception());
    }

    public static WorkSchedule administration() {
        return new WorkSchedule("Hotel administration", ZONE, Set.of(MONDAY, TUESDAY, WEDNESDAY, THURSDAY, FRIDAY),
                List.of(sameDay(LocalTime.of(8, 0), LocalTime.of(16, 0))));
    }

    public static WorkSchedule restaurant() {
        return new WorkSchedule("Restaurant", ZONE, EVERY_DAY,
                List.of(sameDay(LocalTime.of(10, 0), LocalTime.of(14, 0)),
                        sameDay(LocalTime.of(18, 0), LocalTime.of(22, 0))));
    }

    public static WorkSchedule reception() {
        return new WorkSchedule("Reception", ZONE, EVERY_DAY,
                List.of(endingNextDay(LocalTime.of(22, 0), LocalTime.of(6, 0))));
    }
}
