package dev.robfrank.zoom2tube.bootstrap;

import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.regex.Pattern;

/** One profile's settings: {@code config.properties}, overridden by environment variables. */
public record ProfileConfig(Path dir, Map<String, String> values) {

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_-]+");
    private static final List<String> KEYS = List.of("zoom.account-id", "zoom.client-id", "zoom.client-secret",
            "zoom.user", "google.client-secrets", "folder.path");
    private static final String FILE = "config.properties";

    public static ProfileConfig load(Path home, String profile, Map<String, String> env) {
        if (!NAME.matcher(profile).matches()) {
            throw new IllegalArgumentException("Profile names use letters, digits, - and _ only: " + profile);
        }
        Path dir = home.resolve("profiles").resolve(profile);
        Map<String, String> values = read(dir.resolve(FILE));
        for (String key : KEYS) {
            String value = env.get("ZOOM2TUBE_" + key.toUpperCase(Locale.ROOT).replace('.', '_').replace('-', '_'));
            if (value != null && !value.isBlank()) {
                values.put(key, value);
            }
        }
        return new ProfileConfig(dir, values);
    }

    public String require(String key) {
        String value = values.get(key);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(key + " is missing; set it in " + dir.resolve(FILE));
        }
        return value.strip();
    }

    /** The local recordings folder, if set. A relative path is relative to the profile folder. */
    public Optional<Path> folder() {
        String path = values.get("folder.path");
        if (path == null || path.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(dir.resolve(expand(path.strip())));
    }

    /** Cloud sync is skipped only for a folder profile with no Zoom key at all, so a half-filled one still fails. */
    public boolean usesZoom() {
        return folder().isEmpty() || values.entrySet().stream()
                .anyMatch(e -> e.getKey().startsWith("zoom.") && !e.getValue().isBlank());
    }

    static String expand(String path) {
        return path.startsWith("~/") ? System.getProperty("user.home") + path.substring(1) : path;
    }

    /** Two profiles with the same channel and the same Zoom user or folder would upload everything twice. */
    public static void rejectOverlap(Path home, String profile, Map<String, String> env) {
        ProfileConfig current = load(home, profile, env);
        String channel = current.channel();
        Path profiles = home.resolve("profiles");
        if (channel == null || Files.notExists(profiles)) {
            return;
        }
        try (var others = Files.list(profiles)) {
            others.filter(Files::isDirectory)
                    .map(dir -> dir.getFileName().toString())
                    .filter(name -> !name.equals(profile) && NAME.matcher(name).matches())
                    .forEach(name -> {
                        // Environment overrides belong to this run, not to the other profile.
                        ProfileConfig other = load(home, name, Map.of());
                        boolean sameZoom = current.same(other, "zoom.account-id") && current.same(other, "zoom.user");
                        boolean sameFolder = current.folder().isPresent() && current.folder().equals(other.folder());
                        if (channel.equals(other.channel()) && (sameZoom || sameFolder)) {
                            throw new IllegalArgumentException("Profiles " + profile + " and " + name
                                    + " upload the same recordings to the same YouTube channel; keep only one of them");
                        }
                    });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private boolean same(ProfileConfig other, String key) {
        String mine = values.get(key);
        String theirs = other.values.get(key);
        return mine != null && theirs != null && mine.strip().equalsIgnoreCase(theirs.strip());
    }

    private String channel() {
        Path file = dir.resolve("channel-id");
        try {
            return Files.exists(file) ? Files.readString(file).strip() : null;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Map<String, String> read(Path file) {
        Map<String, String> values = new HashMap<>();
        if (Files.notExists(file)) {
            return values;
        }
        try {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
            Properties properties = new Properties();
            try (Reader reader = Files.newBufferedReader(file)) {
                properties.load(reader);
            }
            properties.stringPropertyNames().forEach(k -> values.put(k, properties.getProperty(k)));
            return values;
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + file, e);
        }
    }
}
