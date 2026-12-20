package software.ulpgc.attendance.schedule.infrastructure;

import software.ulpgc.attendance.application.ports.output.RegistrationLookup;
import software.ulpgc.attendance.directory.infrastructure.HttpRegistrationLookup;
import software.ulpgc.attendance.directory.infrastructure.HttpRegistrationLookup.Directory;
import software.ulpgc.attendance.schedule.application.domain.model.WorkSchedule;
import software.ulpgc.attendance.schedule.application.usecases.AssignmentCatalog;
import software.ulpgc.attendance.schedule.application.usecases.ScheduleCatalog;
import software.ulpgc.attendance.schedule.infrastructure.adapters.input.AssignmentApi;
import software.ulpgc.attendance.schedule.infrastructure.adapters.input.ScheduleApi;
import software.ulpgc.attendance.schedule.infrastructure.adapters.input.ScheduleExceptionApi;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.ScheduleDatabase;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.SqliteAssignmentRepository;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.SqliteScheduleRepository;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Path;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.DateTimeException;
import java.time.Duration;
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
        if (args.length == 3 && "serve".equals(args[0])) {
            serve(args[1], args[2]);
            return;
        }
        if (args.length != 1) {
            System.err.println("Usage: attendance-service <work-date YYYY-MM-DD> or attendance-service serve <port> <database>");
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

    private static void serve(String portArgument, String database) {
        try {
            int port = Integer.parseInt(portArgument);
            if (port < 1 || port > 65535)
                throw new IllegalArgumentException("Port must be between 1 and 65535");
            String token = System.getenv("ATTENDANCE_ADMIN_TOKEN");
            var storage = ScheduleDatabase.open(Path.of(database));
            Clock clock = Clock.systemUTC();
            var schedules = new ScheduleCatalog(new SqliteScheduleRepository(storage), clock);
            var api = new ScheduleApi(schedules, token);
            var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
            try {
                var employees = directory(http, Directory.EMPLOYEES, "ATTENDANCE_EMPLOYEE_SERVICE_URL",
                        "http://127.0.0.1:8081", "ATTENDANCE_EMPLOYEE_API_TOKEN");
                var buildings = directory(http, Directory.BUILDINGS, "ATTENDANCE_BUILDING_SERVICE_URL",
                        "http://127.0.0.1:8083", "ATTENDANCE_BUILDING_API_TOKEN");
                var assignments = new AssignmentCatalog(new SqliteAssignmentRepository(storage),
                        schedules, employees, buildings, clock);
                api.createServer(config -> {
                    new AssignmentApi(assignments).registerRoutes(config);
                    new ScheduleExceptionApi(assignments).registerRoutes(config);
                    config.events.serverStopped(http::close);
                }).start("127.0.0.1", port);
            } catch (RuntimeException e) {
                http.close();
                throw e;
            }
        } catch (IOException | IllegalArgumentException e) {
            System.err.println("Could not start attendance service: " + e.getMessage());
            System.exit(1);
        }
    }

    private static RegistrationLookup directory(HttpClient http, Directory kind, String urlVariable,
                                                String defaultUrl, String tokenVariable) {
        String token = System.getenv(tokenVariable);
        if (token == null || token.isBlank())
            return id -> { throw new IOException("Set " + tokenVariable + " to enable assignments"); };
        URI url = URI.create(System.getenv().getOrDefault(urlVariable, defaultUrl));
        if (!("http".equalsIgnoreCase(url.getScheme()) || "https".equalsIgnoreCase(url.getScheme()))
                || url.getHost() == null || url.getPort() == 0 || url.getPort() > 65535
                || url.getRawUserInfo() != null || url.getRawQuery() != null || url.getRawFragment() != null)
            throw new IllegalArgumentException(urlVariable + " must be an HTTP or HTTPS base URL");
        return new HttpRegistrationLookup(http, kind, url, token, tokenVariable);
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
