package software.ulpgc.attendance.storer.infrastructure.configuration;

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

public record StorerConfiguration(URI brokerUrl, String queue, Path dataLakeRoot) {
    private static final Gson JSON = new GsonBuilder().setStrictness(Strictness.STRICT).create();

    public StorerConfiguration {
        if (brokerUrl == null || !"tcp".equals(brokerUrl.getScheme()) || brokerUrl.getHost() == null
                || brokerUrl.getPort() < 1 || brokerUrl.getPort() > 65535 || !brokerUrl.getRawPath().isEmpty()
                || brokerUrl.getRawUserInfo() != null || brokerUrl.getRawQuery() != null || brokerUrl.getRawFragment() != null)
            throw invalidBrokerUrl();
        if (queue == null || !queue.matches("[A-Za-z0-9][A-Za-z0-9._-]*"))
            throw new IllegalArgumentException("Queue must be a single name such as attendance.punches");
        if (dataLakeRoot == null || dataLakeRoot.toString().isBlank())
            throw new IllegalArgumentException("Data lake root is required");
    }

    public static StorerConfiguration load(Path configuration) throws IOException {
        String contents = Files.readString(configuration, StandardCharsets.UTF_8);
        try {
            JsonObject json = JSON.fromJson(contents, JsonObject.class);
            return new StorerConfiguration(new URI(text(json, "brokerUrl")), text(json, "queue"),
                    Path.of(text(json, "dataLakeRoot")));
        } catch (URISyntaxException e) {
            throw invalidBrokerUrl();
        } catch (JsonParseException e) {
            throw new IllegalArgumentException("Invalid storer configuration JSON", e);
        }
    }

    private static String text(JsonObject json, String field) {
        JsonElement value = json == null ? null : json.get(field);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()
                || value.getAsString().isBlank())
            throw new IllegalArgumentException("Configuration requires a nonblank '" + field + "'");
        return value.getAsString();
    }

    private static IllegalArgumentException invalidBrokerUrl() {
        return new IllegalArgumentException("Broker URL must use tcp://host:port");
    }
}
