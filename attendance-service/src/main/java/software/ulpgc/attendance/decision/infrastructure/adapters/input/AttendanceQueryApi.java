package software.ulpgc.attendance.decision.infrastructure.adapters.input;

import com.google.gson.Gson;
import io.javalin.config.JavalinConfig;
import io.javalin.http.Context;
import io.javalin.http.Handler;
import software.ulpgc.attendance.decision.application.domain.model.HistoryQuery;
import software.ulpgc.attendance.decision.application.usecases.SummarizeWorkday;

import java.io.IOException;
import java.time.LocalDate;

public final class AttendanceQueryApi {
    private final Gson json = new Gson();
    private final SummarizeWorkday summaries;

    public AttendanceQueryApi(SummarizeWorkday summaries) {
        this.summaries = summaries;
    }

    public void registerRoutes(JavalinConfig config) {
        config.routes.get("/api/attendance", ctx -> read(ctx, this::history));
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

    private void read(Context ctx, Handler handler) throws Exception {
        ctx.header("Cache-Control", "no-store");
        try {
            handler.handle(ctx);
        } catch (IOException e) {
            respond(ctx, 503, new ErrorResponse("attendance_unavailable", "Could not read attendance data"));
        }
    }

    private void respond(Context ctx, int status, Object body) {
        ctx.status(status).contentType("application/json").result(json.toJson(body));
    }

    private record ErrorResponse(String code, String message) {
    }
}
