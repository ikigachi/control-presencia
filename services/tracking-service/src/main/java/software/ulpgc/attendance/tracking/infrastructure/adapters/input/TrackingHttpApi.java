package software.ulpgc.attendance.tracking.infrastructure.adapters.input;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.Strictness;
import io.javalin.Javalin;
import io.javalin.config.JavalinConfig;
import io.javalin.http.Context;
import io.javalin.http.UnauthorizedResponse;
import software.ulpgc.attendance.application.domain.model.CapturedPunch;
import software.ulpgc.attendance.application.domain.model.TrackingEvent;
import software.ulpgc.attendance.application.domain.model.TrackingType;
import software.ulpgc.attendance.application.ports.output.RegistrationLookup.Status;
import software.ulpgc.attendance.tracking.application.usecases.RegisterPresenceUseCase.PresenceRejectedException;
import software.ulpgc.attendance.tracking.application.usecases.SubmitWebPunch;
import software.ulpgc.attendance.tracking.application.usecases.SubmitWebPunch.ConflictingEventException;
import software.ulpgc.attendance.tracking.application.usecases.SubmitWebPunch.DeliveryUnconfirmedException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

public final class TrackingHttpApi {
    private static final Gson JSON = new GsonBuilder().setStrictness(Strictness.STRICT).create();
    private static final Set<String> FIELDS = Set.of("eventId", "employee", "type");

    private final SubmitWebPunch submissions;
    private final Clock clock;
    private final String building;
    private final String source;
    private final byte[] token;

    public TrackingHttpApi(SubmitWebPunch submissions, Clock clock, String building, String source, String token) {
        if (token == null || token.isBlank() || token.chars().anyMatch(Character::isWhitespace))
            throw new IllegalArgumentException("TRACKING_SUBMISSION_TOKEN must be set and contain no whitespace");
        this.submissions = submissions;
        this.clock = clock;
        this.building = building;
        this.source = source;
        this.token = token.getBytes(StandardCharsets.UTF_8);
    }

    public Javalin createServer(Consumer<JavalinConfig> configure) {
        return Javalin.create(config -> {
            config.http.maxRequestSize = 4096;
            config.routes.before(this::requireToken);
            config.routes.post("/api/punches", this::submit);
            config.routes.get("/api/punches/configuration", ctx ->
                    respond(ctx, 200, new CaptureConfiguration(building)));
            config.routes.exception(UnauthorizedResponse.class, (error, ctx) -> {
                ctx.header("WWW-Authenticate", "Bearer");
                respond(ctx, 401, new ErrorResponse("unauthorized", "A valid bearer token is required"));
            });
            config.routes.exception(JsonParseException.class, (error, ctx) ->
                    respond(ctx, 400, new ErrorResponse("invalid_input", "Invalid request JSON")));
            config.routes.exception(IllegalArgumentException.class, (error, ctx) ->
                    respond(ctx, 400, new ErrorResponse("invalid_input", error.getMessage())));
            config.routes.exception(PresenceRejectedException.class, (error, ctx) -> {
                boolean missing = error.status() == Status.NOT_FOUND;
                respond(ctx, missing ? 404 : 409,
                        new ErrorResponse(missing ? "registration_not_found" : "registration_inactive", error.getMessage()));
            });
            config.routes.exception(ConflictingEventException.class, (error, ctx) ->
                    respond(ctx, 409, new ErrorResponse("event_id_conflict", error.getMessage())));
            config.routes.exception(DeliveryUnconfirmedException.class, (error, ctx) ->
                    respond(ctx, 503, new ErrorResponse("delivery_unconfirmed", error.getMessage())));
            config.routes.exception(IOException.class, (error, ctx) ->
                    respond(ctx, 503, new ErrorResponse("tracking_unavailable", "Could not validate or record the punch")));
            configure.accept(config);
        });
    }

    private void requireToken(Context ctx) {
        String header = ctx.header("Authorization");
        if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7)
                || !MessageDigest.isEqual(token, header.substring(7).getBytes(StandardCharsets.UTF_8)))
            throw new UnauthorizedResponse();
    }

    private void submit(Context ctx) throws IOException {
        var body = JSON.fromJson(ctx.body(), JsonObject.class);
        if (body == null || !body.keySet().equals(FIELDS))
            throw new IllegalArgumentException("Use only eventId, employee and type");
        UUID id = eventId(text(body, "eventId"));
        TrackingType type = switch (text(body, "type")) {
            case "in" -> TrackingType.ENTRY;
            case "out" -> TrackingType.EXIT;
            default -> throw new IllegalArgumentException("Tracking type must be 'in' or 'out'");
        };
        var event = new TrackingEvent(clock.instant(), text(body, "employee"), building, type);
        try {
            submissions.submit(new CapturedPunch(id, source, event));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Punch registration was interrupted", e);
        }
        respond(ctx, 202, new QueuedResponse(id, "queued"));
    }

    private static UUID eventId(String text) {
        UUID id;
        try {
            id = UUID.fromString(text);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Event id must be a UUID");
        }
        if (!id.toString().equalsIgnoreCase(text))
            throw new IllegalArgumentException("Event id must be a UUID");
        return id;
    }

    private static String text(JsonObject body, String name) {
        var value = body.get(name);
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException(name + " must be a string");
        return value.getAsString();
    }

    private static void respond(Context ctx, int status, Object body) {
        ctx.status(status).header("Cache-Control", "no-store").contentType("application/json").result(JSON.toJson(body));
    }

    private record QueuedResponse(UUID eventId, String status) {
    }

    private record CaptureConfiguration(String building) {
    }

    private record ErrorResponse(String code, String message) {
    }
}
