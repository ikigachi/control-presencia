package software.ulpgc.attendance.archive.infrastructure.adapters.output;

import software.ulpgc.attendance.archive.application.domain.model.ArchivedPunch;
import software.ulpgc.attendance.archive.application.domain.model.LocatedPunch;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

public final class JsonlPunchReader {
    private final JsonlPunchArchive archive;

    public JsonlPunchReader(Path root) {
        archive = new JsonlPunchArchive(root);
    }

    public List<ArchivedPunch> readAll() throws IOException {
        return archive.scanComplete().records().stream().map(LocatedPunch::record).toList();
    }

    public List<LocatedPunch> readContiguousPrefix() throws IOException {
        return archive.scan().contiguousPrefix();
    }
}
