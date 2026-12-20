package software.ulpgc.attendance.schedule.application.ports.output;

import software.ulpgc.attendance.schedule.application.domain.model.AssignmentPeriod;
import software.ulpgc.attendance.schedule.application.domain.model.ScheduleAssignment;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AssignmentRepository {
    void add(ScheduleAssignment assignment) throws IOException;

    List<ScheduleAssignment> list(String employee, AssignmentPeriod period) throws IOException;

    Optional<ScheduleAssignment> find(UUID id) throws IOException;

    final class AssignmentConflictException extends RuntimeException {
        public AssignmentConflictException() {
            super("This employee already has an overlapping assignment or shift");
        }
    }
}
