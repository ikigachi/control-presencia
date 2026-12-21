package software.ulpgc.attendance.schedule.infrastructure;

import software.ulpgc.attendance.application.ports.output.RegistrationLookup;
import software.ulpgc.attendance.archive.infrastructure.adapters.output.JsonlPunchReader;
import software.ulpgc.attendance.decision.application.usecases.EvaluatePunch;
import software.ulpgc.attendance.decision.application.usecases.ImportArchivedPunches;
import software.ulpgc.attendance.decision.application.usecases.ReadAttendanceStatus;
import software.ulpgc.attendance.decision.application.usecases.SummarizeWorkday;
import software.ulpgc.attendance.decision.application.usecases.JustifyIncidence;
import software.ulpgc.attendance.decision.infrastructure.adapters.input.AttendanceQueryApi;
import software.ulpgc.attendance.decision.infrastructure.adapters.input.IncidenceJustificationApi;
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
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.SqliteAttendanceStatusReader;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.SqliteJustifications;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.SqlitePunchDecisions;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.SqliteScheduleRepository;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.SqliteWorkdayReader;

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
        if ((args.length == 3 || args.length == 4) && "serve".equals(args[0])) {
            serve(args[1], args[2], args.length == 4 ? args[3] : null);
            return;
        }
        if (args.length == 3 && "import".equals(args[0])) {
            importOnce(args[1], args[2]);
            return;
        }
        if (args.length == 3 && "summary".equals(args[0])) {
            summarize(args[1], args[2]);
            return;
        }
        if (args.length != 1) {
            System.err.println("""
                    Usage: attendance-service <work-date YYYY-MM-DD>
                           attendance-service serve <port> <database> [data-lake-path]
                           attendance-service import <database> <data-lake-path>
                           attendance-service summary <database> <work-date YYYY-MM-DD>""");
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

    private static void serve(String portArgument, String database, String archive) {
        try {
            int port = Integer.parseInt(portArgument);
            if (port < 1 || port > 65535)
                throw new IllegalArgumentException("Port must be between 1 and 65535");
            String token = System.getenv("ATTENDANCE_ADMIN_TOKEN");
            Path databasePath = Path.of(database);
            var storage = ScheduleDatabase.open(databasePath);
            Clock clock = Clock.systemUTC();
            var schedules = new ScheduleCatalog(new SqliteScheduleRepository(storage), clock);
            var api = new ScheduleApi(schedules, token);
            var worker = archive == null ? null : new PunchImportWorker(importer(storage, archive, clock));
            var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
            try {
                var employees = directory(http, Directory.EMPLOYEES, "ATTENDANCE_EMPLOYEE_SERVICE_URL",
                        "http://127.0.0.1:8081", "ATTENDANCE_EMPLOYEE_API_TOKEN");
                var buildings = directory(http, Directory.BUILDINGS, "ATTENDANCE_BUILDING_SERVICE_URL",
                        "http://127.0.0.1:8083", "ATTENDANCE_BUILDING_API_TOKEN");
                var assignmentRepository = new SqliteAssignmentRepository(storage);
                var assignments = new AssignmentCatalog(assignmentRepository, schedules, employees, buildings, clock);
                api.createServer(config -> {
                    new AssignmentApi(assignments).registerRoutes(config);
                    new ScheduleExceptionApi(assignments).registerRoutes(config);
                    var summaries = new SummarizeWorkday(new SqliteWorkdayReader(databasePath), clock);
                    var status = new ReadAttendanceStatus(new SqliteAttendanceStatusReader(databasePath), employees, clock);
                    new AttendanceQueryApi(summaries, status).registerRoutes(config);
                    var justifications = new JustifyIncidence(assignmentRepository, summaries, new SqliteJustifications(storage), clock);
                    new IncidenceJustificationApi(justifications).registerRoutes(config);
                    if (worker != null) {
                        config.events.serverStarted(worker::start);
                        config.events.serverStopping(worker::close);
                    }
                    config.events.serverStopped(http::close);
                }).start(System.getenv().getOrDefault("ATTENDANCE_BIND_HOST", "127.0.0.1"), port);
            } catch (RuntimeException e) {
                if (worker != null)
                    worker.close();
                http.close();
                throw e;
            }
        } catch (IOException | IllegalArgumentException e) {
            System.err.println("Could not start attendance service: " + e.getMessage());
            System.exit(1);
        }
    }

    private static void importOnce(String database, String archive) {
        try {
            var storage = ScheduleDatabase.open(Path.of(database));
            int imported = importer(storage, archive, Clock.systemUTC()).importAvailable();
            System.out.println("Recorded punch decisions: " + imported);
        } catch (IOException | DateTimeException | IllegalArgumentException e) {
            System.err.println("Could not import punches: " + e.getMessage());
            System.exit(1);
        }
    }

    private static void summarize(String database, String workDate) {
        try {
            var date = LocalDate.parse(workDate);
            var summary = new SummarizeWorkday(new SqliteWorkdayReader(Path.of(database)), Clock.systemUTC());
            DailySummaryReport.print(System.out, date, summary.summarize(date));
        } catch (IOException | DateTimeException | IllegalArgumentException e) {
            System.err.println("Could not summarize attendance: " + e.getMessage());
            System.exit(1);
        }
    }

    private static ImportArchivedPunches importer(ScheduleDatabase database, String path, Clock clock) {
        var archive = new JsonlPunchReader(Path.of(path));
        return new ImportArchivedPunches(archive::readContiguousPrefix, new SqlitePunchDecisions(database, clock),
                new EvaluatePunch());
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
