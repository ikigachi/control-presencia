package software.ulpgc.attendance.web.infrastructure.adapters.input;

import com.sun.net.httpserver.HttpExchange;
import software.ulpgc.attendance.web.infrastructure.adapters.output.HttpJsonClient;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.UTF_8;

final class AttendanceApiHandler {
    private static final String JSON = "application/json";
    private static final String UUID_PATTERN = "[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}";
    private static final Pattern WORKDAY = Pattern.compile("/api/assignments/" + UUID_PATTERN + "/workday");
    private static final Pattern EXCEPTIONS = Pattern.compile("/api/assignments/" + UUID_PATTERN + "/exceptions");
    private static final Pattern PUNCH_RESULT = Pattern.compile("/api/punches/" + UUID_PATTERN);
    private static final Pattern PRESENCE = Pattern.compile("/api/presence/[A-Za-z0-9][A-Za-z0-9._-]*");
    private static final Pattern JUSTIFICATIONS = Pattern.compile("/api/incidences/" + UUID_PATTERN
            + "~[0-9]{4}-[0-9]{2}-[0-9]{2}~-?[0-9]+~[0-9]+~[A-Z_]+/justifications");

    private final HttpJsonClient attendance;
    private final HttpJsonClient tracking;
    private final Map<String, HttpJsonClient> directories;

    AttendanceApiHandler(HttpJsonClient attendance, HttpJsonClient tracking, Map<String, HttpJsonClient> directories) {
        this.attendance = Objects.requireNonNull(attendance, "Attendance client is required");
        this.tracking = tracking;
        this.directories = Map.copyOf(directories);
    }

    void handle(HttpExchange exchange, String path) throws IOException {
        switch (path) {
            case "/api/schedules", "/api/assignments" -> forward(exchange, path, attendance, Operation.LIST_AND_CREATE);
            case "/api/attendance" -> forward(exchange, path, attendance, Operation.READ_ONLY);
            case "/api/employees", "/api/buildings" -> forward(exchange, path, directories.get(path), Operation.READ_ONLY);
            case "/api/punches" -> forward(exchange, path, tracking, Operation.SUBMIT_PUNCH);
            case "/api/punches/configuration" -> forward(exchange, path, tracking, Operation.READ_ONLY);
            default -> {
                if (WORKDAY.matcher(path).matches() || PUNCH_RESULT.matcher(path).matches() || PRESENCE.matcher(path).matches())
                    forward(exchange, path, attendance, Operation.READ_ONLY);
                else if (EXCEPTIONS.matcher(path).matches() || JUSTIFICATIONS.matcher(path).matches())
                    forward(exchange, path, attendance, Operation.LIST_AND_CREATE);
                else
                    WebResponses.error(exchange, 404, "Page not found.");
            }
        }
    }

    private void forward(HttpExchange exchange, String path, HttpJsonClient client, Operation operation) throws IOException {
        String method = exchange.getRequestMethod();
        if (!operation.allowedMethods.contains(method)) {
            WebResponses.methodNotAllowed(exchange, String.join(", ", operation.allowedMethods));
            return;
        }
        if (client == null) {
            String configuration = switch (path) {
                case "/api/employees" -> "ATTENDANCE_EMPLOYEE_API_TOKEN";
                case "/api/buildings" -> "ATTENDANCE_BUILDING_API_TOKEN";
                default -> "TRACKING_SUBMISSION_TOKEN";
            };
            WebResponses.error(exchange, 503, "Configure " + configuration + " in attendance-web.");
            return;
        }
        String query = exchange.getRequestURI().getRawQuery();
        String target = query == null ? path : path + "?" + query;
        if ("POST".equals(method))
            forwardSubmission(exchange, client, target, operation);
        else
            sendServiceResponse(exchange, () -> client.get(target));
    }

    private void forwardSubmission(HttpExchange exchange, HttpJsonClient client, String target, Operation operation)
            throws IOException {
        var headers = exchange.getRequestHeaders();
        if (!"schedules".equals(headers.getFirst("X-Attendance-Request"))) {
            WebResponses.error(exchange, 403, "Use the web form to submit changes.");
            return;
        }
        String contentType = headers.getFirst("Content-Type");
        if (contentType == null || !JSON.equalsIgnoreCase(contentType.split(";", 2)[0].strip())) {
            WebResponses.error(exchange, 415, "The form must be sent as JSON.");
            return;
        }
        byte[] body = exchange.getRequestBody().readNBytes(operation.maxBodyBytes + 1);
        if (body.length > operation.maxBodyBytes) {
            WebResponses.error(exchange, 413, "The request is too large.");
            return;
        }
        sendServiceResponse(exchange, () -> client.post(target, body, operation.postStatus));
    }

    private void sendServiceResponse(HttpExchange exchange, ServiceRequest request) throws IOException {
        HttpJsonClient.Reply reply;
        try {
            reply = request.send();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            WebResponses.error(exchange, 503, "The requested service is temporarily unavailable.");
            return;
        } catch (IOException e) {
            WebResponses.error(exchange, 503, "The requested service is unavailable. Check that it is running.");
            return;
        }
        WebResponses.send(exchange, reply.status(), JSON, reply.body().getBytes(UTF_8));
    }

    @FunctionalInterface
    private interface ServiceRequest {
        HttpJsonClient.Reply send() throws IOException, InterruptedException;
    }

    private enum Operation {
        READ_ONLY(List.of("GET"), 0, 0),
        LIST_AND_CREATE(List.of("GET", "POST"), 201, 16_384),
        SUBMIT_PUNCH(List.of("POST"), 202, 4096);

        private final List<String> allowedMethods;
        private final int postStatus;
        private final int maxBodyBytes;

        Operation(List<String> allowedMethods, int postStatus, int maxBodyBytes) {
            this.allowedMethods = allowedMethods;
            this.postStatus = postStatus;
            this.maxBodyBytes = maxBodyBytes;
        }
    }
}
