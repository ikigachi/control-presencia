package software.ulpgc.attendance.storer.infrastructure.adapters.output;

import software.ulpgc.attendance.application.domain.model.CapturedPunch;
import software.ulpgc.attendance.archive.application.ports.output.CapturedPunchStore;

import java.io.IOException;

public final class RecoveringPunchStore implements CapturedPunchStore {
    private final StoreOpener opener;
    private CapturedPunchStore store;

    public RecoveringPunchStore(StoreOpener opener) throws IOException {
        this.opener = opener;
        this.store = opener.open();
    }

    @Override
    public void save(CapturedPunch punch) throws IOException {
        if (store == null)
            store = opener.open();
        try {
            store.save(punch);
        } catch (IOException e) {
            store = null;
            throw e;
        }
    }

    @FunctionalInterface
    public interface StoreOpener {
        CapturedPunchStore open() throws IOException;
    }
}
