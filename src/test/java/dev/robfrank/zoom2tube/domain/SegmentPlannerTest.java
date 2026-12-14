package dev.robfrank.zoom2tube.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;

class SegmentPlannerTest {

    private static final Instant T1 = Instant.parse("2026-12-14T10:00:00Z");
    private static final Instant T2 = Instant.parse("2026-12-14T11:00:00Z");
    private static final ZoneId ROME = ZoneId.of("Europe/Rome");

    private static RecordingFile file(String id, String type, String view, Instant start, boolean completed) {
        return new RecordingFile(id, type, view, start, start.plusSeconds(1800), completed,
                URI.create("https://zoom.example/" + id), 10);
    }

    private static RecordingFile mp4(String id, String view) {
        return file(id, "MP4", view, T1, true);
    }

    private static Meeting meeting(String topic, ZoneId zone, RecordingFile... files) {
        return new Meeting("uuid", topic, files[0].start(), zone, List.of(files));
    }

    private static List<PlannedSegment> plan(Meeting meeting) {
        return SegmentPlanner.plan(meeting, ROME);
    }

    @Test
    void choosesViewByPreference() {
        var segments = plan(meeting("Demo", ROME,
                mp4("g", "gallery_view"), mp4("s", "shared_screen_with_speaker_view")));

        assertThat(segments).singleElement().satisfies(s -> {
            assertThat(s.chosen().id()).isEqualTo("s");
            assertThat(s.fileIds()).containsExactlyInAnyOrder("g", "s");
            assertThat(s.ready()).isTrue();
        });
    }

    @Test
    void waitsWhilePreferredViewIsProcessing() {
        var segments = plan(meeting("Demo", ROME,
                mp4("g", "gallery_view"), file("s", "MP4", "shared_screen_with_speaker_view", T1, false)));

        assertThat(segments).singleElement().satisfies(s -> assertThat(s.ready()).isFalse());
    }

    @Test
    void unknownViewIsStillChosen() {
        assertThat(plan(meeting("Demo", ROME, mp4("x", "something_new"))))
                .singleElement().satisfies(s -> assertThat(s.chosen().id()).isEqualTo("x"));
    }

    @Test
    void captionedSpeakerViewRanksAsSpeakerView() {
        assertThat(plan(meeting("Demo", ROME,
                mp4("g", "gallery_view"), mp4("s", "shared_screen_with_speaker_view(CC)"))))
                .singleElement().satisfies(s -> assertThat(s.chosen().id()).isEqualTo("s"));
    }

    @Test
    void ignoresNonMp4() {
        assertThat(plan(meeting("Demo", ROME,
                file("a", "M4A", "audio_only", T1, true), file("c", "CHAT", "chat_file", T1, true)))).isEmpty();
    }

    @Test
    void numbersPartsByStartTime() {
        var segments = plan(meeting("Demo", ROME,
                file("late", "MP4", "gallery_view", T2, true), file("early", "MP4", "gallery_view", T1, true)));

        assertThat(segments).extracting(s -> s.chosen().id()).containsExactly("early", "late");
        assertThat(segments).extracting(s -> s.details().title())
                .containsExactly("Demo - 2026-12-14 (part 1)", "Demo - 2026-12-14 (part 2)");
        assertThat(plan(meeting("Demo", ROME, mp4("one", "gallery_view"))).getFirst().details().title())
                .isEqualTo("Demo - 2026-12-14");
    }

    @Test
    void titleIsCleanedAndCut() {
        var title = plan(meeting("<" + "😀".repeat(80), ROME, mp4("f", "gallery_view")))
                .getFirst().details().title();

        assertThat(title.length()).isLessThanOrEqualTo(100);
        assertThat(title).doesNotContain("<").endsWith(" - 2026-12-14");
        assertThat(title.codePoints().noneMatch(c -> c >= 0xD800 && c <= 0xDFFF)).isTrue();
    }

    @Test
    void blankTopicGetsDefault() {
        assertThat(plan(meeting(" <> ", ROME, mp4("f", "gallery_view"))).getFirst().details().title())
                .isEqualTo("Zoom meeting - 2026-12-14");
    }

    @Test
    void dateUsesMeetingZone() {
        var late = file("f", "MP4", "gallery_view", Instant.parse("2026-12-14T23:30:00Z"), true);

        assertThat(plan(meeting("Demo", ROME, late)).getFirst().details().title()).isEqualTo("Demo - 2026-12-15");
        assertThat(SegmentPlanner.plan(meeting("Demo", null, late), ZoneId.of("UTC")).getFirst().details().title())
                .isEqualTo("Demo - 2026-12-14");
    }

    @Test
    void descriptionCarriesMarker() {
        var details = plan(meeting("Demo", ROME, mp4("f1", "gallery_view"))).getFirst().details();

        assertThat(details.description())
                .isEqualTo("Recorded 2026-12-14 11:00 Europe/Rome, 30 minutes\nzoom-id:f1");
        assertThat(details.marker()).isEqualTo("zoom-id:f1");
    }
}
