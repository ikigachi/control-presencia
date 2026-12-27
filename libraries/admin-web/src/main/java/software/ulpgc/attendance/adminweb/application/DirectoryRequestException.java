package software.ulpgc.attendance.adminweb.application;

import java.io.IOException;

public class DirectoryRequestException extends IOException {
    public enum Reason {
        INVALID_INPUT, NOT_FOUND, CONFLICT, UNAVAILABLE
    }

    private final Reason reason;

    public DirectoryRequestException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
