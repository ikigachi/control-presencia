package software.ulpgc.attendance.schedule.infrastructure.adapters.input;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import software.ulpgc.attendance.schedule.application.domain.model.ScheduleVersion;
import software.ulpgc.attendance.schedule.application.domain.model.WorkPeriod;
import software.ulpgc.attendance.schedule.application.domain.model.WorkSchedule;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

final class ScheduleJson {
    static WorkSchedule definition(JsonObject body) {
        var days = EnumSet.noneOf(DayOfWeek.class);
        for (JsonElement day : array(body, "workingDays"))
            if (!days.add(DayOfWeek.valueOf(string(day, "workingDays"))))
                throw new IllegalArgumentException("Working days must be unique");
        return new WorkSchedule(string(field(body, "name"), "name"),
                ZoneId.of(string(field(body, "zone"), "zone")), days, periods(body));
    }

    static List<WorkPeriod> periods(JsonObject body) {
        var periods = new ArrayList<WorkPeriod>();
        for (JsonElement value : array(body, "periods")) {
            if (!value.isJsonObject())
                throw new IllegalArgumentException("Each working period must be an object");
            JsonObject period = value.getAsJsonObject();
            periods.add(new WorkPeriod(LocalTime.parse(string(field(period, "start"), "start")),
                    LocalTime.parse(string(field(period, "end"), "end")), integer(period, "endDayOffset")));
        }
        return periods;
    }

    static Response response(ScheduleVersion version) {
        WorkSchedule schedule = version.schedule();
        return new Response(version.id(), version.version(), schedule.name(), schedule.kind().name(),
                schedule.zone().getId(), schedule.workingDays().stream().sorted().map(DayOfWeek::name).toList(),
                schedule.periods().stream().map(Period::from).toList(), version.createdAt().toString());
    }

    static int integer(JsonObject body, String name) {
        JsonElement value = field(body, name);
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
            try {
                return value.getAsBigDecimal().intValueExact();
            } catch (ArithmeticException | NumberFormatException e) {
                throw new IllegalArgumentException("Field '" + name + "' must be an integer");
            }
        }
        throw new IllegalArgumentException("Field '" + name + "' must be an integer");
    }

    static String text(JsonObject body, String name) {
        return string(field(body, name), name);
    }

    private static JsonArray array(JsonObject body, String name) {
        JsonElement value = field(body, name);
        if (!value.isJsonArray())
            throw new IllegalArgumentException("Field '" + name + "' must be an array");
        return value.getAsJsonArray();
    }

    private static JsonElement field(JsonObject body, String name) {
        JsonElement value = body == null ? null : body.get(name);
        if (value == null || value.isJsonNull())
            throw new IllegalArgumentException("Field '" + name + "' is required");
        return value;
    }

    private static String string(JsonElement value, String name) {
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException("Field '" + name + "' must contain text");
        return value.getAsString();
    }

    record Response(UUID id, int version, String name, String kind, String zone, List<String> workingDays,
                    List<Period> periods, String createdAt) {
    }

    record Period(String start, String end, int endDayOffset) {
        static Period from(WorkPeriod period) {
            return new Period(period.start().toString(), period.end().toString(), period.endDayOffset());
        }
    }
}
