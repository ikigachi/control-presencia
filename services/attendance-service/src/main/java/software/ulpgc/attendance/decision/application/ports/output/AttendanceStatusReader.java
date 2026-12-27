package software.ulpgc.attendance.decision.application.ports.output;

import software.ulpgc.attendance.decision.application.domain.model.PunchDecision;
import software.ulpgc.attendance.decision.application.domain.model.PunchDecision.Accepted;
import software.ulpgc.attendance.schedule.application.domain.model.AssignmentCalendar;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AttendanceStatusReader {
    Optional<SavedDecision> findDecision(UUID eventId) throws IOException;

    PresenceInputs readPresence(String employee, Instant asOf) throws IOException;

    record SavedDecision(PunchDecision decision, Instant decidedAt) {
    }

    record PresenceInputs(List<AssignmentCalendar> calendars, Optional<Accepted> latestAccepted) {
        public PresenceInputs {
            calendars = List.copyOf(calendars);
        }
    }
}
