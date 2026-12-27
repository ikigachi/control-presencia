package software.ulpgc.attendance.schedule.infrastructure.adapters.input;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.Strictness;
import io.javalin.config.JavalinConfig;
import io.javalin.http.Context;
import software.ulpgc.attendance.schedule.application.domain.model.AssignmentPeriod;
import software.ulpgc.attendance.schedule.application.domain.model.ScheduleAssignment;
import software.ulpgc.attendance.schedule.application.ports.output.AssignmentRepository.AssignmentConflictException;
import software.ulpgc.attendance.schedule.application.usecases.AssignmentCatalog;
import software.ulpgc.attendance.schedule.application.usecases.AssignmentCatalog.AssignmentNotFoundException;
import software.ulpgc.attendance.schedule.application.usecases.AssignmentCatalog.DirectoryUnavailableException;
import software.ulpgc.attendance.schedule.application.usecases.AssignmentCatalog.InactiveRegistrationException;
import software.ulpgc.attendance.schedule.application.usecases.AssignmentCatalog.UnknownRegistrationException;

import java.io.IOException;
import java.time.LocalDate;
import java.util.UUID;

public final class AssignmentApi {
    private static final String ASSIGNMENTS = "/api/assignments";

    private final Gson json = new GsonBuilder().setStrictness(Strictness.STRICT).create();
    private final AssignmentCatalog assignments;

    public AssignmentApi(AssignmentCatalog assignments) {
        this.assignments = assignments;
    }

    public void registerRoutes(JavalinConfig config) {
        config.routes.post(ASSIGNMENTS, this::create);
        config.routes.get(ASSIGNMENTS, this::list);
        config.routes.get(ASSIGNMENTS + "/{id}", ctx ->
                respond(ctx, 200, Response.from(assignments.find(ScheduleApi.id(ctx.pathParam("id"))))));
        config.routes.exception(AssignmentNotFoundException.class, (error, ctx) ->
                respond(ctx, 404, new ErrorResponse("assignment_not_found", error.getMessage())));
        config.routes.exception(UnknownRegistrationException.class, (error, ctx) ->
                respond(ctx, 404, new ErrorResponse("registration_not_found", error.getMessage())));
        config.routes.exception(InactiveRegistrationException.class, (error, ctx) ->
                respond(ctx, 409, new ErrorResponse("inactive_registration", error.getMessage())));
        config.routes.exception(AssignmentConflictException.class, (error, ctx) ->
                respond(ctx, 409, new ErrorResponse("assignment_conflict", error.getMessage())));
        config.routes.exception(DirectoryUnavailableException.class, (error, ctx) ->
                respond(ctx, 503, new ErrorResponse("directory_unavailable", error.getMessage())));
    }

    private void create(Context ctx) throws IOException {
        JsonObject body = json.fromJson(ctx.body(), JsonObject.class);
        var dates = period(ScheduleJson.text(body, "from"), ScheduleJson.text(body, "to"));
        var assignment = assignments.assign(ScheduleJson.text(body, "employee"), ScheduleJson.text(body, "building"),
                ScheduleApi.id(ScheduleJson.text(body, "scheduleId")), ScheduleJson.integer(body, "scheduleVersion"), dates);
        ctx.header("Location", ASSIGNMENTS + "/" + assignment.id());
        respond(ctx, 201, Response.from(assignment));
    }

    private void list(Context ctx) throws IOException {
        var dates = period(ctx.queryParam("from"), ctx.queryParam("to"));
        respond(ctx, 200, assignments.list(ctx.queryParam("employee"), dates).stream().map(Response::from).toList());
    }

    private static AssignmentPeriod period(String from, String to) {
        if (from == null || to == null)
            throw new IllegalArgumentException("Both date bounds are required");
        return new AssignmentPeriod(LocalDate.parse(from), LocalDate.parse(to));
    }

    private void respond(Context ctx, int status, Object body) {
        ctx.status(status).contentType("application/json").result(json.toJson(body));
    }

    private record Response(UUID id, String employee, String building, UUID scheduleId, int scheduleVersion,
                            String from, String to, String createdAt) {
        static Response from(ScheduleAssignment assignment) {
            return new Response(assignment.id(), assignment.employee(), assignment.building(), assignment.schedule().id(),
                    assignment.schedule().version(), assignment.period().from().toString(),
                    assignment.period().to().toString(), assignment.createdAt().toString());
        }
    }

    private record ErrorResponse(String code, String message) {
    }
}
