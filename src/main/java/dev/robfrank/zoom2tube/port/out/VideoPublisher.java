package dev.robfrank.zoom2tube.port.out;

import dev.robfrank.zoom2tube.domain.VideoDetails;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;

public interface VideoPublisher {

    PublishedVideo upload(Path video, VideoDetails details);

    /** A video already on the channel whose description has this marker line, published after {@code since}. */
    Optional<PublishedVideo> findByMarker(String marker, Instant since);
}
