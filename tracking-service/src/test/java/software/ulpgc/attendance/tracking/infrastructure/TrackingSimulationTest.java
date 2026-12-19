package software.ulpgc.attendance.tracking.infrastructure;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class TrackingSimulationTest {
    private static final String EMPLOYEE_PATH = "/api/employees/employee-001";
    private static final String BUILDING_PATH = "/api/buildings/hotel-west";
    private static final String EMPLOYEE_TOKEN = "employee-test-token";
    private static final String BUILDING_TOKEN = "building-test-token";
    private static final String ACTIVE_EMPLOYEE = "{\"id\":\"employee-001\",\"active\":true}";
    private static final String ACTIVE_BUILDING = "{\"id\":\"hotel-west\",\"active\":true}";
    private static final Map<String, String> ENVIRONMENT = Map.of(
            "TRACKING_EMPLOYEE_API_TOKEN", EMPLOYEE_TOKEN, "TRACKING_BUILDING_API_TOKEN", BUILDING_TOKEN);

    @TempDir
    Path directory;

    private final Clock clock = Clock.fixed(Instant.parse("2026-11-07T09:00:00Z"), ZoneOffset.UTC);
    private final ByteArrayOutputStream output = new ByteArrayOutputStream();
    private final ByteArrayOutputStream errors = new ByteArrayOutputStream();

    @ParameterizedTest
    @ValueSource(strings = {"in", "out"})
    void identifiesEachCaptureAndPrintsItsConfiguredSource(String type) throws IOException {
        HttpServer employeeService = startApi(EMPLOYEE_PATH, EMPLOYEE_TOKEN, 200, ACTIVE_EMPLOYEE, new AtomicInteger());
        try {
            HttpServer buildingService = startApi(BUILDING_PATH, BUILDING_TOKEN, 200, ACTIVE_BUILDING, new AtomicInteger());
            try {
                Path settings = writeConfiguration(configuration(url(employeeService), url(buildingService)));
                String input = "employee-001;" + type;
                int status = run(settings, input);

                assertEquals(0, status, errors.toString(StandardCharsets.UTF_8));
                assertEquals("", errors.toString(StandardCharsets.UTF_8));
                JsonObject event = JsonParser.parseString(output.toString(StandardCharsets.UTF_8)).getAsJsonObject();
                assertEquals(6, event.size());
                UUID eventId = UUID.fromString(event.get("eventId").getAsString());
                assertEquals(4, eventId.version());
                assertEquals("lobby-west", event.get("source").getAsString());
                assertEquals("2026-11-07T09:00:00Z", event.get("ts").getAsString());
                assertEquals("employee-001", event.get("employee").getAsString());
                assertEquals("hotel-west", event.get("building").getAsString());
                assertEquals(type, event.get("type").getAsString());

                output.reset();
                assertEquals(0, run(settings, input), errors.toString(StandardCharsets.UTF_8));
                JsonObject secondEvent = JsonParser.parseString(output.toString(StandardCharsets.UTF_8)).getAsJsonObject();
                assertNotEquals(event.remove("eventId"), secondEvent.remove("eventId"));
                assertEquals(event, secondEvent);
            } finally {
                buildingService.stop(0);
            }
        } finally {
            employeeService.stop(0);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"building\":17}", "{\"building\":\"hotel-west\"}", "{building:\"hotel-001\"}",
            "{\"building\":\" \",\"source\":\"lobby-west\",\"employeeServiceUrl\":\"http://localhost\",\"buildingServiceUrl\":\"http://localhost\"}",
            "{\"building\":\"hotel-west\",\"source\":\"lobby-west\",\"employeeServiceUrl\":\"ftp://localhost\",\"buildingServiceUrl\":\"http://localhost\"}",
            "{\"building\":\"hotel-west\",\"source\":\"lobby-west\",\"employeeServiceUrl\":\"http://localhost\",\"buildingServiceUrl\":\"http://localhost/?a=b\"}"})
    void rejectsInvalidConfigurationWithoutPrintingAnEvent(String configuration) throws IOException {
        assertEquals(1, run(writeConfiguration(configuration), "employee-001;in"));
        assertEquals(0, output.size());
        assertTrue(errors.toString(StandardCharsets.UTF_8).startsWith("Tracking simulation failed:"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "17", "\"\"", "\" \""})
    void rejectsAnInvalidSourceWithoutPrintingAnEvent(String source) throws IOException {
        JsonObject settings = JsonParser.parseString(configuration("http://localhost:8081", "http://localhost:8083"))
                .getAsJsonObject();
        settings.add("source", JsonParser.parseString(source));
        assertEquals(1, run(writeConfiguration(settings.toString()), "employee-001;in"));
        assertEquals(0, output.size());
        String error = errors.toString(StandardCharsets.UTF_8);
        assertTrue(error.contains("source"), error);
    }

    @Test
    void requiresAnExplicitSourceInTheConfiguration() throws IOException {
        JsonObject settings = JsonParser.parseString(configuration("http://localhost:8081", "http://localhost:8083"))
                .getAsJsonObject();
        settings.remove("source");
        assertEquals(1, run(writeConfiguration(settings.toString()), "employee-001;in"));
        assertEquals(0, output.size());
        String error = errors.toString(StandardCharsets.UTF_8);
        assertTrue(error.contains("'source'"), error);
    }

    @ParameterizedTest
    @CsvSource(value = {
            "employee-001;unknown|Tracking type must be",
            "employee-001|Expected simulated input",
            ";in|Employee id is required"
    }, delimiter = '|')
    void rejectsInvalidDeviceInputWithoutPrintingAnEvent(String input, String message) throws IOException {
        assertEquals(1, run(writeConfiguration(configuration("http://127.0.0.1:8081", "http://127.0.0.1:8083")), input));
        assertEquals(0, output.size());
        String error = errors.toString(StandardCharsets.UTF_8);
        assertTrue(error.contains(message), error);
    }

    @ParameterizedTest
    @CsvSource(value = {
            "404|{\"code\":\"employee_not_found\"}|Employee not found",
            "200|{\"id\":\"employee-001\",\"active\":false}|Employee is inactive",
            "200|{\"id\":\"different-employee\",\"active\":true}|invalid lookup response",
            "200|{\"id\":\"employee-001\",\"active\":\"true\"}|invalid lookup response",
            "404|Not Found|invalid lookup response",
            "401|{}|Employee API rejected the credentials",
            "503|{}|Employee API returned HTTP 503"
    }, delimiter = '|')
    void rejectsEmployeeLookupFailuresBeforeCheckingTheBuilding(int status, String body, String message) throws IOException {
        HttpServer employeeService = startApi(EMPLOYEE_PATH, EMPLOYEE_TOKEN, status, body, new AtomicInteger());
        try {
            var buildingRequests = new AtomicInteger();
            HttpServer buildingService = startApi(BUILDING_PATH, BUILDING_TOKEN, 200, ACTIVE_BUILDING, buildingRequests);
            try {
                assertRejected(url(employeeService), url(buildingService), message);
                assertEquals(0, buildingRequests.get());
            } finally {
                buildingService.stop(0);
            }
        } finally {
            employeeService.stop(0);
        }
    }

    @Test
    void rejectsAnEventWhenTheBuildingApiIsUnreachable() throws IOException {
        HttpServer employeeService = startApi(EMPLOYEE_PATH, EMPLOYEE_TOKEN, 200, ACTIVE_EMPLOYEE, new AtomicInteger());
        try {
            HttpServer buildingService = startApi(BUILDING_PATH, BUILDING_TOKEN, 200, ACTIVE_BUILDING, new AtomicInteger());
            String buildingUrl = url(buildingService);
            buildingService.stop(0);
            assertRejected(url(employeeService), buildingUrl, "Could not reach the Building API");
        } finally {
            employeeService.stop(0);
        }
    }

    @Test
    void reportsAMissingConfigurationFile() {
        assertEquals(1, run(directory.resolve("missing.json"), "employee-001;in"));
        assertEquals(0, output.size());
        assertTrue(errors.toString(StandardCharsets.UTF_8).contains("missing.json"));
    }

    private Path writeConfiguration(String json) throws IOException {
        return Files.writeString(directory.resolve("configuration.json"), json, StandardCharsets.UTF_8);
    }

    private int run(Path configuration, String input) {
        return Main.run(new String[]{configuration.toString(), input},
                new PrintStream(output, true, StandardCharsets.UTF_8),
                new PrintStream(errors, true, StandardCharsets.UTF_8), clock, ENVIRONMENT::get);
    }

    private void assertRejected(String employeeUrl, String buildingUrl, String message) throws IOException {
        assertEquals(1, run(writeConfiguration(configuration(employeeUrl, buildingUrl)), "employee-001;in"));
        assertEquals(0, output.size());
        String error = errors.toString(StandardCharsets.UTF_8);
        assertTrue(error.contains(message), error);
        assertFalse(error.contains(EMPLOYEE_TOKEN));
        assertFalse(error.contains(BUILDING_TOKEN));
    }

    private static String configuration(String employeeUrl, String buildingUrl) {
        return """
                {
                  "building": "hotel-west",
                  "source": "lobby-west",
                  "employeeServiceUrl": "%s",
                  "buildingServiceUrl": "%s"
                }
                """.formatted(employeeUrl, buildingUrl);
    }

    private static HttpServer startApi(String path, String token, int status, String body, AtomicInteger requests)
            throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                requests.incrementAndGet();
                boolean matches = "GET".equals(exchange.getRequestMethod())
                        && path.equals(exchange.getRequestURI().getRawPath())
                        && ("Bearer " + token).equals(exchange.getRequestHeaders().getFirst("Authorization"));
                byte[] payload = (matches ? body : "{}").getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(matches ? status : 400, payload.length);
                exchange.getResponseBody().write(payload);
            }
        });
        server.start();
        return server;
    }

    private static String url(HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }
}
