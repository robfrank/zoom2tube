package dev.robfrank.zoom2tube.adapter.out.zoom;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import dev.robfrank.zoom2tube.domain.Meeting;
import dev.robfrank.zoom2tube.domain.RecordingFile;
import dev.robfrank.zoom2tube.port.out.AuthFailedException;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

class ZoomRecordingSourceTest {

    private static final String LIST = "/v2/users/user%40example.com/recordings";
    private static final LocalDate FROM = LocalDate.parse("2026-12-01");
    private static final LocalDate TO = LocalDate.parse("2026-12-14");

    @RegisterExtension
    static WireMockExtension zoom = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    @RegisterExtension
    static WireMockExtension storage = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    @TempDir
    Path dir;

    @BeforeEach
    void tokenEndpoint() {
        zoom.stubFor(post(urlPathEqualTo("/oauth/token")).willReturn(okJson("{\"access_token\":\"tok\"}")));
    }

    private ZoomRecordingSource source() {
        return new ZoomRecordingSource(URI.create(zoom.baseUrl()), URI.create(zoom.baseUrl() + "/v2"),
                "acc", "id", "shh", "user@example.com", Duration.ofMillis(1));
    }

    private static String page(String uuid, String next) {
        return """
                {"next_page_token":"%s","meetings":[{"uuid":"%s","topic":"Demo","start_time":"2026-12-10T09:00:00Z",
                "timezone":"","recording_files":[
                {"id":"f-%s","file_type":"MP4","recording_type":"gallery_view","status":"completed",
                 "recording_start":"2026-12-10T09:00:00Z","recording_end":"2026-12-10T09:30:00Z",
                 "download_url":"https://zoom.us/rec/1","file_size":5},
                {"file_type":"MP4","recording_type":"shared_screen","status":"processing",
                 "recording_start":"2026-12-10T09:00:00Z","recording_end":""}]}]}
                """.formatted(next, uuid, uuid);
    }

    private RecordingFile download(String url, long size) {
        Instant at = Instant.parse("2026-12-10T09:00:00Z");
        return new RecordingFile("f", "MP4", "gallery_view", at, at, true, URI.create(url), size);
    }

    @Test
    void listsAllPages() {
        zoom.stubFor(get(urlPathEqualTo(LIST)).withQueryParam("next_page_token", absent())
                .willReturn(okJson(page("a", "p2"))));
        zoom.stubFor(get(urlPathEqualTo(LIST)).withQueryParam("next_page_token", equalTo("p2"))
                .willReturn(okJson(page("b", ""))));

        assertThat(source().list(FROM, TO)).extracting(Meeting::uuid).containsExactly("a", "b");
        zoom.verify(getRequestedFor(urlPathEqualTo(LIST))
                .withQueryParam("from", equalTo("2026-12-01"))
                .withQueryParam("to", equalTo("2026-12-14"))
                .withHeader("Authorization", equalTo("Bearer tok")));
    }

    @Test
    void mapsFields() {
        zoom.stubFor(get(urlPathEqualTo(LIST)).willReturn(okJson(page("a", ""))));

        Meeting meeting = source().list(FROM, TO).getFirst();

        assertThat(meeting.topic()).isEqualTo("Demo");
        assertThat(meeting.zone()).isNull();
        assertThat(meeting.files()).extracting(RecordingFile::completed).containsExactly(true, false);
        assertThat(meeting.files().getFirst().size()).isEqualTo(5);
        // A file still processing has no end yet; it must stay in the same segment as its siblings.
        assertThat(meeting.files().get(1).end()).isEqualTo(meeting.files().getFirst().end());
    }

    @Test
    void badCredentialsThrowAuthFailed() {
        zoom.stubFor(post(urlPathEqualTo("/oauth/token")).willReturn(aResponse().withStatus(401)));

        assertThatThrownBy(() -> source().list(FROM, TO)).isInstanceOf(AuthFailedException.class);
    }

    @Test
    void renewsExpiredTokenOnce() {
        zoom.stubFor(get(urlPathEqualTo(LIST)).inScenario("expiry").whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(401)).willSetStateTo("renewed"));
        zoom.stubFor(get(urlPathEqualTo(LIST)).inScenario("expiry").whenScenarioStateIs("renewed")
                .willReturn(okJson(page("a", ""))));

        assertThat(source().list(FROM, TO)).hasSize(1);
        assertThat(zoom.findAll(com.github.tomakehurst.wiremock.client.WireMock
                .postRequestedFor(urlPathEqualTo("/oauth/token")))).hasSize(2);
    }

    @Test
    void retriesServerErrors() {
        zoom.stubFor(get(urlPathEqualTo(LIST)).inScenario("flaky").whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(503)).willSetStateTo("2"));
        zoom.stubFor(get(urlPathEqualTo(LIST)).inScenario("flaky").whenScenarioStateIs("2")
                .willReturn(aResponse().withStatus(503)).willSetStateTo("3"));
        zoom.stubFor(get(urlPathEqualTo(LIST)).inScenario("flaky").whenScenarioStateIs("3")
                .willReturn(okJson(page("a", ""))));

        assertThat(source().list(FROM, TO)).hasSize(1);
    }

    @Test
    void persistentServerErrorThrows() {
        zoom.stubFor(get(urlPathEqualTo(LIST)).willReturn(aResponse().withStatus(503)));

        assertThatThrownBy(() -> source().list(FROM, TO)).hasMessageContaining("503");
        assertThat(zoom.findAll(getRequestedFor(urlPathEqualTo(LIST)))).hasSize(3);
    }

    @Test
    void downloadSendsBearerAndDropsItOnRedirectToOtherHost() throws IOException {
        zoom.stubFor(get(urlPathEqualTo("/rec/1")).willReturn(
                aResponse().withStatus(302).withHeader("Location", storage.baseUrl() + "/blob")));
        storage.stubFor(get(urlPathEqualTo("/blob")).willReturn(aResponse().withBody("video")));

        source().download(download(zoom.baseUrl() + "/rec/1", 5), dir.resolve("v.mp4"));

        assertThat(dir.resolve("v.mp4")).hasContent("video");
        zoom.verify(getRequestedFor(urlPathEqualTo("/rec/1")).withHeader("Authorization", equalTo("Bearer tok")));
        storage.verify(getRequestedFor(urlPathEqualTo("/blob")).withoutHeader("Authorization"));
    }

    @Test
    void truncatedDownloadThrows() {
        zoom.stubFor(get(urlPathEqualTo("/rec/1")).willReturn(aResponse().withBody("vid")));

        assertThatThrownBy(() -> source().download(download(zoom.baseUrl() + "/rec/1", 10), dir.resolve("v.mp4")))
                .hasMessageContaining("10");
        assertThat(dir.resolve("v.mp4")).doesNotExist();
    }

    @Test
    void stalledDownloadThrows() throws IOException {
        // Sends the headers and part of the body, then goes quiet.
        try (var server = new java.net.ServerSocket(0)) {
            var open = new java.util.ArrayList<java.net.Socket>();
            var thread = Thread.ofVirtual().start(() -> {
                try {
                    while (true) {
                        var socket = server.accept();
                        open.add(socket);
                        socket.getInputStream().read(new byte[4096]);
                        socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 10\r\n\r\nvid".getBytes());
                        socket.getOutputStream().flush();
                    }
                } catch (IOException closed) {
                    // the test is over
                }
            });
            var source = new ZoomRecordingSource(URI.create(zoom.baseUrl()), URI.create(zoom.baseUrl() + "/v2"),
                    "acc", "id", "shh", "user@example.com", Duration.ofMillis(1), Duration.ofMillis(300));
            var file = download("http://localhost:" + server.getLocalPort() + "/rec", 10);

            org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(Duration.ofSeconds(10),
                    () -> assertThatThrownBy(() -> source.download(file, dir.resolve("v.mp4")))
                            .hasMessageContaining("stalled"));
            assertThat(dir.resolve("v.mp4")).doesNotExist();
            for (var socket : open) {
                socket.close();
            }
        }
    }

    @Test
    void htmlDownloadThrows() {
        zoom.stubFor(get(urlPathEqualTo("/rec/1")).willReturn(
                aResponse().withHeader("Content-Type", "text/html; charset=utf-8").withBody("No Permission")));

        assertThatThrownBy(() -> source().download(download(zoom.baseUrl() + "/rec/1", 0), dir.resolve("v.mp4")))
                .hasMessageContaining("HTML");
        assertThat(Files.exists(dir.resolve("v.mp4"))).isFalse();
    }
}
