package software.ulpgc.attendance.decision.infrastructure.adapters.input;

import com.google.gson.Gson;
import io.javalin.config.JavalinConfig;
import io.javalin.http.Context;
import io.javalin.http.Handler;
import software.ulpgc.attendance.decision.application.domain.model.HistoryQuery;
import software.ulpgc.attendance.decision.application.usecases.ReadAttendanceStatus;
import software.ulpgc.attendance.decision.application.usecases.SummarizeWorkday;

import java.io.IOException;
import java.time.LocalDate;
import java.util.UUID;

public final class AttendanceQueryApi {
    private final Gson json = new Gson();
    private final SummarizeWorkday summaries;
    private final ReadAttendanceStatus status;

    public AttendanceQueryApi(SummarizeWorkday summaries, ReadAttendanceStatus status) {
        this.summaries = summaries;
        this.status = status;
    }

    public void registerRoutes(JavalinConfig config) {
        config.routes.get("/api/attendance", ctx -> read(ctx, this::history));
        config.routes.get("/api/punches/{eventId}", ctx -> read(ctx, this::punchResult));
        config.routes.get("/api/presence/{employee}", ctx -> read(ctx, this::presence));
    }

    private void history(Context ctx) throws IOException {
        String from = ctx.queryParam("from");
        String to = ctx.queryParam("to");
        if (from == null || to == null)
            throw new IllegalArgumentException("The from and to dates are required");
        var query = HistoryQuery.builder().between(LocalDate.parse(from), LocalDate.parse(to));
        String employee = ctx.queryParam("employee");
        if (employee != null)
            query.forEmployee(employee);
        String incidents = ctx.queryParam("incidentsOnly");
        if ("true".equals(incidents))
            query.onlyIncidents();
        else if (incidents != null && !"false".equals(incidents))
            throw new IllegalArgumentException("incidentsOnly must be true or false");
        respond(ctx, 200, summaries.summarize(query.build()).stream().map(AttendanceHistoryJson::response).toList());
    }

    private void punchResult(Context ctx) throws IOException {
        String argument = ctx.pathParam("eventId");
        UUID id = UUID.fromString(argument);
        if (!id.toString().equalsIgnoreCase(argument))
            throw new IllegalArgumentException("Event id must be a UUID");
        var result = status.findDecision(id);
        if (result.isPresent())
            respond(ctx, 200, AttendanceStatusJson.decision(result.get()));
        else
            respond(ctx, 404, new ErrorResponse("punch_not_found", "No decision has been recorded for this event"));
    }

    private void presence(Context ctx) throws IOException, InterruptedException {
        var result = status.presence(ctx.pathParam("employee"));
        if (result.isPresent())
            respond(ctx, 200, AttendanceStatusJson.presence(result.get()));
        else
            respond(ctx, 404, new ErrorResponse("employee_not_found", "Employee not found"));
    }

    private void read(Context ctx, Handler handler) throws Exception {
        ctx.header("Cache-Control", "no-store");
        try {
            handler.handle(ctx);
        } catch (IOException e) {
            unavailable(ctx);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            unavailable(ctx);
        }
    }

    private void unavailable(Context ctx) {
        respond(ctx, 503, new ErrorResponse("attendance_unavailable", "Could not read attendance data"));
    }

    private void respond(Context ctx, int status, Object body) {
        ctx.status(status).contentType("application/json").result(json.toJson(body));
    }

    private record ErrorResponse(String code, String message) {
    }
}
