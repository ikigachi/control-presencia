package software.ulpgc.attendance.adminweb.infrastructure;

import java.util.Locale;

public enum AdminDirectory {
    EMPLOYEES("Employee", "an employee", "employee-001", "Example Employee", "Full name"),
    BUILDINGS("Building", "a building", "hotel-001", "Example Hotel", "Building name");

    private final String title;
    private final String withArticle;
    private final String exampleId;
    private final String exampleName;
    private final String nameLabel;

    AdminDirectory(String title, String withArticle, String exampleId, String exampleName, String nameLabel) {
        this.title = title;
        this.withArticle = withArticle;
        this.exampleId = exampleId;
        this.exampleName = exampleName;
        this.nameLabel = nameLabel;
    }

    public String title() { return title; }
    public String singular() { return title.toLowerCase(Locale.ROOT); }
    public String plural() { return name().toLowerCase(Locale.ROOT); }
    public String withArticle() { return withArticle; }
    public String exampleId() { return exampleId; }
    public String exampleName() { return exampleName; }
    public String nameLabel() { return nameLabel; }
}
