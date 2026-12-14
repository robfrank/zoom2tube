package dev.robfrank.zoom2tube.port.in;

/** Told about each upload as it happens. */
public interface SyncProgress {

    void started(String title);

    void finished(String title, String videoId);

    void failed(String title, String reason);
}
