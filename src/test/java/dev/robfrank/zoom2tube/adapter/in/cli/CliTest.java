package dev.robfrank.zoom2tube.adapter.in.cli;

import static org.assertj.core.api.Assertions.assertThat;

import dev.robfrank.zoom2tube.domain.SyncEntry;
import dev.robfrank.zoom2tube.domain.SyncState;
import dev.robfrank.zoom2tube.domain.SyncStatus;
import dev.robfrank.zoom2tube.port.in.ShowStatus;
import dev.robfrank.zoom2tube.port.in.SyncRecordings;
import dev.robfrank.zoom2tube.port.in.SyncReport;
import dev.robfrank.zoom2tube.port.in.SyncRequest;
import dev.robfrank.zoom2tube.port.out.AuthFailedException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CliTest {

    private final StringWriter out = new StringWriter();
    private final StringWriter err = new StringWriter();
    private String profile;
    private SyncRequest request;
    private SyncReport report = new SyncReport(List.of(), List.of(), List.of(), List.of(), null);
    private RuntimeException failure;
    private SyncState state = SyncState.empty();

    private int run(String... args) {
        var services = new ProfileServices() {
            @Override
            public SyncRecordings sync(String name) {
                profile = name;
                return (r, progress) -> {
                    request = r;
                    if (failure != null) {
                        throw failure;
                    }
                    report.uploaded().forEach(t -> {
                        progress.started(t);
                        progress.finished(t, "yt1");
                    });
                    return report;
                };
            }

            @Override
            public ShowStatus status(String name) {
                profile = name;
                return () -> state;
            }

            @Override
            public String authorize(String name) {
                profile = name;
                return "channel-1";
            }
        };
        return Cli.run(services, new PrintWriter(out, true), new PrintWriter(err, true), args);
    }

    @Test
    void printsVersion() {
        assertThat(run("--version")).isZero();
        assertThat(out.toString()).matches("zoom2tube \\d+\\.\\d+\\.\\d+(-SNAPSHOT)?\\R");
    }

    @Test
    void unfilteredVersionIsUnknown() {
        assertThat(Cli.Version.parse("${project.version}")).isEqualTo("unknown");
        assertThat(Cli.Version.parse(null)).isEqualTo("unknown");
        assertThat(Cli.Version.parse("26.12.3")).isEqualTo("26.12.3");
    }

    @Test
    void profileDefaultsToDefault() {
        run("sync");
        assertThat(profile).isEqualTo("default");

        run("sync", "--profile", "work");
        assertThat(profile).isEqualTo("work");

        run("--profile", "home", "auth");
        assertThat(profile).isEqualTo("home");
        assertThat(out.toString()).contains("channel-1");
    }

    @Test
    void passesDryRunAndSince() {
        report = new SyncReport(List.of(), List.of("Demo"), List.of(), List.of(), null);

        run("sync", "--dry-run", "--since", "2026-09-01");

        assertThat(request).isEqualTo(new SyncRequest(true, LocalDate.parse("2026-09-01")));
        assertThat(out.toString()).contains("Would upload: Demo");
    }

    @Test
    void printsStartAndFinishOfEachUploadWithTime() {
        report = new SyncReport(List.of("Demo"), List.of(), List.of(), List.of(), null);

        run("sync");

        String time = "\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}";
        assertThat(out.toString().lines()).satisfiesExactly(
                line -> assertThat(line).matches(time + " Uploading: Demo"),
                line -> assertThat(line).matches(time + " Uploaded: Demo \\(https://youtu.be/yt1\\)"));
    }

    @Test
    void exitZeroOnCleanRun() {
        assertThat(run("sync")).isZero();
    }

    @Test
    void exitOneOnFailureOrStop() {
        report = new SyncReport(List.of(), List.of(), List.of("Demo"), List.of(), null);
        assertThat(run("sync")).isOne();

        report = new SyncReport(List.of(), List.of(), List.of(), List.of(), "quotaExceeded");
        assertThat(run("sync")).isOne();
        assertThat(out.toString()).contains("Failed: Demo", "quotaExceeded");

        failure = new IllegalStateException("another run is active");
        assertThat(run("sync")).isOne();
    }

    @Test
    void exitTwoOnAuthOrConfigError() {
        failure = new AuthFailedException("please sign in");
        assertThat(run("sync")).isEqualTo(2);

        failure = new IllegalArgumentException("zoom.user is missing");
        assertThat(run("sync")).isEqualTo(2);
        assertThat(err.toString()).contains("please sign in", "zoom.user is missing").doesNotContain("at dev.");
    }

    @Test
    void exitTwoOnBadDate() {
        assertThat(run("sync", "--since", "yesterday")).isEqualTo(2);
    }

    @Test
    void statusListsStatusTitleVideoIdAndError() {
        Instant at = Instant.parse("2026-12-14T09:00:00Z");
        state = new SyncState(LocalDate.parse("2026-12-14"), at, Map.of("f",
                new SyncEntry("f", "m", at, at, "Demo", SyncStatus.FAILED, "yt9", "boom", at)));

        assertThat(run("status")).isZero();
        assertThat(out.toString()).contains("FAILED", "Demo", "yt9", "boom");
    }
}
