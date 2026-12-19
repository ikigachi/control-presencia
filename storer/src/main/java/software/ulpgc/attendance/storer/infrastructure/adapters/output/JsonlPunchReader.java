package software.ulpgc.attendance.storer.infrastructure.adapters.output;

import software.ulpgc.attendance.storer.application.domain.model.ArchivedPunch;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

public final class JsonlPunchReader {
    private final JsonlPunchArchive archive;

    public JsonlPunchReader(Path root) {
        archive = new JsonlPunchArchive(root);
    }

    public List<ArchivedPunch> readAll() throws IOException {
        return archive.scan().records();
    }
}
