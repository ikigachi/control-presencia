package software.ulpgc.attendance.schedule.infrastructure.adapters.input;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.Strictness;
import io.javalin.Javalin;
import io.javalin.config.JavalinConfig;
import io.javalin.http.Context;
import io.javalin.http.UnauthorizedResponse;
import software.ulpgc.attendance.schedule.application.domain.model.ScheduleVersion;
import software.ulpgc.attendance.schedule.application.ports.output.ScheduleRepository.ScheduleNotFoundException;
import software.ulpgc.attendance.schedule.application.ports.output.ScheduleRepository.ScheduleVersionConflictException;
import software.ulpgc.attendance.schedule.application.usecases.ScheduleCatalog;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.DateTimeException;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

public final class ScheduleApi {
    public static final String ACTOR = "authenticatedAttendanceActor";
    private static final String SCHEDULES = "/api/schedules";

    private final Gson json = new GsonBuilder().setStrictness(Strictness.STRICT).create();
    private final ScheduleCatalog schedules;
    private final byte[] token;

    public ScheduleApi(ScheduleCatalog schedules, String token) {
        if (token == null || token.isBlank() || token.chars().anyMatch(Character::isWhitespace))
            throw new IllegalArgumentException("ATTENDANCE_ADMIN_TOKEN must be set and contain no whitespace");
        this.schedules = schedules;
        this.token = token.getBytes(StandardCharsets.UTF_8);
    }

    public Javalin createServer() {
        return createServer(config -> { });
    }

    public Javalin createServer(Consumer<JavalinConfig> configureAssignments) {
        return Javalin.create(config -> {
            config.http.maxRequestSize = 16_384;
            config.routes.before(this::requireToken);
            config.routes.post(SCHEDULES, this::create);
            config.routes.post(SCHEDULES + "/{id}/versions", this::revise);
            config.routes.get(SCHEDULES, this::list);
            config.routes.get(SCHEDULES + "/{id}/versions/{version}", ctx -> respond(ctx, 200,
                    ScheduleJson.response(schedules.find(id(ctx.pathParam("id")), Integer.parseInt(ctx.pathParam("version"))))));
            configureAssignments.accept(config);

            config.routes.exception(UnauthorizedResponse.class, (error, ctx) -> {
                ctx.header("WWW-Authenticate", "Bearer");
                respond(ctx, 401, new ErrorResponse("unauthorized", "A valid bearer token is required"));
            });
            config.routes.exception(JsonParseException.class, (error, ctx) ->
                    respond(ctx, 400, new ErrorResponse("invalid_input", "Invalid request JSON")));
            config.routes.exception(IllegalArgumentException.class, (error, ctx) ->
                    respond(ctx, 400, new ErrorResponse("invalid_input", error.getMessage())));
            config.routes.exception(DateTimeException.class, (error, ctx) ->
                    respond(ctx, 400, new ErrorResponse("invalid_input", "Invalid date, time or time zone")));
            config.routes.exception(ScheduleNotFoundException.class, (error, ctx) ->
                    respond(ctx, 404, new ErrorResponse("schedule_not_found", error.getMessage())));
            config.routes.exception(ScheduleVersionConflictException.class, (error, ctx) ->
                    respond(ctx, 409, new ErrorResponse("schedule_version_conflict", error.getMessage())));
            config.routes.exception(IOException.class, (error, ctx) ->
                    respond(ctx, 500, new ErrorResponse("storage_error", "Could not access attendance data")));
        });
    }

    private void requireToken(Context ctx) {
        String header = ctx.header("Authorization");
        if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7)
                || !MessageDigest.isEqual(token, header.substring(7).getBytes(StandardCharsets.UTF_8)))
            throw new UnauthorizedResponse();
        ctx.attribute(ACTOR, "attendance-admin");
    }

    private void create(Context ctx) throws IOException {
        var schedule = ScheduleJson.definition(json.fromJson(ctx.body(), JsonObject.class));
        created(ctx, schedules.create(schedule));
    }

    private void revise(Context ctx) throws IOException {
        JsonObject body = json.fromJson(ctx.body(), JsonObject.class);
        var definition = ScheduleJson.definition(body);
        created(ctx, schedules.revise(id(ctx.pathParam("id")), ScheduleJson.integer(body, "previousVersion"), definition));
    }

    private void list(Context ctx) throws IOException {
        var id = Optional.ofNullable(ctx.queryParam("id")).map(ScheduleApi::id);
        respond(ctx, 200, schedules.list(id).stream().map(ScheduleJson::response).toList());
    }

    static UUID id(String text) {
        var id = UUID.fromString(text);
        if (!id.toString().equalsIgnoreCase(text))
            throw new IllegalArgumentException("Schedule id must be a UUID");
        return id;
    }

    private void created(Context ctx, ScheduleVersion result) {
        ctx.header("Location", SCHEDULES + "/" + result.id() + "/versions/" + result.version());
        respond(ctx, 201, ScheduleJson.response(result));
    }

    private void respond(Context ctx, int status, Object body) {
        ctx.status(status).contentType("application/json").result(json.toJson(body));
    }

    private record ErrorResponse(String code, String message) {
    }
}
