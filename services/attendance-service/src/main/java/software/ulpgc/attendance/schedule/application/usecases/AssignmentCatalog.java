package software.ulpgc.attendance.schedule.application.usecases;

import software.ulpgc.attendance.application.ports.output.RegistrationLookup;
import software.ulpgc.attendance.schedule.application.domain.model.AssignmentCalendar;
import software.ulpgc.attendance.schedule.application.domain.model.AssignmentPeriod;
import software.ulpgc.attendance.schedule.application.domain.model.ScheduleAssignment;
import software.ulpgc.attendance.schedule.application.domain.model.ScheduleException;
import software.ulpgc.attendance.schedule.application.ports.output.AssignmentRepository;

import java.io.IOException;
import java.time.Clock;
import java.util.List;
import java.util.UUID;

public final class AssignmentCatalog {
    private final AssignmentRepository assignments;
    private final ScheduleCatalog schedules;
    private final RegistrationLookup employees;
    private final RegistrationLookup buildings;
    private final Clock clock;

    public AssignmentCatalog(AssignmentRepository assignments, ScheduleCatalog schedules,
                             RegistrationLookup employees, RegistrationLookup buildings, Clock clock) {
        this.assignments = assignments;
        this.schedules = schedules;
        this.employees = employees;
        this.buildings = buildings;
        this.clock = clock;
    }

    public ScheduleAssignment assign(String employee, String building, UUID scheduleId, int version,
                                     AssignmentPeriod period) throws IOException {
        var assignment = new ScheduleAssignment(UUID.randomUUID(), employee, building,
                schedules.find(scheduleId, version), period, clock.instant());
        requireActive(employee, "Employee", employees);
        requireActive(building, "Building", buildings);
        assignments.add(assignment);
        return assignment;
    }

    public List<ScheduleAssignment> list(String employee, AssignmentPeriod period) throws IOException {
        ScheduleAssignment.requireDirectoryId(employee, "Employee");
        return assignments.list(employee, period);
    }

    public ScheduleAssignment find(UUID id) throws IOException {
        return assignments.find(id).orElseThrow(AssignmentNotFoundException::new);
    }

    public AssignmentCalendar calendar(UUID id) throws IOException {
        return new AssignmentCalendar(find(id), assignments.exceptions(id));
    }

    public ScheduleException recordException(UUID assignmentId, ScheduleException.Change change, String actor)
            throws IOException {
        return assignments.recordException(find(assignmentId), change, actor, clock.instant());
    }

    private static void requireActive(String id, String label, RegistrationLookup lookup) {
        try {
            switch (lookup.findStatus(id)) {
                case ACTIVE -> { }
                case INACTIVE -> throw new InactiveRegistrationException(label + " is inactive");
                case NOT_FOUND -> throw new UnknownRegistrationException(label + " not found");
            }
        } catch (IOException e) {
            throw new DirectoryUnavailableException(label + " directory is unavailable", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DirectoryUnavailableException(label + " lookup was interrupted", e);
        }
    }

    public static final class AssignmentNotFoundException extends RuntimeException {
        private AssignmentNotFoundException() {
            super("Assignment not found");
        }
    }

    public static final class InactiveRegistrationException extends RuntimeException {
        private InactiveRegistrationException(String message) {
            super(message);
        }
    }

    public static final class UnknownRegistrationException extends RuntimeException {
        private UnknownRegistrationException(String message) {
            super(message);
        }
    }

    public static final class DirectoryUnavailableException extends RuntimeException {
        private DirectoryUnavailableException(String message, Exception cause) {
            super(message, cause);
        }
    }
}
