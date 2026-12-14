package dev.robfrank.zoom2tube.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProfileConfigTest {

    @TempDir
    Path home;

    private Path write(String profile, String channel, String user) throws IOException {
        Path dir = Files.createDirectories(home.resolve("profiles").resolve(profile));
        Files.writeString(dir.resolve("channel-id"), channel);
        return Files.writeString(dir.resolve("config.properties"), "zoom.account-id=acc\nzoom.user=" + user + "\n");
    }

    @Test
    void envOverridesFile() throws IOException {
        write("default", "C1", "file@example.com");

        var config = ProfileConfig.load(home, "default", Map.of("ZOOM2TUBE_ZOOM_USER", "env@example.com"));

        assertThat(config.require("zoom.user")).isEqualTo("env@example.com");
        assertThat(config.require("zoom.account-id")).isEqualTo("acc");
    }

    @Test
    void missingKeyNamesKeyAndFile() {
        var config = ProfileConfig.load(home, "default", Map.of());

        assertThatThrownBy(() -> config.require("zoom.client-id")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("zoom.client-id")
                .hasMessageContaining(home.resolve("profiles/default/config.properties").toString());
    }

    @Test
    void rejectsPathLikeName() {
        assertThatThrownBy(() -> ProfileConfig.load(home, "../x", Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void tightensFilePermissions() throws IOException {
        Path file = write("default", "C1", "a@example.com");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));

        ProfileConfig.load(home, "default", Map.of());

        assertThat(Files.getPosixFilePermissions(file)).isEqualTo(PosixFilePermissions.fromString("rw-------"));
    }

    @Test
    void rejectsOverlappingProfiles() throws IOException {
        write("one", "C1", "a@example.com");
        write("two", "C1", "A@Example.com");

        assertThatThrownBy(() -> ProfileConfig.rejectOverlap(home, "two", Map.of()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("one");
    }

    @Test
    void folderWithoutZoomKeysDisablesCloud() throws IOException {
        Path dir = Files.createDirectories(home.resolve("profiles/default"));
        Files.writeString(dir.resolve("config.properties"), "folder.path=~/Zoom\nzoom.account-id=\n");

        var config = ProfileConfig.load(home, "default", Map.of());

        assertThat(config.usesZoom()).isFalse();
        assertThat(config.folder()).contains(Path.of(System.getProperty("user.home"), "Zoom"));
    }

    @Test
    void anyZoomKeyOrNoFolderMeansCloud() throws IOException {
        write("default", "C1", "a@example.com");

        assertThat(ProfileConfig.load(home, "default", Map.of("ZOOM2TUBE_FOLDER_PATH", "rec")).usesZoom()).isTrue();
        assertThat(ProfileConfig.load(home, "none", Map.of()).usesZoom()).isTrue();
        assertThat(ProfileConfig.load(home, "default", Map.of()).folder()).isEmpty();
    }

    @Test
    void rejectsProfilesSharingFolderAndChannel() throws IOException {
        for (String name : new String[] {"one", "two"}) {
            Path file = write(name, "C1", name + "@example.com");
            Files.writeString(file, "folder.path=/rec\n", StandardOpenOption.APPEND);
        }

        assertThatThrownBy(() -> ProfileConfig.rejectOverlap(home, "two", Map.of()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("one");
    }

    @Test
    void allowsSameUserOnDifferentChannels() throws IOException {
        write("one", "C1", "a@example.com");
        write("two", "C2", "a@example.com");

        assertThatCode(() -> ProfileConfig.rejectOverlap(home, "two", Map.of())).doesNotThrowAnyException();
    }
}
