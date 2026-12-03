package normalmanv2.normalDiscGolf.impl.round;

import normalmanv2.normalDiscGolf.impl.util.BukkitCompatibility;
import normalmanv2.normalDiscGolf.NormalDiscGolfPlugin;
import normalmanv2.normalDiscGolf.impl.admin.DiagnosticReports.RoundEvent;
import normalmanv2.normalDiscGolf.impl.admin.DiagnosticReports.Stage;
import normalmanv2.normalDiscGolf.api.disc.DiscType;
import normalmanv2.normalDiscGolf.api.team.Team;
import normalmanv2.normalDiscGolf.impl.NDGManager;
import normalmanv2.normalDiscGolf.impl.cosmetic.ScoreDecal;
import normalmanv2.normalDiscGolf.impl.course.event.RoundCourseEvents;
import normalmanv2.normalDiscGolf.impl.course.custom.CustomCourse;
import normalmanv2.normalDiscGolf.impl.course.custom.CustomHoleMarkers;
import normalmanv2.normalDiscGolf.impl.course.tile.TileTypes;
import normalmanv2.normalDiscGolf.impl.course.grid.MandatoryGate;
import normalmanv2.normalDiscGolf.impl.disc.DiscModel;
import normalmanv2.normalDiscGolf.impl.disc.DiscTrajectory;
import normalmanv2.normalDiscGolf.impl.disc.HoleWind;
import normalmanv2.normalDiscGolf.impl.disc.ShotSetup;
import normalmanv2.normalDiscGolf.impl.disc.ShotSetup.Stance;
import normalmanv2.normalDiscGolf.impl.disc.ThrowFeedback;
import normalmanv2.normalDiscGolf.impl.disc.ThrowFeedback.Release;
import normalmanv2.normalDiscGolf.impl.event.GoalScoreEvent;
import normalmanv2.normalDiscGolf.impl.listener.RoundPlayerListener;
import normalmanv2.normalDiscGolf.impl.manager.flight.DiscFlightManager;
import normalmanv2.normalDiscGolf.impl.player.PlayerSkills;
import normalmanv2.normalDiscGolf.impl.player.PlayerSkills.PracticeContext;
import normalmanv2.normalDiscGolf.impl.player.score.ScoreCard;
import normalmanv2.normalDiscGolf.impl.player.score.RoundAnalytics;
import normalmanv2.normalDiscGolf.impl.round.PairedShotTurn.Outcome;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/** Server-owned lies, shot state and turn resolution. */
public final class RoundPlayState {
    private static final PlayerSkills BASELINE_SKILLS = new PlayerSkills(1, 1);
    private final RoundImpl round;
    private final RoundFormat format;
    private final RoundCourseEvents courseEvents;
    private final RoundSpectating spectating;
    private RoundGhosts ghosts;
    private final CustomHoleMarkers customMarkers = new CustomHoleMarkers();
    private final Map<Team, Location> lies = new HashMap<>();
    private final Map<Team, UUID> lastThrower = new HashMap<>();
    private final Map<UUID, List<DiscModel>> roundBags = new HashMap<>();
    private final Map<UUID, DiscModel> lockedDiscs = new HashMap<>();
    private RouletteDraw rouletteDraw;
    private final Map<UUID, ShotSetup> shotSetups = new HashMap<>();
    private final Map<UUID, RoundAnalytics> analytics = new HashMap<>();
    private HoleWind wind = HoleWind.CALM;
    private Shot shot;
    private MandatoryGate mandatoryGate;
    private MandatoryGate.Crossing gateCrossing = MandatoryGate.Crossing.NONE;
    private final Set<Team> clearedGate = new HashSet<>();
    private PairedShotTurn pairedShotTurn;
    private BukkitTask basketCelebration;
    private final Map<UUID, Absence> absences = new HashMap<>();
    private long deadline;
    private long pausedAt;
    private int hole = -1;
    private HoleFlyover flyover;
    private final RoundHud hud;
    public record Shot(UUID player, int hole, Team team, Location origin, Location release, PracticeContext practice,
                       Release releaseQuality) {}
    private record RouletteDraw(UUID player, DiscModel disc) {}
    private record Absence(Player player, long expiresAt, Stage stage) {}

    public RoundPlayState(RoundImpl round) {
        this.round = round;
        this.format = RoundFormat.of(round);
        this.courseEvents = new RoundCourseEvents(round);
        this.spectating = new RoundSpectating(round);
        this.hud = new RoundHud(round);
    }
    public boolean usesPairedAttempts() { return this.format != null && this.format.usesPairedAttempts(); }
    public boolean usesOneDisc() { return this.format == RoundFormat.ONE_DISC; }
    public RoundGhosts enableGhosts(String label, String command) {
        this.ghosts = new RoundGhosts(this.round, label, command);
        return this.ghosts;
    }
    public RoundGhosts ghosts() { return this.ghosts; }
    public boolean usesRoulette() { return this.format == RoundFormat.DISC_ROULETTE; }
    public boolean normalizesCareerSkills() {
        if (this.round instanceof CompetitionRound) return true;
        return this.format != null && this.format.countsForStrokeRating()
                && !(this.round instanceof SetupTestRound)
                && !this.round.getCourse().isCustom() && !this.round.getCourse().isLibraryReplay()
                && plugin().getConfig().getBoolean("career.normalize-rated-skills", true);
    }

    public PlayerSkills effectiveSkills(PlayerSkills personal) {
        return normalizesCareerSkills() ? BASELINE_SKILLS : personal;
    }
    private NormalDiscGolfPlugin plugin() { return NormalDiscGolfPlugin.getPlugin(NormalDiscGolfPlugin.class); }
    public Team team(UUID id) { return this.round.getTeams().stream().filter(t -> t.contains(id)).findFirst().orElse(null); }
    public Team currentTeam() { return this.round.getTeams().stream().filter(this.round::isTurn).findFirst().orElse(null); }
    public UUID thrower(Team team) {
        if (team == null) return null;
        if (usesPairedAttempts()) {
            if (this.pairedShotTurn != null && this.pairedShotTurn.team() == team)
                return this.pairedShotTurn.choosing() ? null : this.pairedShotTurn.nextThrower();
            return team.getTeamMembers().stream().findFirst().orElse(null);
        }
        List<UUID> members = new ArrayList<>(team.getTeamMembers());
        if (members.isEmpty()) return null;
        int previous = members.indexOf(this.lastThrower.get(team));
        return members.get((previous + 1) % members.size());
    }
    public Location lie(Team team) {
        Location location = this.lies.get(team);
        return location == null ? null : location.clone();
    }
    public boolean inFlight() { return this.shot != null; }
    public Team choosingLie() { return this.pairedShotTurn != null && this.pairedShotTurn.choosing() ? this.pairedShotTurn.team() : null; }
    public void setPackedDiscs(UUID player, List<DiscModel> discs) { this.roundBags.put(player, List.copyOf(discs)); }
    public List<DiscModel> packedDiscs(UUID player) { return this.roundBags.getOrDefault(player, List.of()); }
    public DiscModel lockedDisc(UUID player) { return this.lockedDiscs.get(player); }
    public boolean lockDisc(UUID player, DiscModel model) {
        return usesOneDisc() && !this.round.isOver() && this.round.getState() == RoundState.START && team(player) != null
                && packedDiscs(player).contains(model) && this.lockedDiscs.putIfAbsent(player, model) == null;
    }
    public List<DiscModel> throwableDiscs(UUID player) {
        if (!usesOneDisc() && !usesRoulette()) return packedDiscs(player);
        DiscModel disc = usesRoulette() ? rouletteDisc(player) : lockedDisc(player);
        return disc == null ? List.of() : List.of(disc);
    }
    public DiscModel rouletteDisc(UUID player) {
        return this.rouletteDraw != null && this.rouletteDraw.player().equals(player) ? this.rouletteDraw.disc() : null;
    }
    public String discRestriction(UUID player) {
        if (this.round instanceof DailyRound) return "The Daily Course uses the same three starter discs for everyone.";
        if (this.round instanceof WeeklyTournamentRound) return "The weekly tournament uses the same three starter discs for everyone.";
        if (usesRoulette()) {
            DiscModel draw = rouletteDisc(player);
            return draw == null ? "Disc Roulette draws a disc when your turn begins."
                    : "Disc Roulette assigned " + draw.displayName() + " for this throw.";
        }
        DiscModel locked = lockedDisc(player);
        return locked == null ? "That disc is not in your round bag. Use /ndg bag to see what you packed."
                : "Your disc is locked to " + locked.displayName() + " for this round.";
    }
    private void drawRouletteDisc(Player player) {
        UUID id = player.getUniqueId();
        if (rouletteDisc(id) != null) return;
        clearRouletteDraw();
        var packed = packedDiscs(id);
        if (packed.isEmpty()) return;
        DiscModel disc = packed.get(ThreadLocalRandom.current().nextInt(packed.size()));
        this.rouletteDraw = new RouletteDraw(id, disc);
        RoundPlayerListener.equipOnlyDisc(player, disc);
        player.sendMessage(ChatColor.LIGHT_PURPLE + "Disc Roulette drew " + disc.displayName() + ".");
    }
    private void clearRouletteDraw() {
        if (this.rouletteDraw == null) return;
        Player player = Bukkit.getPlayer(this.rouletteDraw.player());
        this.rouletteDraw = null;
        if (player != null) RoundPlayerListener.equipOnlyDisc(player, null);
    }
    public ShotSetup setup(UUID player) { return this.shotSetups.getOrDefault(player, ShotSetup.DEFAULT); }
    public void setSetup(UUID player, ShotSetup setup) {
        ShotSetup previous = setup(player);
        this.shotSetups.put(player, setup);
        if (!previous.withAngle(setup.angle()).equals(setup)) plugin().cancelMeter(player);
    }
    public HoleWind wind() { return this.wind; }
    public RoundAnalytics.Stats analytics(UUID player) {
        RoundAnalytics stats = this.analytics.get(player);
        return stats == null ? RoundAnalytics.Stats.EMPTY : stats.snapshot();
    }
    public RoundCourseEvents courseEvents() { return this.courseEvents; }
    public RoundSpectating spectating() { return this.spectating; }
    public double distanceToBasket(UUID player) {
        Location origin = lie(team(player));
        if (origin == null) return Double.POSITIVE_INFINITY;
        Location basket = this.round.getCourse().basket(origin.getWorld(), this.round.getCurrentHole());
        return Math.hypot(basket.getX() - origin.getX(), basket.getZ() - origin.getZ());
    }

    public PracticeContext practiceContext(UUID player) {
        Team team = team(player);
        Location origin = lie(team);
        if (origin == null) return PracticeContext.OPEN_LIE;
        TileTypes type = this.round.getCourse().tileAt(origin);
        boolean recovery = type == TileTypes.HEAVY_ROUGH || type == TileTypes.OBSTACLE || type == TileTypes.SAND;
        ScoreCard card = this.round.getScoreCardByTeam(team);
        boolean finalHole = this.round.getCourse().holes() > 1 && this.round.getCurrentHole() == this.round.getCourse().holes() - 1;
        boolean pressure = distanceToBasket(player) <= ShotSetup.PUTTING_RANGE
                && (finalHole || card != null && card.getCurrentStrokes() >= 2);
        return new PracticeContext(recovery, this.wind.strength() > 0, pressure);
    }
    public Shot shot() { return this.shot; }
    public boolean turnBlocked() {
        return this.shot != null || this.basketCelebration != null || this.spectating.replaying() || choosingLie() != null
                || RoundPresentation.isPreviewing(this.round);
    }

    String playerName(UUID id) {
        Player online = id == null ? null : Bukkit.getPlayer(id);
        Absence absence = this.absences.get(id);
        return online != null ? online.getName() : absence == null ? null : absence.player().getName();
    }

    UUID nextThrowerAfterReplay() {
        if (!this.spectating.replaying()) return null;
        var turns = (normalmanv2.normalDiscGolf.common.round.DefaultRoundTurnManager) this.round.getRoundTurnManager();
        return thrower(turns.nextTeamOnHole());
    }

    public boolean disconnect(Player player) {
        UUID id = player.getUniqueId();
        int grace = Math.max(0, Math.min(300, plugin().getConfig().getInt("reconnect-grace-seconds", 60)));
        if (grace == 0 || this.round.isOver() || team(id) == null) return false;
        long now = System.currentTimeMillis();
        Stage stage = recoveryStage(player);
        this.absences.put(id, new Absence(player, now + grace * 1000L, stage));
        plugin().diagnosticReports().noteRoundEvent(this.round, RoundEvent.DISCONNECTED, stage);
        plugin().cancelMeter(id);
        RoundPresentation.cancel(player);
        this.spectating.skip(id);
        this.courseEvents.removePlayer(id);
        this.hud.remove(id);
        updateTurnClock(now);
        message(ChatColor.YELLOW + player.getName() + " disconnected. Holding their spot for " + grace + "s.");
        return true;
    }

    public boolean reconnect(Player player) {
        UUID id = player.getUniqueId();
        Absence absence = this.absences.remove(id);
        if (absence == null) return false;
        long now = System.currentTimeMillis();
        updateTurnClock(now);
        if (now >= absence.expiresAt()) {
            plugin().diagnosticReports().noteRoundEvent(this.round, RoundEvent.GRACE_EXPIRED, absence.stage());
            leave(id);
            player.sendMessage(ChatColor.YELLOW + "Your round reconnect window expired.");
            return true;
        }
        try {
            NDGManager.getInstance().getPlayerSessionManager().beginPlayer(this.round, player);
        } catch (RuntimeException failure) {
            plugin().getLogger().log(java.util.logging.Level.WARNING, "Could not protect reconnecting player " + id, failure);
            leave(id);
            player.sendMessage(ChatColor.RED + "Could not protect your inventory. You were returned to the lobby.");
            return true;
        }
        if (!RoundPresentation.returnToRound(player, this.round)) {
            plugin().diagnosticReports().noteRoundEvent(this.round, RoundEvent.HANDOFF_FAILED, absence.stage());
            NDGManager.getInstance().getRoundHandler().leavePlayer(player);
            player.sendMessage(ChatColor.RED + "Could not return you to the course.");
            return true;
        }
        plugin().diagnosticReports().noteRoundEvent(this.round, RoundEvent.RECONNECTED, absence.stage());
        if (usesRoulette() && id.equals(thrower(currentTeam())) && !inFlight()) drawRouletteDisc(player);
        this.spectating.resume(player);
        message(ChatColor.GREEN + player.getName() + " rejoined the round.");
        if (!showLieOptions(player)) {
            String name = playerName(thrower(currentTeam()));
            if (name != null && !turnBlocked())
                player.sendMessage(ChatColor.AQUA + (id.equals(thrower(currentTeam())) ? "Your throw. Aim again from your lie." : "Up now: " + name + "."));
        }
        return true;
    }

    private Stage recoveryStage(Player player) {
        if (this.spectating.replaying()) return Stage.REPLAY;
        if (RoundPresentation.isPreviewing(player)) return Stage.PREVIEW;
        if (inFlight()) return Stage.FLIGHT;
        if (choosingLie() != null) return Stage.LIE_CHOICE;
        return plugin().activeMeter(player.getUniqueId()) == null ? Stage.TURN : Stage.AIM;
    }

    String reconnectStatus() {
        Team choosing = choosingLie();
        UUID waiting = choosing == null ? thrower(currentTeam())
                : choosing.getTeamMembers().stream().filter(this.absences::containsKey).findFirst().orElse(null);
        Absence absence = this.absences.get(waiting);
        if (absence == null) return null;
        long seconds = Math.max(0, (absence.expiresAt() - System.currentTimeMillis() + 999) / 1000);
        return absence.player().getName() + " reconnecting • " + seconds + "s";
    }

    private void updateTurnClock(long now) {
        Team choosing = choosingLie();
        boolean waiting = choosing == null ? this.absences.containsKey(thrower(currentTeam()))
                : choosing.getTeamMembers().stream().anyMatch(this.absences::containsKey);
        if (waiting) {
            if (this.pausedAt == 0) this.pausedAt = now;
        } else if (this.pausedAt != 0) {
            this.deadline += now - this.pausedAt;
            this.pausedAt = 0;
        }
    }

    private void resetTurnClock(int seconds) {
        long now = System.currentTimeMillis();
        this.deadline = now + seconds * 1000L;
        this.pausedAt = 0;
        updateTurnClock(now);
    }

    public void turnChanged() {
        turnChanged(true);
    }
    private void turnChanged(boolean preparePosition) {
        turnChangedSilently();
        if (preparePosition) RoundPresentation.prepareTurn(this.round);
        Team team = currentTeam();
        UUID id = thrower(team);
        Player player = id == null ? null : Bukkit.getPlayer(id);
        String name = playerName(id);
        if (name != null) {
            if (usesRoulette() && player != null) drawRouletteDisc(player);
            String suffix = usesPairedAttempts() ? " • " + this.format.label()
                    : team.getMaximumPlayers() > 1 ? " • Alternate shot" : "";
            message("§e" + name + "'s turn" + suffix);
            if (player != null && preparePosition && this.format != null && this.format.usesDoublesTeams())
                player.sendTitle("§aYour throw", "§fAt your lie • Right-click to aim", 2, 24, 8);
        }
    }
    public void startHole() {
        clearRouletteDraw();
        this.hole = this.round.getCurrentHole();
        this.flyover = null;
        this.mandatoryGate = this.round.getCourse().isCustom() ? null : this.round.getCourse().grid().mandatoryGate(this.hole);
        this.clearedGate.clear();
        World world = this.round.world();
        if (this.round.getCourse() instanceof CustomCourse custom) this.customMarkers.show(custom, world, this.hole);
        this.wind = this.courseEvents.startHole(plugin().getConfig(), world, this.hole);
        message(ChatColor.GRAY + this.wind.description());
        if (this.mandatoryGate != null)
            message("§6Mandatory route • Throw through the gold gate. A miss adds one stroke and sends you to the aqua drop zone.");
        this.lies.clear();
        this.lastThrower.clear();
        this.pairedShotTurn = null;
        for (Team team : this.round.getTeams()) this.lies.put(team, this.round.getCourse().tee(world, this.hole));
        turnChanged(false);
    }

    HoleFlyover flyover(World world, int holeNumber) {
        if (this.flyover == null) this.flyover = new HoleFlyover(this.round.getCourse(), world, holeNumber);
        return this.flyover;
    }
    public String validate(Player player) {
        if (this.round.isOver() || this.round.getState() != RoundState.START) return "This round is not accepting throws.";
        if (RoundPresentation.isPreviewing(this.round)) return "Wait for the preview, or use /ndg skip.";
        if (this.spectating.replaying()) return "Wait for the instant replay, or use /ndg skip to exit your camera.";
        if (this.shot != null) return "Wait for the disc to land.";
        if (this.basketCelebration != null) return "Wait for the basket celebration.";
        Team team = team(player.getUniqueId());
        if (this.round instanceof SingleThrowRound single && team != null && single.hasFinishedHole(team))
            return "Your " + this.format.label() + " attempt is complete. Wait for the next hole.";
        if (this.round instanceof EliminationRound elimination && team != null && elimination.isSafe(team))
            return "You are safe this hole. Wait for the shootout to finish.";
        if (team == null || !this.round.isTurn(team)) return "It is not your team's turn.";
        if (choosingLie() == team) return "Choose a lie with /ndg lie 1 or /ndg lie 2.";
        if (!player.getUniqueId().equals(thrower(team))) return usesPairedAttempts()
                ? "Your teammate throws next in " + this.format.label() + "." : "Your teammate throws next (alternate shot).";
        if (usesOneDisc() && lockedDisc(player.getUniqueId()) == null)
            return "Choose your disc in /ndg bag before throwing.";
        if (usesRoulette() && rouletteDisc(player.getUniqueId()) == null)
            return discRestriction(player.getUniqueId());
        Location lie = lie(team);
        if (lie == null || player.getWorld() != lie.getWorld() || player.getLocation().distanceSquared(lie) > 2.25)
            return "Return to your lie with /ndg lie.";
        if (mandatoryPending(team) && this.mandatoryGate.side(player.getLocation().getX(), player.getLocation().getZ()) > 0)
            return "Release from the tee side of the gold gate. Use /ndg lie.";
        return null;
    }
    public boolean beginShot(Player player, Release releaseQuality) {
        String error = validate(player);
        if (error != null) { player.sendMessage("§c" + error); return false; }
        Team team = team(player.getUniqueId());
        this.gateCrossing = MandatoryGate.Crossing.NONE;
        this.shot = new Shot(player.getUniqueId(), this.hole, team, lie(team), player.getLocation(),
                practiceContext(player.getUniqueId()), releaseQuality);
        return true;
    }
    public void failedShot() { this.spectating.abortFlight(); this.shot = null; turnChanged(); }

    public boolean mandatoryPending(Team team) { return this.mandatoryGate != null && !this.clearedGate.contains(team); }

    public boolean trackGate(Location from, Location to) {
        if (this.shot != null && this.gateCrossing == MandatoryGate.Crossing.NONE && mandatoryPending(this.shot.team()))
            this.gateCrossing = this.mandatoryGate.crossing(from, to);
        return this.gateCrossing == MandatoryGate.Crossing.MISSED;
    }

    private void announceGateClear(Team team) {
        if (!this.clearedGate.add(team)) return;
        for (UUID id : team.getTeamMembers()) {
            Player member = Bukkit.getPlayer(id);
            if (member != null) member.sendMessage(ChatColor.GREEN + "Mandatory gate cleared.");
        }
    }
    public void resolve(Player player, Location landing, boolean goal) {
        resolve(player, landing, goal, null, null);
    }

    public void resolve(Player player, Location landing, boolean goal, DiscType disc, String technique) {
        resolve(player, landing, goal, disc, technique, Stance.NORMAL, false, false);
    }

    public void resolve(Player player, DiscTrajectory.Step step, DiscType disc, String technique, boolean roller) {
        resolve(player, step, disc, technique, roller ? Stance.ROLLER : Stance.NORMAL);
    }

    public void resolve(Player player, DiscTrajectory.Step step, DiscType disc, String technique, Stance stance) {
        resolve(player, step.location(), step.goal(), disc, technique, stance, step.hazard(), step.expiredInAir());
    }

    private void resolve(Player player, Location landing, boolean goal, DiscType disc, String technique,
                         Stance stance, boolean hazardContact, boolean expiredInAir) {
        Shot completed = this.shot;
        if (completed == null || !completed.player().equals(player.getUniqueId()) || completed.hole() != this.round.getCurrentHole() || this.round.isOver()) return;
        boolean gateDue = mandatoryPending(completed.team());
        boolean passedGate = gateDue && this.gateCrossing == MandatoryGate.Crossing.PASSED;
        boolean missedGate = gateDue && !passedGate && (this.gateCrossing == MandatoryGate.Crossing.MISSED
                || goal || this.mandatoryGate.side(landing.getX(), landing.getZ()) > 0);
        goal &= !missedGate;
        if (this.ghosts != null) this.ghosts.record(completed.player(), completed.hole(), this.spectating.recordedFrames());
        var clip = this.spectating.finishFlight(stance, goal);
        this.shot = null;
        clearRouletteDraw();
        this.lastThrower.put(completed.team(), completed.player());
        ScoreCard card = round.getScoreCardByTeam(completed.team());
        card.recordParticipation(completed.player());
        var type = this.round.getCourse().tileAt(landing);
        boolean hazard = !goal && (missedGate || hazardContact || type.isHazard());
        Location finish = goal ? this.round.getCourse().basket(landing.getWorld(), completed.hole()) : landing;
        double distance = ThrowFeedback.distance(completed.release(), finish);
        recordAnalytics(completed, landing, stance, type, goal, hazard, expiredInAir, distance);
        if (disc != null && !(this.round instanceof SetupTestRound) && !(this.round instanceof ClubhouseRound))
            awardPractice(player, disc, technique, hazard, goal, stance, completed.practice());
        if (usesPairedAttempts() && (!goal || this.format == RoundFormat.WORST_SHOT)) {
            recordPairedAttempt(player, completed, landing, goal, hazard, missedGate, passedGate && !hazard, distance, clip);
            return;
        }
        if (passedGate && !hazard) announceGateClear(completed.team());
        if (usesPairedAttempts()) {
            this.pairedShotTurn = null;
            card.trackStroke();
        }
        if (goal) {
            ThrowFeedback.send(player, completed.releaseQuality(), distance, "Basket • Hole complete");
            scoreBasket(player, card, landing.getWorld(), distance, clip);
            return;
        } else if (this.round instanceof ClosestToPinRound closest && expiredInAir && !hazard) {
            closest.miss(completed.team(), "flight ended in the air");
            ThrowFeedback.send(player, completed.releaseQuality(), distance, "Flight ended in the air • Attempt complete");
        } else if (this.round instanceof SingleThrowRound single) {
            single.finishThrow(completed.team(), landing, hazard);
            ThrowFeedback.send(player, completed.releaseQuality(), distance,
                    (missedGate ? "Mandatory gate missed" : hazard ? hazardLabel(landing) : "Landing: " + lieTerrain(landing)) + " • Attempt complete");
        } else {
            Location next;
            if (missedGate) {
                next = this.mandatoryGate.dropLie(landing.getWorld());
                this.clearedGate.add(completed.team());
                card.addPenalty(1);
                message("§cMandatory gate missed. One penalty stroke. Play from the aqua drop zone.");
            } else if (hazard) {
                next = completed.origin();
                chargeObPenalty(card, completed.player());
                message("§cHazard or out of bounds. One penalty stroke. Replay the previous lie.");
            } else next = legalLie(completed, landing, passedGate);
            this.lies.put(completed.team(), next);
            RoundPresentation.teleportTeamToLie(player, this.round, next);
            boolean atLimit = card.getCurrentStrokes() >= maxStrokes();
            String result = atLimit ? "Stroke limit • Hole complete"
                    : (!missedGate && (hazard || next.equals(completed.origin())) ? "Previous lie: " : "New lie: ") + describeLie(next);
            if (hazard) result = (missedGate ? "Mandatory gate missed" : hazardLabel(landing)) + " • +1 penalty • " + result;
            ThrowFeedback.send(player, completed.releaseQuality(), distance, result);
            if (atLimit) finishHole(completed.team(), "Stroke limit");
        }
        this.round.nextTurn();
    }

    private String describeLie(Location lie) {
        var basket = this.round.getCourse().basket(lie.getWorld(), hole);
        return lieTerrain(lie) + " • " + Math.round(lie.distance(basket)) + " blocks to basket";
    }

    private Location legalLie(Shot shot, Location landing, boolean passedGate) {
        Location next = this.round.getCourse().safeLie(landing, shot.origin());
        return !passedGate && mandatoryPending(shot.team()) && this.mandatoryGate.side(next.getX(), next.getZ()) > 0 ? shot.origin() : next;
    }

    private String lieTerrain(Location lie) {
        var course = this.round.getCourse();
        if (this.mandatoryGate != null && lie.distanceSquared(this.mandatoryGate.dropLie(lie.getWorld())) < .01) return "Drop zone";
        if (lie.distanceSquared(course.tee(lie.getWorld(), this.hole)) < .01) return "Tee";
        TileTypes tile = course.tileAt(lie);
        if (course.isCustom() && tile == TileTypes.FAIRWAY) {
            Material floor = lie.getBlock().getRelative(org.bukkit.block.BlockFace.DOWN).getType();
            return floor == Material.SAND || floor == Material.RED_SAND ? "Sand" : "Playable ground";
        }
        return switch (tile) {
            case FAIRWAY -> "Fairway";
            case LIGHT_ROUGH -> "Light rough";
            case HEAVY_ROUGH -> "Heavy rough";
            case OBSTACLE -> "Obstructed ground";
            case SAND -> "Sand";
            case TEE -> "Tee";
            case PIN -> "Green";
            case WATER -> "Water hazard";
            case LAVA -> "Lava hazard";
            case OUT_OF_BOUNDS -> "Out of bounds";
        };
    }

    private String hazardLabel(Location landing) {
        TileTypes tile = this.round.getCourse().tileAt(landing);
        if (tile == TileTypes.OUT_OF_BOUNDS) return "Out of bounds";
        Material block = landing.getBlock().getType();
        if (tile == TileTypes.WATER || block == Material.WATER) return "Water hazard";
        if (tile == TileTypes.LAVA || block == Material.LAVA) return "Lava hazard";
        return "Hazard or out of bounds";
    }

    private void recordAnalytics(Shot completed, Location landing, Stance stance, TileTypes type,
                                 boolean goal, boolean hazard, boolean expiredInAir, double distance) {
        var course = this.round.getCourse();
        Location tee = course.tee(landing.getWorld(), completed.hole());
        boolean atTee = completed.origin().distanceSquared(tee) < .01;
        boolean fault = hazard || expiredInAir && this.round instanceof ClosestToPinRound;
        boolean fairway = !course.isCustom() && !expiredInAir && (type == TileTypes.FAIRWAY || type == TileTypes.PIN)
                && landing.getY() <= course.grid().surfaceHeight(landing.getBlockX(), landing.getBlockZ()) + 1.3;
        RoundAnalytics.Finish finish = goal ? RoundAnalytics.Finish.BASKET
                : fault ? RoundAnalytics.Finish.FAULT : fairway ? RoundAnalytics.Finish.FAIRWAY : RoundAnalytics.Finish.OTHER;
        this.analytics.computeIfAbsent(completed.player(), ignored -> new RoundAnalytics())
                .recordThrow(completed.hole(), atTee, stance == Stance.PUTT, finish, distance);
    }

    private void chargeObPenalty(ScoreCard card, UUID player) {
        card.addPenalty(1);
        this.analytics.computeIfAbsent(player, ignored -> new RoundAnalytics()).recordPenalty();
    }

    private void scoreBasket(Player player, ScoreCard card, World world, double distance, RoundSpectating.Clip clip) {
        boolean scoredBefore = card.getHoleScores().containsKey(this.hole);
        Bukkit.getPluginManager().callEvent(new GoalScoreEvent(player, this.hole, this.round, distance));
        ScoreCard.Basket result = card.getBaskets().get(this.hole);
        if (!scoredBefore && result != null && this.ghosts != null)
            this.ghosts.announceHole(player.getUniqueId(), card, this.hole);
        if (scoredBefore || result == null || this.round.isOver() || world.getPlayers().isEmpty()) {
            this.round.nextTurn();
            return;
        }
        RoundPresentation.syncTurnModes(this.round, null);
        Location basket = this.round.getCourse().basket(world, this.hole);
        showDecal(player, basket);
        playBasketBeat(basket, result.ace(), 0);
        int duration = result.ace() ? 24 : 12;
        this.basketCelebration = new BukkitRunnable() {
            private int elapsed;

            @Override public void run() {
                elapsed += 4;
                if (!round.isOver() && elapsed < duration) {
                    playBasketBeat(basket, result.ace(), elapsed);
                    return;
                }
                cancel();
                basketCelebration = null;
                if (!round.isOver() && !spectating.playHighlight(player, result, clip, round::nextTurn)) round.nextTurn();
            }
        }.runTaskTimer(plugin(), 4L, 4L);
    }

    private void playBasketBeat(Location basket, boolean ace, int elapsed) {
        try {
            BasketCelebration.beat(basket, ace, elapsed);
        } catch (RuntimeException failure) {
            plugin().getLogger().log(java.util.logging.Level.WARNING, "Could not render basket celebration", failure);
        }
    }

    private void recordPairedAttempt(Player player, Shot completed, Location landing, boolean goal, boolean hazard,
                                     boolean missedGate, boolean passedGate, double distance, RoundSpectating.Clip clip) {
        Team team = completed.team();
        if (this.pairedShotTurn == null) this.pairedShotTurn = new PairedShotTurn(team);
        Location next = goal ? landing : missedGate ? this.mandatoryGate.dropLie(landing.getWorld())
                : hazard ? completed.origin() : legalLie(completed, landing, passedGate);
        Outcome outcome = goal ? Outcome.BASKET : missedGate ? Outcome.MISSED_GATE : hazard ? Outcome.HAZARD : Outcome.LEGAL;
        this.pairedShotTurn.record(new PairedShotTurn.Attempt(completed.player(), player.getName(), next, outcome,
                goal ? distance : 0, clip, passedGate));
        String result = goal ? "Basket reached • Team result pending" : missedGate ? "Mandatory gate missed • Drop zone if used"
                : hazard
                ? hazardLabel(landing) + " • Previous lie if used: " + describeLie(next)
                : "Candidate lie: " + describeLie(next);
        ThrowFeedback.send(player, completed.releaseQuality(), distance, result);
        if (hazard && !missedGate) player.sendMessage(ChatColor.YELLOW + "That attempt landed in a hazard.");
        if (goal && this.pairedShotTurn.nextThrower() != null)
            message(ChatColor.GREEN + player.getName() + " reached the basket. Their teammate still has a throw.");
        continuePairedShotTurn(player);
    }

    private void continuePairedShotTurn(Player resolvingPlayer) {
        if (this.pairedShotTurn.nextThrower() != null) {
            turnChanged();
            return;
        }
        if (pairedShotTurn.choosing()) return;
        if (this.format == RoundFormat.WORST_SHOT) {
            var selected = this.pairedShotTurn.worst(choiceBasket());
            if (selected.outcome() == Outcome.BASKET) {
                Player scorer = resolvingPlayer != null && selected.player().equals(resolvingPlayer.getUniqueId())
                        ? resolvingPlayer : Bukkit.getPlayer(selected.player());
                Absence absence = this.absences.get(selected.player());
                if (scorer == null && absence != null) scorer = absence.player();
                if (scorer == null) return;
                ScoreCard card = this.round.getScoreCardByTeam(this.pairedShotTurn.team());
                if (selected.clearsGate()) announceGateClear(this.pairedShotTurn.team());
                this.pairedShotTurn = null;
                card.trackStroke();
                scoreBasket(scorer, card, selected.lie().getWorld(), selected.basketDistance(), selected.clip());
            } else {
                commitPairedLie(selected, null);
            }
            return;
        }
        var legal = this.pairedShotTurn.legalLies();
        if (legal.size() < 2) {
            commitPairedLie(this.pairedShotTurn.fallback(choiceBasket()), null);
            return;
        }
        this.pairedShotTurn.openChoice();
        RoundPresentation.syncTurnModes(this.round, null);
        int seconds = Math.max(5, plugin().getConfig().getInt("best-shot-choice-seconds", 20));
        resetTurnClock(seconds);
        for (UUID id : this.pairedShotTurn.team().getTeamMembers()) {
            Player player = Bukkit.getPlayer(id);
            if (player == null) continue;
            player.sendMessage(ChatColor.GOLD + "Choose a Best Shot lie within " + seconds + " seconds.");
            showLieOptions(player);
        }
        showLieMarkers();
    }

    private Location choiceBasket() {
        return this.round.getCourse().basket(this.lies.get(this.pairedShotTurn.team()).getWorld(), this.hole);
    }

    public boolean showLieOptions(Player player) {
        Team team = choosingLie();
        if (team == null || !team.contains(player.getUniqueId())) return false;
        Location basket = choiceBasket();
        var choices = this.pairedShotTurn.legalLies();
        for (int index = 0; index < choices.size(); index++) {
            var choice = choices.get(index);
            int number = index + 1;
            var button = new TextComponent("Lie " + number + " · " + choice.name() + " · "
                    + Math.round(choice.lie().distance(basket)) + " blocks to the basket");
            button.setColor(index == 0 ? net.md_5.bungee.api.ChatColor.AQUA : net.md_5.bungee.api.ChatColor.YELLOW);
            button.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND,
                    "/ndg lie " + number + " " + this.pairedShotTurn.choiceId()));
            player.spigot().sendMessage(button);
        }
        player.sendMessage(ChatColor.GRAY + "Click a lie or use /ndg lie 1 or /ndg lie 2.");
        return true;
    }

    public void chooseLie(Player player, int number, String choiceId) {
        Team team = choosingLie();
        if (team == null || !team.contains(player.getUniqueId()) || !this.round.isTurn(team)) {
            player.sendMessage(ChatColor.RED + "Your team does not have a lie to choose right now.");
            return;
        }
        if (choiceId != null && !this.pairedShotTurn.choiceId().toString().equals(choiceId)) {
            player.sendMessage(ChatColor.RED + "That lie choice expired. Use /ndg lie to see the current options.");
            return;
        }
        var choices = this.pairedShotTurn.legalLies();
        if (number < 1 || number > choices.size()) {
            player.sendMessage(ChatColor.RED + "Choose lie 1 or 2.");
            return;
        }
        commitPairedLie(choices.get(number - 1), player.getName() + " selected lie " + number);
    }

    private void showLieMarkers() {
        var choices = this.pairedShotTurn.legalLies();
        for (int index = 0; index < choices.size(); index++) {
            var color = index == 0 ? Color.AQUA : Color.YELLOW;
            var marker = choices.get(index).lie().add(0, .85, 0);
            for (UUID id : this.pairedShotTurn.team().getTeamMembers()) {
                Player player = Bukkit.getPlayer(id);
                if (player != null && player.getWorld() == marker.getWorld())
                    player.spawnParticle(BukkitCompatibility.DUST, marker, 6, .16, .35, .16, 0, new Particle.DustOptions(color, 1));
            }
        }
    }

    private void commitPairedLie(PairedShotTurn.Attempt selected, String selection) {
        Team team = this.pairedShotTurn.team();
        this.pairedShotTurn = null;
        ScoreCard card = this.round.getScoreCardByTeam(team);
        card.trackStroke();
        if (selected.outcome() == Outcome.MISSED_GATE) {
            card.addPenalty(1);
            this.clearedGate.add(team);
            message("§cTeam used a missed gate attempt. One penalty stroke. Play from the aqua drop zone.");
        } else if (selected.outcome() == Outcome.HAZARD) {
            chargeObPenalty(card, selected.player());
            message(this.format == RoundFormat.WORST_SHOT
                    ? "§cWorst Shot used the hazard. One penalty stroke. Replay the previous lie."
                    : "§cBest Shot: no legal lie. One penalty stroke. Replay the previous lie.");
        } else {
            if (selected.clearsGate()) announceGateClear(team);
            String result = selection == null ? (this.format == RoundFormat.WORST_SHOT ? "Worst Shot" : "Best Shot")
                    + " used " + selected.name() + "'s lie"
                    : selection + " (" + selected.name() + "'s throw)";
            message(ChatColor.GREEN + result + ".");
        }
        Location lie = selected.lie();
        this.lies.put(team, lie);
        RoundPresentation.teleportTeamToLie(team, this.round, lie);
        if (card.getCurrentStrokes() >= maxStrokes()) finishHole(team, "Stroke limit");
        this.round.nextTurn();
    }

    private void showDecal(Player player, Location basket) {
        var data = this.round.getPlayerDataManager().getDataByPlayer(player.getUniqueId());
        if (data == null) return;
        ScoreDecal decal = data.getDecalLocker().equipped();
        if (decal == ScoreDecal.NONE) return;
        try {
            decal.show(basket.clone().add(0, 1.45, 0));
        } catch (RuntimeException failure) {
            plugin().getLogger().log(java.util.logging.Level.WARNING, "Could not render basket decal", failure);
        }
    }

    private void awardPractice(Player player, DiscType disc, String technique, boolean hazard, boolean goal, Stance stance,
                               PracticeContext context) {
        var data = NDGManager.getInstance().getPlayerDataManager().getOrCreatePlayerData(player.getUniqueId());
        var gains = data.getSkills().practice(disc, technique, hazard, goal, stance, context);
        if (gains.isEmpty()) return;
        var summary = new StringJoiner(", ");
        for (var gain : gains) {
            summary.add(gain.skill() + " +" + gain.xp());
            if (gain.leveledUp()) {
                player.sendMessage(ChatColor.GREEN + "Level up! " + gain.skill() + " is now level " + gain.level() + ".");
            }
        }
        player.sendMessage(ChatColor.GRAY + "Skill XP: " + summary);
    }
    public int maxStrokes() {
        return this.round instanceof CompetitionRound competition ? competition.strokeLimit()
                : Math.max(3, plugin().getConfig().getInt("max-strokes-per-hole", 12));
    }
    private void finishHole(Team team, String reason) {
        if (this.round instanceof SingleThrowRound single) {
            for (UUID id : team.getTeamMembers()) plugin().cancelMeter(id);
            single.miss(team, reason);
            return;
        }
        ScoreCard card = this.round.getScoreCardByTeam(team);
        if (card == null || card.getHoleScores().containsKey(this.hole)) return;
        if (this.rouletteDraw != null && team.contains(this.rouletteDraw.player())) clearRouletteDraw();
        if (this.pairedShotTurn != null && this.pairedShotTurn.team() == team) this.pairedShotTurn = null;
        if (this.round instanceof MatchPlayRound match) {
            match.awardMatchHole(team, reason);
            for (Team side : this.round.getTeams()) {
                this.round.getScoreCardByTeam(side).resetCurrentStrokes();
                for (UUID id : side.getTeamMembers()) plugin().cancelMeter(id);
                this.round.setTeamScored(this.hole, side);
            }
            return;
        }
        card.recordHoleScore(this.hole, maxStrokes(), this.round.getCourse().holePars().get(this.hole));
        if (this.ghosts != null) this.ghosts.announceHole(team.getOwner(), card, this.hole);
        card.resetCurrentStrokes();
        for (UUID id : team.getTeamMembers()) plugin().cancelMeter(id);
        this.round.setTeamScored(this.hole, team);
        message("§e" + reason + ": hole recorded at the stroke limit.");
    }
    public void concede(Player player) {
        if (this.spectating.replaying()) { player.sendMessage(ChatColor.RED + "Wait for the instant replay to finish."); return; }
        if (this.basketCelebration != null) { player.sendMessage("§cWait for the basket celebration."); return; }
        if (this.shot != null || RoundPresentation.isPreviewing(this.round)) { player.sendMessage("§cWait for the shot or preview to finish."); return; }
        Team team = team(player.getUniqueId());
        if (team == null || !this.round.isTurn(team)) { player.sendMessage("§cConcede on your team's turn."); return; }
        finishHole(team, "Hole conceded");
        this.round.nextTurn();
    }
    public void leave(UUID id) {
        this.absences.remove(id);
        Team team = team(id);
        if (team == null) return;
        if (this.round instanceof MatchPlayRound match) {
            if (!this.round.isOver()) {
                if (this.round.getTeams().stream().allMatch(side -> this.round.getScoreCardByTeam(side).getHoleScores().containsKey(this.hole)))
                    match.finishMatchHole();
                match.score().forfeit(id);
                NDGManager.getInstance().getRoundHandler().endRound(this.round);
            }
            return;
        }
        EliminationRound elimination = this.round instanceof EliminationRound mode ? mode : null;
        if (elimination != null) elimination.forfeit(id);
        if (this.round instanceof WeeklyTournamentRound weekly) weekly.retainCompletedCard(id);
        Team current = currentTeam();
        boolean interrupted = this.shot != null && this.shot.player().equals(id);
        removeParticipant(team, id);
        if (this.round.getTeams().isEmpty()) {
            var handler = NDGManager.getInstance().getRoundHandler();
            if (this.round instanceof WeeklyTournamentRound weekly && weekly.hasCompletedDepartures()) handler.endRound(this.round);
            else handler.cancelRound(this.round);
        } else if (elimination != null && this.round.getTeams().size() == 1) {
            var handler = NDGManager.getInstance().getRoundHandler();
            if (Bukkit.getPlayer(this.round.getTeams().get(0).getOwner()) == null) handler.cancelRound(this.round);
            else handler.endRound(this.round);
        } else if (this.basketCelebration != null || this.spectating.replaying()) {
            return;
        } else if (usesPairedAttempts() && current == team && !team.getTeamMembers().isEmpty()) {
            if (this.shot == null) {
                if (this.pairedShotTurn == null) turnChanged();
                else continuePairedShotTurn(null);
            }
        } else if ((current == team || interrupted) && this.shot == null) {
            this.round.nextTurn();
        } else {
            ((normalmanv2.normalDiscGolf.common.round.DefaultRoundTurnManager) this.round.getRoundTurnManager()).reconcile();
        }
    }

    public void removeEliminated(Team team) { removeParticipant(team, team.getOwner()); }

    private void removeParticipant(Team team, UUID id) {
        this.absences.remove(id);
        plugin().cancelMeter(id);
        this.courseEvents.removePlayer(id);
        this.spectating.removePlayer(id);
        if (this.ghosts != null) this.ghosts.remove(id);
        this.roundBags.remove(id);
        this.lockedDiscs.remove(id);
        if (rouletteDisc(id) != null) clearRouletteDraw();
        this.shotSetups.remove(id);
        this.hud.remove(id);
        if (this.shot != null && this.shot.player().equals(id)) {
            this.spectating.abortFlight();
            DiscFlightManager.cleanupPlayer(id);
            this.shot = null;
        }
        team.removePlayer(id);
        if (team.getTeamMembers().isEmpty()) {
            if (this.pairedShotTurn != null && this.pairedShotTurn.team() == team) this.pairedShotTurn = null;
            this.round.removeTeam(team);
            this.round.getRoundScoreCardManager().removeScoreCard(team);
            this.lies.remove(team);
            this.lastThrower.remove(team);
        }
    }
    public void tick() {
        if (this.round.isOver()) return;
        long now = System.currentTimeMillis();
        for (Team team : new ArrayList<>(this.round.getTeams())) for (UUID id : new ArrayList<>(team.getTeamMembers())) {
            if (this.round.isOver()) return;
            Absence absence = this.absences.get(id);
            if (absence != null && now >= absence.expiresAt()) {
                plugin().diagnosticReports().noteRoundEvent(this.round, RoundEvent.GRACE_EXPIRED, absence.stage());
                message(ChatColor.YELLOW + absence.player().getName() + "'s reconnect window expired.");
                leave(id);
            } else if (absence == null && Bukkit.getPlayer(id) == null) leave(id);
        }
        if (this.round.isOver()) return;
        if (this.hole != this.round.getCurrentHole()) startHole();
        this.courseEvents.tick();
        if (RoundPresentation.isPreviewing(this.round) || this.spectating.replaying()) turnChangedSilently();
        updateTurnClock(now);
        if (this.pausedAt == 0 && this.shot == null && this.basketCelebration == null && !this.spectating.replaying() && now >= this.deadline && currentTeam() != null) {
            if (choosingLie() != null)
                commitPairedLie(this.pairedShotTurn.fallback(choiceBasket()), "Choice timed out. Best Shot selected the closer lie");
            else {
                finishHole(currentTeam(), "Turn timed out");
                this.round.nextTurn();
            }
            if (this.round.isOver()) return;
        }
        if (choosingLie() != null) showLieMarkers();
        if (this.ghosts != null) this.ghosts.tick();
        this.hud.update(Math.max(0, (this.deadline - (this.pausedAt == 0 ? now : this.pausedAt)) / 1000));
    }
    private void turnChangedSilently() {
        resetTurnClock(Math.max(10, plugin().getConfig().getInt("turn-timeout-seconds", 90)));
    }
    public void message(String text) {
        for (Team team : this.round.getTeams()) for (UUID id : team.getTeamMembers()) {
            Player player = Bukkit.getPlayer(id); if (player != null) player.sendMessage(text);
        }
    }
    public void dispose() {
        this.customMarkers.clear();
        this.spectating.dispose();
        if (this.ghosts != null) this.ghosts.clear();
        this.courseEvents.dispose();
        if (this.basketCelebration != null) {
            this.basketCelebration.cancel();
            this.basketCelebration = null;
        }
        for (Team team : this.round.getTeams()) for (UUID id : team.getTeamMembers()) plugin().cancelMeter(id);
        this.shot = null;
        this.pairedShotTurn = null;
        this.lies.clear();
        this.lastThrower.clear();
        this.roundBags.clear();
        this.lockedDiscs.clear();
        this.rouletteDraw = null;
        this.shotSetups.clear();
        this.analytics.clear();
        this.absences.clear();
        this.hud.dispose();
    }
}
