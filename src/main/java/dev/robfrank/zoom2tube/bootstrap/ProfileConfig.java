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
import java.util.Properties;
import java.util.regex.Pattern;

/** One profile's settings: {@code config.properties}, overridden by environment variables. */
public record ProfileConfig(Path dir, Map<String, String> values) {

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_-]+");
    private static final List<String> KEYS = List.of("zoom.account-id", "zoom.client-id", "zoom.client-secret",
            "zoom.user", "google.client-secrets");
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

    /** Two profiles with the same Zoom user and channel would upload everything twice. */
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
                        if (channel.equals(other.channel())
                                && current.same(other, "zoom.account-id") && current.same(other, "zoom.user")) {
                            throw new IllegalArgumentException("Profiles " + profile + " and " + name
                                    + " use the same Zoom user and YouTube channel; keep only one of them");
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
