package normalmanv2.normalDiscGolf.impl.manager.round.lifecycle;

import normalmanv2.normalDiscGolf.NormalDiscGolfPlugin;
import normalmanv2.normalDiscGolf.api.round.GameRound;
import normalmanv2.normalDiscGolf.api.round.lifecycle.RoundResult;
import normalmanv2.normalDiscGolf.api.team.Team;
import normalmanv2.normalDiscGolf.common.division.Division;
import normalmanv2.normalDiscGolf.common.round.*;
import normalmanv2.normalDiscGolf.impl.NDGManager;
import normalmanv2.normalDiscGolf.impl.admin.DiagnosticReports.Phase;
import normalmanv2.normalDiscGolf.impl.course.CourseImpl;
import normalmanv2.normalDiscGolf.impl.course.custom.CustomCourse;
import normalmanv2.normalDiscGolf.impl.competition.DailyCourse;
import normalmanv2.normalDiscGolf.impl.competition.WeeklyCourse;
import normalmanv2.normalDiscGolf.impl.course.grid.CourseGridWorldCreator;
import normalmanv2.normalDiscGolf.impl.course.library.FeaturedChallenge;
import normalmanv2.normalDiscGolf.impl.course.obstacle.generator.ObstacleGenerator;
import normalmanv2.normalDiscGolf.impl.manager.flight.DiscFlightManager;
import normalmanv2.normalDiscGolf.impl.manager.round.queue.RoundQueueManager;
import normalmanv2.normalDiscGolf.impl.round.*;
import normalmanv2.normalDiscGolf.impl.util.BukkitCompatibility;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.World;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.*;
import java.util.concurrent.TimeUnit;

public class RoundHandler {

    private static final int OBSTACLE_TILES_PER_TICK = 16;
    private static final long OBSTACLE_BAR_HIDE_DELAY_TICKS = 60L;

    private final Set<GameRound> activeRounds;
    private final Set<GameRound> preparingRounds;
    private final Set<GameRound> roundsRequiringPreparation;
    private final Set<GameRound> preparedRounds;
    private final Map<GameRound, Long> idleSince = new LinkedHashMap<>();
    private final Set<GameRound> waitForReady = new HashSet<>();
    private final Set<GameRound> startWhenPrepared = new LinkedHashSet<>();
    private final Map<GameRound, BukkitTask> preparationTasks;
    private final Map<GameRound, BossBar> preparationBars;
    private final NormalDiscGolfPlugin plugin;
    private BukkitTask queueTask;
    private record GeneratedWorld(UUID id, Path directory) {}
    private final Map<String, GeneratedWorld> ownedWorlds = new HashMap<>();

    public RoundHandler(NormalDiscGolfPlugin normalDiscGolfPlugin) {
        this.activeRounds = new HashSet<>();
        this.preparingRounds = new HashSet<>();
        this.roundsRequiringPreparation = new HashSet<>();
        this.preparedRounds = new HashSet<>();
        this.preparationTasks = new HashMap<>();
        this.preparationBars = new HashMap<>();
        this.plugin = normalDiscGolfPlugin;
        this.startQueueTask();
    }

    public void startQueueTask() {
        if (this.queueTask != null && !this.queueTask.isCancelled()) {
            return;
        }

        this.queueTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            var queue = NDGManager.getInstance().getRoundQueueManager();
            queue.tickRoundQueue();
            prepareNext(queue);
        }, 0, 20);
    }

    public void startRound(GameRound round) {
        if (this.activeRounds.contains(round)) {
            return;
        }

        if (!round.isWired()) {
            round.wire(round, this.plugin);
        }

        if (!this.courseReady(round)) {
            this.startWhenPrepared.add(round);
            this.prepareNext(NDGManager.getInstance().getRoundQueueManager());
            return;
        }

        this.startPreparedRound(round);
    }

    private void startPreparedRound(GameRound round) {
        this.preparedRounds.remove(round);
        this.idleSince.remove(round);
        this.waitForReady.remove(round);
        if (round.getCourse() instanceof CustomCourse course) {
            List<String> errors = course.validate();
            if (!errors.isEmpty()) {
                plugin.diagnosticReports().noteCourse(round, Phase.START_FAILED);
                this.sendRoundMessage(round, ChatColor.RED + "Custom course could not start. " + errors.get(0));
                discardRound(round);
                return;
            }
        }
        round.setState(RoundState.START);
        this.activeRounds.add(round);
        RoundResult result;
        try {
            result = round.start();
        } catch (RuntimeException exception) {
            plugin.diagnosticReports().noteCourse(round, Phase.START_FAILED);
            this.plugin.getLogger().log(java.util.logging.Level.SEVERE, "Could not start round " + round.getId(), exception);
            this.sendRoundMessage(round, ChatColor.RED + "The round could not start. You can queue again.");
            cancelRound(round);
            return;
        }
        if (result == RoundResult.NOT_ENOUGH_TEAMS)
            this.sendRoundMessage(round, ChatColor.YELLOW + "The round no longer has enough players. You can queue again.");
        if (result == RoundResult.SUCCESS || result == RoundResult.ALREADY_STARTED) {
            plugin.diagnosticReports().noteCourse(round, Phase.ACTIVE);
        } else {
            plugin.diagnosticReports().noteCourse(round, Phase.START_FAILED);
            cancelRound(round);
        }
    }

    public void endRound(GameRound round) {
        if (this.preparingRounds.contains(round) || startWhenPrepared.contains(round)) {
            this.cancelPreparingRound(round, ChatColor.RED + "Round canceled while the course was preparing.");
            return;
        }

        DiscFlightManager.cleanupRound(round.getId());
        plugin.diagnosticReports().noteCourse(round, Phase.FINISHED);
        round.setState(RoundState.END);
        this.cleanupEndedRounds();
    }

    public void cancelRound(GameRound round) {
        if (this.preparingRounds.contains(round) || startWhenPrepared.contains(round)) {
            this.cancelPreparingRound(round, ChatColor.RED + "Round canceled while the course was preparing.");
            return;
        }

        plugin.diagnosticReports().noteCourse(round, Phase.CANCELED);
        DiscFlightManager.cleanupRound(round.getId());
        this.roundsRequiringPreparation.remove(round);
        this.preparedRounds.remove(round);
        this.idleSince.remove(round);
        this.waitForReady.remove(round);
        round.setState(RoundState.CANCEL);
        this.cleanupEndedRounds();
    }

    public GameRound createRound(
            String roundFormat,
            CourseImpl course,
            String courseName,
            DefaultRoundSettings settings) {
        return createRound(roundFormat, course, courseName, settings, true);
    }

    public GameRound createCustomRound(CustomCourse course, DefaultRoundSettings settings) {
        var round = new FFARound(course, "ndg_custom_" + UUID.randomUUID(), settings);
        round.wire(round, this.plugin);
        return round;
    }

    public GameRound createRound(
            String roundFormat,
            CourseImpl course,
            String courseName,
            DefaultRoundSettings settings,
            boolean generateObstacles) {
        GameRound round = createQueuedRound(roundFormat, course, courseName, settings);
        try { createCourseWorld(course, courseName, settings.division()); }
        catch (RuntimeException failure) { discardRound(round); throw failure; }
        if (!generateObstacles) {
            roundsRequiringPreparation.remove(round);
            preparedRounds.add(round);
        }
        return round;
    }

    public GameRound createQueuedRound(String roundFormat, CourseImpl course, String courseName,
                                       DefaultRoundSettings settings) {

        RoundFormat format = RoundFormat.parse(roundFormat);
        if (format == null) throw new IllegalArgumentException("Unknown round type: " + roundFormat);
        if (format == RoundFormat.DAILY && !(course instanceof DailyCourse))
            throw new IllegalArgumentException("Daily rounds require a date-specific course");
        if (format == RoundFormat.WEEKLY && !(course instanceof WeeklyCourse))
            throw new IllegalArgumentException("Weekly rounds require an event course");
        GameRound round = switch (format) {
            case FFA -> createFFARound(course, courseName, settings);
            case DOUBLES -> createDoublesRound(course, courseName, settings);
            case BEST_SHOT -> new BestShotRound(course, courseName, settings);
            case WORST_SHOT -> new WorstShotRound(course, courseName, settings);
            case ONE_DISC -> new OneDiscRound(course, courseName, settings);
            case DISC_ROULETTE -> new DiscRouletteRound(course, courseName, settings);
            case ELIMINATION -> new EliminationRound(course, courseName, settings);
            case ACE_RACE -> new AceRaceRound(course, courseName, settings);
            case CLOSEST_TO_PIN -> new ClosestToPinRound(course, courseName, settings);
            case ARCADE -> new ArcadeRound(course, courseName, settings, plugin.getConfig().getInt("arcade.charges-per-disc", 1));
            case DAILY -> new DailyRound((DailyCourse)course, courseName, settings);
            case WEEKLY -> new WeeklyTournamentRound((WeeklyCourse)course, courseName, settings);
            case FEATURED -> throw new IllegalArgumentException("A Featured Challenge requires a weekly layout");
            case CLUBHOUSE -> throw new IllegalArgumentException("A clubhouse event requires a saved layout");
            case MATCH -> new MatchPlayRound(course, courseName, settings);
        };

        return prepareOnQueue(round);
    }

    public GameRound createQueuedSetupTest(CourseImpl course, String courseName, DefaultRoundSettings settings) {
        return prepareOnQueue(new SetupTestRound(course, courseName, settings));
    }

    public GameRound createQueuedFeaturedChallenge(FeaturedChallenge.Definition challenge, String courseName,
                                                   DefaultRoundSettings settings) {
        return prepareOnQueue(new FeaturedChallengeRound(challenge, courseName, settings));
    }

    public GameRound createQueuedClubhouseEvent(ClubhouseRound.Event event, String courseName, DefaultRoundSettings settings) {
        return prepareOnQueue(new ClubhouseRound(event, courseName, settings));
    }

    private GameRound prepareOnQueue(GameRound round) {
        round.wire(round, this.plugin);
        this.roundsRequiringPreparation.add(round);
        return round;
    }

    private World createCourseWorld(CourseImpl course, String courseName, Division division) {
        Path directory = BukkitCompatibility.generatedWorldDirectory(courseName).toAbsolutePath().normalize();
        Path legacyDirectory = Bukkit.getWorldContainer().toPath().resolve(courseName);
        boolean fresh = courseName.startsWith("ndg_") && Bukkit.getWorld(courseName) == null
                && Files.notExists(directory, LinkOption.NOFOLLOW_LINKS)
                && Files.notExists(legacyDirectory, LinkOption.NOFOLLOW_LINKS);
        World world = Bukkit.createWorld(new CourseGridWorldCreator(courseName, course, division));
        if (world == null) throw new IllegalStateException("World " + courseName + " could not be created");
        if (fresh && world.getWorldFolder().toPath().toAbsolutePath().normalize().equals(directory)) {
            ownedWorlds.put(courseName, new GeneratedWorld(world.getUID(), directory));
            try {
                if (directory.equals(directory.toRealPath())) {
                    Files.writeString(directory.resolve(".ndg-generated"), courseName, StandardOpenOption.CREATE_NEW);
                }
            } catch (IOException exception) {
                plugin.getLogger().warning("Could not mark generated world: " + exception.getMessage());
            }
        }
        world.setGameRule(org.bukkit.GameRule.DO_DAYLIGHT_CYCLE, false);
        world.setGameRule(org.bukkit.GameRule.DO_WEATHER_CYCLE, false);
        world.setGameRule(org.bukkit.GameRule.DO_MOB_SPAWNING, false);
        world.setTime(6000);
        world.setStorm(false);
        world.setDifficulty(org.bukkit.Difficulty.PEACEFUL);
        return world;
    }

    public boolean courseReady(GameRound round) { return !roundsRequiringPreparation.contains(round); }

    public boolean isBuildingCourse(GameRound round) { return preparingRounds.contains(round); }

    private void prepareNext(RoundQueueManager queue) {
        long now = System.nanoTime();
        int maxPrepared = Math.max(1, plugin.getConfig().getInt("queue-preparation.max-ready-courses", 2));
        long idleLimit = TimeUnit.SECONDS.toNanos(Math.max(1, plugin.getConfig().getInt("queue-preparation.idle-seconds", 120)));
        for (GameRound round : List.copyOf(preparedRounds)) {
            if (!queue.isRoundQueued(round) || queue.hasReadyRoster(round)) {
                idleSince.remove(round);
            } else if (now - idleSince.computeIfAbsent(round, ignored -> now) >= idleLimit) {
                releaseIdlePreparation(round);
            }
        }
        if (!preparingRounds.isEmpty()) return;
        var queued = queue.getQueuedRounds();
        var ready = java.util.stream.Stream.concat(startWhenPrepared.stream(), queued.stream().filter(queue::hasReadyRoster))
                .filter(this::needsPreparation).filter(round -> !round.getTeams().isEmpty()).findFirst();
        if (queued.stream().filter(preparedRounds::contains).count() >= maxPrepared) {
            if (ready.isEmpty() || idleSince.isEmpty()) return;
            releaseIdlePreparation(idleSince.keySet().iterator().next());
        }
        ready.or(() -> queued.stream().filter(this::needsPreparation)
                .filter(round -> !round.getTeams().isEmpty() && !waitForReady.contains(round)).findFirst())
                .ifPresent(this::prepareRound);
    }

    private void releaseIdlePreparation(GameRound round) {
        preparedRounds.remove(round);
        idleSince.remove(round);
        roundsRequiringPreparation.add(round);
        waitForReady.add(round);
        releaseWorld(round.getId());
        sendRoundMessage(round, ChatColor.YELLOW + "Released the idle course. Your lobby will prepare again when everyone is ready.");
    }

    private boolean needsPreparation(GameRound round) {
        return this.roundsRequiringPreparation.contains(round)
                && !this.preparedRounds.contains(round)
                && !this.preparingRounds.contains(round);
    }

    private void prepareRound(GameRound round) {
        if (this.preparingRounds.contains(round)) {
            return;
        }

        round.setState(RoundState.PREPARING);
        this.waitForReady.remove(round);
        this.preparingRounds.add(round);
        plugin.diagnosticReports().noteCourse(round, Phase.PREPARING);
        this.sendRoundMessage(round, ChatColor.YELLOW + "Preparing course. The lobby stays open while the course builds.");
        long started = System.nanoTime();
        try {
            CourseImpl course = (CourseImpl) round.getCourse();
            World world = Bukkit.getWorld(round.getId());
            if (world == null) world = createCourseWorld(course, round.getId(), round.division());
            this.scheduleObstacleGeneration(course, world, round.getId(), round, started);
        } catch (RuntimeException failure) {
            this.failPreparation(round, null, failure);
        }
    }

    private void scheduleObstacleGeneration(
            CourseImpl course,
            World world,
            String courseName,
            GameRound round, long started) {
            BossBar loadingBar = Bukkit.createBossBar("Preparing course: 0%", BarColor.GREEN, BarStyle.SEGMENTED_10);
            loadingBar.setProgress(0.0);
            loadingBar.setVisible(true);
            this.preparationBars.put(round, loadingBar);
            this.addRoundPlayersToBossBar(round, loadingBar);
            this.sendRoundMessage(round, ChatColor.YELLOW + "Preparing course obstacles...");

            BukkitTask task = new ObstacleGenerator(course.grid(), round.division()).generateObstaclesIncrementally(
                    this.plugin,
                    world,
                    OBSTACLE_TILES_PER_TICK,
                    (completedTiles, totalTiles) -> {
                        this.addRoundPlayersToBossBar(round, loadingBar);
                        double progress = totalTiles <= 0 ? 1.0 : Math.min(1.0, completedTiles / (double) totalTiles);
                        loadingBar.setProgress(progress);
                        loadingBar.setTitle("Preparing course: " + Math.round(progress * 100) + "%");
                    },
                    () -> {
                        this.addRoundPlayersToBossBar(round, loadingBar);
                        loadingBar.setProgress(1.0);
                        loadingBar.setTitle("Course ready");
                        this.sendRoundMessage(round, ChatColor.GREEN + "Course obstacles are ready.");
                        Bukkit.getScheduler().runTaskLater(this.plugin, loadingBar::removeAll, OBSTACLE_BAR_HIDE_DELAY_TICKS);
                        long millis = (System.nanoTime() - started) / 1_000_000;
                        this.plugin.getLogger().info("Obstacle generation completed for " + courseName + " in " + millis + " ms");
                        this.finishPreparation(round);
                    },
                    exception -> this.failPreparation(round, loadingBar, exception)
            );
            this.preparationTasks.put(round, task);
    }

    private void finishPreparation(GameRound round) {
        plugin.diagnosticReports().noteCourse(round, Phase.READY);
        this.preparationTasks.remove(round);
        this.preparationBars.remove(round);
        this.preparingRounds.remove(round);
        this.roundsRequiringPreparation.remove(round);
        this.preparedRounds.add(round);

        if (round.getState() == RoundState.CANCEL) {
            round.dispose();
            return;
        }

        if (this.startWhenPrepared.remove(round)) {
            this.sendRoundMessage(round, ChatColor.GREEN + "Course ready. Starting round.");
            this.startPreparedRound(round);
        }
    }

    private void failPreparation(GameRound round, BossBar loadingBar, RuntimeException exception) {
        BossBar bossBar = loadingBar != null ? loadingBar : this.preparationBars.remove(round);
        if (bossBar != null) {
            bossBar.setColor(BarColor.RED);
            bossBar.setTitle("Course preparation failed");
            Bukkit.getScheduler().runTaskLater(this.plugin, bossBar::removeAll, OBSTACLE_BAR_HIDE_DELAY_TICKS);
        }

        this.sendRoundMessage(round, ChatColor.RED + "Course preparation failed. The round was canceled. You can queue again.");
        plugin.diagnosticReports().noteCourse(round, Phase.PREPARATION_FAILED);
        this.plugin.getLogger().log(java.util.logging.Level.WARNING, "Round " + round.getId() + " canceled during preparation", exception);
        this.cancelPreparingRound(round, null);
    }

    private void cancelPreparingRound(GameRound round, String message) {
        plugin.diagnosticReports().noteCourse(round, Phase.CANCELED);
        BukkitTask task = this.preparationTasks.remove(round);
        if (task != null) {
            task.cancel();
        }

        BossBar bossBar = this.preparationBars.remove(round);
        if (bossBar != null) {
            bossBar.removeAll();
        }

        this.preparingRounds.remove(round);
        this.startWhenPrepared.remove(round);
        this.roundsRequiringPreparation.remove(round);
        this.preparedRounds.remove(round);
        this.idleSince.remove(round);
        this.waitForReady.remove(round);
        NDGManager.getInstance().getRoundQueueManager().removeRoundFromQueue(round);

        if (message != null) {
            this.sendRoundMessage(round, message);
        }

        round.setState(RoundState.CANCEL);
        NDGManager.getInstance().getPlayerSessionManager().restoreRoundSessions(round);
        round.dispose();
        releaseWorld(round.getId());
    }

    private void addRoundPlayersToBossBar(GameRound round, BossBar bossBar) {
        if (round.isOver()) {
            bossBar.removeAll();
            return;
        }

        for (Player player : bossBar.getPlayers()) {
            if (!round.containsPlayer(player.getUniqueId())) bossBar.removePlayer(player);
        }
        for (Team team : round.getTeams()) {
            for (UUID playerId : team.getTeamMembers()) {
                Player player = Bukkit.getPlayer(playerId);
                if (player != null && !bossBar.getPlayers().contains(player)) {
                    bossBar.addPlayer(player);
                }
            }
        }
    }

    private void sendRoundMessage(GameRound round, String message) {
        if (round.isOver()) {
            return;
        }

        for (Team team : round.getTeams()) {
            for (UUID playerId : team.getTeamMembers()) {
                Player player = Bukkit.getPlayer(playerId);
                if (player != null) {
                    player.sendMessage(message);
                }
            }
        }
    }

    private GameRound createFFARound(
            CourseImpl course,
            String id,
            DefaultRoundSettings settings) {
        return new FFARound(
                course,
                id,
                settings);
    }

    private GameRound createDoublesRound(
            CourseImpl course,
            String id,
            DefaultRoundSettings settings) {
        return new DoublesRound(
                course,
                id,
                settings);
    }

    private void cleanupEndedRounds() {
        final Iterator<GameRound> activeRoundsIterator = activeRounds.iterator();
        while (activeRoundsIterator.hasNext()) {
            final GameRound gameRound = activeRoundsIterator.next();
            final RoundState roundState = gameRound.getState();
            if (roundState != RoundState.END && roundState != RoundState.CANCEL) {
                continue;
            }

            activeRoundsIterator.remove();
            DiscFlightManager.cleanupRound(gameRound.getId());
            this.roundsRequiringPreparation.remove(gameRound);
            this.preparedRounds.remove(gameRound);
            try {
                if (roundState == RoundState.CANCEL) gameRound.cancel();
                else gameRound.end();
            } finally {
                gameRound.dispose();
                releaseWorld(gameRound.getId());
            }
        }
    }

    public boolean isCourseWorld(World world) {
        return ownedWorlds.containsKey(world.getName()) || this.activeRounds.stream().anyMatch(r -> r.getId().equals(world.getName()));
    }

    public void leavePlayer(Player player) {
        plugin.cancelMeter(player.getUniqueId());
        normalmanv2.normalDiscGolf.impl.round.RoundPresentation.cancel(player);
        for (GameRound round : getActiveRounds()) {
            if (round.containsPlayer(player.getUniqueId())) {
                ((normalmanv2.normalDiscGolf.impl.round.RoundImpl)round).play().leave(player.getUniqueId());
                if (!(round instanceof MatchPlayRound match) || player.getUniqueId().equals(match.score().forfeiter()))
                    player.sendMessage("§eYou forfeited the round.");
            }
        }
        for (GameRound round : getPreparingRounds()) {
            if (NDGManager.getInstance().getRoundQueueManager().isRoundQueued(round)) continue;
            for (Team team : round.getTeams()) if (team.contains(player.getUniqueId())) {
                team.removePlayer(player.getUniqueId());
                if (team.getTeamMembers().isEmpty()) round.removeTeam(team);
            }
            if (round instanceof EliminationRound elimination && !elimination.hasOpponents())
                cancelPreparingRound(round, ChatColor.YELLOW + "Elimination needs at least two players.");
            else if (round.getTeams().isEmpty() || round instanceof MatchPlayRound match && !match.hasOpponents()) cancelRound(round);
        }
        NDGManager.getInstance().getPlayerSessionManager().restorePlayer(player);
    }

    public void disconnectPlayer(Player player) {
        for (GameRound round : getActiveRounds()) {
            if (round instanceof RoundImpl live && live.play().disconnect(player)) return;
        }
        leavePlayer(player);
    }

    public void reconnectPlayer(Player player) {
        for (GameRound round : getActiveRounds()) {
            if (round instanceof RoundImpl live && live.play().reconnect(player)) return;
        }
    }

    /** Used for queues that never started, so cancellation does not require an active lifecycle. */
    public void discardRound(GameRound round) {
        if (this.preparingRounds.contains(round) || this.startWhenPrepared.contains(round)) {
            cancelPreparingRound(round, null);
            return;
        }
        plugin.diagnosticReports().noteCourse(round, Phase.CANCELED);
        roundsRequiringPreparation.remove(round);
        preparedRounds.remove(round);
        idleSince.remove(round);
        waitForReady.remove(round);
        round.setState(RoundState.CANCEL);
        round.dispose();
        releaseWorld(round.getId());
    }

    private void releaseWorld(String name) {
        GeneratedWorld generated = ownedWorlds.get(name);
        if (generated == null) return;
        World world = Bukkit.getWorld(generated.id());
        if (world != null) {
            world.removePluginChunkTickets(plugin);
            World lobby = Bukkit.getWorlds().stream().filter(w -> !ownedWorlds.containsKey(w.getName())).findFirst().orElse(null);
            for (Player player : new ArrayList<>(world.getPlayers())) {
                NDGManager.getInstance().getPlayerSessionManager().restorePlayer(player);
                if (player.getWorld() == world && lobby != null) player.teleport(lobby.getSpawnLocation());
            }
            if (!Bukkit.unloadWorld(world, false)) {
                plugin.getLogger().warning("Could not unload generated course " + name + "; keeping it for shutdown cleanup.");
                return;
            }
        }
        try {
            deleteMarkedWorld(generated.directory(), name);
            ownedWorlds.remove(name);
        } catch (IOException exception) {
            plugin.getLogger().warning("Could not remove generated course " + name + ": " + exception.getMessage());
        }
    }

    public void cleanupAbandonedWorlds() {
        Path container = Bukkit.getWorldContainer().toPath().toAbsolutePath().normalize();
        Path dimensions = BukkitCompatibility.generatedWorldDirectory("ndg_unused").toAbsolutePath().normalize().getParent();
        Set<Path> loaded = new HashSet<>();
        for (World world : Bukkit.getWorlds()) loaded.add(world.getWorldFolder().toPath().toAbsolutePath().normalize());
        for (Path root : new LinkedHashSet<>(List.of(container, dimensions))) {
            if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) continue;
            try (var entries = Files.newDirectoryStream(root, "ndg_*")) {
                for (Path directory : entries) {
                    String name = directory.getFileName().toString();
                    if (loaded.contains(directory) || Bukkit.getWorld(name) != null
                            || !name.matches("ndg_[a-z0-9_-]+_[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")) continue;
                    try {
                        if (deleteMarkedWorld(directory, name)) plugin.getLogger().info("Removed abandoned NDG course " + name);
                    } catch (IOException failure) {
                        plugin.getLogger().warning("Could not remove abandoned NDG course " + name + ": " + failure.getMessage());
                    }
                }
            } catch (IOException failure) {
                plugin.getLogger().warning("Could not check for abandoned NDG courses in " + root + ": " + failure.getMessage());
            }
        }
    }

    private static boolean deleteMarkedWorld(Path directory, String name) throws IOException {
        Path marker = directory.resolve(".ndg-generated");
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS) || !directory.equals(directory.toRealPath())
                || !Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS) || Files.size(marker) != name.length()
                || !Files.readString(marker).equals(name)) return false;
        try (var paths = Files.walk(directory)) {
            for (Path file : paths.sorted(Comparator.reverseOrder()).toList()) {
                if (!file.equals(marker) && !file.equals(directory)) Files.delete(file);
            }
        }
        Files.delete(marker);
        Files.delete(directory);
        return true;
    }

    public List<GameRound> getActiveRounds() {
        return new ArrayList<>(this.activeRounds);
    }

    public List<GameRound> getPreparingRounds() {
        var pending = new LinkedHashSet<>(this.preparingRounds);
        pending.addAll(this.startWhenPrepared);
        return new ArrayList<>(pending);
    }

    public void shutdown() {
        if (this.queueTask != null) {
            this.queueTask.cancel();
            this.queueTask = null;
        }

        for (BukkitTask task : this.preparationTasks.values()) {
            task.cancel();
        }
        this.preparationTasks.clear();

        for (BossBar bossBar : this.preparationBars.values()) {
            bossBar.removeAll();
        }
        this.preparationBars.clear();

        Set<GameRound> roundsToDispose = new HashSet<>();
        roundsToDispose.addAll(this.activeRounds);
        roundsToDispose.addAll(this.preparingRounds);
        roundsToDispose.addAll(this.roundsRequiringPreparation);
        roundsToDispose.addAll(this.preparedRounds);
        roundsToDispose.addAll(NDGManager.getInstance().getRoundQueueManager().getQueuedRounds());

        for (GameRound round : roundsToDispose) {
            DiscFlightManager.cleanupRound(round.getId());
            round.setState(RoundState.CANCEL);
            NDGManager.getInstance().getPlayerSessionManager().restoreRoundSessions(round);
            round.dispose();
            releaseWorld(round.getId());
        }

        NDGManager.getInstance().getRoundQueueManager().clear();
        this.activeRounds.clear();
        this.preparingRounds.clear();
        this.startWhenPrepared.clear();
        this.roundsRequiringPreparation.clear();
        this.preparedRounds.clear();
        this.idleSince.clear();
        this.waitForReady.clear();
        for (String name : new HashSet<>(ownedWorlds.keySet())) releaseWorld(name);
    }
}
