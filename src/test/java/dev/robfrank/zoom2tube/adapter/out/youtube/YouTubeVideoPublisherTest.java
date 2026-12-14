package dev.robfrank.zoom2tube.adapter.out.youtube;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.google.api.client.http.javanet.NetHttpTransport;
import com.google.api.client.json.gson.GsonFactory;
import com.google.api.services.youtube.YouTube;
import dev.robfrank.zoom2tube.domain.VideoDetails;
import dev.robfrank.zoom2tube.port.out.AuthFailedException;
import dev.robfrank.zoom2tube.port.out.PublishLimitException;
import dev.robfrank.zoom2tube.port.out.PublishedVideo;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

class YouTubeVideoPublisherTest {

    private static final String INSERT = "/upload/youtube/v3/videos";
    private static final Instant SINCE = Instant.parse("2026-12-13T00:00:00Z");

    @RegisterExtension
    static WireMockExtension google = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    @TempDir
    Path dir;

    private YouTubeVideoPublisher publisher() {
        YouTube client = new YouTube.Builder(new NetHttpTransport(), GsonFactory.getDefaultInstance(), null)
                .setRootUrl(google.baseUrl() + "/")
                .setApplicationName("zoom2tube")
                .build();
        return new YouTubeVideoPublisher(client);
    }

    private PublishedVideo upload() throws IOException {
        Path video = Files.writeString(dir.resolve("v.mp4"), "video");
        return publisher().upload(video, new VideoDetails("Demo", "about\nzoom-id:f", "zoom-id:f"));
    }

    private static void failInsert(int status, String reason) {
        google.stubFor(post(urlPathEqualTo(INSERT)).willReturn(aResponse().withStatus(status)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"error\":{\"code\":%d,\"message\":\"%s\",\"errors\":[{\"reason\":\"%s\"}]}}"
                        .formatted(status, reason, reason))));
    }

    private static void channel() {
        google.stubFor(get(urlPathEqualTo("/youtube/v3/channels")).willReturn(okJson(
                "{\"items\":[{\"id\":\"C\",\"contentDetails\":{\"relatedPlaylists\":{\"uploads\":\"UU\"}}}]}")));
    }

    private static String item(String id, String marker, String publishedAt) {
        return """
                {"snippet":{"description":"about\\n%s","publishedAt":"%s","resourceId":{"videoId":"%s"}},
                 "status":{"privacyStatus":"unlisted"}}""".formatted(marker, publishedAt, id);
    }

    private static void playlistPage(String token, String next, String item) {
        google.stubFor(get(urlPathEqualTo("/youtube/v3/playlistItems"))
                .withQueryParam("pageToken", token == null ? absent() : equalTo(token))
                .willReturn(okJson("{%s\"items\":[%s]}"
                        .formatted(next == null ? "" : "\"nextPageToken\":\"" + next + "\",", item))));
    }

    @Test
    void uploadsUnlisted() throws IOException {
        google.stubFor(post(urlPathEqualTo(INSERT)).willReturn(
                aResponse().withHeader("Location", google.baseUrl() + "/session")));
        google.stubFor(put(urlPathEqualTo("/session")).willReturn(
                okJson("{\"id\":\"yt1\",\"status\":{\"privacyStatus\":\"unlisted\"}}")));

        assertThat(upload()).isEqualTo(new PublishedVideo("yt1", "unlisted"));
        google.verify(postRequestedFor(urlPathEqualTo(INSERT))
                .withRequestBody(matchingJsonPath("$.status.privacyStatus", equalTo("unlisted")))
                .withRequestBody(matchingJsonPath("$.status.selfDeclaredMadeForKids", equalTo("false")))
                .withRequestBody(matchingJsonPath("$.snippet.categoryId", equalTo("22"))));
    }

    @Test
    void quotaErrorsBecomePublishLimit() {
        failInsert(403, "quotaExceeded");
        assertThatThrownBy(this::upload).isInstanceOf(PublishLimitException.class);

        failInsert(400, "uploadLimitExceeded");
        assertThatThrownBy(this::upload).isInstanceOf(PublishLimitException.class);
    }

    @Test
    void unauthorizedBecomesAuthFailed() {
        failInsert(401, "authError");

        assertThatThrownBy(this::upload).isInstanceOf(AuthFailedException.class);
    }

    @Test
    void findsMarkerOnSecondPage() {
        channel();
        playlistPage(null, "p2", item("other", "zoom-id:x", "2026-12-14T10:00:00Z"));
        playlistPage("p2", null, item("yt2", "zoom-id:f", "2026-12-14T09:00:00Z"));

        assertThat(publisher().findByMarker("zoom-id:f", SINCE))
                .contains(new PublishedVideo("yt2", "unlisted"));
    }

    @Test
    void ignoresPartialMarker() {
        channel();
        playlistPage(null, null, item("yt", "zoom-id:abc", "2026-12-14T10:00:00Z"));

        assertThat(publisher().findByMarker("zoom-id:ab", SINCE)).isEmpty();
    }

    @Test
    void channelWithoutUploadsHasNoMarker() {
        channel();
        google.stubFor(get(urlPathEqualTo("/youtube/v3/playlistItems")).willReturn(aResponse().withStatus(404)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"error\":{\"code\":404,\"errors\":[{\"reason\":\"playlistNotFound\"}]}}")));

        assertThat(publisher().findByMarker("zoom-id:f", SINCE)).isEmpty();
    }

    @Test
    void emptyPlaylistResponseHasNoMarker() {
        channel();
        google.stubFor(get(urlPathEqualTo("/youtube/v3/playlistItems")).willReturn(okJson("{}")));

        assertThat(publisher().findByMarker("zoom-id:f", SINCE)).isEmpty();
    }

    @Test
    void stopsPagingPastSince() {
        channel();
        playlistPage(null, "p2", item("old", "zoom-id:x", "2026-12-01T10:00:00Z"));
        playlistPage("p2", null, item("yt", "zoom-id:f", "2026-11-30T10:00:00Z"));

        assertThat(publisher().findByMarker("zoom-id:f", SINCE)).isEmpty();
    }

    @Test
    void clientWithoutTokenThrowsAuthFailed() throws IOException {
        Path app = Files.writeString(dir.resolve("oauth-app.json"), """
                {"installed":{"client_id":"x","client_secret":"y",
                 "auth_uri":"https://accounts.google.com/o/oauth2/auth",
                 "token_uri":"https://oauth2.googleapis.com/token"}}""");

        assertThatThrownBy(() -> new YouTubeAuth(app, dir.resolve("token")).client())
                .isInstanceOf(AuthFailedException.class).hasMessageContaining("zoom2tube auth");
    }
}
