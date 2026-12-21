package software.ulpgc.attendance.web.infrastructure.adapters.output;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import static java.nio.charset.StandardCharsets.UTF_8;

public final class HttpJsonClient {
    private final HttpClient http;
    private final String base;
    private final String token;
    private final Duration timeout;

    public HttpJsonClient(HttpClient http, URI serviceUrl, String token) {
        this(http, serviceUrl, token, Duration.ofSeconds(5));
    }

    public HttpJsonClient(HttpClient http, URI serviceUrl, String token, Duration timeout) {
        String scheme = serviceUrl.getScheme();
        if (!("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                || serviceUrl.getHost() == null || serviceUrl.getPort() == 0 || serviceUrl.getPort() > 65535
                || serviceUrl.getUserInfo() != null || serviceUrl.getRawQuery() != null || serviceUrl.getRawFragment() != null)
            throw new IllegalArgumentException("Service URL must be an HTTP or HTTPS base URL");
        if (token == null || token.isBlank() || token.chars().anyMatch(value -> value < 33 || value > 126))
            throw new IllegalArgumentException("Service token must be set and contain only visible ASCII characters");
        String address = serviceUrl.toASCIIString();
        base = address.endsWith("/") ? address.substring(0, address.length() - 1) : address;
        this.http = http;
        this.token = token;
        this.timeout = timeout;
    }

    public Reply get(String path) throws IOException, InterruptedException {
        return send(request(path).GET().build(), 200);
    }

    public Reply post(String path, byte[] definition, int expectedStatus) throws IOException, InterruptedException {
        return send(request(path).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(definition)).build(), expectedStatus);
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create(base + path)).timeout(timeout)
                .header("Accept", "application/json")
                .header("Authorization", "Bearer " + token);
    }

    private Reply send(HttpRequest request, int expectedStatus) throws IOException, InterruptedException {
        var response = http.send(request, HttpResponse.BodyHandlers.ofString(UTF_8));
        int status = response.statusCode();
        if (status != expectedStatus && status != 400 && status != 404 && status != 409 && status != 503)
            throw new IOException("Upstream service could not complete the request");
        String mediaType = response.headers().firstValue("Content-Type").orElse("").split(";", 2)[0].strip();
        if (!"application/json".equalsIgnoreCase(mediaType))
            throw new IOException("Upstream service returned an unexpected response");
        return new Reply(status, response.body());
    }

    public record Reply(int status, String body) {
    }
}
