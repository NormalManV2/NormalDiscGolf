package normalmanv2.normalDiscGolf.impl.clubhouse;

import normalmanv2.normalDiscGolf.NormalDiscGolfPlugin;
import normalmanv2.normalDiscGolf.common.mechanic.ThrowMechanicImpl;
import normalmanv2.normalDiscGolf.impl.NDGManager;
import normalmanv2.normalDiscGolf.impl.disc.DiscFlightEngine;
import normalmanv2.normalDiscGolf.impl.disc.DiscFlightResolver;
import normalmanv2.normalDiscGolf.impl.disc.DiscModel;
import normalmanv2.normalDiscGolf.impl.gui.PracticeMenu;
import normalmanv2.normalDiscGolf.impl.manager.flight.DiscFlightManager;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.HashSet;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

public final class Clubhouse implements Listener {
    private record Trial(DiscModel disc, PracticeTee tee, PracticeHistory history) {}

    private final NormalDiscGolfPlugin plugin;
    private final Map<UUID, Trial> trials = new HashMap<>();
    private final Set<UUID> flying = new HashSet<>();
    private final Map<PracticeTee, PracticeLaneSite> lanes = new EnumMap<>(PracticeTee.class);
    private ClubhouseSite site;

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
            refreshBoard();
            Bukkit.getScheduler().runTaskTimer(plugin, this::refreshBoard, 1200, 1200);
        } catch (IOException | InvalidConfigurationException | IllegalArgumentException failure) {
            site = null;
            plugin.getLogger().log(Level.WARNING, "Could not set up the clubhouse", failure);
        }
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

    public void visit(Player player) {
        if (!canVisit(player)) return;
        leavePractice(player.getUniqueId());
        if (player.teleport(site.entrance())) {
            refreshBoard();
            player.sendMessage(ChatColor.GOLD + "Parkland Clubhouse · Pro Shop, Daily leaderboard, and disc practice.");
        }
    }

    public void openPractice(Player player) {
        Trial trial = trials.get(player.getUniqueId());
        if (canVisit(player)) PracticeMenu.open(player, trial == null ? PracticeTee.PUTT_8 : trial.tee());
    }

    public void tryDisc(Player player, DiscModel model) {
        Trial trial = trials.get(player.getUniqueId());
        tryDisc(player, model, trial == null ? PracticeTee.PUTT_8 : trial.tee());
    }

    public void takeTee(Player player, PracticeTee tee) {
        if (!canUse(player, tee)) return;
        Trial trial = trials.get(player.getUniqueId());
        if (trial == null) PracticeMenu.open(player, tee);
        else tryDisc(player, trial.disc(), tee);
    }

    public void tryDisc(Player player, DiscModel model, PracticeTee tee) {
        if (!canUse(player, tee)) return;
        UUID id = player.getUniqueId();
        Trial current = trials.get(id);
        var history = current != null && current.tee() == tee ? current.history() : new PracticeHistory();
        if (!moveToTee(player, tee, false)) return;
        leavePractice(id);
        player.closeInventory();
        trials.put(id, new Trial(model, tee, history));
        player.sendMessage(ChatColor.AQUA + "Trying " + model.displayName() + " from " + tee.distance() + " blocks.");
        player.sendMessage(ChatColor.GRAY + "Use /ndg practice repeat to re-tee or /ndg practice compare to see your last two paths.");
        aim(player, new String[0]);
    }

    public void repeat(Player player) {
        if (!canVisit(player)) return;
        UUID id = player.getUniqueId();
        Trial trial = trials.get(id);
        if (trial == null) {
            player.sendMessage(ChatColor.YELLOW + "Choose a trial disc with /ndg practice first.");
            return;
        }
        if (flying.contains(id)) {
            player.sendMessage(ChatColor.YELLOW + "Wait for your practice disc to land.");
            return;
        }
        if (!moveToTee(player, trial.tee(), true)) return;
        player.closeInventory();
        aim(player, new String[]{trial.disc().id(), trial.history().technique()});
    }

    public void compare(Player player) {
        if (!canVisit(player)) return;
        Trial trial = trials.get(player.getUniqueId());
        if (trial == null || !trial.history().ready()) {
            player.sendMessage(ChatColor.YELLOW + "Complete two practice throws from the same tee to compare their paths.");
            return;
        }
        player.closeInventory();
        trial.history().show(player, plugin);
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
        Block feet = destination.getBlock();
        if (!feet.getRelative(BlockFace.DOWN).getType().isSolid() || !feet.isPassable()
                || !feet.getRelative(BlockFace.UP).isPassable() || feet.isLiquid()) {
            player.sendMessage(ChatColor.YELLOW + "This practice tee is obstructed or damaged.");
            return false;
        }
        if (keepAim) {
            var aim = player.getLocation();
            destination.setYaw(aim.getYaw());
            destination.setPitch(aim.getPitch());
        }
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

    public void preview(Player player, ThrowMechanicImpl mechanic) {
        Trial trial = trials.get(player.getUniqueId());
        if (trial == null || site == null) return;
        PracticeLaneSite lane = lanes.get(trial.tee());
        DiscFlightEngine.previewPractice(player, mechanic, teeLocation(trial.tee()),
                lane == null ? site.basket() : lane.basket(), lane == null ? site.flightBounds() : lane.flightBounds());
    }

    public boolean release(Player player, ThrowMechanicImpl mechanic) {
        UUID id = player.getUniqueId();
        if (!atTee(player) || !flying.add(id)) return false;
        Trial trial = trials.get(id);
        PracticeLaneSite lane = lanes.get(trial.tee());
        var basket = lane == null ? site.basket() : lane.basket();
        try {
            DiscFlightEngine.launchPractice(player, mechanic, teeLocation(trial.tee()), basket,
                    lane == null ? site.flightBounds() : lane.flightBounds(), () ->
                    player.isOnline() && trials.get(id) == trial && player.getWorld().equals(site.world()), result -> {
                flying.remove(id);
                if (result == null) return;
                trial.history().record(trial.disc().displayName(), mechanic.getThrowTechnique(), result);
                if (!result.goal()) {
                    player.sendMessage(ChatColor.GRAY + "Practice disc landed. Aim again from the tee.");
                    return;
                }
                basket.getWorld().playSound(basket, Sound.BLOCK_CHAIN_HIT, .8f, 1.3f);
                basket.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, basket, 14, .35, .4, .35, .03);
                player.sendMessage(ChatColor.GREEN + "Practice basket! Aim again from the tee.");
            });
        } catch (RuntimeException failure) {
            flying.remove(id);
            plugin.getLogger().log(Level.WARNING, "Could not launch practice disc", failure);
            return false;
        }
        player.sendMessage(ChatColor.GREEN + "Practice disc released.");
        return true;
    }

    public boolean leavePractice(UUID id) {
        Trial trial = trials.remove(id);
        if (trial == null) return false;
        trial.history().stop();
        plugin.cancelMeter(id);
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
        if (site == null || !site.world().isChunkLoaded(site.boardChunkX(), site.boardChunkZ())) return;
        try {
            var board = NDGManager.getInstance().getDailyCompetition().publishedToday();
            String[] lines = {"§bDaily Top 3", "No scores yet", "", ""};
            if (board != null) {
                var standings = board.standings();
                for (int i = 0; i < Math.min(3, standings.size()); i++) {
                    var row = standings.get(i);
                    String name = row.entry().name();
                    lines[i + 1] = row.place() + " " + name.substring(0, Math.min(8, name.length())) + " " + row.entry().strokes();
                }
            }
            site.updateBoard(lines);
        } catch (IOException failure) {
            plugin.getLogger().log(Level.WARNING, "Could not refresh the clubhouse Daily board", failure);
        }
    }

    @EventHandler public void loadChunk(ChunkLoadEvent event) {
        if (site != null && event.getWorld().equals(site.world())
                && event.getChunk().getX() == site.boardChunkX() && event.getChunk().getZ() == site.boardChunkZ())
            Bukkit.getScheduler().runTask(plugin, this::refreshBoard);
    }

    @EventHandler public void interact(PlayerInteractEvent event) {
        if (site == null || event.getHand() != EquipmentSlot.HAND || event.getAction() != Action.RIGHT_CLICK_BLOCK
                || event.getClickedBlock() == null || plugin.released(event)) return;
        var block = event.getClickedBlock();
        for (var lane : lanes.values()) if (lane.isTeeSign(block)) {
            event.setCancelled(true);
            takeTee(event.getPlayer(), lane.lane());
            return;
        }
        int station = site.station(block);
        if (station == 0) return;
        event.setCancelled(true);
        Player player = event.getPlayer();
        switch (station) {
            case -1 -> player.performCommand("ndg shop");
            case -2 -> { refreshBoard(); player.performCommand("ndg daily"); }
            case -3 -> openPractice(player);
            default -> takeTee(player, PracticeTee.parse(Integer.toString(station)));
        }
    }

    @EventHandler public void join(PlayerJoinEvent event) {
        if (site != null && !event.getPlayer().hasPlayedBefore())
            event.getPlayer().sendMessage(ChatColor.AQUA + "Visit the disc golf clubhouse with /ndg clubhouse visit.");
    }

    @EventHandler public void quit(PlayerQuitEvent event) { leavePractice(event.getPlayer().getUniqueId()); }
    @EventHandler public void changedWorld(PlayerChangedWorldEvent event) { leavePractice(event.getPlayer().getUniqueId()); }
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
