package normalmanv2.normalDiscGolf.impl.admin;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import normalmanv2.normalDiscGolf.NormalDiscGolfPlugin;
import normalmanv2.normalDiscGolf.api.round.GameRound;
import normalmanv2.normalDiscGolf.impl.NDGManager;
import normalmanv2.normalDiscGolf.impl.course.CourseImpl;
import normalmanv2.normalDiscGolf.impl.course.grid.CourseGenerationProfile;
import normalmanv2.normalDiscGolf.impl.course.grid.CourseGenerationSettings;
import normalmanv2.normalDiscGolf.impl.course.grid.CourseGrid;
import normalmanv2.normalDiscGolf.impl.course.tile.TileTypes;
import normalmanv2.normalDiscGolf.impl.resourcepack.PackedIntegration;
import normalmanv2.normalDiscGolf.impl.round.RoundFormat;
import normalmanv2.normalDiscGolf.impl.round.SetupTestRound;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.regex.Pattern;

/** Captures typed diagnostics on the server thread and writes a snapshot off-thread. */
public final class DiagnosticReports extends Handler {
    private static final int ERROR_LIMIT = 32;
    private static final int RECENT_COURSE_LIMIT = 12;
    private static final int LIVE_COURSE_LIMIT = 24;
    private static final int ROUND_EVENT_LIMIT = 16;
    private static final String PACKAGE = "normalmanv2.normalDiscGolf.";
    private static final Pattern ROUND_ID = Pattern.compile("ndg_[a-z0-9_-]{1,55}_[0-9a-f-]{36}");
    private static final Pattern PRESET = Pattern.compile("[a-zA-Z0-9_ -]{1,80}");
    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("uuuuMMdd-HHmmss")
            .withZone(ZoneOffset.UTC);
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();

    public enum Phase { QUEUED, PREPARING, READY, PREPARATION_FAILED, START_FAILED, ACTIVE, FLIGHT_FAILED, FINISHED, CANCELED }
    public enum RoundEvent { DISCONNECTED, RECONNECTED, GRACE_EXPIRED, HANDOFF_FAILED, REPLAY_FAILED, STARTED_EARLY }
    public enum Stage { AIM, FLIGHT, REPLAY, LIE_CHOICE, TURN, PREVIEW, QUEUE }

    private record Recipe(String seed, String preset, CourseGrid.Layout layout, int width, int depth,
                          CourseGenerationSettings settings, List<TileTypes> tiles, boolean mandatoryRoutesEnabled) {}
    private record CourseEntry(String at, String round, Phase phase, String format, String source, int holes,
                               Integer currentHole, int players, Recipe recipe, boolean privateRound,
                               Long preparationMillis, Map<RoundEvent, Integer> eventCounts, List<RoundEventEntry> events) {}
    private record RoundEventEntry(String at, RoundEvent event, Stage stage, Integer hole) {}
    private record Issue(String at, String level, String location, String exception, String cause, List<String> frames) {}
    private record Defaults(String preset, int holes, List<String> terrains, String fixedSeed) {}
    private record Report(int reportVersion, String generatedAt, String pluginVersion, String serverVersion,
                          String bukkitVersion, String javaVersion, int generatorVersion, int onlinePlayers,
                          String clubhouse, Defaults courseDefaults, String packStatus,
                          PackedIntegration.DiagnosticState resourcePack, int liveRoundCount, List<CourseEntry> liveRounds,
                          List<CourseEntry> recentCourses, List<Issue> recentWarningsAndErrors) {}

    private final NormalDiscGolfPlugin plugin;
    private final Path directory;
    private final LinkedHashMap<String, CourseEntry> courses = new LinkedHashMap<>();
    private final Map<GameRound, RoundTrace> traces = new WeakHashMap<>();
    private final ArrayDeque<Issue> issues = new ArrayDeque<>();

    private static final class RoundTrace {
        private Long preparingSince;
        private Long preparationMillis;
        private Phase phase;
        private final Map<RoundEvent, Integer> counts = new EnumMap<>(RoundEvent.class);
        private final ArrayDeque<RoundEventEntry> events = new ArrayDeque<>();
    }

    public DiagnosticReports(NormalDiscGolfPlugin plugin) {
        this.plugin = plugin;
        this.directory = plugin.getDataFolder().toPath().resolve("diagnostics");
        setLevel(Level.WARNING);
        plugin.getLogger().addHandler(this);
    }

    public void noteCourse(GameRound round, Phase phase) {
        if (!(round.getCourse() instanceof CourseImpl course)) return;
        var trace = traces.computeIfAbsent(round, ignored -> new RoundTrace());
        if (phase == Phase.PREPARING) trace.preparingSince = System.nanoTime();
        if (trace.preparingSince != null && (phase == Phase.READY || phase == Phase.PREPARATION_FAILED || phase == Phase.CANCELED)) {
            trace.preparationMillis = (System.nanoTime() - trace.preparingSince) / 1_000_000L;
            trace.preparingSince = null;
        }
        if (phase == Phase.CANCELED && (trace.phase == Phase.PREPARATION_FAILED || trace.phase == Phase.START_FAILED
                || trace.phase == Phase.FLIGHT_FAILED)) phase = trace.phase;
        trace.phase = phase;
        store(round.getId(), snapshot(round, course, phase));
    }

    public void noteRoundEvent(GameRound round, RoundEvent event, Stage stage) {
        if (!(round.getCourse() instanceof CourseImpl course)) return;
        var trace = traces.computeIfAbsent(round, ignored -> new RoundTrace());
        var entry = new RoundEventEntry(Instant.now().toString(), event, stage,
                stage == Stage.QUEUE ? null : Math.min(course.holes(), Math.max(1, round.getCurrentHole() + 1)));
        trace.counts.merge(event, 1, Integer::sum);
        if (trace.events.size() == ROUND_EVENT_LIMIT) trace.events.removeFirst();
        trace.events.addLast(entry);
        Phase phase = trace.phase == null ? (stage == Stage.QUEUE ? Phase.QUEUED : Phase.ACTIVE) : trace.phase;
        store(round.getId(), snapshot(round, course, phase));
    }

    private void store(String key, CourseEntry entry) {
        courses.remove(key);
        courses.put(key, entry);
        if (courses.size() > RECENT_COURSE_LIMIT) courses.remove(courses.keySet().iterator().next());
    }

    private CourseEntry snapshot(GameRound round, CourseImpl course, Phase phase) {
        RoundFormat format = RoundFormat.of(round);
        String source = "generated";
        if (course.isCustom()) source = "custom";
        else if (round instanceof SetupTestRound) source = "setup-test";
        else if (course.isLibraryReplay()) source = "saved-layout";
        else if (format == RoundFormat.DAILY || format == RoundFormat.WEEKLY) source = format.id();
        Recipe recipe = null;
        if (!course.isCustom()) {
            var grid = course.grid();
            String preset = course.generationPreset();
            if (preset == null && source.equals("generated")) preset = defaultPreset();
            recipe = new Recipe(Long.toString(grid.seed()), preset(preset), grid.layout(), grid.getWidth(),
                    grid.getDepth(), grid.terrainSettings(), grid.tileTypes(), grid.mandatoryRoutesEnabled());
        }
        int players = round.getTeams().stream().mapToInt(team -> team.getTeamMembers().size()).sum();
        int holes = course.holes();
        Integer hole = switch (phase) {
            case ACTIVE, FLIGHT_FAILED, FINISHED -> Math.min(holes, Math.max(1, round.getCurrentHole() + 1));
            default -> null;
        };
        var trace = traces.get(round);
        return new CourseEntry(Instant.now().toString(), roundId(round.getId()), phase,
                format == null ? "unknown" : format.id(), source, holes, hole, players, recipe, round.isPrivate(),
                trace == null ? null : trace.preparationMillis, trace == null ? Map.of() : Map.copyOf(trace.counts),
                trace == null ? List.of() : List.copyOf(trace.events));
    }

    private String defaultPreset() {
        var section = CourseGenerationProfile.activeSection(plugin.getConfig());
        return section == null ? "default" : section.getName();
    }

    private static String preset(String value) {
        return value != null && PRESET.matcher(value).matches() ? value : null;
    }

    private static String roundId(String id) {
        return ROUND_ID.matcher(id).matches() ? id : null;
    }

    @Override public void publish(LogRecord record) {
        if (!isLoggable(record)) return;
        var thrown = record.getThrown();
        String caller = StackWalker.getInstance().walk(frames -> frames
                .filter(frame -> ndgFrame(frame.getClassName()))
                .findFirst().map(frame -> location(frame.getClassName(), frame.getMethodName(), frame.getLineNumber()))
                .orElse("NDG logger"));
        var frames = thrown == null ? List.<String>of() : Arrays.stream(thrown.getStackTrace())
                .filter(frame -> ndgFrame(frame.getClassName())).limit(5)
                .map(frame -> location(frame.getClassName(), frame.getMethodName(), frame.getLineNumber())).toList();
        var cause = thrown == null ? null : thrown.getCause();
        var issue = new Issue(record.getInstant().toString(),
                record.getLevel().intValue() >= Level.SEVERE.intValue() ? "SEVERE" : "WARNING",
                caller, thrown == null ? null : thrown.getClass().getName(),
                cause == null ? null : cause.getClass().getName(), frames);
        synchronized (issues) {
            if (issues.size() == ERROR_LIMIT) issues.removeFirst();
            issues.addLast(issue);
        }
    }

    private static boolean ndgFrame(String className) {
        return className.startsWith(PACKAGE) && !className.startsWith(DiagnosticReports.class.getName());
    }

    private static String location(String className, String method, int line) {
        return className.substring(PACKAGE.length()) + "#" + method + (line > 0 ? ":" + line : "");
    }

    @Override public void flush() {}
    @Override public void close() { plugin.getLogger().removeHandler(this); }

    public void export(CommandSender sender) {
        Report report = capture();
        sender.sendMessage(ChatColor.GRAY + "Writing NDG diagnostics…");
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                Path file = write(report);
                reply(sender, ChatColor.GREEN + "Diagnostics saved to plugins/NormalDiscGolf/diagnostics/" + file.getFileName());
            } catch (IOException | RuntimeException failure) {
                plugin.getLogger().log(Level.WARNING, "Could not write NDG diagnostics", failure);
                reply(sender, ChatColor.RED + "Could not write NDG diagnostics. See the server log.");
            }
        });
    }

    private Report capture() {
        var manager = NDGManager.getInstance();
        var config = plugin.getConfig();
        var players = Bukkit.getOnlinePlayers();
        var profile = CourseGenerationProfile.serverDefault(config);
        Long seed = profile.fixedSeed();
        var defaults = new Defaults(preset(defaultPreset()), profile.holes(),
                profile.terrains().stream().map(terrain -> terrain.id()).toList(), seed == null ? null : seed.toString());
        PackedIntegration.DiagnosticState pack = null;
        String packStatus;
        try {
            pack = manager.getPacked().diagnosticState(players);
            packStatus = pack.delivery();
        } catch (IOException | RuntimeException failure) {
            packStatus = "unavailable";
            plugin.getLogger().log(Level.WARNING, "Could not capture resource pack diagnostics", failure);
        }
        var rounds = new LinkedHashMap<String, CourseEntry>();
        var handler = manager.getRoundHandler();
        addCurrent(rounds, handler.getActiveRounds(), Phase.ACTIVE);
        addCurrent(rounds, handler.getPreparingRounds(), Phase.PREPARING);
        addCurrent(rounds, manager.getRoundQueueManager().getQueuedRounds(), Phase.QUEUED);
        List<Issue> warnings;
        synchronized (issues) { warnings = List.copyOf(issues); }
        return new Report(2, Instant.now().toString(), plugin.getDescription().getVersion(), Bukkit.getVersion(),
                Bukkit.getBukkitVersion(), System.getProperty("java.version"), CourseGrid.GENERATOR_VERSION,
                players.size(), manager.getClubhouse().available() ? "ready"
                        : config.getBoolean("clubhouse.enabled", true) ? "unavailable" : "disabled", defaults,
                packStatus, pack, rounds.size(), rounds.values().stream().limit(LIVE_COURSE_LIMIT).toList(),
                List.copyOf(courses.values()), warnings);
    }

    private void addCurrent(Map<String, CourseEntry> entries, Collection<GameRound> rounds, Phase phase) {
        rounds.stream().sorted(Comparator.comparing(GameRound::getId)).forEach(round -> {
            if (round.getCourse() instanceof CourseImpl course)
                entries.computeIfAbsent(round.getId(), ignored -> snapshot(round, course, phase));
        });
    }

    private Path write(Report report) throws IOException {
        Files.createDirectories(directory);
        Path pending = Files.createTempFile(directory, "ndg-report-" + FILE_TIME.format(Instant.now()) + "-", ".tmp");
        Path file = pending.resolveSibling(pending.getFileName().toString().replace(".tmp", ".json"));
        try {
            Files.writeString(pending, JSON.toJson(report) + "\n");
            try {
                Files.move(pending, file, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(pending, file);
            }
            return file;
        } finally {
            Files.deleteIfExists(pending);
        }
    }

    private void reply(CommandSender sender, String message) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            if ((!(sender instanceof Player player) || player.isOnline()) && sender.hasPermission(AdminSettings.PERMISSION))
                sender.sendMessage(message);
        });
    }
}
