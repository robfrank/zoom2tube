package dev.robfrank.zoom2tube.port.in;

import java.util.List;

/** Titles by outcome; {@code stoppedBecause} is null unless the run was cut short. */
public record SyncReport(List<String> uploaded, List<String> wouldUpload, List<String> failed, List<String> waiting,
        String stoppedBecause) {

    public boolean hasErrors() {
        return !failed.isEmpty() || stoppedBecause != null;
    }
}
