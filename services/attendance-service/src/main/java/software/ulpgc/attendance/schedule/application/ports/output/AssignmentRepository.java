package software.ulpgc.attendance.schedule.application.ports.output;

import software.ulpgc.attendance.schedule.application.domain.model.AssignmentPeriod;
import software.ulpgc.attendance.schedule.application.domain.model.ScheduleAssignment;
import software.ulpgc.attendance.schedule.application.domain.model.ScheduleException;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AssignmentRepository {
    void add(ScheduleAssignment assignment) throws IOException;

    List<ScheduleAssignment> list(String employee, AssignmentPeriod period) throws IOException;

    Optional<ScheduleAssignment> find(UUID id) throws IOException;

    List<ScheduleException> exceptions(UUID assignmentId) throws IOException;

    ScheduleException recordException(ScheduleAssignment assignment, ScheduleException.Change change,
                                      String actor, Instant now) throws IOException;

    final class AssignmentConflictException extends RuntimeException {
        public AssignmentConflictException() {
            super("This employee already has an overlapping assignment or shift");
        }
    }
}
