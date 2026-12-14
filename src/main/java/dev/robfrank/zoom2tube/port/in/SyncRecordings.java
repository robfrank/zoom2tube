package dev.robfrank.zoom2tube.port.in;

public interface SyncRecordings {

    SyncReport sync(SyncRequest request, SyncProgress progress);
}
