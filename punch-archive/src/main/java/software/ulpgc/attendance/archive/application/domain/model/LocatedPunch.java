package software.ulpgc.attendance.archive.application.domain.model;

import java.util.Objects;

public record LocatedPunch(ArchivedPunch record, String file, int line) {
    public LocatedPunch {
        Objects.requireNonNull(record, "Archived punch is required");
        if (file == null || file.isBlank() || line < 1)
            throw new IllegalArgumentException("A source file and positive line number are required");
    }

    public long sequence() {
        return record.sequence();
    }
}
