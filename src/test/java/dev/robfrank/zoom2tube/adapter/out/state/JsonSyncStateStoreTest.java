package dev.robfrank.zoom2tube.adapter.out.state;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.robfrank.zoom2tube.domain.SyncEntry;
import dev.robfrank.zoom2tube.domain.SyncState;
import dev.robfrank.zoom2tube.domain.SyncStatus;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JsonSyncStateStoreTest {

    @TempDir
    Path dir;

    private static SyncState sample() {
        Instant at = Instant.parse("2026-12-14T09:00:00Z");
        return new SyncState(LocalDate.parse("2026-12-14"), at,
                Map.of("f", new SyncEntry("f", "m", at, at, "Demo", SyncStatus.FAILED, "yt", "boom", at)));
    }

    @Test
    void missingFileLoadsEmpty() {
        assertThat(new JsonSyncStateStore(dir).load()).isEqualTo(SyncState.empty());
    }

    @Test
    void roundTripsAllFields() {
        var store = new JsonSyncStateStore(dir);
        store.save(sample());

        assertThat(store.load()).isEqualTo(sample());
    }

    @Test
    void damagedFileThrowsAndIsUntouched() throws IOException {
        Path file = dir.resolve("state.json");
        Files.writeString(file, "{oops");

        assertThatThrownBy(() -> new JsonSyncStateStore(dir).load()).hasMessageContaining(file.toString());
        assertThat(file).hasContent("{oops");
    }

    @Test
    void writesOwnerOnly() throws IOException {
        new JsonSyncStateStore(dir).save(sample());

        assertThat(Files.getPosixFilePermissions(dir.resolve("state.json")))
                .isEqualTo(PosixFilePermissions.fromString("rw-------"));
    }

    @Test
    void secondLockFails() {
        var store = new JsonSyncStateStore(dir);
        try (var lock = store.lock()) {
            assertThatThrownBy(() -> new JsonSyncStateStore(dir).lock())
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("another run");
        }
    }

    @Test
    void lockIsReusableAfterClose() {
        var store = new JsonSyncStateStore(dir);
        store.lock().close();
        store.lock().close();
    }
}
