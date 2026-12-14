package dev.robfrank.zoom2tube.domain;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** Decides which videos a meeting yields: one per recording segment. */
public final class SegmentPlanner {

    private static final List<String> VIEW_PREFERENCE = List.of("shared_screen_with_speaker_view",
            "shared_screen_with_gallery_view", "active_speaker", "gallery_view", "shared_screen");
    private static final int MAX_TITLE = 100;

    private record Span(Instant start, Instant end) {
    }

    private SegmentPlanner() {
    }

    public static List<PlannedSegment> plan(Meeting meeting, ZoneId fallbackZone) {
        Map<Span, List<RecordingFile>> segments = meeting.files().stream()
                .filter(f -> "MP4".equalsIgnoreCase(f.fileType()))
                .collect(Collectors.groupingBy(f -> new Span(f.start(), f.end()),
                        () -> new TreeMap<>(Comparator.comparing(Span::start).thenComparing(Span::end)),
                        Collectors.toList()));
        ZoneId zone = meeting.zone() != null ? meeting.zone() : fallbackZone;
        List<PlannedSegment> planned = new ArrayList<>();
        int part = 0;
        for (var segment : segments.entrySet()) {
            part++;
            List<RecordingFile> files = segment.getValue();
            RecordingFile chosen = files.stream()
                    .min(Comparator.comparingInt(SegmentPlanner::rank).thenComparing(RecordingFile::id))
                    .orElseThrow();
            planned.add(new PlannedSegment(
                    files.stream().map(RecordingFile::id).collect(Collectors.toSet()),
                    files.stream().allMatch(RecordingFile::completed),
                    chosen,
                    details(meeting, chosen, zone, segments.size() > 1 ? part : 0)));
        }
        return planned;
    }

    private static int rank(RecordingFile file) {
        int index = file.view() == null ? -1 : VIEW_PREFERENCE.indexOf(file.view().replace("(CC)", ""));
        return index < 0 ? VIEW_PREFERENCE.size() : index;
    }

    private static VideoDetails details(Meeting meeting, RecordingFile chosen, ZoneId zone, int part) {
        String suffix = " - " + DateTimeFormatter.ISO_LOCAL_DATE.format(meeting.start().atZone(zone))
                + (part > 0 ? " (part " + part + ")" : "");
        String topic = meeting.topic() == null ? "" : clean(meeting.topic()).strip();
        if (topic.isEmpty()) {
            topic = "Zoom meeting";
        }
        String marker = "zoom-id:" + chosen.id();
        String description = "Recorded "
                + DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").format(chosen.start().atZone(zone))
                + " " + zone.getId() + ", " + Duration.between(chosen.start(), chosen.end()).toMinutes()
                + " minutes\n" + marker;
        return new VideoDetails(cut(topic, MAX_TITLE - suffix.length()) + suffix, description, marker);
    }

    private static String clean(String text) {
        return text.replace("<", "").replace(">", "");
    }

    /** Cuts to at most {@code max} chars without splitting a surrogate pair. */
    private static String cut(String text, int max) {
        if (text.length() <= max) {
            return text;
        }
        int end = Character.isHighSurrogate(text.charAt(max - 1)) ? max - 1 : max;
        return text.substring(0, end).strip();
    }
}
