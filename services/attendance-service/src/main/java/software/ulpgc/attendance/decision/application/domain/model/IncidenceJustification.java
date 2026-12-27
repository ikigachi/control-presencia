package software.ulpgc.attendance.decision.application.domain.model;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record IncidenceJustification(UUID requestId, IncidenceId incidence, String reason, String actor, Instant recordedAt) {
    public IncidenceJustification {
        Objects.requireNonNull(requestId);
        Objects.requireNonNull(incidence);
        Objects.requireNonNull(recordedAt);
        if (reason == null || reason.isBlank())
            throw new IllegalArgumentException("A justification reason is required");
        reason = reason.strip();
        if (actor == null || actor.isBlank())
            throw new IllegalArgumentException("An authenticated actor is required");
    }

    public boolean matches(IncidenceJustification attempt) {
        return incidence.equals(attempt.incidence) && reason.equals(attempt.reason) && actor.equals(attempt.actor);
    }
}
