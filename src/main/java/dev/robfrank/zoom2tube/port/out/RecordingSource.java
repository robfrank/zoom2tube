package dev.robfrank.zoom2tube.port.out;

import dev.robfrank.zoom2tube.domain.Meeting;
import dev.robfrank.zoom2tube.domain.RecordingFile;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

public interface RecordingSource {

    /** Meetings recorded between two UTC dates, both inclusive and at most 30 days apart. */
    List<Meeting> list(LocalDate from, LocalDate to);

    void download(RecordingFile file, Path target);

    /** A source that does not narrow by date is listed once, and the start date does not apply to it. */
    default boolean listsByDate() {
        return true;
    }
}
