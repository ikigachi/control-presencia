package software.ulpgc.attendance.tracking.application.ports.output;

import software.ulpgc.attendance.application.domain.model.CapturedPunch;

import java.io.IOException;
import java.util.Optional;
import java.util.UUID;

public interface PunchSubmissions {
    Optional<Submission> find(UUID eventId) throws IOException;

    Submission saveIfMissing(CapturedPunch punch) throws IOException;

    void confirmQueued(UUID eventId) throws IOException;

    record Submission(CapturedPunch punch, boolean queued) {
    }
}
