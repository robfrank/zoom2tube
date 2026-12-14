package dev.robfrank.zoom2tube.domain;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

/** A Zoom meeting and its recording files; {@code zone} is null when Zoom reports none. */
public record Meeting(String uuid, String topic, Instant start, ZoneId zone, List<RecordingFile> files) {
}
