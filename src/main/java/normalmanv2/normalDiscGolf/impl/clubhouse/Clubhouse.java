package normalmanv2.normalDiscGolf.impl.clubhouse;

import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.TextComponent;
import normalmanv2.normalDiscGolf.NormalDiscGolfPlugin;
import normalmanv2.normalDiscGolf.common.mechanic.ThrowMechanicImpl;
import normalmanv2.normalDiscGolf.impl.NDGManager;
import normalmanv2.normalDiscGolf.impl.disc.DiscFlightEngine;
import normalmanv2.normalDiscGolf.impl.disc.DiscImpactEffects;
import normalmanv2.normalDiscGolf.impl.disc.FlightPreview;
import normalmanv2.normalDiscGolf.impl.disc.DiscFlightResolver;
import normalmanv2.normalDiscGolf.impl.disc.DiscModel;
import normalmanv2.normalDiscGolf.impl.gui.PracticeMenu;
import normalmanv2.normalDiscGolf.impl.gui.PuttingLadderMenu;
import normalmanv2.normalDiscGolf.impl.gui.PuttingLessonMenu;
import normalmanv2.normalDiscGolf.impl.gui.RangeTrialMenu;
import normalmanv2.normalDiscGolf.impl.gui.RangeTargetMenu;
import normalmanv2.normalDiscGolf.impl.manager.flight.DiscFlightManager;
import normalmanv2.normalDiscGolf.impl.round.DiscFollowCamera;
import normalmanv2.normalDiscGolf.impl.util.BukkitCompatibility;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.entity.Display;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.util.Vector;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.HashSet;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

public final class Clubhouse implements Listener {
    private record Trial(DiscModel disc, PracticeTee tee, PracticeHistory history, boolean lesson, PuttingLadder ladder) {}

    private final NormalDiscGolfPlugin plugin;
    private final Map<UUID, Trial> trials = new HashMap<>();
    private final Set<UUID> flying = new HashSet<>();
    private final Map<UUID, RangeTargetChallenge> targetChallenges = new HashMap<>();
    private final Map<UUID, TextDisplay> targetMarkers = new HashMap<>();
    private final Map<UUID, DiscFollowCamera> rangeCameras = new HashMap<>();
    private final Set<UUID> rangeCameraOptOut = new HashSet<>();
    private final Map<PracticeTee, PracticeLaneSite> lanes = new EnumMap<>(PracticeTee.class);
    private ClubhouseSite site;
    private ClubhouseDisplays displays;

    public Clubhouse(NormalDiscGolfPlugin plugin) { this.plugin = plugin; }

    public void start() {
        if (!plugin.getConfig().getBoolean("clubhouse.enabled", true)) return;
        var file = plugin.getDataFolder().toPath().resolve("clubhouse-site.yml");
        var yaml = new YamlConfiguration();
        try {
            if (Files.exists(file)) {
                yaml.load(file.toFile());
                var world = Bukkit.getWorld(UUID.fromString(yaml.getString("world", "")));
                if (world == null || !yaml.isInt("x") || !yaml.isInt("y") || !yaml.isInt("z"))
                    throw new IOException("Saved clubhouse world or position is unavailable");
                site = new ClubhouseSite(world, yaml.getInt("x"), yaml.getInt("y"), yaml.getInt("z"));
            } else {
                var world = Bukkit.getWorlds().stream().filter(candidate -> candidate.getEnvironment() == World.Environment.NORMAL)
                        .findFirst().orElseThrow(() -> new IOException("No overworld is loaded"));
                site = ClubhouseSite.find(world);
                if (site == null) throw new IOException("No space for a clubhouse near spawn");
                yaml.set("world", world.getUID().toString());
                yaml.set("x", site.x());
                yaml.set("y", site.y());
                yaml.set("z", site.z());
                saveSite(file, yaml);
            }
            if (!yaml.getBoolean("built")) {
                site.build();
                yaml.set("built", true);
                saveSite(file, yaml);
                plugin.getLogger().info("Built the clubhouse near spawn in " + site.world().getName()
                        + " at " + site.x() + ", " + site.y() + ", " + site.z());
            }
            if (plugin.getConfig().getBoolean("clubhouse.practice-lanes", true)) {
                setupLane(file, yaml, PracticeTee.DRIVE);
                setupLane(file, yaml, PracticeTee.GAP);
            }
            displays = new ClubhouseDisplays(site.world());
            site.addDisplays(displays);
            for (var lane : lanes.values()) lane.addDisplays(displays);
            displays.showLoaded();
            refreshBoard();
            Bukkit.getScheduler().runTaskTimer(plugin, this::refreshBoard, 1200, 1200);
        } catch (IOException | InvalidConfigurationException | IllegalArgumentException failure) {
            stop();
            site = null;
            plugin.getLogger().log(Level.WARNING, "Could not set up the clubhouse", failure);
        }
    }

    public void stop() {
        for (UUID id : List.copyOf(trials.keySet())) leavePractice(id);
        targetChallenges.clear();
        if (displays == null) return;
        displays.clear();
        displays = null;
    }

    private void setupLane(Path file, YamlConfiguration yaml, PracticeTee tee) {
        String path = "practice-lanes." + tee.id();
        try {
            PracticeLaneSite lane;
            var saved = yaml.getConfigurationSection(path);
            if (saved == null) {
                lane = PracticeLaneSite.find(site, tee);
                if (lane == null) throw new IOException("No room beside the clubhouse");
                yaml.set(path + ".x", lane.x());
                yaml.set(path + ".y", lane.y());
                yaml.set(path + ".z", lane.z());
                saveSite(file, yaml);
            } else {
                if (!saved.isInt("x") || !saved.isInt("y") || !saved.isInt("z"))
                    throw new IOException("Saved practice lane position is incomplete");
                lane = new PracticeLaneSite(tee, site.world(), saved.getInt("x"), saved.getInt("y"), saved.getInt("z"));
                if (!lane.fits()) throw new IOException("Saved practice lane is outside the build area");
            }
            if (!yaml.getBoolean(path + ".built")) {
                lane.build();
                yaml.set(path + ".built", true);
                saveSite(file, yaml);
                plugin.getLogger().info("Built the " + tee.label() + " beside the clubhouse.");
            }
            lanes.put(tee, lane);
        } catch (IOException | RuntimeException failure) {
            plugin.getLogger().log(Level.WARNING, "Could not set up the " + tee.label(), failure);
        }
    }

    private void saveSite(Path file, YamlConfiguration yaml) throws IOException {
        Path pending = Files.createTempFile(file.getParent(), "clubhouse-", ".tmp");
        try {
            yaml.save(pending.toFile());
            try {
                Files.move(pending, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unavailable) {
                Files.move(pending, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(pending);
        }
    }

    public boolean available() { return site != null; }
    public boolean available(PracticeTee tee) { return site != null && (tee.putting() || lanes.containsKey(tee)); }
    public boolean rangeAvailable() { return available(PracticeTee.DRIVE) || available(PracticeTee.GAP); }

    public void openLesson(Player player) {
        if (canVisit(player)) PuttingLessonMenu.intro(player);
    }

    public void startLesson(Player player) {
        if (!canVisit(player)) return;
        PracticeTee tee = PracticeTee.PUTT_4;
        if (!facePuttingBasket(player, tee)) return;
        prepareTrial(player, new Trial(DiscModel.STARTER_PUTTER, tee, new PracticeHistory(null), true, null));
        player.sendMessage(ChatColor.AQUA + "Putting lesson • Aim at the chains.");
        player.sendMessage(ChatColor.GRAY + "Left-click at about 55% power. Then left-click when the timing bar turns green.");
        player.spigot().sendMessage(lessonLink("[Skip Lesson]", "/ndg guide skip"));
        aim(player, new String[0]);
    }

    public void skipLesson(Player player) {
        UUID id = player.getUniqueId();
        Trial trial = trials.get(id);
        if (trial != null && trial.lesson()) leavePractice(id);
        dismissLesson(player);
        player.sendMessage(ChatColor.GRAY + "Putting lesson skipped. Replay it from /ndg guide.");
    }

    private void dismissLesson(Player player) {
        var profiles = NDGManager.getInstance().getPlayerDataManager();
        UUID id = player.getUniqueId();
        var profile = profiles.getOrCreatePlayerData(id);
        if (profile.isPuttingLessonDismissed()) return;
        profile.setPuttingLessonDismissed(true);
        if (!profiles.savePlayerData(id))
            player.sendMessage(ChatColor.YELLOW + "Your lesson preference could not be saved to your profile.");
    }

    private static TextComponent lessonLink(String label, String command) {
        var link = new TextComponent(label);
        link.setColor(net.md_5.bungee.api.ChatColor.AQUA);
        link.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command));
        return link;
    }

    public void visit(Player player) {
        if (!canVisit(player)) return;
        leavePractice(player.getUniqueId());
        if (player.teleport(site.entrance())) {
            refreshBoard();
            player.sendMessage(ChatColor.GOLD + "Parkland Clubhouse · Pro Shop, Daily leaderboard, and disc practice.");
        }
    }

    public void openPractice(Player player) {
        if (!canVisit(player)) return;
        Trial trial = trials.get(player.getUniqueId());
        if (trial != null && trial.history().offer() != null) {
            RangeTrialMenu.open(player, trial.history().offer(), trial.tee());
        } else {
            PracticeMenu.open(player, trial == null ? PracticeTee.PUTT_8 : trial.tee());
        }
    }

    public void openRange(Player player, DiscModel offer) {
        if (!canVisit(player)) return;
        if (!rangeAvailable()) {
            player.sendMessage(ChatColor.YELLOW + "The practice range is unavailable on this server.");
            return;
        }
        Trial trial = trials.get(player.getUniqueId());
        PracticeTee tee = available(PracticeTee.DRIVE) ? PracticeTee.DRIVE : PracticeTee.GAP;
        if (trial != null && !trial.tee().putting() && available(trial.tee())) tee = trial.tee();
        RangeTrialMenu.open(player, offer, tee);
    }

    public void openPuttingLadder(Player player) {
        if (!canVisit(player)) return;
        Trial trial = trials.get(player.getUniqueId());
        PuttingLadderMenu.open(player, trial == null ? null : trial.ladder());
    }

    public void openRangeTargets(Player player) {
        if (!canVisit(player)) return;
        if (!available(PracticeTee.DRIVE) || !available(PracticeTee.GAP)) {
            player.sendMessage(ChatColor.YELLOW + "Range Target Challenge requires both practice lanes.");
            return;
        }
        RangeTargetMenu.open(player, targetChallenges.get(player.getUniqueId()));
    }

    public void playRangeTargets(Player player) {
        if (!canVisit(player) || !available(PracticeTee.DRIVE) || !available(PracticeTee.GAP)) return;
        UUID id = player.getUniqueId();
        if (flying.contains(id)) {
            player.sendMessage(ChatColor.YELLOW + "Wait for your practice disc to land.");
            return;
        }
        RangeTargetChallenge challenge = targetChallenges.get(id);
        boolean starting = challenge == null;
        if (starting) challenge = new RangeTargetChallenge();
        var target = challenge.current();
        if (!moveToTee(player, target.lane(), false)) return;
        if (starting) leavePractice(id);
        player.closeInventory();
        trials.put(id, new Trial(DiscModel.STARTER_DRIVER, target.lane(), new PracticeHistory(null), false, null));
        targetChallenges.put(id, challenge);
        markRangeTarget(player, target);
        player.sendMessage(ChatColor.AQUA + "Range target " + (challenge.attempts().size() + 1) + "/" + RangeTargetChallenge.TARGETS.size() + " • " + target.name()
                + " • " + target.forward() + " blocks ahead"
                + (target.side() == 0 ? "" : ", " + Math.abs(target.side()) + " " + (target.side() > 0 ? "left" : "right")));
        aim(player, new String[0]);
    }

    public void endRangeTargets(Player player) {
        if (!targetChallenges.containsKey(player.getUniqueId())) return;
        leavePractice(player.getUniqueId());
        openRangeTargets(player);
    }

    private Location rangeTarget(RangeTargetChallenge.Target target) {
        return teeLocation(target.lane()).add(target.side(), 0, target.forward());
    }

    private void markRangeTarget(Player player, RangeTargetChallenge.Target target) {
        UUID id = player.getUniqueId();
        clearRangeMarker(id);
        var center = rangeTarget(target);
        var marker = BukkitCompatibility.spawn(center.clone().add(0, .65, 0), TextDisplay.class, display -> {
            display.setText(ChatColor.GOLD + "◆ " + target.name() + " ◆");
            display.setBillboard(Display.Billboard.CENTER);
            display.setSeeThrough(true);
            display.setViewRange(4);
            display.setPersistent(false);
            display.setVisibleByDefault(false);
        });
        targetMarkers.put(id, marker);
        player.showEntity(plugin, marker);
    }

    private void clearRangeMarker(UUID id) {
        TextDisplay marker = targetMarkers.remove(id);
        if (marker != null) marker.remove();
    }

    public void playPuttingLadder(Player player) {
        if (!canVisit(player)) return;
        Trial current = trials.get(player.getUniqueId());
        if (current != null && current.ladder() != null) {
            repeat(player);
            return;
        }
        PracticeTee tee = PuttingLadder.teeFor(0);
        if (!facePuttingBasket(player, tee)) return;
        prepareTrial(player, ladderTrial(new PuttingLadder()));
        player.sendMessage(ChatColor.GOLD + "Putting Ladder started. Two putts from each tee.");
        aim(player, new String[0]);
    }

    public void endPuttingLadder(Player player) {
        Trial trial = trials.get(player.getUniqueId());
        if (trial == null || trial.ladder() == null) return;
        leavePractice(player.getUniqueId());
        player.sendMessage(ChatColor.GRAY + "Putting Ladder ended.");
        openPuttingLadder(player);
    }

    private Trial ladderTrial(PuttingLadder ladder) {
        return new Trial(DiscModel.STARTER_PUTTER, PuttingLadder.teeFor(ladder.played()), new PracticeHistory(null), false, ladder);
    }

    public boolean hasRangeComparison(Player player, DiscModel offer, PracticeTee tee) {
        Trial trial = trials.get(player.getUniqueId());
        return trial != null && trial.tee() == tee && offer.equals(trial.history().offer()) && trial.history().ready();
    }

    public void tryDisc(Player player, DiscModel model) {
        Trial trial = trials.get(player.getUniqueId());
        tryDisc(player, model, trial == null ? PracticeTee.PUTT_8 : trial.tee());
    }

    public void takeTee(Player player, PracticeTee tee) {
        if (!canUse(player, tee)) return;
        Trial trial = trials.get(player.getUniqueId());
        if (trial == null) PracticeMenu.open(player, tee);
        else if (!tee.putting() && trial.history().offer() != null)
            tryRangeDisc(player, trial.history().offer(), trial.disc(), tee);
        else tryDisc(player, trial.disc(), tee);
    }

    public void tryDisc(Player player, DiscModel model, PracticeTee tee) {
        startTrial(player, model, tee, null);
    }

    public void tryRangeDisc(Player player, DiscModel offer, DiscModel model, PracticeTee tee) {
        if (tee.putting()) return;
        UUID id = player.getUniqueId();
        if (flying.contains(id)) {
            player.sendMessage(ChatColor.YELLOW + "Wait for your practice disc to land.");
            return;
        }
        var bag = NDGManager.getInstance().getPlayerDataManager().getOrCreatePlayerData(id).getDiscBag();
        if (!offer.equals(model) && !bag.packed().contains(model)) {
            player.sendMessage(ChatColor.YELLOW + "Pack " + model.displayName() + " before using it as a comparison disc.");
            return;
        }
        startTrial(player, model, tee, offer);
    }

    private void startTrial(Player player, DiscModel model, PracticeTee tee, DiscModel offer) {
        if (!canUse(player, tee)) return;
        UUID id = player.getUniqueId();
        Trial current = trials.get(id);
        boolean sameTee = current != null && current.tee() == tee;
        var history = sameTee && Objects.equals(current.history().offer(), offer)
                ? current.history() : new PracticeHistory(offer);
        if (!moveToTee(player, tee, offer != null && sameTee)) return;
        prepareTrial(player, new Trial(model, tee, history, false, null));
        player.sendMessage(ChatColor.AQUA + "Trying " + model.displayName() + " from " + tee.distance() + " blocks.");
        if (offer == null) {
            player.sendMessage(ChatColor.GRAY + "Use /ndg practice repeat to re-tee or /ndg practice compare to see your last two paths.");
            aim(player, new String[0]);
        } else {
            player.sendMessage(ChatColor.GRAY + "Open /ndg practice to switch discs, compare paths, or return to the offer.");
            aim(player, new String[]{model.id(), history.technique()});
        }
    }

    private void prepareTrial(Player player, Trial trial) {
        UUID id = player.getUniqueId();
        leavePractice(id);
        player.closeInventory();
        trials.put(id, trial);
    }

    public void repeat(Player player) {
        if (!canVisit(player)) return;
        UUID id = player.getUniqueId();
        if (targetChallenges.containsKey(id)) {
            playRangeTargets(player);
            return;
        }
        Trial trial = trials.get(id);
        if (trial == null) {
            player.sendMessage(ChatColor.YELLOW + "Choose a trial disc with /ndg practice first.");
            return;
        }
        if (flying.contains(id)) {
            player.sendMessage(ChatColor.YELLOW + "Wait for your practice disc to land.");
            return;
        }
        boolean atTee = trial.ladder() == null ? moveToTee(player, trial.tee(), true) : facePuttingBasket(player, trial.tee());
        if (!atTee) return;
        player.closeInventory();
        aim(player, new String[]{trial.disc().id(), trial.history().technique()});
    }

    public void compare(Player player) {
        if (!canVisit(player)) return;
        Trial trial = trials.get(player.getUniqueId());
        if (trial == null || !trial.history().ready()) {
            String hint = trial != null && trial.history().offer() != null
                    ? "Throw both the shop disc and a different disc from your bag at the same tee to compare."
                    : "Complete two practice throws from the same tee to compare their paths.";
            player.sendMessage(ChatColor.YELLOW + hint);
            return;
        }
        player.closeInventory();
        var lane = lanes.get(trial.tee());
        trial.history().show(player, plugin, lane == null ? site.basket() : lane.basket());
    }

    private boolean canUse(Player player, PracticeTee tee) {
        if (!canVisit(player)) return false;
        if (available(tee)) return true;
        player.sendMessage(ChatColor.YELLOW + "The " + tee.label() + " is unavailable on this server.");
        return false;
    }

    private Location teeLocation(PracticeTee tee) {
        return tee.putting() ? site.tee(tee.distance()) : lanes.get(tee).tee();
    }

    private boolean moveToTee(Player player, PracticeTee tee, boolean keepAim) {
        Location destination = teeLocation(tee);
        if (keepAim) {
            var aim = player.getLocation();
            destination.setYaw(aim.getYaw());
            destination.setPitch(aim.getPitch());
        }
        return teleportToTee(player, destination);
    }

    private boolean facePuttingBasket(Player player, PracticeTee tee) {
        Location lie = teeLocation(tee);
        var eye = lie.toVector().add(new Vector(0, player.getEyeHeight(true), 0));
        lie.setDirection(site.basket().toVector().subtract(eye));
        return teleportToTee(player, lie);
    }

    private boolean teleportToTee(Player player, Location destination) {
        Block feet = destination.getBlock();
        if (!feet.getRelative(BlockFace.DOWN).getType().isSolid() || !feet.isPassable()
                || !feet.getRelative(BlockFace.UP).isPassable() || feet.isLiquid()) {
            player.sendMessage(ChatColor.YELLOW + "This practice tee is obstructed or damaged.");
            return false;
        }
        skipRangeCamera(player.getUniqueId());
        return player.teleport(destination);
    }

    public boolean aim(Player player, String[] args) {
        UUID id = player.getUniqueId();
        Trial trial = trials.get(id);
        if (trial == null) return false;
        if (!atTee(player)) {
            player.sendMessage(ChatColor.YELLOW + "Return to your practice tee with /ndg practice repeat.");
            return true;
        }
        if (flying.contains(id)) {
            player.sendMessage(ChatColor.YELLOW + "Wait for your practice disc to land.");
            return true;
        }
        if (args.length > 0 && !args[0].equalsIgnoreCase(trial.disc().id())) {
            player.sendMessage(ChatColor.YELLOW + "Choose a trial disc with /ndg practice.");
            return true;
        }
        String technique = args.length > 1 ? args[1].toLowerCase(java.util.Locale.ROOT) : "backhand";
        if (!NDGManager.getInstance().getThrowTechniqueRegistry().getBackingMap().containsKey(technique)) {
            player.sendMessage(ChatColor.RED + "Unknown throw technique. Use backhand or forehand.");
            return true;
        }
        trial.history().stop();
        ThrowMechanicImpl.forPractice(id, plugin, trial.disc().createDisc(), technique, trial.tee().putting());
        player.sendMessage(ChatColor.GREEN + "Practice meter started for " + trial.disc().displayName() + ".");
        return true;
    }

    public boolean atTee(Player player) {
        Trial trial = trials.get(player.getUniqueId());
        return trial != null && site != null && player.getWorld().equals(site.world())
                && player.getLocation().distanceSquared(teeLocation(trial.tee())) <= 2.25
                && DiscFlightResolver.findActiveRound(player) == null;
    }

    public void preview(Player player, ThrowMechanicImpl mechanic, FlightPreview preview) {
        Trial trial = trials.get(player.getUniqueId());
        if (trial == null || site == null) return;
        PracticeLaneSite lane = lanes.get(trial.tee());
        DiscFlightEngine.previewPractice(player, mechanic, teeLocation(trial.tee()),
                lane == null ? site.basket() : lane.basket(), lane == null ? site.flightBounds() : lane.flightBounds(), preview);
    }

    public boolean release(Player player, ThrowMechanicImpl mechanic) {
        UUID id = player.getUniqueId();
        if (!atTee(player) || !flying.add(id)) return false;
        Trial trial = trials.get(id);
        PracticeLaneSite lane = lanes.get(trial.tee());
        var basket = lane == null ? site.basket() : lane.basket();
        DiscFollowCamera camera = lane != null && rangeCameraAvailable() && rangeCameraEnabled(id)
                ? new DiscFollowCamera(ignored -> false) : null;
        if (camera != null) rangeCameras.put(id, camera);
        try {
            DiscFlightEngine.launchPractice(player, mechanic, teeLocation(trial.tee()), basket,
                    lane == null ? site.flightBounds() : lane.flightBounds(), camera, () ->
                    player.isOnline() && trials.get(id) == trial && player.getWorld().equals(site.world()), result -> {
                flying.remove(id);
                rangeCameras.remove(id);
                if (result == null) return;
                trial.history().record(trial.disc(), mechanic.getThrowTechnique(), result);
                if (result.goal()) DiscImpactEffects.basket(basket);
                var challenge = targetChallenges.get(id);
                if (challenge != null) {
                    finishRangeTarget(player, challenge, result);
                } else if (trial.ladder() != null) {
                    completeLadderPutt(player, trial, result.goal());
                } else if (trial.lesson()) {
                    trials.put(id, new Trial(trial.disc(), trial.tee(), trial.history(), false, null));
                    dismissLesson(player);
                    player.spigot().sendMessage(lessonLink("[Try Again] ", "/ndg guide retry"),
                            lessonLink("[Find a Round]", "/ndg menu"));
                    if (player.getOpenInventory().getType() == InventoryType.CRAFTING
                            || player.getOpenInventory().getType() == InventoryType.CREATIVE)
                        PuttingLessonMenu.result(player, result, mechanic.releaseQuality());
                } else if (result.goal()) {
                    player.sendMessage(ChatColor.GREEN + "Practice basket! Aim again from the tee.");
                } else {
                    player.sendMessage(ChatColor.GRAY + "Practice disc landed. Aim again from the tee.");
                }
            });
        } catch (RuntimeException failure) {
            flying.remove(id);
            closeRangeCamera(id);
            plugin.getLogger().log(Level.WARNING, "Could not launch practice disc", failure);
            return false;
        }
        player.sendMessage(ChatColor.GREEN + "Practice disc released.");
        return true;
    }

    private void completeLadderPutt(Player player, Trial trial, boolean basket) {
        UUID id = player.getUniqueId();
        PuttingLadder ladder = trial.ladder();
        ladder.record(basket);
        if (!ladder.complete()) {
            Trial next = ladderTrial(ladder);
            trials.put(id, next);
            player.sendMessage(ChatColor.AQUA + "Putting Ladder • " + ladder.baskets() + "/" + ladder.played()
                    + " baskets • Next: " + next.tee().distance() + " blocks");
            player.spigot().sendMessage(lessonLink("[Next Putt]", "/ndg practice repeat"));
            return;
        }

        leavePractice(id);
        var profiles = NDGManager.getInstance().getPlayerDataManager();
        var profile = profiles.getOrCreatePlayerData(id);
        Integer best = profile.getPuttingLadderBest();
        boolean personalBest = best == null || ladder.baskets() > best;
        if (personalBest) {
            profile.setPuttingLadderBest(ladder.baskets());
            if (profiles.savePlayerData(id)) player.sendMessage(ChatColor.GOLD + "New Putting Ladder personal best!");
            else {
                profile.setPuttingLadderBest(best);
                player.sendMessage(ChatColor.YELLOW + "Your Putting Ladder record could not be saved.");
            }
        }
        player.sendMessage(ChatColor.GREEN + "Putting Ladder complete • " + ladder.baskets() + "/" + PuttingLadder.PUTTS + " baskets");
        player.spigot().sendMessage(lessonLink("[Play Again] ", "/ndg practice ladder"), lessonLink("[Find a Round]", "/ndg menu"));
        if (player.getOpenInventory().getType() == InventoryType.CRAFTING
                || player.getOpenInventory().getType() == InventoryType.CREATIVE)
            PuttingLadderMenu.open(player, ladder);
    }

    private void finishRangeTarget(Player player, RangeTargetChallenge challenge, DiscFlightEngine.PracticeResult result) {
        UUID id = player.getUniqueId();
        var target = rangeTarget(challenge.current());
        var landing = result.path().get(result.path().size() - 1);
        var attempt = challenge.record(Math.hypot(landing.getX() - target.getX(), landing.getZ() - target.getZ()), result.hazard());
        clearRangeMarker(id);
        plugin.cancelMeter(id);
        player.sendMessage(ChatColor.AQUA + String.format(java.util.Locale.ROOT, "Range result • %.1f blocks from target • %d points%s",
                attempt.distance(), attempt.points(), attempt.fault() ? " (out of bounds)" : ""));
        if (!challenge.complete()) {
            // Re-arm from the next marked tee before another throw can count.
            trials.remove(id);
            player.spigot().sendMessage(lessonLink("[Next Target]", "/ndg practice repeat"));
            return;
        }
        leavePractice(id);
        var profiles = NDGManager.getInstance().getPlayerDataManager();
        var data = profiles.getOrCreatePlayerData(id);
        Integer best = data.getRangeTargetBest();
        if (best == null || challenge.score() > best) {
            data.setRangeTargetBest(challenge.score());
            if (profiles.savePlayerData(id)) player.sendMessage(ChatColor.GOLD + "New range target personal best!");
            else {
                data.setRangeTargetBest(best);
                player.sendMessage(ChatColor.YELLOW + "Your range record could not be saved.");
            }
        }
        player.sendMessage(ChatColor.GREEN + "Range Target Challenge complete • " + challenge.score() + "/" + RangeTargetChallenge.MAX_SCORE);
        if (player.getOpenInventory().getType() == InventoryType.CRAFTING || player.getOpenInventory().getType() == InventoryType.CREATIVE)
            RangeTargetMenu.open(player, challenge);
    }

    public boolean rangeCameraAvailable() { return plugin.getConfig().getBoolean("spectating.disc-camera", true); }

    public boolean rangeCameraEnabled(UUID id) { return !rangeCameraOptOut.contains(id); }

    public void rangeCameraEnabled(UUID id, boolean enabled) {
        if (enabled) rangeCameraOptOut.remove(id);
        else {
            rangeCameraOptOut.add(id);
            skipRangeCamera(id);
        }
    }

    public void skipRangeCamera(UUID id) {
        DiscFollowCamera camera = rangeCameras.get(id);
        if (camera != null) camera.skip(id);
    }

    private void closeRangeCamera(UUID id) {
        DiscFollowCamera camera = rangeCameras.remove(id);
        if (camera != null) camera.close();
    }

    public boolean leavePractice(UUID id) {
        Trial trial = trials.remove(id);
        RangeTargetChallenge targets = targetChallenges.remove(id);
        if (trial == null && targets == null) return false;
        if (trial != null) trial.history().stop();
        clearRangeMarker(id);
        plugin.cancelMeter(id);
        closeRangeCamera(id);
        if (flying.remove(id)) DiscFlightManager.cleanupPlayer(id);
        return true;
    }

    private boolean canVisit(Player player) {
        if (DiscFlightResolver.findActiveRound(player) != null) {
            player.sendMessage(ChatColor.RED + "Finish or leave your round before visiting the clubhouse.");
            return false;
        }
        if (site != null) return true;
        player.sendMessage(ChatColor.YELLOW + "The clubhouse is unavailable on this server.");
        return false;
    }

    public void refreshBoard() {
        if (displays == null || !displays.hasDailyBoard()) return;
        try {
            var board = NDGManager.getInstance().getDailyCompetition().publishedToday();
            var lines = new StringBuilder();
            if (board == null || board.standings().isEmpty()) {
                lines.append(ChatColor.GRAY).append("No scores yet\n");
            } else {
                for (var row : board.standings().stream().limit(3).toList()) {
                    lines.append(ChatColor.GRAY).append(row.place()).append(". ")
                            .append(ChatColor.WHITE).append(row.entry().name()).append("  ")
                            .append(ChatColor.AQUA).append(row.entry().strokes()).append('\n');
                }
            }
            displays.dailyScores(lines.append(ChatColor.AQUA).append("Right-click for standings").toString());
        } catch (IOException failure) {
            plugin.getLogger().log(Level.WARNING, "Could not refresh the clubhouse Daily board", failure);
        }
    }

    @EventHandler public void loadChunk(ChunkLoadEvent event) {
        if (displays == null || !event.getWorld().equals(site.world())) return;
        int x = event.getChunk().getX(), z = event.getChunk().getZ();
        if (displays.hasPanels(x, z)) Bukkit.getScheduler().runTask(plugin, () -> {
            if (displays != null && displays.show(x, z)) refreshBoard();
        });
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void unloadChunk(ChunkUnloadEvent event) {
        if (displays != null && event.getWorld().equals(site.world()))
            displays.unload(event.getChunk().getX(), event.getChunk().getZ());
    }

    @EventHandler(ignoreCancelled = true)
    public void interact(PlayerInteractEntityEvent event) {
        if (displays == null || event.getHand() != EquipmentSlot.HAND) return;
        var panel = displays.target(event.getRightClicked());
        if (panel == null) return;
        event.setCancelled(true);
        Player player = event.getPlayer();
        switch (panel.station()) {
            case SHOP -> player.performCommand("ndg shop");
            case DAILY -> { refreshBoard(); player.performCommand("ndg daily"); }
            case LIBRARY -> player.performCommand("ndg library");
            case QUEUE -> player.performCommand("ndg menu");
            case PRACTICE -> {
                if (panel.tee() == null) openPractice(player);
                else takeTee(player, panel.tee());
            }
        }
    }

    @EventHandler public void join(PlayerJoinEvent event) {
        if (site == null) return;
        Player player = event.getPlayer();
        var profiles = NDGManager.getInstance().getPlayerDataManager();
        UUID id = player.getUniqueId();
        if (!profiles.isProfileReadOnly(id) && !profiles.getOrCreatePlayerData(id).isPuttingLessonDismissed()) {
            player.sendMessage(ChatColor.AQUA + "New to disc golf? Learn your first putt at the Parkland Clubhouse.");
            player.spigot().sendMessage(lessonLink("[Putting Lesson] ", "/ndg guide lesson"),
                    lessonLink("[Skip]", "/ndg guide skip"));
        } else if (!player.hasPlayedBefore()) {
            player.sendMessage(ChatColor.AQUA + "Visit the disc golf clubhouse with /ndg clubhouse visit.");
        }
    }

    @EventHandler public void quit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        leavePractice(id);
        rangeCameraOptOut.remove(id);
    }

    @EventHandler public void changedWorld(PlayerChangedWorldEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        DiscFollowCamera camera = rangeCameras.remove(id);
        if (camera != null) camera.detachAfterTeleport(id);
        leavePractice(id);
    }

    @EventHandler public void sneak(PlayerToggleSneakEvent event) {
        if (event.isSneaking()) skipRangeCamera(event.getPlayer().getUniqueId());
    }

    @EventHandler(ignoreCancelled = true) public void spectatorTeleport(PlayerTeleportEvent event) {
        if (event.getCause() != PlayerTeleportEvent.TeleportCause.SPECTATE) return;
        UUID id = event.getPlayer().getUniqueId();
        DiscFollowCamera camera = rangeCameras.get(id);
        if (camera != null && !camera.permitsSpectatorTeleport(id, event.getTo())) event.setCancelled(true);
    }
    @EventHandler public void breakBlock(BlockBreakEvent event) {
        if (!event.getPlayer().isOp() && owns(event.getBlock())) event.setCancelled(true);
    }
    @EventHandler public void placeBlock(BlockPlaceEvent event) {
        if (!event.getPlayer().isOp() && owns(event.getBlock())) event.setCancelled(true);
    }
    @EventHandler public void explosion(EntityExplodeEvent event) {
        event.blockList().removeIf(this::owns);
    }
    @EventHandler public void explosion(BlockExplodeEvent event) {
        event.blockList().removeIf(this::owns);
    }

    private boolean owns(Block block) {
        return site != null && (site.owns(block) || lanes.values().stream().anyMatch(lane -> lane.owns(block)));
    }
}
