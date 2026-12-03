package normalmanv2.normalDiscGolf.impl.course.library;

import normalmanv2.normalDiscGolf.impl.competition.FlightGhost;
import normalmanv2.normalDiscGolf.impl.competition.FlightGhostFile;
import normalmanv2.normalDiscGolf.impl.competition.StrokeStandings;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class SignatureRecords {
    private final Path directory;

    public SignatureRecords(Path directory) { this.directory = directory; }

    public List<StrokeStandings.Standing> standings(SavedCourse course, int hole, int par) throws IOException {
        var yaml = read(course, hole);
        var entries = new ArrayList<StrokeStandings.Entry>();
        var players = yaml.getConfigurationSection("players");
        if (players != null) for (String key : players.getKeys(false)) {
            int strokes = players.getInt(key + ".strokes");
            String name = players.getString(key + ".name", "");
            try {
                if (strokes > 0 && !name.isBlank())
                    entries.add(new StrokeStandings.Entry(UUID.fromString(key), name, strokes, strokes - par));
            } catch (IllegalArgumentException invalid) {
                throw new IOException("Invalid signature record player", invalid);
            }
        }
        return StrokeStandings.rank(entries);
    }

    public synchronized boolean submit(SavedCourse course, int hole, UUID player, String name, int strokes,
                                       FlightGhost.Hole recording) throws IOException {
        var yaml = read(course, hole);
        String key = "players." + player;
        int previous = yaml.getInt(key + ".strokes", Integer.MAX_VALUE);
        if (strokes > previous) return false;
        if (recording != null) FlightGhostFile.saveIfMissing(ghostPath(course, hole, player, strokes), course.seed(),
                1, strokes, strokes, new FlightGhost(List.of(recording)));
        if (strokes == previous) return false;
        yaml.set(key + ".strokes", strokes);
        yaml.set(key + ".name", name);
        FileCourseLibraryStore.writeAtomically(board(course, hole), yaml.saveToString());
        return true;
    }

    public FlightGhost ghost(SavedCourse course, int hole, UUID player, int strokes) throws IOException {
        return FlightGhostFile.load(ghostPath(course, hole, player, strokes), course.seed(), 1, strokes, strokes);
    }

    private YamlConfiguration read(SavedCourse course, int hole) throws IOException {
        var yaml = new YamlConfiguration();
        Path file = board(course, hole);
        if (Files.notExists(file)) return yaml;
        try { yaml.load(file.toFile()); }
        catch (InvalidConfigurationException invalid) { throw new IOException("Invalid signature hole records", invalid); }
        return yaml;
    }

    private Path board(SavedCourse course, int hole) {
        if (hole < 0 || hole >= course.holes()) throw new IllegalArgumentException("Hole is outside the course");
        return directory.resolve(course.layoutId().toString()).resolve((hole + 1) + ".yml");
    }

    private Path ghostPath(SavedCourse course, int hole, UUID player, int strokes) {
        return board(course, hole).resolveSibling((hole + 1) + "-" + player + "-" + strokes + ".ndg");
    }
}
