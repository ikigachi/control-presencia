package software.ulpgc.attendance.tracking.infrastructure.adapters.output;

import com.google.gson.Gson;
import software.ulpgc.attendance.application.domain.model.CapturedPunch;
import software.ulpgc.attendance.application.domain.model.TrackingEvent;

import java.util.UUID;

final class PunchJson {
    private static final Gson JSON = new Gson();

    static String encode(CapturedPunch punch) {
        TrackingEvent event = punch.event();
        String type = switch (event.type()) {
            case ENTRY -> "in";
            case EXIT -> "out";
        };
        return JSON.toJson(new EventMessage(punch.eventId(), punch.source(),
                event.ts().toString(), event.employee(), event.building(), type));
    }

    private record EventMessage(UUID eventId, String source, String ts, String employee, String building, String type) {
    }
}
