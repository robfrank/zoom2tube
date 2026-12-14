package dev.robfrank.zoom2tube.application;

import dev.robfrank.zoom2tube.domain.Meeting;
import dev.robfrank.zoom2tube.domain.RecordingFile;
import dev.robfrank.zoom2tube.domain.SyncState;
import dev.robfrank.zoom2tube.domain.VideoDetails;
import dev.robfrank.zoom2tube.port.out.PublishedVideo;
import dev.robfrank.zoom2tube.port.out.RecordingSource;
import dev.robfrank.zoom2tube.port.out.SyncStateStore;
import dev.robfrank.zoom2tube.port.out.VideoPublisher;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

final class Fakes {

    static Meeting meeting(String id, String start) {
        return new Meeting("m-" + id, "Meeting " + id, Instant.parse(start), ZoneOffset.UTC,
                List.of(file(id, "gallery_view", start, true)));
    }

    static RecordingFile file(String id, String view, String start, boolean completed) {
        Instant from = Instant.parse(start);
        return new RecordingFile(id, "MP4", view, from, from.plusSeconds(600), completed,
                URI.create("https://zoom.example/" + id), 3);
    }

    static final class Source implements RecordingSource {
        final List<Meeting> meetings = new ArrayList<>();
        final List<List<LocalDate>> ranges = new ArrayList<>();
        final List<String> downloads = new ArrayList<>();
        boolean dated = true;

        @Override
        public boolean listsByDate() {
            return dated;
        }

        @Override
        public List<Meeting> list(LocalDate from, LocalDate to) {
            ranges.add(List.of(from, to));
            return meetings.stream().filter(m -> !dated || inRange(m, from, to)).toList();
        }

        private static boolean inRange(Meeting m, LocalDate from, LocalDate to) {
                LocalDate day = LocalDate.ofInstant(m.start(), ZoneOffset.UTC);
                return !day.isBefore(from) && !day.isAfter(to);
        }

        @Override
        public void download(RecordingFile file, Path target) {
            downloads.add(file.id());
            try {
                Files.writeString(target, "mp4");
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    static final class Publisher implements VideoPublisher {
        /** Markers of videos that exist on the channel. */
        final List<String> uploads = new ArrayList<>();
        final Map<String, RuntimeException> failures = new HashMap<>();
        boolean loseNextResponse;
        String privacy = "unlisted";

        @Override
        public PublishedVideo upload(Path video, VideoDetails details) {
            RuntimeException failure = failures.get(details.marker());
            if (failure != null) {
                throw failure;
            }
            uploads.add(details.marker());
            if (loseNextResponse) {
                loseNextResponse = false;
                throw new IllegalStateException("connection reset");
            }
            return new PublishedVideo("yt-" + uploads.size(), privacy);
        }

        @Override
        public Optional<PublishedVideo> findByMarker(String marker, Instant since) {
            int index = uploads.indexOf(marker);
            return index < 0 ? Optional.empty() : Optional.of(new PublishedVideo("yt-" + (index + 1), privacy));
        }
    }

    static final class Store implements SyncStateStore {
        SyncState state = SyncState.empty();
        int saves;
        int locks;

        @Override
        public SyncState load() {
            return copy(state);
        }

        @Override
        public void save(SyncState next) {
            saves++;
            state = copy(next);
        }

        @Override
        public Lock lock() {
            locks++;
            return () -> { };
        }

        private static SyncState copy(SyncState s) {
            return new SyncState(s.startDate(), s.lastListing(), new LinkedHashMap<>(s.entries()));
        }
    }
}
