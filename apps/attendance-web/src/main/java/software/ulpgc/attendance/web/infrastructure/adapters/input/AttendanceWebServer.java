package software.ulpgc.attendance.web.infrastructure.adapters.input;

import com.sun.net.httpserver.BasicAuthenticator;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import software.ulpgc.attendance.web.infrastructure.adapters.output.HttpJsonClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.security.MessageDigest;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static java.nio.charset.StandardCharsets.UTF_8;

public final class AttendanceWebServer implements AutoCloseable {
    private final HttpServer server;
    private final ExecutorService requests;
    private final AttendanceApiHandler api;

    public AttendanceWebServer(HttpJsonClient attendance, HttpJsonClient tracking, Map<String, HttpJsonClient> directories,
                               String password, int port) throws IOException {
        this(attendance, tracking, directories, password, "127.0.0.1", port);
    }

    public AttendanceWebServer(HttpJsonClient attendance, HttpJsonClient tracking, Map<String, HttpJsonClient> directories,
                               String password, String host, int port) throws IOException {
        var authenticator = adminAuthenticator(password);
        api = new AttendanceApiHandler(attendance, tracking, directories);
        server = HttpServer.create(new InetSocketAddress(host, port), 0);
        requests = Executors.newVirtualThreadPerTaskExecutor();
        server.setExecutor(requests);
        server.createContext("/", this::handleRequest).setAuthenticator(authenticator);
    }

    public void start() {
        server.start();
    }

    public int port() {
        return server.getAddress().getPort();
    }

    @Override
    public void close() {
        try {
            server.stop(0);
        } finally {
            requests.shutdownNow();
        }
    }

    private static BasicAuthenticator adminAuthenticator(String password) {
        if (password == null || password.isBlank())
            throw new IllegalArgumentException("ATTENDANCE_ADMIN_WEB_PASSWORD must be set");
        byte[] expectedPassword = password.getBytes(UTF_8);
        return new BasicAuthenticator("Hotel Staff", UTF_8) {
            @Override
            public boolean checkCredentials(String username, String suppliedPassword) {
                return "admin".equals(username) && MessageDigest.isEqual(expectedPassword, suppliedPassword.getBytes(UTF_8));
            }
        };
    }

    private void handleRequest(HttpExchange exchange) throws IOException {
        try (exchange) {
            var headers = exchange.getResponseHeaders();
            headers.set("Cache-Control", "no-store");
            headers.set("Content-Security-Policy",
                    "default-src 'self'; base-uri 'none'; frame-ancestors 'none'; form-action 'self'");
            headers.set("X-Content-Type-Options", "nosniff");
            String path = exchange.getRequestURI().getPath();
            if (path.startsWith("/api/"))
                api.handle(exchange, path);
            else
                WebResources.serve(exchange, path);
        }
    }
}
