package dev.robfrank.zoom2tube.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

public record SyncState(LocalDate startDate, Instant lastListing, Map<String, SyncEntry> entries) {

    public static SyncState empty() {
        return new SyncState(null, null, new LinkedHashMap<>());
    }
}
