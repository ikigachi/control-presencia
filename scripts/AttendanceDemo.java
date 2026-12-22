import com.google.gson.GsonBuilder;
import software.ulpgc.attendance.application.domain.model.Building;
import software.ulpgc.attendance.application.domain.model.CapturedPunch;
import software.ulpgc.attendance.application.domain.model.Employee;
import software.ulpgc.attendance.application.domain.model.TrackingEvent;
import software.ulpgc.attendance.application.domain.model.TrackingType;
import software.ulpgc.attendance.archive.infrastructure.adapters.output.JsonlPunchStore;
import software.ulpgc.attendance.building.application.domain.model.BuildingRegistration;
import software.ulpgc.attendance.building.infrastructure.adapters.output.JsonBuildingRepository;
import software.ulpgc.attendance.employee.application.domain.model.EmployeeRegistration;
import software.ulpgc.attendance.employee.infrastructure.adapters.output.JsonEmployeeRepository;
import software.ulpgc.attendance.schedule.application.domain.model.AssignmentPeriod;
import software.ulpgc.attendance.schedule.application.domain.model.ScheduleAssignment;
import software.ulpgc.attendance.schedule.application.domain.model.ScheduleVersion;
import software.ulpgc.attendance.schedule.application.domain.model.WorkSchedule;
import software.ulpgc.attendance.schedule.infrastructure.HotelSchedules;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.ScheduleDatabase;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.SqliteAssignmentRepository;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.SqliteScheduleRepository;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static software.ulpgc.attendance.application.domain.model.TrackingType.ENTRY;
import static software.ulpgc.attendance.application.domain.model.TrackingType.EXIT;
import static software.ulpgc.attendance.schedule.infrastructure.HotelSchedules.ZONE;

public final class AttendanceDemo {
    private static final Building HOTEL = new Building("hotel-001", "Hotel Mar del Sol");
    private static final String DEVICE = "lobby-01";
    private static final Employee ADMINISTRATION = new Employee("employee-001", "Avery Hall");
    private static final Employee RESTAURANT = new Employee("employee-002", "Jamie Brooks");
    private static final Employee RECEPTION = new Employee("employee-003", "Robin Wells");
    private static final LocalDate HISTORICAL_DATE = LocalDate.of(2026, 12, 14);

    public static void main(String[] args) {
        if (args.length != 2 || !(args[0].equals("live") || args[0].equals("historical"))) {
            System.err.println("Usage: AttendanceDemo <live|historical> <new directory>");
            System.exit(1);
            return;
        }
        try {
            Path destination = Path.of(args[1]).toAbsolutePath().normalize();
            boolean historical = args[0].equals("historical");
            LocalDate date = historical ? HISTORICAL_DATE : LocalDate.now(ZONE);
            prepare(destination, date, historical);
            System.out.printf("Created %s hotel data for %s (%s) in %s%n", args[0], date, ZONE, destination);
        } catch (IOException | IllegalArgumentException e) {
            System.err.println("Could not prepare hotel data: " + e.getMessage());
            System.exit(1);
        }
    }

    private static void prepare(Path destination, LocalDate date, boolean historical) throws IOException {
        if (Files.exists(destination, NOFOLLOW_LINKS))
            throw new IOException("Choose a new directory. Existing data was preserved.");
        Path parent = Files.createDirectories(destination.getParent()).toRealPath();
        Path staging = Files.createTempDirectory(parent, ".attendance-demo-");
        try {
            var dates = historical ? new AssignmentPeriod(date, date) : new AssignmentPeriod(date.minusDays(1), date.plusDays(7));
            seedHotel(staging, dates);
            Path lake = Files.createDirectory(staging.resolve("datalake"));
            if (historical)
                archivePunches(lake, date);
            else
                writeLiveConfiguration(staging, destination.resolve("datalake"));
            Files.move(staging, parent.resolve(destination.getFileName()));
        } catch (IOException | RuntimeException e) {
            try (var paths = Files.walk(staging)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList())
                    Files.delete(path);
            } catch (IOException cleanupFailure) {
                e.addSuppressed(cleanupFailure);
            }
            throw e;
        }
    }

    private static void seedHotel(Path directory, AssignmentPeriod dates) throws IOException {
        Instant registeredAt = dates.from().minusDays(1).atStartOfDay(ZONE).toInstant();
        var buildings = new JsonBuildingRepository(directory.resolve("buildings.json"));
        buildings.save(new BuildingRegistration(HOTEL, registeredAt, null));
        var employees = new JsonEmployeeRepository(directory.resolve("employees.json"));
        var database = ScheduleDatabase.open(directory.resolve("schedules.sqlite"));
        var schedules = new SqliteScheduleRepository(database);
        var assignments = new SqliteAssignmentRepository(database);
        var jobs = List.of(new EmployeeSchedule(ADMINISTRATION, HotelSchedules.administration()),
                new EmployeeSchedule(RESTAURANT, HotelSchedules.restaurant()),
                new EmployeeSchedule(RECEPTION, HotelSchedules.reception()));
        for (var job : jobs) {
            var employee = job.employee();
            employees.save(new EmployeeRegistration(employee, registeredAt, null));
            var schedule = new ScheduleVersion(fixtureId("schedule", employee.id()), 1, job.schedule(), registeredAt);
            schedules.append(schedule);
            assignments.add(new ScheduleAssignment(fixtureId("assignment", employee.id()), employee.id(),
                    HOTEL.id(), schedule, dates, registeredAt));
        }
    }

    private static void archivePunches(Path lake, LocalDate date) throws IOException {
        var store = JsonlPunchStore.open(lake);
        store.save(punch(ADMINISTRATION, date, "08:15", ENTRY));
        store.save(punch(RESTAURANT, date, "10:00", ENTRY));
        store.save(punch(RESTAURANT, date, "14:00", EXIT));
        store.save(punch(ADMINISTRATION, date, "16:00", EXIT));
        store.save(punch(RESTAURANT, date, "18:00", ENTRY));
        store.save(punch(RESTAURANT, date, "21:45", EXIT));
        store.save(punch(RECEPTION, date, "22:00", ENTRY));
        store.save(punch(RECEPTION, date.plusDays(1), "06:00", EXIT));
    }

    private static CapturedPunch punch(Employee employee, LocalDate date, String time, TrackingType type) {
        Instant timestamp = date.atTime(LocalTime.parse(time)).atZone(ZONE).toInstant();
        var event = new TrackingEvent(timestamp, employee.id(), HOTEL.id(), type);
        return new CapturedPunch(fixtureId("punch", employee.id() + "/" + timestamp), DEVICE, event);
    }

    private static UUID fixtureId(String kind, String identity) {
        return UUID.nameUUIDFromBytes(("attendance-demo/" + kind + "/" + identity).getBytes(UTF_8));
    }

    private static void writeLiveConfiguration(Path directory, Path lake) throws IOException {
        String queue = "attendance.demo." + UUID.randomUUID();
        String brokerUrl = "tcp://127.0.0.1:61616";
        var json = new GsonBuilder().setPrettyPrinting().create();
        Files.writeString(directory.resolve("tracking.json"), json.toJson(Map.of(
                "building", HOTEL.id(),
                "source", DEVICE,
                "employeeServiceUrl", "http://127.0.0.1:8081",
                "buildingServiceUrl", "http://127.0.0.1:8083",
                "broker", Map.of("url", brokerUrl, "queue", queue))));
        Files.writeString(directory.resolve("storer.json"), json.toJson(Map.of(
                "brokerUrl", brokerUrl, "queue", queue, "dataLakeRoot", lake.toString())));
    }

    private record EmployeeSchedule(Employee employee, WorkSchedule schedule) {}
}
