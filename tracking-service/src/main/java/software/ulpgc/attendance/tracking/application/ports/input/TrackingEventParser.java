package software.ulpgc.attendance.tracking.application.ports.input;

import software.ulpgc.attendance.application.domain.model.CapturedPunch;

public interface TrackingEventParser {
    CapturedPunch parse(String input);
}
