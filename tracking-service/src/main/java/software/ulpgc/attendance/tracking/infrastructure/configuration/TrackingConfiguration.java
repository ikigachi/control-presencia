package software.ulpgc.attendance.tracking.infrastructure.configuration;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.Strictness;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public record TrackingConfiguration(String building, String source, URI employeeServiceUrl, URI buildingServiceUrl,
                                    Broker broker) {
    private static final Gson JSON = new GsonBuilder().setStrictness(Strictness.STRICT).create();

    public TrackingConfiguration {
        if (building == null || building.isBlank())
            throw new IllegalArgumentException("Configuration requires a nonblank building identifier");
        if (source == null || source.isBlank())
            throw new IllegalArgumentException("Configuration requires a nonblank device source");
        requireServiceUrl(employeeServiceUrl, "employeeServiceUrl");
        requireServiceUrl(buildingServiceUrl, "buildingServiceUrl");
    }

    public static TrackingConfiguration load(Path path) throws IOException {
        String contents = Files.readString(path, StandardCharsets.UTF_8);
        try {
            JsonObject settings = JSON.fromJson(contents, JsonObject.class);
            return new TrackingConfiguration(text(settings, "building"), text(settings, "source"),
                    readUrl(settings, "employeeServiceUrl"), readUrl(settings, "buildingServiceUrl"),
                    readBroker(settings.get("broker")));
        } catch (JsonParseException e) {
            throw new IllegalArgumentException("Invalid tracking configuration JSON", e);
        }
    }

    private static Broker readBroker(JsonElement value) {
        if (value == null)
            return null;
        if (!value.isJsonObject())
            throw new IllegalArgumentException("Configuration field 'broker' must be an object");
        JsonObject settings = value.getAsJsonObject();
        String url = text(settings, "url");
        try {
            return new Broker(new URI(url), text(settings, "queue"));
        } catch (URISyntaxException e) {
            throw Broker.invalidUrl();
        }
    }

    public record Broker(URI url, String queue) {
        public Broker {
            if (url == null || !"tcp".equals(url.getScheme()) || url.getHost() == null
                    || url.getPort() < 1 || url.getPort() > 65535 || !url.getRawPath().isEmpty()
                    || url.getRawUserInfo() != null || url.getRawQuery() != null || url.getRawFragment() != null)
                throw invalidUrl();
            if (queue == null || !queue.matches("[A-Za-z0-9][A-Za-z0-9._-]*"))
                throw new IllegalArgumentException("Broker queue must be a single name such as attendance.punches");
        }

        private static IllegalArgumentException invalidUrl() {
            return new IllegalArgumentException("Broker URL must use tcp://host:port");
        }
    }

    private static String text(JsonObject settings, String field) {
        JsonElement value = settings == null ? null : settings.get(field);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException("Configuration field '" + field + "' must be a string");
        return value.getAsString();
    }

    private static URI readUrl(JsonObject settings, String field) {
        String value = text(settings, field);
        try {
            return URI.create(value);
        } catch (IllegalArgumentException e) {
            throw invalidUrl(field);
        }
    }

    private static void requireServiceUrl(URI uri, String field) {
        if (uri == null || !("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                || uri.getHost() == null || uri.getPort() == 0 || uri.getPort() > 65535
                || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null)
            throw invalidUrl(field);
    }

    private static IllegalArgumentException invalidUrl(String field) {
        return new IllegalArgumentException("Configuration field '" + field + "' must be an HTTP or HTTPS base URL");
    }
}
