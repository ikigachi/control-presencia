package software.ulpgc.attendance.adminweb.infrastructure.adapters.input;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

record AdminResources(String layout, String row, String deactivateForm, String styles, String script) {
    static AdminResources load() throws IOException {
        return new AdminResources(read("index.html"), read("directory-row.html"),
                read("deactivate-form.html"), read("styles.css"), read("filter.js"));
    }

    private static String read(String name) throws IOException {
        try (var stream = AdminResources.class.getResourceAsStream("/admin-web/" + name)) {
            if (stream == null)
                throw new IOException("Missing administration resource: " + name);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
