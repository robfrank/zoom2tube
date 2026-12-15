package dev.robfrank.zoom2tube.adapter.in.cli;

import dev.robfrank.zoom2tube.domain.SyncEntry;
import dev.robfrank.zoom2tube.domain.SyncState;
import dev.robfrank.zoom2tube.port.in.SyncProgress;
import dev.robfrank.zoom2tube.port.in.SyncReport;
import dev.robfrank.zoom2tube.port.in.SyncRequest;
import dev.robfrank.zoom2tube.port.out.AuthFailedException;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.Objects;
import java.util.Properties;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ScopeType;
import picocli.CommandLine.Spec;

@Command(name = "zoom2tube", mixinStandardHelpOptions = true, versionProvider = Cli.Version.class,
        description = "Copies Zoom cloud recordings to YouTube as unlisted videos.")
public final class Cli implements Runnable {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /** Prints the Maven project version, which the build copies into {@code zoom2tube.properties}. */
    static final class Version implements CommandLine.IVersionProvider {

        @Override
        public String[] getVersion() throws IOException {
            var properties = new Properties();
            try (InputStream in = Cli.class.getResourceAsStream("/zoom2tube.properties")) {
                if (in != null) {
                    properties.load(in);
                }
            }
            return new String[] {"zoom2tube " + parse(properties.getProperty("version"))};
        }

        /** An unfiltered build leaves the placeholder behind; that is not a version. */
        static String parse(String raw) {
            return raw == null || raw.isBlank() || raw.contains("${") ? "unknown" : raw.strip();
        }
    }

    private final ProfileServices services;

    @Option(names = "--profile", scope = ScopeType.INHERIT, defaultValue = "default",
            description = "Profile to use (default: ${DEFAULT-VALUE}).")
    private String profile;

    @Spec
    private CommandSpec spec;

    private int exitCode;

    private Cli(ProfileServices services) {
        this.services = services;
    }

    public static int run(ProfileServices services, PrintWriter out, PrintWriter err, String... args) {
        Cli cli = new Cli(services);
        CommandLine line = new CommandLine(cli)
                .setOut(out)
                .setErr(err)
                .setExecutionExceptionHandler((e, command, parsed) -> {
                    command.getErr().println("Error: " + e.getMessage());
                    return e instanceof AuthFailedException || e instanceof IllegalArgumentException ? 2 : 1;
                });
        int status = line.execute(args);
        return status != 0 ? status : cli.exitCode;
    }

    @Override
    public void run() {
        spec.commandLine().usage(out());
    }

    @Command(name = "auth", mixinStandardHelpOptions = true, description = "Sign in to YouTube in the browser.")
    void auth() {
        String channel = services.authorize(profile);
        out().println("Signed in to channel " + channel + " for profile " + profile);
    }

    @Command(name = "sync", mixinStandardHelpOptions = true, description = "Upload new recordings.")
    void sync(
            @Option(names = "--dry-run", description = "List what would be uploaded; change nothing.") boolean dryRun,
            @Option(names = "--since", paramLabel = "yyyy-mm-dd",
                    description = "Also include recordings from this date.") LocalDate since) {
        SyncReport report = services.sync(profile).sync(new SyncRequest(dryRun, since), progress());
        report.wouldUpload().forEach(t -> out().println("Would upload: " + t));
        report.waiting().forEach(t -> out().println("Still processing in Zoom: " + t));
        report.failed().forEach(t -> out().println("Failed: " + t));
        if (report.stoppedBecause() != null) {
            out().println("Stopped: " + report.stoppedBecause());
        }
        if (report.hasErrors()) {
            out().println("See: zoom2tube status --profile " + profile);
            exitCode = 1;
        } else if (report.uploaded().isEmpty() && report.wouldUpload().isEmpty()) {
            out().println("Nothing new to upload.");
        }
    }

    @Command(name = "status", mixinStandardHelpOptions = true, description = "Show what was uploaded and what was not.")
    void status() {
        SyncState state = services.status(profile).status();
        out().println("Start date: " + Objects.toString(state.startDate(), "not set yet"));
        out().println("Last listing: " + Objects.toString(state.lastListing(), "never"));
        state.entries().values().stream()
                .sorted(Comparator.comparing(SyncEntry::meetingStart))
                .forEach(e -> out().println(String.join("  ", e.status().name(), e.title(),
                        Objects.toString(e.videoId(), "-"), Objects.toString(e.lastError(), ""))));
    }

    private SyncProgress progress() {
        return new SyncProgress() {
            @Override
            public void started(String title) {
                log("Uploading: " + title);
            }

            @Override
            public void finished(String title, String videoId) {
                log("Uploaded: " + title + " (https://youtu.be/" + videoId + ")");
            }

            @Override
            public void failed(String title, String reason) {
                log("Upload failed: " + title + ": " + reason);
            }
        };
    }

    private void log(String message) {
        out().println(LocalDateTime.now().format(TIME) + " " + message);
    }

    private PrintWriter out() {
        return spec.commandLine().getOut();
    }
}
