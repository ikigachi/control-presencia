package software.ulpgc.attendance.adminweb.application;

import java.io.IOException;
import java.util.List;

public interface DirectoryClient {
    List<DirectoryEntry> list() throws IOException, InterruptedException;

    DirectoryEntry register(String id, String name) throws IOException, InterruptedException;

    DirectoryEntry deactivate(String id) throws IOException, InterruptedException;
}
