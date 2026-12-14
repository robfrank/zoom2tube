package dev.robfrank.zoom2tube.domain;

import java.net.URI;
import java.time.Instant;

public record RecordingFile(String id, String fileType, String view, Instant start, Instant end,
        boolean completed, URI downloadUrl, long size) {
}
