package software.ulpgc.attendance.adminweb.infrastructure.adapters.input;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import software.ulpgc.attendance.adminweb.infrastructure.AdminDirectory;
import software.ulpgc.attendance.adminweb.infrastructure.adapters.input.AdminController.Action;
import software.ulpgc.attendance.adminweb.infrastructure.adapters.input.AdminController.Response;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

final class AdminHandler implements HttpHandler {
    private static final String HTML = "text/html; charset=UTF-8";
    private static final String TEXT = "text/plain; charset=UTF-8";
    private final AdminController controller;
    private final AdminResources resources;
    private final AdminDirectory directory;
    private final String registerPath;
    private final String deactivatePath;

    AdminHandler(AdminDirectory directory, AdminController controller, AdminResources resources) {
        this.directory = directory;
        this.controller = controller;
        this.resources = resources;
        registerPath = "/" + directory.plural() + "/register";
        deactivatePath = "/" + directory.plural() + "/deactivate";
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            exchange.getResponseHeaders().set("Content-Security-Policy",
                    "default-src 'self'; base-uri 'none'; frame-ancestors 'none'; form-action 'self'");
            exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");

            switch (exchange.getRequestURI().getPath()) {
                case "/" -> {
                    if ("GET".equals(exchange.getRequestMethod()))
                        send(exchange, controller.directory(notice(exchange)));
                    else
                        rejectMethod(exchange, "GET");
                }
                case "/styles.css" -> serveAsset(exchange, "text/css; charset=UTF-8", resources.styles());
                case "/filter.js" -> serveAsset(exchange, "text/javascript; charset=UTF-8", resources.script());
                default -> {
                    String path = exchange.getRequestURI().getPath();
                    if (registerPath.equals(path))
                        submit(exchange, Action.REGISTER);
                    else if (deactivatePath.equals(path))
                        submit(exchange, Action.DEACTIVATE);
                    else
                        send(exchange, 404, TEXT, "Page not found.");
                }
            }
        }
    }

    private void submit(HttpExchange exchange, Action action) throws IOException {
        if (!"POST".equals(exchange.getRequestMethod())) {
            rejectMethod(exchange, "POST");
            return;
        }
        AdminForm form;
        try {
            form = AdminForm.read(exchange);
        } catch (IllegalArgumentException e) {
            send(exchange, controller.invalidSubmission());
            return;
        }
        send(exchange, controller.submit(form, action));
    }

    private static void serveAsset(HttpExchange exchange, String contentType, String contents) throws IOException {
        if ("GET".equals(exchange.getRequestMethod()))
            send(exchange, 200, contentType, contents);
        else
            rejectMethod(exchange, "GET");
    }

    private String notice(HttpExchange exchange) {
        return switch (String.valueOf(exchange.getRequestURI().getRawQuery())) {
            case "notice=registered" -> directory.title() + " registered.";
            case "notice=deactivated" -> directory.title() + " deactivated.";
            default -> "";
        };
    }

    private static void rejectMethod(HttpExchange exchange, String allowed) throws IOException {
        exchange.getResponseHeaders().set("Allow", allowed);
        send(exchange, 405, TEXT, "Use " + allowed + " for this resource.");
    }

    private static void send(HttpExchange exchange, Response response) throws IOException {
        if (response.location() != null) {
            exchange.getResponseHeaders().set("Location", response.location());
            exchange.sendResponseHeaders(response.status(), -1);
        } else {
            send(exchange, response.status(), HTML, response.html());
        }
    }

    private static void send(HttpExchange exchange, int status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }
}
