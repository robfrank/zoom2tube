package dev.robfrank.zoom2tube.application;

import dev.robfrank.zoom2tube.domain.Meeting;
import dev.robfrank.zoom2tube.domain.PlannedSegment;
import dev.robfrank.zoom2tube.domain.SegmentPlanner;
import dev.robfrank.zoom2tube.domain.SyncEntry;
import dev.robfrank.zoom2tube.domain.SyncState;
import dev.robfrank.zoom2tube.domain.SyncStatus;
import dev.robfrank.zoom2tube.port.in.SyncRecordings;
import dev.robfrank.zoom2tube.port.in.SyncReport;
import dev.robfrank.zoom2tube.port.in.SyncRequest;
import dev.robfrank.zoom2tube.port.out.AuthFailedException;
import dev.robfrank.zoom2tube.port.out.PublishLimitException;
import dev.robfrank.zoom2tube.port.out.PublishedVideo;
import dev.robfrank.zoom2tube.port.out.RecordingSource;
import dev.robfrank.zoom2tube.port.out.SyncStateStore;
import dev.robfrank.zoom2tube.port.out.VideoPublisher;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public final class SyncService implements SyncRecordings {

    private static final int MAX_DAYS_PER_REQUEST = 30;
    private static final int OVERLAP_DAYS = 7;

    private final RecordingSource source;
    private final VideoPublisher publisher;
    private final SyncStateStore store;
    private final Clock clock;
    private final Path workDir;

    private record Ready(PlannedSegment segment, String key) {
    }

    public SyncService(RecordingSource source, VideoPublisher publisher, SyncStateStore store, Clock clock,
            Path workDir) {
        this.source = source;
        this.publisher = publisher;
        this.store = store;
        this.clock = clock;
        this.workDir = workDir;
    }

    @Override
    public SyncReport sync(SyncRequest request) {
        if (request.dryRun()) {
            return run(request);
        }
        try (var lock = store.lock()) {
            return run(request);
        }
    }

    private SyncReport run(SyncRequest request) {
        SyncState loaded = store.load();
        Map<String, SyncEntry> entries = new LinkedHashMap<>(loaded.entries());
        Instant now = clock.instant();
        LocalDate today = day(now);
        LocalDate startDate = loaded.startDate() != null ? loaded.startDate() : today;
        if (request.since() != null && request.since().isBefore(startDate)) {
            startDate = request.since();
        }
        // Stored before listing, so a failed first run does not move the start date forward.
        if (!request.dryRun()) {
            store.save(new SyncState(startDate, loaded.lastListing(), entries));
        }

        LocalDate from = listingStart(loaded.lastListing(), entries, startDate, request.since());
        List<Meeting> meetings = list(from, today);

        List<String> uploaded = new ArrayList<>();
        List<String> wouldUpload = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        List<String> waiting = new ArrayList<>();
        List<Ready> ready = new ArrayList<>();
        Set<String> listed = new HashSet<>();

        for (Meeting meeting : meetings) {
            List<PlannedSegment> segments = SegmentPlanner.plan(meeting, clock.getZone());
            Set<String> meetingFiles = segments.stream()
                    .flatMap(segment -> segment.fileIds().stream())
                    .collect(Collectors.toSet());
            listed.addAll(meetingFiles);
            for (PlannedSegment segment : segments) {
                List<String> earlier = earlierKeys(meeting, segment, meetingFiles, entries);
                if (earlier.stream().anyMatch(k -> entries.get(k).status() == SyncStatus.UPLOADED)) {
                    listed.addAll(earlier);
                    continue;
                }
                String key = track(meeting, segment, earlier, entries);
                listed.add(key);
                if (segment.ready()) {
                    ready.add(new Ready(segment, key));
                } else {
                    waiting.add(segment.details().title());
                }
            }
        }
        markGone(entries, listed, from, today, failed);
        ready.sort(Comparator.comparing(r -> r.segment().chosen().start()));

        if (request.dryRun()) {
            ready.forEach(r -> wouldUpload.add(r.segment().details().title()));
            return new SyncReport(uploaded, wouldUpload, failed, waiting, null);
        }

        SyncState state = new SyncState(startDate, now, entries);
        store.save(state);
        String stoppedBecause = null;
        for (Ready next : ready) {
            String id = next.key();
            String title = next.segment().details().title();
            try {
                PublishedVideo video = publish(next.segment(), id, state);
                boolean unlisted = "unlisted".equals(video.privacy());
                String problem = unlisted ? null : "YouTube set privacy to " + video.privacy();
                update(state, id, SyncStatus.UPLOADED, video.videoId(), problem);
                (unlisted ? uploaded : failed).add(title);
            } catch (PublishLimitException e) {
                update(state, id, SyncStatus.PENDING, null, e.getMessage());
                stoppedBecause = e.getMessage();
                break;
            } catch (AuthFailedException e) {
                throw e;
            } catch (RuntimeException e) {
                update(state, id, SyncStatus.FAILED, null, e.getMessage());
                failed.add(title);
            }
        }
        return new SyncReport(uploaded, wouldUpload, failed, waiting, stoppedBecause);
    }

    private static LocalDate listingStart(Instant lastListing, Map<String, SyncEntry> entries, LocalDate startDate,
            LocalDate since) {
        LocalDate from = startDate;
        if (lastListing != null) {
            from = entries.values().stream()
                    .filter(SyncService::unfinished)
                    .map(e -> day(e.meetingStart()))
                    .reduce(day(lastListing).minusDays(OVERLAP_DAYS), (a, b) -> a.isBefore(b) ? a : b);
        }
        if (since != null && since.isBefore(from)) {
            from = since;
        }
        return from.isBefore(startDate) ? startDate : from;
    }

    private List<Meeting> list(LocalDate from, LocalDate to) {
        List<Meeting> meetings = new ArrayList<>();
        for (LocalDate start = from; !start.isAfter(to); start = start.plusDays(MAX_DAYS_PER_REQUEST)) {
            LocalDate end = start.plusDays(MAX_DAYS_PER_REQUEST - 1);
            meetings.addAll(source.list(start, end.isAfter(to) ? to : end));
        }
        return meetings;
    }

    /**
     * The entries that belong to a segment: those under one of its files, and those whose file the meeting no
     * longer has, matched by when the segment started.
     */
    private static List<String> earlierKeys(Meeting meeting, PlannedSegment segment, Set<String> meetingFiles,
            Map<String, SyncEntry> entries) {
        return entries.values().stream()
                .filter(e -> segment.fileIds().contains(e.fileId())
                        || !meetingFiles.contains(e.fileId())
                                && e.meetingUuid().equals(meeting.uuid())
                                && e.segmentStart().equals(segment.chosen().start()))
                .map(SyncEntry::fileId)
                .toList();
    }

    /**
     * Keeps one entry per segment and returns its key: the chosen file, or the file an upload was already
     * attempted with, so that attempt can still be found by its marker.
     */
    private static String track(Meeting meeting, PlannedSegment segment, List<String> earlier,
            Map<String, SyncEntry> entries) {
        Optional<SyncEntry> previous = earlier.stream()
                .map(entries::remove)
                .toList().stream()
                .min(Comparator.comparing((SyncEntry e) -> e.attemptedAt() == null));
        SyncStatus status = previous.map(SyncEntry::status)
                .filter(s -> s == SyncStatus.UPLOADING || s == SyncStatus.FAILED)
                .orElse(SyncStatus.PENDING);
        String key = previous.filter(e -> e.attemptedAt() != null)
                .map(SyncEntry::fileId)
                .orElse(segment.chosen().id());
        entries.put(key, new SyncEntry(key, meeting.uuid(), meeting.start(), segment.chosen().start(),
                segment.details().title(), status, null, previous.map(SyncEntry::lastError).orElse(null),
                previous.map(SyncEntry::attemptedAt).orElse(null)));
        return key;
    }

    private static void markGone(Map<String, SyncEntry> entries, Set<String> listed, LocalDate from, LocalDate to,
            List<String> failed) {
        entries.replaceAll((id, e) -> {
            LocalDate day = day(e.meetingStart());
            if (!unfinished(e) || listed.contains(id) || day.isBefore(from) || day.isAfter(to)) {
                return e;
            }
            failed.add(e.title());
            return new SyncEntry(id, e.meetingUuid(), e.meetingStart(), e.segmentStart(), e.title(), SyncStatus.GONE, null,
                    "no longer in Zoom", e.attemptedAt());
        });
    }

    private PublishedVideo publish(PlannedSegment segment, String id, SyncState state) {
        SyncEntry entry = state.entries().get(id);
        Instant attemptedAt = entry.attemptedAt();
        if (attemptedAt != null) {
            // An earlier attempt may have reached the channel, possibly under another view's id.
            Instant since = attemptedAt.minus(Duration.ofDays(1));
            Optional<PublishedVideo> existing = Stream
                    .concat(Stream.of(segment.details().marker(), "zoom-id:" + id),
                            segment.fileIds().stream().map(f -> "zoom-id:" + f))
                    .distinct()
                    .flatMap(marker -> publisher.findByMarker(marker, since).stream())
                    .findFirst();
            if (existing.isPresent()) {
                return existing.get();
            }
        }
        state.entries().put(id, new SyncEntry(id, entry.meetingUuid(), entry.meetingStart(), entry.segmentStart(),
                entry.title(), SyncStatus.UPLOADING, null, null, attemptedAt != null ? attemptedAt : clock.instant()));
        store.save(state);
        try {
            Path dir = Files.createTempDirectory(workDir, "zoom2tube-");
            Path video = dir.resolve("recording.mp4");
            try {
                source.download(segment.chosen(), video);
                return publisher.upload(video, segment.details());
            } finally {
                Files.deleteIfExists(video);
                Files.deleteIfExists(dir);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void update(SyncState state, String id, SyncStatus status, String videoId, String error) {
        SyncEntry e = state.entries().get(id);
        state.entries().put(id, new SyncEntry(id, e.meetingUuid(), e.meetingStart(), e.segmentStart(), e.title(),
                status, videoId, error, e.attemptedAt()));
        store.save(state);
    }

    private static boolean unfinished(SyncEntry entry) {
        return entry.status() != SyncStatus.UPLOADED && entry.status() != SyncStatus.GONE;
    }

    private static LocalDate day(Instant instant) {
        return LocalDate.ofInstant(instant, ZoneOffset.UTC);
    }
}
