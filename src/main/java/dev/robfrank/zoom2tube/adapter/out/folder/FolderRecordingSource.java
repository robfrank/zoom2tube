package dev.robfrank.zoom2tube.adapter.out.folder;

import dev.robfrank.zoom2tube.domain.Meeting;
import dev.robfrank.zoom2tube.domain.RecordingFile;
import dev.robfrank.zoom2tube.port.out.RecordingSource;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Recordings Zoom saved on this computer: one subfolder per meeting. Files are only read. */
public final class FolderRecordingSource implements RecordingSource {

    private static final Pattern NAME = Pattern.compile("(\\d{4}-\\d{2}-\\d{2} \\d{2}\\.\\d{2}\\.\\d{2}) (.+)");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm.ss");

    private final Path root;
    private final ZoneId zone;

    public FolderRecordingSource(Path root, ZoneId zone) {
        this.root = root;
        this.zone = zone;
    }

    @Override
    public boolean listsByDate() {
        return false;
    }

    @Override
    public List<Meeting> list(LocalDate from, LocalDate to) {
        if (!Files.isDirectory(root)) {
            throw new IllegalArgumentException("folder.path is not a folder: " + root);
        }
        List<Meeting> meetings = new ArrayList<>();
        for (Path dir : children(root)) {
            if (Files.isDirectory(dir)) {
                meeting(dir).ifPresent(meetings::add);
            }
        }
        return meetings;
    }

    @Override
    public void download(RecordingFile file, Path target) {
        try {
            Files.copy(Path.of(file.downloadUrl()), target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot copy " + file.id(), e);
        }
    }

    private Optional<Meeting> meeting(Path dir) {
        String name = dir.getFileName().toString();
        List<Path> files = children(dir).stream().filter(Files::isRegularFile).toList();
        List<Path> videos = files.stream().filter(f -> hasExtension(f, ".mp4")).toList();
        boolean converting = files.stream().anyMatch(f -> hasExtension(f, ".zoom"));
        if (videos.isEmpty() && !converting) {
            return Optional.empty();
        }
        Matcher matcher = NAME.matcher(name);
        Instant start = null;
        String topic = name;
        if (matcher.matches()) {
            try {
                start = LocalDateTime.parse(matcher.group(1), STAMP).atZone(zone).toInstant();
                topic = matcher.group(2);
            } catch (DateTimeParseException e) {
                // Looks like a date but is not one: treat the whole name as the topic.
            }
        }
        if (start == null) {
            start = modified(dir);
        }
        List<RecordingFile> recordings = new ArrayList<>();
        for (Path video : videos.isEmpty() ? List.of(dir) : videos) {
            // A millisecond apart, so each file is its own segment.
            Instant from = start.plusMillis(recordings.size());
            Optional<Duration> duration = videos.isEmpty() ? Optional.empty() : duration(video);
            recordings.add(new RecordingFile(id(video), "MP4", null, from, from.plus(duration.orElse(Duration.ZERO)),
                    !converting && duration.isPresent(), video.toUri(), size(video)));
        }
        return Optional.of(new Meeting("folder:" + name, topic, start, zone, recordings));
    }

    /** Ids end up in video descriptions, where YouTube rejects angle brackets. */
    private String id(Path path) {
        return "folder:" + root.relativize(path).toString().replace("<", "").replace(">", "");
    }

    /** From the {@code moov/mvhd} box; empty while the file has none, as when it is still being written. */
    private static Optional<Duration> duration(Path file) {
        try (FileChannel channel = FileChannel.open(file)) {
            long end = channel.size();
            long position = 0;
            while (position + 8 <= end) {
                ByteBuffer header = read(channel, position, 8);
                long size = Integer.toUnsignedLong(header.getInt());
                String type = new String(header.array(), 4, 4);
                int headerSize = 8;
                if (size == 1) {
                    size = read(channel, position + 8, 8).getLong();
                    headerSize = 16;
                }
                if (size < headerSize || size > end - position) {
                    break;
                }
                if (type.equals("moov")) {
                    // Step inside: mvhd is one of its children.
                    end = position + size;
                    position += headerSize;
                    continue;
                }
                if (type.equals("mvhd")) {
                    int version = read(channel, position + headerSize, 1).get();
                    ByteBuffer body = read(channel, position + headerSize + (version == 1 ? 20 : 12),
                            version == 1 ? 12 : 8);
                    long timescale = Integer.toUnsignedLong(body.getInt());
                    long units = version == 1 ? body.getLong() : Integer.toUnsignedLong(body.getInt());
                    return timescale == 0 ? Optional.empty() : Optional.of(Duration.ofSeconds(units / timescale));
                }
                position += size;
            }
            return Optional.empty();
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + file, e);
        }
    }

    private static ByteBuffer read(FileChannel channel, long position, int length) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocate(length);
        while (buffer.hasRemaining()) {
            if (channel.read(buffer, position + buffer.position()) < 0) {
                throw new IOException("Unexpected end of file");
            }
        }
        return buffer.flip();
    }

    private static boolean hasExtension(Path file, String extension) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(extension) && !name.startsWith(".");
    }

    private static List<Path> children(Path dir) {
        try (var entries = Files.list(dir)) {
            return entries.sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot list " + dir, e);
        }
    }

    private static Instant modified(Path path) {
        try {
            return Files.getLastModifiedTime(path).toInstant();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static long size(Path path) {
        try {
            return Files.size(path);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
