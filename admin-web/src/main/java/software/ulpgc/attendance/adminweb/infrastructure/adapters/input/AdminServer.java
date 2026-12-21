package software.ulpgc.attendance.adminweb.infrastructure.adapters.input;

import com.sun.net.httpserver.BasicAuthenticator;
import com.sun.net.httpserver.HttpServer;
import software.ulpgc.attendance.adminweb.application.DirectoryClient;
import software.ulpgc.attendance.adminweb.infrastructure.AdminDirectory;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class AdminServer implements AutoCloseable {
    private final HttpServer server;
    private final ExecutorService requests;

    public AdminServer(AdminDirectory directory, DirectoryClient client, String password, int port) throws IOException {
        this(directory, client, password, "127.0.0.1", port);
    }

    public AdminServer(AdminDirectory directory, DirectoryClient client, String password, String host, int port) throws IOException {
        if (password == null || password.isBlank())
            throw new IllegalArgumentException("ATTENDANCE_ADMIN_WEB_PASSWORD must be set");

        byte[] expectedPassword = password.getBytes(StandardCharsets.UTF_8);
        var resources = AdminResources.load();
        var page = new AdminPage(directory, resources);
        var controller = new AdminController(directory, client, page, UUID.randomUUID().toString());
        var handler = new AdminHandler(directory, controller, resources);
        server = HttpServer.create(new InetSocketAddress(host, port), 0);
        requests = Executors.newFixedThreadPool(4);
        server.setExecutor(requests);
        server.createContext("/", handler).setAuthenticator(new BasicAuthenticator(
                directory.title() + " administration", StandardCharsets.UTF_8) {
            @Override
            public boolean checkCredentials(String username, String suppliedPassword) {
                return "admin".equals(username) && MessageDigest.isEqual(expectedPassword,
                        suppliedPassword.getBytes(StandardCharsets.UTF_8));
            }
        });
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
}
