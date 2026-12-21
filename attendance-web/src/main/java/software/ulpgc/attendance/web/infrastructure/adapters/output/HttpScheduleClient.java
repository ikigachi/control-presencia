package software.ulpgc.attendance.web.infrastructure.adapters.output;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import static java.nio.charset.StandardCharsets.UTF_8;

public final class HttpScheduleClient {
    private final HttpClient http;
    private final URI endpoint;
    private final String token;

    public HttpScheduleClient(HttpClient http, URI serviceUrl, String token) {
        String scheme = serviceUrl.getScheme();
        if (!("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                || serviceUrl.getHost() == null || serviceUrl.getPort() == 0 || serviceUrl.getPort() > 65535
                || serviceUrl.getUserInfo() != null || serviceUrl.getRawQuery() != null || serviceUrl.getRawFragment() != null)
            throw new IllegalArgumentException("Attendance service URL must be an HTTP or HTTPS base URL");
        if (token == null || token.isBlank() || token.chars().anyMatch(value -> value < 33 || value > 126))
            throw new IllegalArgumentException("ATTENDANCE_ADMIN_TOKEN must be set and contain only visible ASCII characters");
        String base = serviceUrl.toASCIIString();
        endpoint = URI.create(base + (base.endsWith("/") ? "" : "/") + "api/schedules");
        this.http = http;
        this.token = token;
    }

    public Reply list() throws IOException, InterruptedException {
        return send(request().GET().build(), 200);
    }

    public Reply create(byte[] definition) throws IOException, InterruptedException {
        return send(request().header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(definition)).build(), 201);
    }

    private HttpRequest.Builder request() {
        return HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(5))
                .header("Accept", "application/json")
                .header("Authorization", "Bearer " + token);
    }

    private Reply send(HttpRequest request, int expectedStatus) throws IOException, InterruptedException {
        var response = http.send(request, HttpResponse.BodyHandlers.ofString(UTF_8));
        int status = response.statusCode();
        if (status != expectedStatus && status != 400 && status != 409)
            throw new IOException("Attendance service could not complete the request");
        String mediaType = response.headers().firstValue("Content-Type").orElse("").split(";", 2)[0].strip();
        if (!"application/json".equalsIgnoreCase(mediaType))
            throw new IOException("Attendance service returned an unexpected response");
        return new Reply(status, response.body());
    }

    public record Reply(int status, String body) {
    }
}
