package dev.robfrank.zoom2tube.application;

import static dev.robfrank.zoom2tube.application.Fakes.file;
import static dev.robfrank.zoom2tube.application.Fakes.meeting;
import static dev.robfrank.zoom2tube.domain.SyncStatus.FAILED;
import static dev.robfrank.zoom2tube.domain.SyncStatus.GONE;
import static dev.robfrank.zoom2tube.domain.SyncStatus.PENDING;
import static dev.robfrank.zoom2tube.domain.SyncStatus.UPLOADED;
import static dev.robfrank.zoom2tube.domain.SyncStatus.UPLOADING;
import static org.assertj.core.api.Assertions.assertThat;

import dev.robfrank.zoom2tube.domain.Meeting;
import dev.robfrank.zoom2tube.domain.SyncEntry;
import dev.robfrank.zoom2tube.domain.SyncState;
import dev.robfrank.zoom2tube.port.in.SyncProgress;
import dev.robfrank.zoom2tube.port.in.SyncReport;
import dev.robfrank.zoom2tube.port.in.SyncRequest;
import dev.robfrank.zoom2tube.port.out.PublishLimitException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SyncServiceTest {

    private static final String TODAY = "2026-12-14T09:00:00Z";

    private final Fakes.Source source = new Fakes.Source();
    private final Fakes.Publisher publisher = new Fakes.Publisher();
    private final Fakes.Store store = new Fakes.Store();

    private final List<String> events = new ArrayList<>();
    private final SyncProgress progress = new SyncProgress() {
        @Override
        public void started(String title) {
            events.add("started " + title);
        }

        @Override
        public void finished(String title, String videoId) {
            events.add("finished " + title + " " + videoId);
        }

        @Override
        public void failed(String title, String reason) {
            events.add("failed " + title + " " + reason);
        }
    };

    @TempDir
    Path workDir;

    private SyncReport sync(SyncRequest request) {
        Clock clock = Clock.fixed(Instant.parse("2026-12-14T12:00:00Z"), ZoneOffset.UTC);
        return new SyncService(source, publisher, store, clock, workDir).sync(request, progress);
    }

    private SyncReport sync() {
        return sync(new SyncRequest(false, null));
    }

    private SyncEntry entry(String id) {
        return store.state.entries().get(id);
    }

    @Test
    void firstRunIgnoresOlderRecordings() {
        source.meetings.add(meeting("old", "2026-12-13T09:00:00Z"));
        source.meetings.add(meeting("new", TODAY));

        assertThat(sync().uploaded()).containsExactly("Meeting new - 2026-12-14");
        assertThat(store.state.startDate()).isEqualTo(LocalDate.parse("2026-12-14"));
    }

    @Test
    void reportsStartAndEndOfEachUpload() {
        source.meetings.add(meeting("a", TODAY));
        source.meetings.add(meeting("b", "2026-12-14T10:00:00Z"));
        publisher.failures.put("zoom-id:b", new IllegalStateException("boom"));

        sync();

        assertThat(events).containsExactly(
                "started Meeting a - 2026-12-14", "finished Meeting a - 2026-12-14 yt-1",
                "started Meeting b - 2026-12-14", "failed Meeting b - 2026-12-14 boom");
    }

    @Test
    void undatedSourceIsUploadedWholeWhileCloudKeepsItsStartDate() {
        var folder = new Fakes.Source();
        folder.dated = false;
        folder.meetings.add(meeting("local", "2026-09-01T09:00:00Z"));
        source.meetings.add(meeting("old", "2026-09-01T10:00:00Z"));
        source.meetings.add(meeting("new", TODAY));
        Clock clock = Clock.fixed(Instant.parse("2026-12-14T12:00:00Z"), ZoneOffset.UTC);
        var service = new SyncService(List.of(source, folder), publisher, store, clock, workDir);

        SyncReport report = service.sync(new SyncRequest(false, null), progress);

        assertThat(report.uploaded()).containsExactly("Meeting local - 2026-09-01", "Meeting new - 2026-12-14");
        assertThat(folder.downloads).containsExactly("local");
        assertThat(source.downloads).containsExactly("new");
        assertThat(folder.ranges).hasSize(1);
        assertThat(service.sync(new SyncRequest(false, null), progress).uploaded()).isEmpty();
    }

    @Test
    void deletedUndatedRecordingThatWasNeverUploadedIsGone() {
        source.dated = false;
        source.meetings.add(meeting("local", "2026-09-01T09:00:00Z"));
        publisher.failures.put("zoom-id:local", new IllegalStateException("boom"));
        sync();
        source.meetings.clear();

        sync();

        assertThat(entry("local").status()).isEqualTo(GONE);
    }

    @Test
    void sinceMovesStartDateBackPermanently() {
        source.meetings.add(meeting("old", "2026-12-01T09:00:00Z"));
        sync();

        assertThat(sync(new SyncRequest(false, LocalDate.parse("2026-12-01"))).uploaded()).hasSize(1);
        assertThat(store.state.startDate()).isEqualTo(LocalDate.parse("2026-12-01"));
    }

    @Test
    void secondRunUploadsNothing() {
        source.meetings.add(meeting("a", TODAY));
        sync();

        assertThat(sync().uploaded()).isEmpty();
        assertThat(publisher.uploads).hasSize(1);
        assertThat(store.locks).isEqualTo(2);
    }

    @Test
    void dryRunChangesNothing() {
        source.meetings.add(meeting("a", TODAY));

        SyncReport report = sync(new SyncRequest(true, null));

        assertThat(report.wouldUpload()).hasSize(1);
        assertThat(publisher.uploads).isEmpty();
        assertThat(store.saves).isZero();
        assertThat(store.locks).isZero();
    }

    @Test
    void splitsLongRangesIntoThirtyDays() {
        sync(new SyncRequest(false, LocalDate.parse("2026-09-01")));

        assertThat(source.ranges.getFirst().get(0)).isEqualTo(LocalDate.parse("2026-09-01"));
        assertThat(source.ranges.getLast().get(1)).isEqualTo(LocalDate.parse("2026-12-14"));
        for (int i = 0; i < source.ranges.size(); i++) {
            var range = source.ranges.get(i);
            assertThat(ChronoUnit.DAYS.between(range.get(0), range.get(1))).isBetween(0L, 29L);
            if (i > 0) {
                assertThat(range.get(0)).isEqualTo(source.ranges.get(i - 1).get(1).plusDays(1));
            }
        }
    }

    @Test
    void laterRunListsFromSevenDaysBeforeLastListing() {
        store.state = new SyncState(LocalDate.parse("2026-11-01"), Instant.parse("2026-12-10T12:00:00Z"),
                new LinkedHashMap<>());

        sync();

        assertThat(source.ranges.getFirst().get(0)).isEqualTo(LocalDate.parse("2026-12-03"));
    }

    @Test
    void interruptedUploadFoundByMarkerIsNotRepeated() {
        source.meetings.add(meeting("a", TODAY));
        publisher.uploads.add("zoom-id:a");
        var attempted = new SyncEntry("a", "m-a", Instant.parse(TODAY), Instant.parse(TODAY), "Meeting a", UPLOADING, null, null,
                Instant.parse(TODAY));
        store.state = new SyncState(LocalDate.parse("2026-12-14"), null, new LinkedHashMap<>(Map.of("a", attempted)));

        sync();

        assertThat(publisher.uploads).hasSize(1);
        assertThat(entry("a").status()).isEqualTo(UPLOADED);
        assertThat(entry("a").videoId()).isEqualTo("yt-1");
    }

    @Test
    void lostResponseIsNotUploadedTwice() {
        source.meetings.add(meeting("a", TODAY));
        publisher.loseNextResponse = true;

        assertThat(sync().failed()).hasSize(1);
        sync();

        assertThat(publisher.uploads).hasSize(1);
        assertThat(entry("a").status()).isEqualTo(UPLOADED);
    }

    @Test
    void failureDoesNotStopOthersAndIsRetried() {
        source.meetings.add(meeting("a", TODAY));
        source.meetings.add(meeting("b", "2026-12-14T10:00:00Z"));
        publisher.failures.put("zoom-id:a", new IllegalStateException("boom"));

        SyncReport first = sync();

        assertThat(first.uploaded()).hasSize(1);
        assertThat(first.hasErrors()).isTrue();
        assertThat(entry("a").status()).isEqualTo(FAILED);
        assertThat(entry("a").lastError()).isEqualTo("boom");

        publisher.failures.clear();
        assertThat(sync().uploaded()).containsExactly("Meeting a - 2026-12-14");
    }

    @Test
    void limitStopsRunAndLeavesRestPending() {
        Stream.of("a", "b", "c").forEach(id -> source.meetings.add(
                meeting(id, "2026-12-14T0" + (id.charAt(0) - 'a' + 1) + ":00:00Z")));
        publisher.failures.put("zoom-id:b", new PublishLimitException("quotaExceeded"));

        SyncReport report = sync();

        assertThat(report.stoppedBecause()).isEqualTo("quotaExceeded");
        assertThat(List.of(entry("a").status(), entry("b").status(), entry("c").status()))
                .containsExactly(UPLOADED, PENDING, PENDING);
    }

    @Test
    void wrongPrivacyIsReportedButNotReuploaded() {
        source.meetings.add(meeting("a", TODAY));
        publisher.privacy = "private";

        assertThat(sync().failed()).hasSize(1);
        assertThat(sync().failed()).isEmpty();
        assertThat(publisher.uploads).hasSize(1);
        assertThat(entry("a").status()).isEqualTo(UPLOADED);
        assertThat(entry("a").lastError()).contains("private");
    }

    @Test
    void deletedRecordingBecomesGone() {
        source.meetings.add(meeting("a", TODAY));
        publisher.failures.put("zoom-id:a", new IllegalStateException("boom"));
        sync();
        source.meetings.clear();

        assertThat(sync().failed()).hasSize(1);
        assertThat(entry("a").status()).isEqualTo(GONE);
        assertThat(sync().failed()).isEmpty();
    }

    @Test
    void readyViewReplacesPendingEntry() {
        var gallery = file("g", "gallery_view", TODAY, true);
        source.meetings.add(new Meeting("m", "Demo", Instant.parse(TODAY), ZoneOffset.UTC,
                List.of(gallery, file("s", "shared_screen_with_speaker_view", TODAY, false))));
        assertThat(sync().waiting()).hasSize(1);

        source.meetings.set(0, new Meeting("m", "Demo", Instant.parse(TODAY), ZoneOffset.UTC,
                List.of(gallery, file("s", "shared_screen_with_speaker_view", TODAY, true))));
        sync();

        assertThat(store.state.entries()).containsOnlyKeys("s");
        assertThat(publisher.uploads).containsExactly("zoom-id:s");
    }

    private static Meeting demo(dev.robfrank.zoom2tube.domain.RecordingFile... files) {
        return new Meeting("m", "Demo", Instant.parse(TODAY), ZoneOffset.UTC, List.of(files));
    }

    @Test
    void processingFileThatLaterGetsItsIdLeavesNoGoneEntry() {
        var gallery = file("g", "gallery_view", TODAY, true);
        source.meetings.add(demo(gallery, file("invented@x", "shared_screen_with_speaker_view", TODAY, false)));
        sync();
        source.meetings.set(0, demo(gallery, file("s", "shared_screen_with_speaker_view", TODAY, true)));

        SyncReport report = sync();

        assertThat(report.failed()).isEmpty();
        assertThat(report.uploaded()).hasSize(1);
        assertThat(store.state.entries()).containsOnlyKeys("s");
    }

    @Test
    void vanishedViewAfterLostResponseIsNotUploadedAgain() {
        var gallery = file("g", "gallery_view", TODAY, true);
        source.meetings.add(demo(gallery, file("s", "shared_screen_with_speaker_view", TODAY, true)));
        publisher.loseNextResponse = true;
        sync();
        source.meetings.set(0, demo(gallery));

        SyncReport report = sync();

        assertThat(publisher.uploads).hasSize(1);
        assertThat(report.failed()).isEmpty();
        assertThat(store.state.entries().values()).singleElement()
                .satisfies(e -> assertThat(e.status()).isEqualTo(UPLOADED));
    }

    @Test
    void vanishedViewAfterUploadIsNotUploadedAgain() {
        var gallery = file("g", "gallery_view", TODAY, true);
        source.meetings.add(demo(gallery, file("s", "shared_screen_with_speaker_view", TODAY, true)));
        sync();
        source.meetings.set(0, demo(gallery));

        sync();

        assertThat(publisher.uploads).containsExactly("zoom-id:s");
    }

    @Test
    void temporaryFilesAreDeletedOnFailure() throws IOException {
        source.meetings.add(meeting("a", TODAY));
        publisher.failures.put("zoom-id:a", new IllegalStateException("boom"));

        sync();

        try (var left = Files.list(workDir)) {
            assertThat(left).isEmpty();
        }
    }
}
