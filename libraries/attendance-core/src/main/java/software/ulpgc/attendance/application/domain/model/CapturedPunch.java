package software.ulpgc.attendance.application.domain.model;

import java.util.UUID;

public record CapturedPunch(UUID eventId, String source, TrackingEvent event) {
    public CapturedPunch {
        if (eventId == null)
            throw new IllegalArgumentException("Punch event id is required");
        if (source == null || source.isBlank())
            throw new IllegalArgumentException("Punch source is required");
        if (event == null)
            throw new IllegalArgumentException("Tracking event is required");
    }
}
