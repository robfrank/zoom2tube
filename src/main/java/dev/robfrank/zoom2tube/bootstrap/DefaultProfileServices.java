package dev.robfrank.zoom2tube.bootstrap;

import dev.robfrank.zoom2tube.adapter.in.cli.ProfileServices;
import dev.robfrank.zoom2tube.adapter.out.folder.FolderRecordingSource;
import dev.robfrank.zoom2tube.adapter.out.state.JsonSyncStateStore;
import dev.robfrank.zoom2tube.adapter.out.youtube.YouTubeAuth;
import dev.robfrank.zoom2tube.adapter.out.youtube.YouTubeVideoPublisher;
import dev.robfrank.zoom2tube.adapter.out.zoom.ZoomRecordingSource;
import dev.robfrank.zoom2tube.application.StatusService;
import dev.robfrank.zoom2tube.application.SyncService;
import dev.robfrank.zoom2tube.port.in.ShowStatus;
import dev.robfrank.zoom2tube.port.in.SyncRecordings;
import dev.robfrank.zoom2tube.port.out.RecordingSource;
import dev.robfrank.zoom2tube.port.out.VideoPublisher;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Map;

final class DefaultProfileServices implements ProfileServices {

    private final Path home;
    private final Map<String, String> env;

    DefaultProfileServices(Path home, Map<String, String> env) {
        this.home = home;
        this.env = env;
    }

    @Override
    public SyncRecordings sync(String profile) {
        return (request, progress) -> {
            ProfileConfig config = ProfileConfig.load(home, profile, env);
            ProfileConfig.rejectOverlap(home, profile, env);
            var sources = new ArrayList<RecordingSource>();
            if (config.usesZoom()) {
                sources.add(new ZoomRecordingSource(URI.create("https://zoom.us"),
                        URI.create("https://api.zoom.us/v2"), config.require("zoom.account-id"),
                        config.require("zoom.client-id"), config.require("zoom.client-secret"),
                        config.require("zoom.user"), Duration.ofSeconds(2)));
            }
            config.folder().ifPresent(
                    path -> sources.add(new FolderRecordingSource(path, ZoneId.systemDefault())));
            // A dry run publishes nothing, so it works before the YouTube sign-in. A real run checks it first.
            VideoPublisher publisher = request.dryRun() ? null : new YouTubeVideoPublisher(youTube(config).client());
            return new SyncService(sources, publisher, new JsonSyncStateStore(config.dir()), Clock.systemDefaultZone(),
                    Path.of(System.getProperty("java.io.tmpdir"))).sync(request, progress);
        };
    }

    @Override
    public ShowStatus status(String profile) {
        return new StatusService(new JsonSyncStateStore(ProfileConfig.load(home, profile, env).dir()));
    }

    @Override
    public String authorize(String profile) {
        ProfileConfig config = ProfileConfig.load(home, profile, env);
        String channel = youTube(config).authorize();
        try {
            Files.createDirectories(config.dir());
            Files.writeString(config.dir().resolve("channel-id"), channel);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return channel;
    }

    private static YouTubeAuth youTube(ProfileConfig config) {
        String path = ProfileConfig.expand(config.require("google.client-secrets"));
        // Relative paths are taken from the profile directory, so cron's working directory does not matter.
        return new YouTubeAuth(config.dir().resolve(path), config.dir().resolve("token"));
    }
}
