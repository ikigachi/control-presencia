package software.ulpgc.attendance.directory.infrastructure;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.Strictness;
import software.ulpgc.attendance.application.ports.output.RegistrationLookup;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

public final class HttpRegistrationLookup implements RegistrationLookup {
    public enum Directory {
        EMPLOYEES("employees", "Employee", "employee_not_found"),
        BUILDINGS("buildings", "Building", "building_not_found");

        private final String collection;
        private final String label;
        private final String notFoundCode;

        Directory(String collection, String label, String notFoundCode) {
            this.collection = collection;
            this.label = label;
            this.notFoundCode = notFoundCode;
        }
    }

    private static final Gson JSON = new GsonBuilder().setStrictness(Strictness.STRICT).create();
    private final HttpClient http;
    private final Directory directory;
    private final String collectionUrl;
    private final String token;
    private final String tokenVariable;

    public HttpRegistrationLookup(HttpClient http, Directory directory, URI serviceUrl, String token, String tokenVariable) {
        if (token == null || token.isEmpty() || token.chars().anyMatch(character -> character < 33 || character > 126))
            throw new IllegalArgumentException(tokenVariable + " must be set and contain only visible ASCII characters");
        this.http = http;
        this.directory = directory;
        this.tokenVariable = tokenVariable;
        String baseUrl = serviceUrl.toASCIIString();
        collectionUrl = baseUrl + (baseUrl.endsWith("/") ? "" : "/") + "api/" + directory.collection;
        this.token = token;
    }

    @Override
    public Status findStatus(String id) throws IOException, InterruptedException {
        String segment = URLEncoder.encode(id, StandardCharsets.UTF_8).replace("+", "%20");
        if (segment.equals(".") || segment.equals(".."))
            return Status.NOT_FOUND;
        var request = HttpRequest.newBuilder(URI.create(collectionUrl + "/" + segment))
                .timeout(Duration.ofSeconds(5))
                .header("Accept", "application/json")
                .header("Authorization", "Bearer " + token)
                .GET()
                .build();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IOException("Could not reach the " + directory.label + " API", e);
        }

        return switch (response.statusCode()) {
            case 200 -> readStatus(response.body(), id);
            case 404 -> readMissingStatus(response.body());
            case 401, 403 -> throw new IOException(directory.label + " API rejected the credentials. Check "
                    + tokenVariable);
            default -> throw new IOException(directory.label + " API returned HTTP " + response.statusCode());
        };
    }

    private Status readStatus(String body, String id) throws IOException {
        JsonObject record = readObject(body);
        var returnedId = record.get("id");
        var active = record.get("active");
        if (returnedId == null || !returnedId.isJsonPrimitive() || !returnedId.getAsJsonPrimitive().isString()
                || !id.equals(returnedId.getAsString())
                || active == null || !active.isJsonPrimitive() || !active.getAsJsonPrimitive().isBoolean())
            throw invalidResponse(null);
        return active.getAsBoolean() ? Status.ACTIVE : Status.INACTIVE;
    }

    private Status readMissingStatus(String body) throws IOException {
        var code = readObject(body).get("code");
        if (code != null && code.isJsonPrimitive() && directory.notFoundCode.equals(code.getAsString()))
            return Status.NOT_FOUND;
        throw invalidResponse(null);
    }

    private JsonObject readObject(String body) throws IOException {
        try {
            JsonObject result = JSON.fromJson(body, JsonObject.class);
            if (result != null)
                return result;
        } catch (JsonParseException e) {
            throw invalidResponse(e);
        }
        throw invalidResponse(null);
    }

    private IOException invalidResponse(Throwable cause) {
        return new IOException(directory.label + " API returned an invalid lookup response", cause);
    }
}
