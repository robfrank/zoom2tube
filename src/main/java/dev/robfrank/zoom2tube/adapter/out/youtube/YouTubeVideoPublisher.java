package dev.robfrank.zoom2tube.adapter.out.youtube;

import com.google.api.client.auth.oauth2.TokenResponseException;
import com.google.api.client.googleapis.json.GoogleJsonError;
import com.google.api.client.googleapis.json.GoogleJsonResponseException;
import com.google.api.client.http.FileContent;
import com.google.api.services.youtube.YouTube;
import com.google.api.services.youtube.model.PlaylistItem;
import com.google.api.services.youtube.model.PlaylistItemListResponse;
import com.google.api.services.youtube.model.Video;
import com.google.api.services.youtube.model.VideoSnippet;
import com.google.api.services.youtube.model.VideoStatus;
import dev.robfrank.zoom2tube.domain.VideoDetails;
import dev.robfrank.zoom2tube.port.out.AuthFailedException;
import dev.robfrank.zoom2tube.port.out.PublishLimitException;
import dev.robfrank.zoom2tube.port.out.PublishedVideo;
import dev.robfrank.zoom2tube.port.out.VideoPublisher;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public final class YouTubeVideoPublisher implements VideoPublisher {

    private static final Set<String> LIMIT_REASONS = Set.of("quotaExceeded", "uploadLimitExceeded",
            "dailyLimitExceeded", "rateLimitExceeded", "userRateLimitExceeded");

    private final YouTube client;

    public YouTubeVideoPublisher(YouTube client) {
        this.client = client;
    }

    @Override
    public PublishedVideo upload(Path video, VideoDetails details) {
        Video metadata = new Video()
                .setSnippet(new VideoSnippet()
                        .setTitle(details.title())
                        .setDescription(details.description())
                        .setCategoryId("22"))
                .setStatus(new VideoStatus()
                        .setPrivacyStatus("unlisted")
                        .setSelfDeclaredMadeForKids(false));
        try {
            YouTube.Videos.Insert insert = client.videos()
                    .insert(List.of("snippet", "status"), metadata, new FileContent("video/mp4", video.toFile()));
            insert.getMediaHttpUploader().setDirectUploadEnabled(false);
            Video result = insert.execute();
            String privacy = result.getStatus() == null ? "unknown" : result.getStatus().getPrivacyStatus();
            return new PublishedVideo(result.getId(), privacy);
        } catch (IOException e) {
            throw translate(e);
        }
    }

    @Override
    public Optional<PublishedVideo> findByMarker(String marker, Instant since) {
        try {
            var channels = client.channels().list(List.of("contentDetails")).setMine(true).execute().getItems();
            if (channels == null || channels.isEmpty()) {
                throw new AuthFailedException("The signed-in account has no YouTube channel");
            }
            String uploads = channels.getFirst().getContentDetails().getRelatedPlaylists().getUploads();
            String page = null;
            do {
                PlaylistItemListResponse response;
                try {
                    response = client.playlistItems()
                            .list(List.of("snippet", "status"))
                            .setPlaylistId(uploads)
                            .setMaxResults(50L)
                            .setPageToken(page)
                            .execute();
                } catch (GoogleJsonResponseException e) {
                    // A channel that never had an upload has no uploads playlist yet.
                    if (e.getStatusCode() == 404) {
                        return Optional.empty();
                    }
                    throw e;
                }
                List<PlaylistItem> items = response.getItems() == null ? List.of() : response.getItems();
                for (PlaylistItem item : items) {
                    var snippet = item.getSnippet();
                    // Newest first: nothing older than this can be ours.
                    if (snippet.getPublishedAt() != null && snippet.getPublishedAt().getValue() < since.toEpochMilli()) {
                        return Optional.empty();
                    }
                    if (snippet.getDescription() != null
                            && snippet.getDescription().lines().anyMatch(marker::equals)) {
                        String privacy = item.getStatus() == null ? "unknown" : item.getStatus().getPrivacyStatus();
                        return Optional.of(new PublishedVideo(snippet.getResourceId().getVideoId(), privacy));
                    }
                }
                page = response.getNextPageToken();
            } while (page != null);
            return Optional.empty();
        } catch (IOException e) {
            throw translate(e);
        }
    }

    static RuntimeException translate(IOException e) {
        if (e instanceof TokenResponseException) {
            return new AuthFailedException("YouTube sign-in expired or was revoked; run: zoom2tube auth");
        }
        if (e instanceof GoogleJsonResponseException response) {
            GoogleJsonError details = response.getDetails();
            String reason = details == null || details.getErrors() == null || details.getErrors().isEmpty()
                    ? "" : details.getErrors().getFirst().getReason();
            if (LIMIT_REASONS.contains(reason)) {
                return new PublishLimitException("YouTube refused more uploads: " + reason);
            }
            if (response.getStatusCode() == 401 || "insufficientPermissions".equals(reason)) {
                return new AuthFailedException("YouTube rejected the sign-in; run: zoom2tube auth");
            }
        }
        return new UncheckedIOException(e.getMessage(), e);
    }
}
