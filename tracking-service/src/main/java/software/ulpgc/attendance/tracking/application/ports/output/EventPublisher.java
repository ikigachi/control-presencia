package software.ulpgc.attendance.tracking.application.ports.output;

import software.ulpgc.attendance.application.domain.model.CapturedPunch;

import java.io.IOException;

public interface EventPublisher {
    void publish(CapturedPunch punch) throws IOException;
}
