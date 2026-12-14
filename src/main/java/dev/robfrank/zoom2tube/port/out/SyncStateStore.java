package dev.robfrank.zoom2tube.port.out;

import dev.robfrank.zoom2tube.domain.SyncState;

public interface SyncStateStore {

    SyncState load();

    void save(SyncState state);

    /** Fails when another run holds the lock. */
    Lock lock();

    interface Lock extends AutoCloseable {

        @Override
        void close();
    }
}
