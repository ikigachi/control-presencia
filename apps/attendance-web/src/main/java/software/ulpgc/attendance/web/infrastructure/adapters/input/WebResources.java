package software.ulpgc.attendance.web.infrastructure.adapters.input;

import com.sun.net.httpserver.HttpExchange;

import java.io.IOException;

final class WebResources {
    private static final String HTML = "text/html; charset=UTF-8";
    private static final String JAVASCRIPT = "text/javascript; charset=UTF-8";

    private WebResources() {
    }

    static void serve(HttpExchange exchange, String path) throws IOException {
        switch (path) {
            case "/", "/schedules" -> serveFile(exchange, "/index.html", HTML);
            case "/clock" -> serveFile(exchange, "/clock.html", HTML);
            case "/history" -> serveFile(exchange, "/history.html", HTML);
            case "/styles.css" -> serveFile(exchange, path, "text/css; charset=UTF-8");
            case "/schedules.js", "/assignments.js", "/punches.js", "/punch-submission.js",
                    "/attendance-notifications.js", "/web.js", "/history.js" -> serveFile(exchange, path, JAVASCRIPT);
            case "/mediterranean-hotel.webp" -> serveFile(exchange, path, "image/webp");
            case "/icons.svg" -> serveFile(exchange, path, "image/svg+xml");
            default -> WebResponses.error(exchange, 404, "Page not found.");
        }
    }

    private static void serveFile(HttpExchange exchange, String file, String contentType) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) {
            WebResponses.methodNotAllowed(exchange, "GET");
            return;
        }
        try (var stream = WebResources.class.getResourceAsStream("/attendance-web" + file)) {
            if (stream == null) {
                WebResponses.error(exchange, 500, "The requested web resource is missing.");
                return;
            }
            WebResponses.send(exchange, 200, contentType, stream.readAllBytes());
        }
    }
}
