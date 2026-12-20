package software.ulpgc.attendance.schedule.infrastructure;

import software.ulpgc.attendance.schedule.application.domain.model.WorkSchedule;

import java.time.DayOfWeek;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;

import static java.time.DayOfWeek.*;
import static software.ulpgc.attendance.schedule.application.domain.model.WorkPeriod.endingNextDay;
import static software.ulpgc.attendance.schedule.application.domain.model.WorkPeriod.sameDay;

public final class Main {
    public static void main(String[] args) {
        if (args.length != 1) {
            System.err.println("Usage: attendance-service <work-date YYYY-MM-DD>");
            System.exit(1);
            return;
        }
        try {
            LocalDate workDate = LocalDate.parse(args[0]);
            ZoneId zone = ZoneId.of("Atlantic/Canary");
            System.out.printf("Hotel schedules for %s (%s)%n", workDate, zone);
            for (WorkSchedule schedule : hotelSchedules(zone)) {
                System.out.printf("%s (%s)%n", schedule.name(), schedule.kind());
                var periods = schedule.periodsOn(workDate);
                if (periods.isEmpty())
                    System.out.println("  Off duty");
                for (var period : periods)
                    System.out.printf("  %s to %s (%d minutes)%n", period.start(), period.end(), period.duration().toMinutes());
            }
        } catch (DateTimeException | IllegalArgumentException e) {
            System.err.println("Could not display the schedule: " + e.getMessage());
            System.exit(1);
        }
    }

    private static List<WorkSchedule> hotelSchedules(ZoneId zone) {
        Set<DayOfWeek> everyDay = Set.of(DayOfWeek.values());
        return List.of(
                new WorkSchedule("Hotel administration", zone, Set.of(MONDAY, TUESDAY, WEDNESDAY, THURSDAY, FRIDAY),
                        List.of(sameDay(LocalTime.of(8, 0), LocalTime.of(16, 0)))),
                new WorkSchedule("Restaurant", zone, everyDay,
                        List.of(sameDay(LocalTime.of(10, 0), LocalTime.of(14, 0)),
                                sameDay(LocalTime.of(18, 0), LocalTime.of(22, 0)))),
                new WorkSchedule("Reception", zone, everyDay,
                        List.of(endingNextDay(LocalTime.of(22, 0), LocalTime.of(6, 0)))));
    }
}
