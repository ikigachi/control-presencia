package software.ulpgc.attendance.archive.application.domain.model;

import software.ulpgc.attendance.application.domain.model.CapturedPunch;

import java.util.Objects;

public record ArchivedPunch(CapturedPunch punch, long sequence) {
    public ArchivedPunch {
        Objects.requireNonNull(punch, "Captured punch is required");
        if (sequence < 1)
            throw new IllegalArgumentException("Stored sequence must be positive");
    }
}
