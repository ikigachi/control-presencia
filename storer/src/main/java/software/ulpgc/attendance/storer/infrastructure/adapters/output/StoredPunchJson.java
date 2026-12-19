package software.ulpgc.attendance.storer.infrastructure.adapters.output;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.Strictness;
import software.ulpgc.attendance.application.domain.model.CapturedPunch;
import software.ulpgc.attendance.application.domain.model.TrackingEvent;
import software.ulpgc.attendance.application.domain.model.TrackingType;

import java.time.Instant;
import java.util.UUID;

final class StoredPunchJson {
    private static final Gson JSON = new GsonBuilder().setStrictness(Strictness.STRICT).create();

    static String encode(CapturedPunch punch, long sequence) {
        TrackingEvent event = punch.event();
        String type = event.type() == TrackingType.ENTRY ? "in" : "out";
        return JSON.toJson(new Row(punch.eventId(), punch.source(), event.ts().toString(),
                event.employee(), event.building(), type, sequence));
    }

    static StoredPunch decode(String line) {
        JsonObject json = JSON.fromJson(line, JsonObject.class);
        if (json == null)
            throw new IllegalArgumentException("Expected a punch object");
        long sequence = readSequence(json);
        TrackingType type = switch (text(json, "type")) {
            case "in" -> TrackingType.ENTRY;
            case "out" -> TrackingType.EXIT;
            default -> throw new IllegalArgumentException("Expected 'in' or 'out'");
        };
        var event = new TrackingEvent(Instant.parse(text(json, "ts")),
                text(json, "employee"), text(json, "building"), type);
        var punch = new CapturedPunch(UUID.fromString(text(json, "eventId")), text(json, "source"), event);
        return new StoredPunch(punch, sequence);
    }

    private static long readSequence(JsonObject json) {
        JsonElement value = json.get("storedSequence");
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException("Expected a numeric storedSequence");
        long sequence = value.getAsBigDecimal().longValueExact();
        if (sequence < 1)
            throw new IllegalArgumentException("Stored sequence must be positive");
        return sequence;
    }

    private static String text(JsonObject json, String field) {
        JsonElement value = json.get(field);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException("Expected a string in " + field);
        return value.getAsString();
    }

    record StoredPunch(CapturedPunch punch, long sequence) {
    }

    private record Row(UUID eventId, String source, String ts, String employee, String building, String type,
                       long storedSequence) {
    }
}
