package dev.robfrank.zoom2tube.adapter.out.folder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.robfrank.zoom2tube.domain.Meeting;
import dev.robfrank.zoom2tube.domain.RecordingFile;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FolderRecordingSourceTest {

    @TempDir
    Path root;

    private List<Meeting> list() {
        LocalDate any = LocalDate.parse("2026-01-01");
        return new FolderRecordingSource(root, ZoneOffset.ofHours(2)).list(any, any);
    }

    private Path write(String folder, String name, byte[] content) throws IOException {
        Path dir = Files.createDirectories(root.resolve(folder));
        return Files.write(dir.resolve(name), content);
    }

    /** The smallest MP4 the source reads: ftyp, then moov holding a version 0 mvhd. */
    private static byte[] mp4(int seconds) {
        return ByteBuffer.allocate(8 + 8 + 28)
                .putInt(8).put("ftyp".getBytes())
                .putInt(36).put("moov".getBytes())
                .putInt(28).put("mvhd".getBytes())
                .putInt(0).putInt(0).putInt(0).putInt(1000).putInt(seconds * 1000)
                .array();
    }

    @Test
    void readsTopicStartAndDurationFromFolderAndFile() throws IOException {
        write("2026-09-24 20.07.54 Club's Meeting Room", "video1.mp4", mp4(600));
        write("2026-09-24 20.07.54 Club's Meeting Room", "audio1.m4a", new byte[] {1});

        Meeting meeting = list().getFirst();

        assertThat(meeting.topic()).isEqualTo("Club's Meeting Room");
        assertThat(meeting.start()).isEqualTo(Instant.parse("2026-09-24T18:07:54Z"));
        assertThat(meeting.uuid()).isEqualTo("folder:2026-09-24 20.07.54 Club's Meeting Room");
        assertThat(meeting.files()).singleElement().satisfies(f -> {
            assertThat(f.id()).isEqualTo("folder:2026-09-24 20.07.54 Club's Meeting Room/video1.mp4");
            assertThat(f.fileType()).isEqualTo("MP4");
            assertThat(f.completed()).isTrue();
            assertThat(f.end()).isEqualTo(f.start().plusSeconds(600));
        });
    }

    @Test
    void severalFilesAreSeparateSegments() throws IOException {
        write("2026-09-24 20.07.54 Demo", "video1.mp4", mp4(60));
        write("2026-09-24 20.07.54 Demo", "video2.mp4", mp4(60));

        assertThat(list().getFirst().files()).extracting(RecordingFile::start).doesNotHaveDuplicates().hasSize(2);
    }

    @Test
    void unconvertedOrUnfinishedRecordingWaits() throws IOException {
        write("2026-09-24 20.07.54 Raw", "double_click_to_convert_01.zoom", new byte[] {1});
        write("2026-09-25 20.07.54 Half", "video1.mp4", new byte[] {0, 0, 0, 8, 'f', 't', 'y', 'p'});

        assertThat(list()).hasSize(2)
                .allSatisfy(m -> assertThat(m.files()).isNotEmpty().noneMatch(RecordingFile::completed));
    }

    @Test
    void otherFolderNamesUseTheNameAsTopicAndFoldersWithoutVideoAreSkipped() throws IOException {
        write("Board <offsite>", "talk.mp4", mp4(60));
        write("2026-09-24 20.07.54 Audio only", "audio1.m4a", new byte[] {1});

        assertThat(list()).singleElement().satisfies(m -> {
            assertThat(m.topic()).isEqualTo("Board <offsite>");
            assertThat(m.files().getFirst().id()).isEqualTo("folder:Board offsite/talk.mp4");
        });
    }

    @Test
    void downloadCopiesAndLeavesTheOriginal() throws IOException {
        Path original = write("2026-09-24 20.07.54 Demo", "video1.mp4", mp4(60));
        var source = new FolderRecordingSource(root, ZoneOffset.UTC);
        Path target = root.resolve("copy.mp4");

        source.download(list().getFirst().files().getFirst(), target);

        assertThat(target).hasSameBinaryContentAs(original);
        assertThat(original).exists();
    }

    @Test
    void missingFolderIsAConfigError() {
        var source = new FolderRecordingSource(root.resolve("nope"), ZoneOffset.UTC);

        assertThatThrownBy(() -> source.list(LocalDate.EPOCH, LocalDate.EPOCH))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("nope");
    }
}
