package normalmanv2.normalDiscGolf.impl.round;

import normalmanv2.normalDiscGolf.impl.util.BukkitCompatibility;
import normalmanv2.normalDiscGolf.impl.util.Bounds;
import normalmanv2.normalDiscGolf.NormalDiscGolfPlugin;
import normalmanv2.normalDiscGolf.impl.NDGManager;
import normalmanv2.normalDiscGolf.impl.disc.ShotSetup.Stance;
import normalmanv2.normalDiscGolf.impl.player.score.ScoreCard;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/** Live and replay cameras share an anchor and restore each viewer independently. */
public final class RoundSpectating {
    private static final int MAX_FRAMES = 160;
    private static final int END_HOLD_TICKS = 12;
    private final RoundImpl round;
    private final Set<UUID> following = new HashSet<>();
    private final Set<UUID> replayOptOut = new HashSet<>();
    private final DiscFollowCamera camera;
    private ItemStack liveItem;
    private List<Location> liveFrames;
    private boolean live;
    private ItemDisplay replayDisc;
    private BukkitTask replayTask;

    record Clip(ItemStack item, List<Location> frames, boolean putt) {}
    RoundSpectating(RoundImpl round) {
        this.round = round;
        this.camera = new DiscFollowCamera(id -> NDGManager.getInstance().getPlayerSessionManager()
                .getRoundId(id).filter(round.getId()::equals).isPresent());
    }

    private NormalDiscGolfPlugin plugin() { return NormalDiscGolfPlugin.getPlugin(NormalDiscGolfPlugin.class); }
    public boolean cameraAvailable() { return plugin().getConfig().getBoolean("spectating.disc-camera", true); }
    public boolean replaysAvailable() { return plugin().getConfig().getBoolean("spectating.replays", true); }
    public boolean follows(UUID id) { return following.contains(id); }
    public boolean watchesReplays(UUID id) { return !replayOptOut.contains(id); }
    public boolean viewing(UUID id) { return camera.viewing(id); }
    public boolean replaying() { return replayTask != null; }

    public boolean permitsSpectatorTeleport(UUID id, Location to) {
        return camera.permitsSpectatorTeleport(id, to);
    }

    public void follow(Player player, boolean enabled) {
        UUID id = player.getUniqueId();
        if (enabled) {
            boolean added = following.add(id);
            if (added && live) attach(player);
        } else {
            following.remove(id);
            if (live) skip(id);
        }
    }

    public void watchReplays(UUID id, boolean enabled) {
        if (enabled) replayOptOut.remove(id);
        else {
            replayOptOut.add(id);
            if (replaying()) skip(id);
        }
    }

    public void beginFlight(Player thrower, ItemDisplay disc) {
        live = true;
        Location discPosition = disc.getLocation();
        camera.start(discPosition, thrower.getLocation().getDirection(), false);
        if (replaysAvailable()) liveItem = disc.getItemStack().clone();
        if (liveItem != null || round.play().ghosts() != null) {
            liveFrames = new ArrayList<>();
            liveFrames.add(discPosition.clone());
        }
        if (cameraAvailable()) {
            for (UUID id : following) {
                Player player = Bukkit.getPlayer(id);
                if (player != null) attach(player);
            }
        }
    }

    public void flightFrame(Location position) {
        if (!live) return;
        if (liveFrames != null) {
            if (liveFrames.size() < MAX_FRAMES) liveFrames.add(position.clone());
            else liveFrames = null;
        }
        camera.move(position);
    }

    List<Location> recordedFrames() { return liveFrames == null ? List.of() : liveFrames; }

    Clip finishFlight(Stance stance, boolean goal) {
        Clip clip = goal && liveItem != null && liveFrames != null && liveFrames.size() > 1
                ? new Clip(liveItem, List.copyOf(liveFrames), stance == Stance.PUTT) : null;
        abortFlight();
        return clip;
    }

    public void abortFlight() {
        if (!live) return;
        camera.close();
        live = false;
        liveItem = null;
        liveFrames = null;
    }

    boolean playHighlight(Player scorer, ScoreCard.Basket basket, Clip clip, Runnable finished) {
        if (clip == null || basket == null || !replaysAvailable()) return false;
        double minimum = plugin().getConfig().getDouble("spectating.long-putt-blocks", 10);
        minimum = Double.isFinite(minimum) ? Bounds.clamp(minimum, 1, 15) : 10;
        if (!basket.ace() && (!clip.putt() || basket.distance() < minimum)) return false;
        String highlight = basket.ace() ? "Ace!" : "Long putt (" + Math.round(basket.distance()) + " blocks)";
        List<Location> frames = clip.frames();
        Location discPosition = frames.get(0);
        camera.start(discPosition, frames.get(1).toVector().subtract(discPosition.toVector()), true);
        for (var team : round.getTeams()) for (UUID id : team.getTeamMembers()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && watchesReplays(id) && attach(player)) {
                player.sendMessage(ChatColor.AQUA + "Instant replay: " + scorer.getName() + " - " + highlight);
                player.sendTitle(ChatColor.AQUA + "Instant replay", scorer.getName() + " - " + highlight, 3, 32, 8);
            }
        }
        if (!camera.hasViewers()) return false;
        replayDisc = BukkitCompatibility.spawn(discPosition, ItemDisplay.class, display -> {
            display.setItemStack(clip.item());
            display.setBillboard(Display.Billboard.CENTER);
            display.setBrightness(new Display.Brightness(15, 15));
            display.setGlowColorOverride(Color.AQUA);
            display.setGlowing(true);
            BukkitCompatibility.teleportDuration(display, 1);
            display.setPersistent(false);
        });
        int duration = Bounds.clamp(frames.size() - 1, 20, 60);
        replayTask = new BukkitRunnable() {
            private int elapsed;

            @Override public void run() {
                if (round.isOver()) { dispose(); return; }
                try {
                    Location position = frameAt(frames, Math.min(++elapsed, duration) / (double) duration);
                    camera.move(position);
                    if (camera.hasViewers() && elapsed < duration + END_HOLD_TICKS) {
                        if (elapsed <= duration) {
                            replayDisc.teleport(position);
                            position.getWorld().spawnParticle(Particle.END_ROD, position, 1, 0, 0, 0, 0);
                        }
                        if (elapsed == duration)
                            position.getWorld().playSound(position, Sound.BLOCK_CHAIN_HIT, .8f, 1.35f);
                        return;
                    }
                } catch (RuntimeException failure) {
                    plugin().getLogger().log(Level.WARNING, "Could not play replay in " + round.getId(), failure);
                }
                stopReplay();
                finished.run();
            }
        }.runTaskTimer(plugin(), 1, 1);
        return true;
    }

    private static Location frameAt(List<Location> frames, double fraction) {
        double index = fraction * (frames.size() - 1);
        int first = (int) index;
        Location from = frames.get(first);
        Location to = frames.get(Math.min(first + 1, frames.size() - 1));
        return from.clone().add(to.toVector().subtract(from.toVector()).multiply(index - first));
    }

    private boolean attach(Player player) {
        if (player.getGameMode() != GameMode.ADVENTURE || !camera.attach(player)) return false;
        if (live) player.sendMessage(ChatColor.GRAY + "Disc camera attached. Sneak or use /ndg skip to exit.");
        return true;
    }

    public void skip(UUID id) { camera.skip(id); }

    void removePlayer(UUID id) {
        skip(id);
        following.remove(id);
        replayOptOut.remove(id);
    }

    private void stopReplay() {
        if (replayTask != null) replayTask.cancel();
        replayTask = null;
        camera.close();
        if (replayDisc != null) replayDisc.remove();
        replayDisc = null;
    }

    public void dispose() {
        abortFlight();
        stopReplay();
        following.clear();
        replayOptOut.clear();
    }
}
