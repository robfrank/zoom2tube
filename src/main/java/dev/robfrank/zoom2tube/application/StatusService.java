package dev.robfrank.zoom2tube.application;

import dev.robfrank.zoom2tube.domain.SyncState;
import dev.robfrank.zoom2tube.port.in.ShowStatus;
import dev.robfrank.zoom2tube.port.out.SyncStateStore;

public final class StatusService implements ShowStatus {

    private final SyncStateStore store;

    public StatusService(SyncStateStore store) {
        this.store = store;
    }

    @Override
    public SyncState status() {
        return store.load();
    }
}
