package software.ulpgc.attendance.tracking.application.ports.output;

import java.io.IOException;

@FunctionalInterface
public interface RegistrationLookup {
    Status findStatus(String id) throws IOException, InterruptedException;

    enum Status {
        ACTIVE, INACTIVE, NOT_FOUND
    }
}
