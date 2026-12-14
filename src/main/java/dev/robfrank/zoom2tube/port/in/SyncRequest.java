package dev.robfrank.zoom2tube.port.in;

import java.time.LocalDate;

/** {@code since} is null unless older recordings are wanted too. */
public record SyncRequest(boolean dryRun, LocalDate since) {
}
