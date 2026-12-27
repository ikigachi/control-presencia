package software.ulpgc.attendance.decision.application.domain.model;

import software.ulpgc.attendance.schedule.application.domain.model.AssignmentCalendar;
import software.ulpgc.attendance.schedule.application.domain.model.ScheduleAssignment;
import software.ulpgc.attendance.schedule.application.domain.model.ScheduleException;
import software.ulpgc.attendance.schedule.application.domain.model.ScheduledPeriod;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public record AssignedPeriod(UUID assignmentId, UUID scheduleId, int scheduleVersion,
                             LocalDate workDate, String building, ScheduledPeriod times, Optional<UUID> exceptionId) {
    public AssignedPeriod {
        Objects.requireNonNull(assignmentId, "Assignment id is required");
        Objects.requireNonNull(scheduleId, "Schedule id is required");
        Objects.requireNonNull(workDate, "Work date is required");
        Objects.requireNonNull(times, "Scheduled times are required");
        Objects.requireNonNull(exceptionId, "Exception reference is required");
        if (scheduleVersion < 1)
            throw new IllegalArgumentException("Schedule version must be positive");
        ScheduleAssignment.requireDirectoryId(building, "Building");
    }

    public static AssignedPeriod of(AssignmentCalendar calendar, LocalDate date, ScheduledPeriod times) {
        var assignment = calendar.assignment();
        return new AssignedPeriod(assignment.id(), assignment.schedule().id(), assignment.schedule().version(),
                date, assignment.building(), times, calendar.exceptionOn(date).map(ScheduleException::id));
    }

    public boolean contains(Instant instant) {
        return !instant.isBefore(times.start()) && instant.isBefore(times.end());
    }
}
