package software.ulpgc.attendance.adminweb.infrastructure.adapters.input;

import software.ulpgc.attendance.adminweb.application.DirectoryEntry;
import software.ulpgc.attendance.adminweb.infrastructure.AdminDirectory;

import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class AdminPage {
    private static final Pattern SLOT = Pattern.compile("\\{\\{([a-zA-Z]+)}}");
    private final AdminDirectory directory;
    private final String layout;
    private final String row;
    private final String deactivateForm;

    AdminPage(AdminDirectory directory, AdminResources resources) {
        this.directory = directory;
        layout = resources.layout();
        row = resources.row();
        deactivateForm = resources.deactivateForm();
    }

    String render(List<DirectoryEntry> records, String formToken, String notice, String error, RegistrationDraft draft) {
        return render(records, formToken, notice, error, true, draft);
    }

    String renderUnavailable(String formToken, String notice, String error, RegistrationDraft draft) {
        return render(List.of(), formToken, notice,
                error == null || error.isBlank() ? "The " + directory.singular() + " directory is unavailable." : error,
                false, draft);
    }

    private String render(List<DirectoryEntry> records, String formToken, String notice, String error, boolean available,
                          RegistrationDraft draft) {
        StringBuilder rows = new StringBuilder();
        int active = 0;
        for (DirectoryEntry entry : records) {
            String action = "";
            if (entry.active()) {
                active++;
                action = fill(deactivateForm, Map.of(
                        "id", escape(entry.id()), "formToken", formToken, "plural", directory.plural()));
            }
            rows.append(fill(row, Map.of(
                    "id", escape(entry.id()),
                    "name", escape(entry.name()),
                    "state", entry.active() ? "active" : "inactive",
                    "status", entry.active() ? "Active" : "Inactive",
                    "registered", escape(entry.registeredAt()),
                    "deactivated", entry.deactivatedAt() == null ? "—" : escape(entry.deactivatedAt()),
                    "action", action)));
        }
        boolean hasError = error != null && !error.isEmpty();
        var values = new HashMap<>(Map.of(
                "formToken", formToken,
                "rows", rows.toString(),
                "total", available ? Integer.toString(records.size()) : "—",
                "active", available ? Integer.toString(active) : "—",
                "inactive", available ? Integer.toString(records.size() - active) : "—",
                "notice", escape(notice),
                "noticeHidden", notice.isEmpty() ? "hidden" : "",
                "error", hasError ? escape(error) : "",
                "errorHidden", hasError ? "" : "hidden",
                "emptyHidden", available && records.isEmpty() ? "" : "hidden"));
        values.put("draftId", escape(draft.id()));
        values.put("draftName", escape(draft.name()));
        values.put("title", directory.title());
        values.put("singular", directory.singular());
        values.put("plural", directory.plural());
        values.put("pluralTitle", directory.title() + "s");
        values.put("withArticle", directory.withArticle());
        values.put("exampleId", escape(directory.exampleId()));
        values.put("exampleName", escape(directory.exampleName()));
        values.put("nameLabel", escape(directory.nameLabel()));
        return fill(layout, values);
    }

    private static String fill(String template, Map<String, String> values) {
        return SLOT.matcher(template).replaceAll(match -> Matcher.quoteReplacement(values.get(match.group(1))));
    }

    private static String escape(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    record RegistrationDraft(String id, String name) {
        static final RegistrationDraft EMPTY = new RegistrationDraft("", "");
    }
}
