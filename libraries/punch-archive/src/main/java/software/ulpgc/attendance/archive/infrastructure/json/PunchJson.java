package software.ulpgc.attendance.archive.infrastructure.json;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.Strictness;
import software.ulpgc.attendance.application.domain.model.CapturedPunch;
import software.ulpgc.attendance.application.domain.model.TrackingEvent;
import software.ulpgc.attendance.application.domain.model.TrackingType;
import software.ulpgc.attendance.archive.application.domain.model.ArchivedPunch;

import java.time.DateTimeException;
import java.time.Instant;
import java.util.UUID;

public final class PunchJson {
    private static final Gson JSON = new GsonBuilder().setStrictness(Strictness.STRICT).create();

    public static String encodeStored(CapturedPunch punch, long sequence) {
        TrackingEvent event = punch.event();
        String type = event.type() == TrackingType.ENTRY ? "in" : "out";
        return JSON.toJson(new Row(punch.eventId(), punch.source(), event.ts().toString(),
                event.employee(), event.building(), type, sequence));
    }

    public static ArchivedPunch decodeStored(String line) {
        JsonObject json = object(line);
        return new ArchivedPunch(decodePunch(json), readSequence(json));
    }

    public static CapturedPunch decodeMessage(String body) {
        try {
            return decodePunch(object(body));
        } catch (JsonParseException | DateTimeException e) {
            throw new IllegalArgumentException("Invalid punch JSON or timestamp", e);
        }
    }

    private static JsonObject object(String text) {
        JsonObject json = JSON.fromJson(text, JsonObject.class);
        if (json == null)
            throw new IllegalArgumentException("Expected a punch object");
        return json;
    }

    private static CapturedPunch decodePunch(JsonObject json) {
        TrackingType type = switch (text(json, "type")) {
            case "in" -> TrackingType.ENTRY;
            case "out" -> TrackingType.EXIT;
            default -> throw new IllegalArgumentException("Expected 'in' or 'out'");
        };
        var event = new TrackingEvent(Instant.parse(text(json, "ts")),
                text(json, "employee"), text(json, "building"), type);
        return new CapturedPunch(UUID.fromString(text(json, "eventId")), text(json, "source"), event);
    }

    private static long readSequence(JsonObject json) {
        JsonElement value = json.get("storedSequence");
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException("Expected a numeric storedSequence");
        return value.getAsBigDecimal().longValueExact();
    }

    private static String text(JsonObject json, String field) {
        JsonElement value = json.get(field);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException("Expected a string in " + field);
        return value.getAsString();
    }

    private record Row(UUID eventId, String source, String ts, String employee, String building, String type,
                       long storedSequence) {
    }
}
