package software.ulpgc.attendance.decision.infrastructure.adapters.input;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.Strictness;
import io.javalin.config.JavalinConfig;
import io.javalin.http.Context;
import software.ulpgc.attendance.decision.application.domain.model.IncidenceId;
import software.ulpgc.attendance.decision.application.domain.model.IncidenceJustification;
import software.ulpgc.attendance.decision.application.usecases.JustifyIncidence;
import software.ulpgc.attendance.decision.application.usecases.JustifyIncidence.IncidenceNotFound;
import software.ulpgc.attendance.decision.application.usecases.JustifyIncidence.JustificationConflict;
import software.ulpgc.attendance.schedule.infrastructure.adapters.input.ScheduleApi;

import java.io.IOException;
import java.util.UUID;

public final class IncidenceJustificationApi {
    private final Gson json = new GsonBuilder().setStrictness(Strictness.STRICT).create();
    private final JustifyIncidence incidences;

    public IncidenceJustificationApi(JustifyIncidence incidences) {
        this.incidences = incidences;
    }

    public void registerRoutes(JavalinConfig config) {
        String path = "/api/incidences/{id}/justifications";
        config.routes.get(path, ctx -> respond(ctx, 200,
                incidences.history(incidence(ctx)).stream().map(Reply::from).toList()));
        config.routes.post(path, this::record);
        config.routes.exception(IncidenceNotFound.class, (error, ctx) ->
                respond(ctx, 404, new ErrorResponse("incidence_not_found", error.getMessage())));
        config.routes.exception(JustificationConflict.class, (error, ctx) ->
                respond(ctx, 409, new ErrorResponse("justification_conflict", error.getMessage())));
    }

    private void record(Context ctx) throws IOException {
        var body = json.fromJson(ctx.body(), JsonObject.class);
        var id = UUID.fromString(text(body, "requestId"));
        var entry = incidences.record(incidence(ctx), id, text(body, "reason"), ctx.attribute(ScheduleApi.ACTOR));
        respond(ctx, 201, Reply.from(entry));
    }

    private static String text(JsonObject body, String key) {
        var value = body == null ? null : body.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException(key + " must be text");
        return value.getAsString();
    }

    private static IncidenceId incidence(Context ctx) {
        return IncidenceId.parse(ctx.pathParam("id"));
    }

    private void respond(Context ctx, int status, Object body) {
        ctx.status(status).header("Cache-Control", "no-store").contentType("application/json").result(json.toJson(body));
    }

    private record Reply(UUID requestId, String incidenceId, String reason, String actor, String recordedAt) {
        static Reply from(IncidenceJustification entry) {
            return new Reply(entry.requestId(), entry.incidence().toString(), entry.reason(), entry.actor(), entry.recordedAt().toString());
        }
    }

    private record ErrorResponse(String code, String message) {
    }
}
