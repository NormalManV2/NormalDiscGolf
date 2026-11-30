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
import java.time.format.DateTimeParseException;
import java.time.temporal.TemporalAdjusters;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Rotates through pinned layouts and freezes a copy for each UTC week. */
public final class FeaturedChallenge {
    private final Path directory;
    private final CourseLibraryStore library;
    private final Clock clock;
    private final CourseRecords personalBests;

    public record Definition(LocalDate week, CourseLibraryEntry entry) {
        public SavedCourse course() { return entry.course(); }
        public LocalDate nextWeek() { return week.plusWeeks(1); }
        public String description() {
            return "Featured Challenge • " + entry.displayName() + " • Week of " + week + " UTC";
        }
    }

    public record PersonalBest(StrokeStandings.Entry score, boolean hasGhost) {}

    public FeaturedChallenge(Path directory, CourseLibraryStore library, Clock clock) {
        this.directory = directory;
        this.library = library;
        this.clock = clock.withZone(ZoneOffset.UTC);
        this.personalBests = new CourseRecords(directory.resolve("personal-bests"));
    }

    public synchronized Definition current() throws IOException {
        LocalDate week = currentWeek();
        Path file = weekFile(week);
        if (Files.exists(file)) return new Definition(week, read(file));

        var pinned = library.featuredCourses().stream().map(CourseLibraryStore.FeaturedCourse::entry)
                .sorted(Comparator.comparing(entry -> entry.course().layoutId())).toList();
        if (pinned.isEmpty()) return null;

        // A stable layout order avoids repeats until all remaining layouts have had a turn.
        var previous = weeksBefore(week);
        UUID lastLayout = previous.isEmpty() ? null : read(weekFile(previous.get(0))).course().layoutId();
        var next = pinned.stream().filter(entry -> lastLayout == null || entry.course().layoutId().compareTo(lastLayout) > 0)
                .findFirst().orElse(pinned.get(0));
        FileCourseLibraryStore.writeAtomically(file, FileCourseLibraryStore.encode(next).saveToString());
        return new Definition(week, next);
    }

    public CourseRecords leaderboard(Definition challenge) {
        return new CourseRecords(directory.resolve("scores").resolve(challenge.week().toString()));
    }

    public CourseRecords personalBests() { return personalBests; }

    public List<LocalDate> archivedWeeks() throws IOException { return weeksBefore(currentWeek()); }

    public boolean isCurrentWeek(LocalDate week) { return currentWeek().equals(week); }

    public Optional<Definition> archived(LocalDate week) throws IOException {
        if (week.getDayOfWeek() != DayOfWeek.MONDAY || !week.isBefore(currentWeek())) return Optional.empty();
        Path file = weekFile(week);
        return Files.notExists(file) ? Optional.empty() : Optional.of(new Definition(week, read(file)));
    }

    public PersonalBest personalBest(Definition challenge, UUID player) throws IOException {
        var best = personalBests.scores(challenge.course()).get(player);
        return new PersonalBest(best, best != null && personalBests.ghost(challenge.course(), best) != null);
    }

    private LocalDate currentWeek() {
        return LocalDate.now(clock).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    private Path weekFile(LocalDate week) { return directory.resolve("weeks").resolve(week + ".yml"); }

    private List<LocalDate> weeksBefore(LocalDate week) throws IOException {
        Path weeks = directory.resolve("weeks");
        if (Files.notExists(weeks)) return List.of();
        try (var files = Files.list(weeks)) {
            return files.filter(Files::isRegularFile).map(FeaturedChallenge::weekOf).filter(Objects::nonNull)
                    .filter(date -> date.isBefore(week)).sorted(Comparator.reverseOrder()).toList();
        }
    }

    private static LocalDate weekOf(Path path) {
        String file = path.getFileName().toString();
        if (!file.endsWith(".yml")) return null;
        try {
            LocalDate date = LocalDate.parse(file.substring(0, file.length() - 4));
            return date.getDayOfWeek() == DayOfWeek.MONDAY ? date : null;
        } catch (DateTimeParseException invalid) {
            return null;
        }
    }

    private static CourseLibraryEntry read(Path file) throws IOException {
        var yaml = new YamlConfiguration();
        try {
            yaml.load(file.toFile());
        } catch (InvalidConfigurationException invalid) {
            throw new IOException("Invalid featured challenge", invalid);
        }
        return FileCourseLibraryStore.decode(yaml);
    }
}
