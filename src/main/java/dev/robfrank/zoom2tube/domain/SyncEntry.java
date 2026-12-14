package dev.robfrank.zoom2tube.domain;

import java.time.Instant;

public record SyncEntry(String fileId, String meetingUuid, Instant meetingStart,
        Instant segmentStart, String title, SyncStatus status,
        String videoId, String lastError, Instant attemptedAt) {
}
