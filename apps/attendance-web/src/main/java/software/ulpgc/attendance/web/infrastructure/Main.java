package software.ulpgc.attendance.web.infrastructure;

import software.ulpgc.attendance.web.infrastructure.adapters.input.AttendanceWebServer;
import software.ulpgc.attendance.web.infrastructure.adapters.output.HttpJsonClient;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

public final class Main {
    public static void main(String[] args) {
        if (args.length != 2) {
            System.err.println("Usage: attendance-web <attendance-service-url> <port>");
            System.exit(1);
        }
        try {
            start(URI.create(args[0]), Integer.parseInt(args[1]));
        } catch (IOException | IllegalArgumentException e) {
            System.err.println("Could not start attendance web: " + e.getMessage());
            System.exit(1);
        }
    }

    private static void start(URI serviceUrl, int port) throws IOException {
        if (port < 1 || port > 65535)
            throw new IllegalArgumentException("Port must be between 1 and 65535");
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        try {
            String token = System.getenv("ATTENDANCE_ADMIN_TOKEN");
            if (token == null || token.isBlank())
                throw new IllegalArgumentException("ATTENDANCE_ADMIN_TOKEN must be set");
            var attendance = new HttpJsonClient(http, serviceUrl, token);
            String host = System.getenv().getOrDefault("ATTENDANCE_BIND_HOST", "127.0.0.1");
            var server = new AttendanceWebServer(attendance, tracking(http), directories(http),
                    System.getenv("ATTENDANCE_ADMIN_WEB_PASSWORD"), host, port);
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                server.close();
                http.close();
            }));
            server.start();
            System.out.printf("Attendance web is listening on http://127.0.0.1:%d/schedules%n", server.port());
        } catch (IOException | RuntimeException e) {
            http.close();
            throw e;
        }
    }

    private static HttpJsonClient tracking(HttpClient http) {
        String token = System.getenv("TRACKING_SUBMISSION_TOKEN");
        if (token == null || token.isBlank())
            return null;
        String url = System.getenv().getOrDefault("ATTENDANCE_TRACKING_SERVICE_URL", "http://127.0.0.1:8085");
        return new HttpJsonClient(http, URI.create(url), token, Duration.ofSeconds(20));
    }

    private static Map<String, HttpJsonClient> directories(HttpClient http) {
        var clients = new HashMap<String, HttpJsonClient>();
        addDirectory(clients, http, "/api/employees", "EMPLOYEE", 8081);
        addDirectory(clients, http, "/api/buildings", "BUILDING", 8083);
        return clients;
    }

    private static void addDirectory(Map<String, HttpJsonClient> clients, HttpClient http, String path,
                                     String name, int defaultPort) {
        String token = System.getenv("ATTENDANCE_" + name + "_API_TOKEN");
        if (token == null || token.isBlank())
            return;
        String url = System.getenv().getOrDefault("ATTENDANCE_" + name + "_SERVICE_URL", "http://127.0.0.1:" + defaultPort);
        clients.put(path, new HttpJsonClient(http, URI.create(url), token));
    }
}
