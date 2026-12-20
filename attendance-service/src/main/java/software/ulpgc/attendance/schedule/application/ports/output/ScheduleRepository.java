package software.ulpgc.attendance.schedule.application.ports.output;

import software.ulpgc.attendance.schedule.application.domain.model.ScheduleVersion;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ScheduleRepository {
    void append(ScheduleVersion version) throws IOException;

    List<ScheduleVersion> list(Optional<UUID> id) throws IOException;

    final class ScheduleNotFoundException extends RuntimeException {
        public ScheduleNotFoundException() {
            super("Schedule or version not found");
        }
    }

    final class ScheduleVersionConflictException extends RuntimeException {
        public ScheduleVersionConflictException() {
            super("The schedule has changed. Load its latest version before editing");
        }
    }
}
