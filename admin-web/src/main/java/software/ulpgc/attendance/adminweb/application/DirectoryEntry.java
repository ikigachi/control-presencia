package software.ulpgc.attendance.adminweb.application;

public record DirectoryEntry(String id, String name, boolean active, String registeredAt, String deactivatedAt) {
}
