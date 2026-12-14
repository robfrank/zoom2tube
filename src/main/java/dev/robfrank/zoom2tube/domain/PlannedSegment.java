package dev.robfrank.zoom2tube.domain;

import java.util.Set;

public record PlannedSegment(Set<String> fileIds, boolean ready, RecordingFile chosen, VideoDetails details) {
}
