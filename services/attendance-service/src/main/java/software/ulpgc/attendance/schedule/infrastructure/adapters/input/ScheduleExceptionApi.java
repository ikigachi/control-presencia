package software.ulpgc.attendance.schedule.infrastructure.adapters.input;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.Strictness;
import io.javalin.config.JavalinConfig;
import io.javalin.http.Context;
import software.ulpgc.attendance.schedule.application.domain.model.AssignmentCalendar.WorkdayAlreadyStartedException;
import software.ulpgc.attendance.schedule.application.domain.model.ScheduleException;
import software.ulpgc.attendance.schedule.application.domain.model.ScheduledPeriod;
import software.ulpgc.attendance.schedule.application.usecases.AssignmentCatalog;

import java.io.IOException;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class ScheduleExceptionApi {
    private static final String ASSIGNMENT = "/api/assignments/{id}";
    private final Gson json = new GsonBuilder().setStrictness(Strictness.STRICT).create();
    private final AssignmentCatalog assignments;

    public ScheduleExceptionApi(AssignmentCatalog assignments) {
        this.assignments = assignments;
    }

    public void registerRoutes(JavalinConfig config) {
        config.routes.post(ASSIGNMENT + "/exceptions", this::record);
        config.routes.get(ASSIGNMENT + "/exceptions", ctx -> respond(ctx, 200,
                assignments.calendar(id(ctx)).exceptions().stream().map(ExceptionResponse::from).toList()));
        config.routes.get(ASSIGNMENT + "/workday", this::workday);
        config.routes.exception(WorkdayAlreadyStartedException.class, (error, ctx) ->
                respond(ctx, 409, new ErrorResponse("workday_already_started", error.getMessage())));
    }

    private void record(Context ctx) throws IOException {
        JsonObject body = json.fromJson(ctx.body(), JsonObject.class);
        var kind = ScheduleException.Kind.valueOf(ScheduleJson.text(body, "kind"));
        var change = new ScheduleException.Change(LocalDate.parse(ScheduleJson.text(body, "date")), kind,
                body.has("periods") ? ScheduleJson.periods(body) : List.of());
        var recorded = assignments.recordException(id(ctx), change, ctx.attribute(ScheduleApi.ACTOR));
        respond(ctx, 201, ExceptionResponse.from(recorded));
    }

    private void workday(Context ctx) throws IOException {
        String argument = ctx.queryParam("date");
        if (argument == null)
            throw new IllegalArgumentException("Date is required");
        LocalDate date = LocalDate.parse(argument);
        var calendar = assignments.calendar(id(ctx));
        if (!calendar.assignment().period().contains(date))
            throw new IllegalArgumentException("Workday date must be within the assignment");
        var periods = calendar.periodsStartingOn(date);
        long minutes = periods.stream().map(ScheduledPeriod::duration).reduce(Duration.ZERO, Duration::plus).toMinutes();
        UUID exceptionId = calendar.exceptionOn(date).map(ScheduleException::id).orElse(null);
        respond(ctx, 200, new WorkdayResponse(date.toString(), calendar.assignment().schedule().version(), exceptionId,
                minutes, periods.stream().map(Interval::from).toList()));
    }

    private static UUID id(Context ctx) {
        return ScheduleApi.id(ctx.pathParam("id"));
    }

    private void respond(Context ctx, int status, Object body) {
        ctx.status(status).contentType("application/json").result(json.toJson(body));
    }

    private record ExceptionResponse(UUID id, UUID assignmentId, String date, String kind, int revision,
                                     Integer previousRevision, String actor, String recordedAt,
                                     List<ScheduleJson.Period> periods) {
        static ExceptionResponse from(ScheduleException value) {
            return new ExceptionResponse(value.id(), value.assignmentId(), value.change().date().toString(),
                    value.change().kind().name(), value.revision(), value.revision() == 1 ? null : value.revision() - 1,
                    value.actor(), value.recordedAt().toString(),
                    value.change().periods().stream().map(ScheduleJson.Period::from).toList());
        }
    }

    private record WorkdayResponse(String date, int scheduleVersion, UUID exceptionId, long expectedMinutes,
                                   List<Interval> periods) {
    }

    private record Interval(String start, String end) {
        static Interval from(ScheduledPeriod period) {
            return new Interval(period.start().toString(), period.end().toString());
        }
    }

    private record ErrorResponse(String code, String message) {
    }
}
