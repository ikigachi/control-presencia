package software.ulpgc.attendance.archive.application.ports.output;

import software.ulpgc.attendance.application.domain.model.CapturedPunch;

import java.io.IOException;

public interface CapturedPunchStore {
    void save(CapturedPunch punch) throws IOException;
}
