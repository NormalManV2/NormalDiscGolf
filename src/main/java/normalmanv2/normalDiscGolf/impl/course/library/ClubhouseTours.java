package normalmanv2.normalDiscGolf.impl.course.library;

import normalmanv2.normalDiscGolf.impl.competition.StrokeStandings;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class ClubhouseTours {
    public static final int LEGS = 3;

    public record Tour(LocalDate friday, List<CourseLibraryEntry> courses) {
        public Tour {
            courses = List.copyOf(courses);
            if (friday.getDayOfWeek() != DayOfWeek.FRIDAY || courses.size() != LEGS
                    || courses.stream().map(entry -> entry.course().layoutId()).distinct().count() != LEGS)
                throw new IllegalArgumentException("Choose three distinct featured layouts for a Friday start.");
        }

        public LocalDate closes() { return friday.plusDays(3); }
        public int par() { return courses.stream().mapToInt(entry -> entry.course().par()).sum(); }
    }

    public record Card(List<Integer> strokes) {
        public Card { strokes = List.copyOf(strokes); }
        public boolean complete() { return strokes.size() == LEGS && strokes.stream().allMatch(score -> score > 0); }
        public int total() { return strokes.stream().mapToInt(Integer::intValue).sum(); }
    }

    private final Path directory;
    private final Clock clock;

    public ClubhouseTours(Path directory, Clock clock) {
        this.directory = directory;
        this.clock = clock.withZone(ZoneOffset.UTC);
    }

    public LocalDate weekend() {
        LocalDate today = LocalDate.now(clock);
        LocalDate lastFriday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.FRIDAY));
        return today.isBefore(lastFriday.plusDays(3)) ? lastFriday : lastFriday.plusWeeks(1);
    }

    public boolean open(Tour tour) {
        LocalDate today = LocalDate.now(clock);
        return !today.isBefore(tour.friday()) && today.isBefore(tour.closes());
    }

    public synchronized Tour schedule(List<CourseLibraryEntry> layouts) throws IOException {
        var tour = new Tour(weekend(), layouts);
        Path file = path(tour.friday(), "tour");
        if (Files.exists(file)) throw new IllegalArgumentException("This weekend already has a tour.");
        var yaml = new YamlConfiguration();
        for (int i = 0; i < LEGS; i++)
            yaml.set("legs." + (i + 1), FileCourseLibraryStore.encode(layouts.get(i)).saveToString());
        FileCourseLibraryStore.writeAtomically(file, yaml.saveToString());
        return tour;
    }

    public Tour find(LocalDate friday) throws IOException {
        if (friday.getDayOfWeek() != DayOfWeek.FRIDAY) throw new IllegalArgumentException("Use the tour's Friday date.");
        Path file = path(friday, "tour");
        if (Files.notExists(file)) return null;
        var yaml = load(file);
        var layouts = new ArrayList<CourseLibraryEntry>(LEGS);
        for (int i = 1; i <= LEGS; i++) {
            var entry = new YamlConfiguration();
            String data = yaml.getString("legs." + i);
            if (data == null) throw new IOException("Missing tour layout");
            try { entry.loadFromString(data); }
            catch (InvalidConfigurationException invalid) { throw new IOException("Invalid tour layout", invalid); }
            layouts.add(FileCourseLibraryStore.decode(entry));
        }
        return new Tour(friday, layouts);
    }

    public Card card(Tour tour, UUID player) throws IOException {
        return card(load(path(tour.friday(), "scores")), tour, player.toString());
    }

    public synchronized Card submit(Tour tour, int leg, UUID player, String name, int strokes) throws IOException {
        if (!open(tour)) throw new IllegalArgumentException("This tour is closed.");
        int holes = tour.courses().get(leg).course().holes();
        if (strokes < holes || strokes > holes * FriendChallenges.STROKE_LIMIT) throw new IllegalArgumentException("Invalid tour score.");
        Path file = path(tour.friday(), "scores");
        var yaml = load(file);
        Card current = card(yaml, tour, player.toString());
        int previous = current.strokes().get(leg);
        if (previous == 0 || strokes < previous) {
            yaml.set("players." + player + ".name", name);
            yaml.set("players." + player + ".legs." + (leg + 1), strokes);
            FileCourseLibraryStore.writeAtomically(file, yaml.saveToString());
            return card(yaml, tour, player.toString());
        }
        return current;
    }

    public List<StrokeStandings.Standing> standings(Tour tour) throws IOException {
        var yaml = load(path(tour.friday(), "scores"));
        var rows = new ArrayList<StrokeStandings.Entry>();
        var players = yaml.getConfigurationSection("players");
        if (players != null) for (String id : players.getKeys(false)) {
            Card card = card(yaml, tour, id);
            String name = players.getString(id + ".name", "");
            if (card.complete() && !name.isBlank())
                rows.add(new StrokeStandings.Entry(UUID.fromString(id), name, card.total(), card.total() - tour.par()));
        }
        return StrokeStandings.rank(rows);
    }

    private static Card card(YamlConfiguration yaml, Tour tour, String player) throws IOException {
        var scores = new ArrayList<Integer>(LEGS);
        for (int i = 0; i < LEGS; i++) {
            int score = yaml.getInt("players." + player + ".legs." + (i + 1));
            int holes = tour.courses().get(i).course().holes();
            if (score != 0 && (score < holes || score > holes * FriendChallenges.STROKE_LIMIT))
                throw new IOException("Invalid stored tour score");
            scores.add(score);
        }
        return new Card(scores);
    }

    private Path path(LocalDate date, String kind) { return directory.resolve(date + "-" + kind + ".yml"); }

    private static YamlConfiguration load(Path file) throws IOException {
        var yaml = new YamlConfiguration();
        if (Files.notExists(file)) return yaml;
        try { yaml.load(file.toFile()); }
        catch (InvalidConfigurationException invalid) { throw new IOException("Invalid clubhouse tour data", invalid); }
        return yaml;
    }
}
