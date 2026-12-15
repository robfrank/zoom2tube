package dev.robfrank.zoom2tube.adapter.out.youtube;

import com.google.api.client.auth.oauth2.Credential;
import com.google.api.client.extensions.java6.auth.oauth2.AuthorizationCodeInstalledApp;
import com.google.api.client.extensions.jetty.auth.oauth2.LocalServerReceiver;
import com.google.api.client.googleapis.auth.oauth2.GoogleAuthorizationCodeFlow;
import com.google.api.client.googleapis.auth.oauth2.GoogleClientSecrets;
import com.google.api.client.http.HttpBackOffIOExceptionHandler;
import com.google.api.client.http.HttpBackOffUnsuccessfulResponseHandler;
import com.google.api.client.http.HttpRequestInitializer;
import com.google.api.client.http.javanet.NetHttpTransport;
import com.google.api.client.json.gson.GsonFactory;
import com.google.api.client.util.ExponentialBackOff;
import com.google.api.client.util.store.FileDataStoreFactory;
import com.google.api.services.youtube.YouTube;
import com.google.api.services.youtube.YouTubeScopes;
import dev.robfrank.zoom2tube.port.out.AuthFailedException;
import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

/** Signs in to YouTube and builds a client from the stored sign-in. */
public final class YouTubeAuth {

    private static final String USER = "user";

    private final Path clientSecrets;
    private final Path tokenDir;

    public YouTubeAuth(Path clientSecrets, Path tokenDir) {
        this.clientSecrets = clientSecrets;
        this.tokenDir = tokenDir;
    }

    /** Opens the browser for a fresh sign-in and returns the channel id. */
    public String authorize() {
        try {
            GoogleAuthorizationCodeFlow flow = flow();
            // A stored sign-in would be reused, even a revoked one or one for another channel.
            flow.getCredentialDataStore().delete(USER);
            Credential credential = new AuthorizationCodeInstalledApp(flow, new LocalServerReceiver()) {
                @Override
                protected void onAuthorization(
                        com.google.api.client.auth.oauth2.AuthorizationCodeRequestUrl url) throws IOException {
                    url.set("prompt", "consent select_account");
                    String address = url.build();
                    System.out.println("Please open the following address in your browser:");
                    System.out.println("  " + address);
                    if (BrowserOpener.open(address)) {
                        System.out.println("Attempting to open that address in the default browser now...");
                    }
                }
            }.authorize(USER);
            var channels = build(credential).channels().list(List.of("id")).setMine(true).execute().getItems();
            if (channels == null || channels.isEmpty()) {
                throw new AuthFailedException("The signed-in account has no YouTube channel");
            }
            return channels.getFirst().getId();
        } catch (IOException e) {
            throw YouTubeVideoPublisher.translate(e);
        }
    }

    /** Never opens a browser. */
    public YouTube client() {
        try {
            Credential credential = flow().loadCredential(USER);
            if (credential == null || credential.getRefreshToken() == null) {
                throw new AuthFailedException("Not signed in to YouTube; run: zoom2tube auth");
            }
            return build(credential);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private GoogleAuthorizationCodeFlow flow() throws IOException {
        if (Files.notExists(clientSecrets)) {
            throw new IllegalArgumentException("Google client file not found: " + clientSecrets);
        }
        Files.createDirectories(tokenDir);
        Files.setPosixFilePermissions(tokenDir, PosixFilePermissions.fromString("rwx------"));
        GsonFactory json = GsonFactory.getDefaultInstance();
        try (Reader reader = Files.newBufferedReader(clientSecrets)) {
            return new GoogleAuthorizationCodeFlow.Builder(new NetHttpTransport(), json,
                    GoogleClientSecrets.load(json, reader),
                    List.of(YouTubeScopes.YOUTUBE_UPLOAD, YouTubeScopes.YOUTUBE_READONLY))
                    .setDataStoreFactory(new FileDataStoreFactory(tokenDir.toFile()))
                    .setAccessType("offline")
                    .build();
        }
    }

    private static YouTube build(Credential credential) {
        HttpRequestInitializer initializer = request -> {
            credential.initialize(request);
            var onStatus = new HttpBackOffUnsuccessfulResponseHandler(new ExponentialBackOff());
            // The credential refreshes on 401; anything else gets backoff on server errors.
            request.setUnsuccessfulResponseHandler((req, response, supportsRetry) ->
                    credential.handleResponse(req, response, supportsRetry)
                            || onStatus.handleResponse(req, response, supportsRetry));
            request.setIOExceptionHandler(new HttpBackOffIOExceptionHandler(new ExponentialBackOff()));
        };
        return new YouTube.Builder(new NetHttpTransport(), GsonFactory.getDefaultInstance(), initializer)
                .setApplicationName("zoom2tube")
                .build();
    }
}
