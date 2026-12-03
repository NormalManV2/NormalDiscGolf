package normalmanv2.normalDiscGolf.impl.course.library;

import normalmanv2.normalDiscGolf.impl.competition.FlightGhost;
import normalmanv2.normalDiscGolf.impl.competition.FlightGhostFile;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.UUID;

public final class FriendChallenges {
    public static final int STROKE_LIMIT = 12;
    public record Card(String code, CourseLibraryEntry entry, String author, FlightGhost ghost) {}

    private final Path directory;

    public FriendChallenges(Path directory) { this.directory = directory; }

    public synchronized String publish(CourseLibraryEntry entry, String author, FlightGhost ghost) throws IOException {
        String code;
        do {
            code = UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        } while (Files.exists(path(code, ".yml")) || Files.exists(path(code, ".ndg")));
        var metadata = FileCourseLibraryStore.encode(entry);
        metadata.set("challenge-author", author);
        metadata.set("challenge-strokes", ghost.totalStrokes());
        var course = entry.course();
        Path recording = path(code, ".ndg");
        FlightGhostFile.saveIfMissing(recording, course.seed(), course.holes(), STROKE_LIMIT,
                Math.toIntExact(ghost.totalStrokes()), ghost);
        try {
            FileCourseLibraryStore.writeAtomically(path(code, ".yml"), metadata.saveToString());
        } catch (IOException failure) {
            try { Files.deleteIfExists(recording); }
            catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
        return code;
    }

    public Card resolve(String input) throws IOException {
        String code = input.toUpperCase(Locale.ROOT);
        if (!code.matches("[0-9A-F]{8}") || Files.notExists(path(code, ".yml"))) return null;
        try {
            var yaml = new YamlConfiguration();
            yaml.load(path(code, ".yml").toFile());
            var entry = FileCourseLibraryStore.decode(yaml);
            String author = yaml.getString("challenge-author", "");
            int total = yaml.getInt("challenge-strokes");
            var course = entry.course();
            var ghost = FlightGhostFile.load(path(code, ".ndg"), course.seed(), course.holes(), STROKE_LIMIT, total);
            if (ghost == null || author.isBlank()) throw new IOException("Friend challenge recording is incomplete");
            return new Card(code, entry, author, ghost);
        } catch (InvalidConfigurationException | IllegalArgumentException invalid) {
            throw new IOException("Invalid friend challenge", invalid);
        }
    }

    private Path path(String code, String extension) { return directory.resolve(code + extension); }
}
