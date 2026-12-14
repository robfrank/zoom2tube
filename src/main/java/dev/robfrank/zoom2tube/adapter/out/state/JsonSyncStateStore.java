package dev.robfrank.zoom2tube.adapter.out.state;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import dev.robfrank.zoom2tube.domain.SyncState;
import dev.robfrank.zoom2tube.port.out.SyncStateStore;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

/** Keeps a profile's sync state in {@code state.json}. */
public final class JsonSyncStateStore implements SyncStateStore {

    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .enable(SerializationFeature.INDENT_OUTPUT)
            .build();

    private final Path dir;
    private final Path file;

    public JsonSyncStateStore(Path profileDir) {
        this.dir = profileDir;
        this.file = profileDir.resolve("state.json");
    }

    @Override
    public SyncState load() {
        if (Files.notExists(file)) {
            return SyncState.empty();
        }
        try {
            SyncState state = MAPPER.readValue(file.toFile(), SyncState.class);
            if (state == null || state.entries() == null) {
                throw new IllegalStateException("Damaged state file, fix or move it: " + file);
            }
            return state;
        } catch (IOException e) {
            throw new IllegalStateException("Damaged state file, fix or move it: " + file, e);
        }
    }

    @Override
    public void save(SyncState state) {
        try {
            Files.createDirectories(dir);
            // Temp files are created owner-only, and the move keeps that.
            Path temp = Files.createTempFile(dir, "state", ".tmp");
            MAPPER.writeValue(temp.toFile(), state);
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write " + file, e);
        }
    }

    @Override
    public Lock lock() {
        try {
            Files.createDirectories(dir);
            FileChannel channel = FileChannel.open(dir.resolve("lock"), StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE);
            FileLock held;
            try {
                held = channel.tryLock();
            } catch (OverlappingFileLockException e) {
                held = null;
            }
            if (held == null) {
                channel.close();
                throw new IllegalStateException("another run is active for " + dir);
            }
            return () -> {
                try {
                    channel.close();
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            };
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot lock " + dir, e);
        }
    }
}
