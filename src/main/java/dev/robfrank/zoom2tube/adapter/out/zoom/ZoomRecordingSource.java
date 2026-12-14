package dev.robfrank.zoom2tube.adapter.out.zoom;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.robfrank.zoom2tube.domain.Meeting;
import dev.robfrank.zoom2tube.domain.RecordingFile;
import dev.robfrank.zoom2tube.port.out.AuthFailedException;
import dev.robfrank.zoom2tube.port.out.RecordingSource;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/** Reads one user's cloud recordings with a Server-to-Server OAuth app. */
public final class ZoomRecordingSource implements RecordingSource {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int ATTEMPTS = 3;
    private static final int MAX_REDIRECTS = 5;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(30)).build();
    private final URI oauthBase;
    private final URI apiBase;
    private final String accountId;
    private final String clientId;
    private final String clientSecret;
    private final String user;
    private final Duration retryDelay;
    private final Duration stallTimeout;
    private String token;

    private interface Call<T> {
        T run() throws IOException, InterruptedException;
    }

    /** A failure worth another attempt. */
    private static final class Transient extends IOException {
        Transient(String message) {
            super(message);
        }
    }

    public ZoomRecordingSource(URI oauthBase, URI apiBase, String accountId, String clientId, String clientSecret,
            String user, Duration retryDelay) {
        this(oauthBase, apiBase, accountId, clientId, clientSecret, user, retryDelay, Duration.ofMinutes(2));
    }

    ZoomRecordingSource(URI oauthBase, URI apiBase, String accountId, String clientId, String clientSecret,
            String user, Duration retryDelay, Duration stallTimeout) {
        this.oauthBase = oauthBase;
        this.apiBase = apiBase;
        this.accountId = accountId;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.user = user;
        this.retryDelay = retryDelay;
        this.stallTimeout = stallTimeout;
    }

    @Override
    public List<Meeting> list(LocalDate from, LocalDate to) {
        String base = apiBase + "/users/" + encode(user) + "/recordings?from=" + from + "&to=" + to + "&page_size=300";
        List<Meeting> meetings = new ArrayList<>();
        String next = "";
        do {
            JsonNode page = getJson(URI.create(next.isEmpty() ? base : base + "&next_page_token=" + encode(next)));
            page.path("meetings").forEach(m -> meetings.add(meeting(m)));
            next = page.path("next_page_token").asText("");
        } while (!next.isEmpty());
        return meetings;
    }

    @Override
    public void download(RecordingFile file, Path target) {
        retrying(() -> {
            try {
                fetch(file, target);
            } catch (IOException | RuntimeException e) {
                Files.deleteIfExists(target);
                throw e;
            }
            return null;
        });
    }

    private void fetch(RecordingFile file, Path target) throws IOException, InterruptedException {
        URI uri = file.downloadUrl();
        boolean renewed = false;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            HttpRequest.Builder request = HttpRequest.newBuilder(uri);
            // The token is for Zoom only: not for the storage host a redirect may point at.
            if (uri.getAuthority().equals(file.downloadUrl().getAuthority())) {
                request.header("Authorization", "Bearer " + token());
            }
            HttpResponse<InputStream> response = sendForStream(request.build());
            try (InputStream body = response.body()) {
                int status = response.statusCode();
                if (status >= 300 && status < 400) {
                    uri = uri.resolve(response.headers().firstValue("Location")
                            .orElseThrow(() -> new IOException("Redirect without a location")));
                } else if (status == 401 && !renewed) {
                    token = null;
                    renewed = true;
                } else if (status != 200) {
                    throw failure("Download", status);
                } else if (response.headers().firstValue("Content-Type").orElse("").startsWith("text/html")) {
                    throw new IllegalStateException("Zoom returned an HTML page instead of the recording");
                } else {
                    copy(body, target);
                    if (file.size() > 0 && Files.size(target) != file.size()) {
                        throw new Transient("Incomplete download: got " + Files.size(target) + " of " + file.size()
                                + " bytes");
                    }
                    return;
                }
            }
        }
        throw new IllegalStateException("Too many redirects while downloading");
    }

    /** Waits a limited time for the headers; a request timeout could also cut off a long, healthy body. */
    private HttpResponse<InputStream> sendForStream(HttpRequest request) throws IOException, InterruptedException {
        var pending = http.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream());
        try {
            return pending.get(stallTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            pending.cancel(true);
            throw new Transient("Download stalled: no response");
        } catch (ExecutionException e) {
            throw new IOException("Download failed: " + e.getCause().getMessage(), e.getCause());
        }
    }

    /** Copies the body, closing it when no bytes arrive for a while, so a dead connection cannot hang the run. */
    private void copy(InputStream body, Path target) throws IOException {
        AtomicLong lastRead = new AtomicLong(System.nanoTime());
        AtomicBoolean stalled = new AtomicBoolean();
        var watchdog = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().factory());
        long tick = Math.max(1, stallTimeout.toMillis() / 4);
        watchdog.scheduleAtFixedRate(() -> {
            if (System.nanoTime() - lastRead.get() > stallTimeout.toNanos()) {
                stalled.set(true);
                try {
                    body.close();
                } catch (IOException ignored) {
                    // the reader fails anyway
                }
            }
        }, tick, tick, TimeUnit.MILLISECONDS);
        try (OutputStream file = Files.newOutputStream(target)) {
            byte[] buffer = new byte[65536];
            for (int read = body.read(buffer); read >= 0; read = body.read(buffer)) {
                file.write(buffer, 0, read);
                lastRead.set(System.nanoTime());
            }
        } catch (IOException e) {
            if (!stalled.get()) {
                throw e;
            }
        } finally {
            watchdog.shutdownNow();
        }
        if (stalled.get()) {
            throw new Transient("Download stalled: no data for " + stallTimeout.toSeconds() + " seconds");
        }
    }

    private JsonNode getJson(URI uri) {
        return retrying(() -> {
            HttpResponse<String> response = sendWithToken(uri);
            if (response.statusCode() == 401) {
                token = null;
                response = sendWithToken(uri);
                if (response.statusCode() == 401) {
                    throw new AuthFailedException("Zoom rejected the access token; check the app's scopes");
                }
            }
            if (response.statusCode() != 200) {
                throw failure("Zoom API " + response.body(), response.statusCode());
            }
            return JSON.readTree(response.body());
        });
    }

    private HttpResponse<String> sendWithToken(URI uri) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(uri)
                .header("Authorization", "Bearer " + token())
                .timeout(Duration.ofSeconds(60))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private String token() throws IOException, InterruptedException {
        if (token != null) {
            return token;
        }
        String basic = Base64.getEncoder()
                .encodeToString((clientId + ":" + clientSecret).getBytes(StandardCharsets.UTF_8));
        HttpRequest request = HttpRequest
                .newBuilder(URI.create(oauthBase + "/oauth/token?grant_type=account_credentials&account_id="
                        + encode(accountId)))
                .header("Authorization", "Basic " + basic)
                .timeout(Duration.ofSeconds(60))
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        int status = response.statusCode();
        if (status == 400 || status == 401 || status == 403) {
            throw new AuthFailedException("Zoom sign-in failed (" + status + "); check account id, client id and secret");
        }
        if (status != 200) {
            throw failure("Zoom sign-in", status);
        }
        token = JSON.readTree(response.body()).path("access_token").asText();
        return token;
    }

    private static RuntimeException failure(String what, int status) throws Transient {
        String message = what + " failed with HTTP " + status;
        if (status == 429 || status >= 500) {
            throw new Transient(message);
        }
        return new IllegalStateException(message);
    }

    private <T> T retrying(Call<T> call) {
        for (int attempt = 1;; attempt++) {
            try {
                return call.run();
            } catch (IOException e) {
                if (attempt == ATTEMPTS) {
                    throw new UncheckedIOException(e.getMessage(), e);
                }
                pause(retryDelay.multipliedBy(attempt));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted", e);
            }
        }
    }

    private static void pause(Duration delay) {
        try {
            Thread.sleep(delay);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted", e);
        }
    }

    private static Meeting meeting(JsonNode meeting) {
        Instant start = Instant.parse(meeting.path("start_time").asText());
        // A file still processing may have no end; give it its sibling's, so the segment waits for it.
        Map<String, Instant> ends = new HashMap<>();
        meeting.path("recording_files").forEach(f -> {
            if (!f.path("recording_end").asText("").isEmpty()) {
                ends.put(f.path("recording_start").asText(""), Instant.parse(f.path("recording_end").asText()));
            }
        });
        List<RecordingFile> files = new ArrayList<>();
        meeting.path("recording_files").forEach(f -> {
            String rawStart = f.path("recording_start").asText("");
            Instant from = rawStart.isEmpty() ? start : Instant.parse(rawStart);
            String view = f.path("recording_type").asText("");
            String id = f.path("id").asText("");
            String url = f.path("download_url").asText("");
            files.add(new RecordingFile(
                    id.isEmpty() ? view + "@" + from : id,
                    f.path("file_type").asText(""),
                    view,
                    from,
                    ends.getOrDefault(rawStart, from),
                    "completed".equals(f.path("status").asText("")),
                    url.isEmpty() ? null : URI.create(url),
                    f.path("file_size").asLong(0)));
        });
        return new Meeting(meeting.path("uuid").asText(), meeting.path("topic").asText(""), start,
                zone(meeting.path("timezone").asText("")), files);
    }

    private static ZoneId zone(String name) {
        try {
            return name.isEmpty() ? null : ZoneId.of(name);
        } catch (DateTimeException e) {
            return null;
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
