package normalmanv2.normalDiscGolf.impl.round;

import normalmanv2.normalDiscGolf.impl.util.BukkitCompatibility;
import normalmanv2.normalDiscGolf.impl.util.Bounds;
import normalmanv2.normalDiscGolf.NormalDiscGolfPlugin;
import normalmanv2.normalDiscGolf.impl.competition.FlightGhost;
import normalmanv2.normalDiscGolf.impl.competition.StrokeStandings;
import normalmanv2.normalDiscGolf.impl.player.score.ScoreCard;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/** Private throw playback and comparison against the best card a player brought into the round. */
public final class RoundGhosts {
    public record Controls(String label, boolean recorded, boolean visible, boolean playing) {}

    @FunctionalInterface
    public interface GhostLoader {
        FlightGhost load(StrokeStandings.Entry entry) throws IOException;
    }

    private static final Particle.DustOptions GHOST = new Particle.DustOptions(Color.fromRGB(168, 139, 255), .85f);
    private static final Particle.DustOptions PLAYBACK = new Particle.DustOptions(Color.fromRGB(168, 139, 255), 1.5f);
    private static final int DOTS_PER_UPDATE = 64;
    private static final int VIEW_RANGE_SQUARED = 32 * 32;

    private record Baseline(int strokes, int firstHole, FlightGhost ghost) {}

    private final RoundImpl round;
    private final String label;
    private final String command;
    private final Map<UUID, Baseline> baselines = new HashMap<>();
    private final Map<UUID, Map<Integer, List<List<FlightGhost.Point>>>> paths = new HashMap<>();
    private final Set<UUID> visible = new HashSet<>();
    private final Map<UUID, BukkitTask> playing = new HashMap<>();

    public RoundGhosts(RoundImpl round, String label, String command) {
        this.round = round;
        this.label = label;
        this.command = command;
    }

    public void loadBaselines(Map<UUID, StrokeStandings.Entry> scores, GhostLoader loader) {
        for (var team : round.getTeams()) {
            UUID id = team.getOwner();
            var score = scores.get(id);
            if (score == null) continue;
            FlightGhost ghost = null;
            try {
                ghost = loader.load(score);
            } catch (IOException failure) {
                NormalDiscGolfPlugin.getPlugin(NormalDiscGolfPlugin.class).getLogger()
                        .log(Level.WARNING, "Could not read " + label + " ghost for " + id, failure);
            }
            setBaseline(id, score.strokes(), 0, ghost, false);
        }
    }

    public void setBaseline(UUID id, int strokes, int firstHole, FlightGhost ghost, boolean showPaths) {
        baselines.put(id, new Baseline(strokes, firstHole, ghost));
        if (showPaths && ghost != null) visible.add(id);
        Player player = Bukkit.getPlayer(id);
        if (player != null && ghost != null)
            player.sendMessage(ChatColor.AQUA + "Your " + label + " ghost is ready. Use " + command + " on to show its paths.");
    }

    public void record(UUID player, int hole, List<Location> frames) {
        if (frames.size() < 2) return;
        int count = Math.min(frames.size(), FlightGhost.MAX_POINTS_PER_THROW);
        var points = new ArrayList<FlightGhost.Point>(count);
        try {
            for (int i = 0; i < count; i++) {
                Location point = frames.get((int)Math.round(i * (frames.size() - 1.0) / (count - 1)));
                points.add(FlightGhost.Point.at(point.getX(), point.getY(), point.getZ()));
            }
        } catch (IllegalArgumentException outsideCourse) {
            return;
        }
        paths.computeIfAbsent(player, ignored -> new HashMap<>())
                .computeIfAbsent(hole, ignored -> new ArrayList<>()).add(List.copyOf(points));
    }

    public FlightGhost completed(UUID player, ScoreCard card) {
        var played = paths.get(player);
        if (card == null || !card.completedBy(player, round.getCourse().holes()) || played == null) return null;
        var holes = new ArrayList<FlightGhost.Hole>();
        for (int hole = 0; hole < round.getCourse().holes(); hole++) {
            var recorded = recordedHole(player, hole, card.getHoleScores().get(hole));
            if (recorded == null) return null;
            holes.add(recorded);
        }
        return new FlightGhost(holes);
    }

    public FlightGhost.Hole recordedHole(UUID player, int hole, Integer score) {
        var played = paths.get(player);
        var throwsInHole = played == null ? null : played.get(hole);
        return score == null || throwsInHole == null || throwsInHole.size() > score ? null : new FlightGhost.Hole(score, throwsInHole);
    }

    public void command(Player player, String option) {
        switch (option) {
            case "status" -> sendStatus(player);
            case "on" -> setVisible(player, true);
            case "off" -> setVisible(player, false);
            case "play" -> replay(player);
            case "compare" -> sendComparison(player, true);
            default -> player.sendMessage(ChatColor.YELLOW + "Use " + command + " [on|off|play|compare].");
        }
    }

    public Controls controls(UUID id) {
        return new Controls(label, ghost(id) != null, visible.contains(id), playing.containsKey(id));
    }

    public Integer bestOnHole(UUID id, int hole) {
        var best = ghostHole(id, hole);
        return best == null ? null : best.strokes();
    }

    private void setVisible(Player player, boolean enabled) {
        UUID id = player.getUniqueId();
        if (enabled && ghost(id) == null) {
            sendUnavailable(player);
            return;
        }
        if (enabled) visible.add(id);
        else {
            visible.remove(id);
            stopPlayback(id);
        }
        player.sendMessage(ChatColor.AQUA + label + " ghost paths are " + (enabled ? "on." : "off."));
        if (enabled) draw(player);
    }

    private void sendStatus(Player player) {
        if (ghost(player.getUniqueId()) == null) {
            sendUnavailable(player);
            return;
        }
        player.sendMessage(ChatColor.AQUA + label + " ghost paths are " + (visible.contains(player.getUniqueId()) ? "on." : "off."));
        player.sendMessage(ChatColor.GRAY + "Use " + command + " play to replay this hole or " + command + " compare for the scorecard.");
    }

    public void sendComparison(Player player, boolean explainUnavailable) {
        FlightGhost best = ghost(player.getUniqueId());
        if (best == null) {
            if (explainUnavailable) sendUnavailable(player);
            return;
        }
        ScoreCard card = round.getScoreCardById(player.getUniqueId());
        if (card == null) return;
        player.sendMessage(ChatColor.AQUA + label + " ghost scorecard • Best " + best.totalStrokes() + " strokes");
        int first = baselines.get(player.getUniqueId()).firstHole();
        long delta = 0;
        int finished = 0;
        for (int i = 0; i < best.holes().size(); i++) {
            int hole = first + i;
            int target = best.holes().get(i).strokes();
            player.sendMessage(ChatColor.GRAY + holeLine(card, target, hole));
            Integer actual = card.getHoleScores().get(hole);
            if (actual != null) { delta += (long) actual - target; finished++; }
        }
        if (finished > 0) player.sendMessage(ChatColor.AQUA + "Through " + finished
                + (finished == 1 ? " hole: " : " holes: ") + difference(delta));
    }

    public void announceHole(UUID id, ScoreCard card, int hole) {
        var best = ghostHole(id, hole);
        Player player = Bukkit.getPlayer(id);
        if (best != null && player != null) player.sendMessage(ChatColor.AQUA + label + " ghost • " + holeLine(card, best.strokes(), hole));
    }

    String target(UUID id, int hole) {
        Integer best = bestOnHole(id, hole);
        return best == null ? "" : " §7• §bBest on hole: " + best;
    }

    public void tick() {
        for (UUID id : visible) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) draw(player);
        }
    }

    public void remove(UUID player) {
        stopPlayback(player);
        paths.remove(player);
        visible.remove(player);
        baselines.remove(player);
    }

    public void clear() {
        playing.values().forEach(BukkitTask::cancel);
        playing.clear();
        paths.clear();
        visible.clear();
        baselines.clear();
    }

    private void draw(Player player) {
        if (!canView(player)) return;
        var best = ghostHole(player.getUniqueId(), round.getCurrentHole());
        if (best == null) return;
        var shots = best.throwsInOrder();
        int count = shots.stream().mapToInt(List::size).sum();
        int step = Bounds.ceilDiv(count, DOTS_PER_UPDATE);
        Location viewer = player.getLocation();
        int pointIndex = 0;
        for (var shot : shots) for (var point : shot) {
            if (pointIndex++ % step != 0) continue;
            double dx = point.x() - viewer.getX(), dy = point.y() - viewer.getY(), dz = point.z() - viewer.getZ();
            if (dx * dx + dy * dy + dz * dz <= VIEW_RANGE_SQUARED)
                player.spawnParticle(BukkitCompatibility.DUST, point.x(), point.y(), point.z(), 1, 0, 0, 0, 0, GHOST);
        }
    }

    private void replay(Player player) {
        UUID id = player.getUniqueId();
        var best = ghostHole(id, round.getCurrentHole());
        if (best == null) {
            sendUnavailable(player);
            return;
        }
        if (!canView(player)) {
            player.sendMessage(ChatColor.YELLOW + "Replay your ghost from the course after the flyover.");
            return;
        }

        stopPlayback(id);
        int hole = round.getCurrentHole();
        var shots = best.throwsInOrder();
        player.sendMessage(ChatColor.AQUA + "Replaying your " + label + " ghost on hole " + (hole + 1) + ".");
        var task = new BukkitRunnable() {
            private int shot;
            private int point;
            private int pause;

            @Override public void run() {
                if (round.isOver() || round.getCurrentHole() != hole || !canView(player) || shot == shots.size()) {
                    stopPlayback(id);
                    return;
                }
                if (pause > 0) {
                    pause--;
                    return;
                }
                var path = shots.get(shot);
                var frame = path.get(point++);
                player.spawnParticle(BukkitCompatibility.DUST, frame.x(), frame.y(), frame.z(), 1, 0, 0, 0, 0, PLAYBACK);
                if (point == path.size()) {
                    point = 0;
                    shot++;
                    pause = 5;
                }
            }
        }.runTaskTimer(NormalDiscGolfPlugin.getPlugin(NormalDiscGolfPlugin.class), 1, 1);
        playing.put(id, task);
    }

    private boolean canView(Player player) {
        return player.isOnline() && player.getGameMode() == GameMode.ADVENTURE && player.getWorld() == round.world();
    }

    private void stopPlayback(UUID id) {
        var task = playing.remove(id);
        if (task != null) task.cancel();
    }

    private FlightGhost ghost(UUID player) {
        Baseline baseline = baselines.get(player);
        return baseline == null ? null : baseline.ghost();
    }

    private FlightGhost.Hole ghostHole(UUID player, int hole) {
        Baseline baseline = baselines.get(player);
        if (baseline == null || baseline.ghost() == null) return null;
        int index = hole - baseline.firstHole();
        return index < 0 || index >= baseline.ghost().holes().size() ? null : baseline.ghost().holes().get(index);
    }

    private void sendUnavailable(Player player) {
        Baseline best = baselines.get(player.getUniqueId());
        if (best == null) player.sendMessage(ChatColor.YELLOW + "Hole out on every hole to record your first " + label + " ghost.");
        else player.sendMessage(ChatColor.YELLOW + "Your " + label + " best is " + best.strokes()
                + " strokes. Match or beat it to record a ghost.");
    }

    private static String holeLine(ScoreCard card, int target, int hole) {
        Integer played = card.getHoleScores().get(hole);
        return "Hole " + (hole + 1) + ": You " + (played == null ? "—" : played) + " | Best " + target
                + (played == null ? "" : " | " + difference(played - target));
    }

    private static String difference(long delta) {
        if (delta == 0) return "Tied";
        long difference = Math.abs(delta);
        return difference + (difference == 1 ? " stroke " : " strokes ") + (delta < 0 ? "ahead" : "behind");
    }
}
