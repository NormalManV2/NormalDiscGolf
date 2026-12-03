package normalmanv2.normalDiscGolf.impl.round;

import normalmanv2.normalDiscGolf.impl.util.Bounds;
import normalmanv2.normalDiscGolf.NormalDiscGolfPlugin;
import normalmanv2.normalDiscGolf.impl.admin.DiagnosticReports.RoundEvent;
import normalmanv2.normalDiscGolf.impl.admin.DiagnosticReports.Stage;
import normalmanv2.normalDiscGolf.api.round.GameRound;
import normalmanv2.normalDiscGolf.api.team.Team;
import normalmanv2.normalDiscGolf.impl.NDGManager;
import normalmanv2.normalDiscGolf.impl.course.CourseImpl;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import java.util.*;

/** Short, skippable flyover. The player's location is the camera; every exit restores state. */
public final class RoundPresentation {
    private static final Map<UUID, Preview> PREVIEWS = new HashMap<>();
    private record Preview(RoundImpl round, Player player, Location destination, GameMode mode, boolean allowFlight,
                           boolean flying, String guidance, BukkitTask task) {}
    private RoundPresentation() {}
    public static boolean isPreviewing(Player player) { return PREVIEWS.containsKey(player.getUniqueId()); }
    public static boolean isPreviewing(GameRound round) { return PREVIEWS.values().stream().anyMatch(p -> p.round() == round); }
    static String previewGuidance(Player player) {
        Preview preview = PREVIEWS.get(player.getUniqueId());
        return preview == null ? null : preview.guidance();
    }
    public static boolean placePlayersAtCurrentTee(Plugin plugin, RoundImpl round, boolean preview) {
        syncTurnModes(round, round.play().thrower(round.play().currentTeam()));
        for (Team team : round.getTeams()) for (UUID id : team.getTeamMembers()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && !teleportToCurrentTee(plugin, player, round, preview)) {
                reportBlockedTee(round, player);
                return false;
            }
        }
        return true;
    }

    private static boolean teleportToCurrentTee(Plugin plugin, Player player, RoundImpl round, boolean preview) {
        cancel(player);
        if (round.isOver() || !round.containsPlayer(player.getUniqueId())) return false;
        World world = round.world();
        if (world == null) return false;
        Location destination = teePosition(round, player, world);
        if (preview && !round.getCourse().isCustom() && plugin.getConfig().getBoolean("preview.enabled", true)
                && playHolePreview(plugin, player, round, destination)) return true;
        return moveToCourse(player, destination);
    }
    public static Location getGroundedCurrentTee(GameRound round, World world) {
        return ((CourseImpl)round.getCourse()).tee(world, round.getCurrentHole());
    }
    public static void teleportTeamToLie(Player thrower, GameRound round, Location lie) {
        Team team = round.getTeams().stream().filter(t -> t.contains(thrower.getUniqueId())).findFirst().orElse(null);
        if (team == null) return;
        teleportTeamToLie(team, round, lie);
    }
    public static void teleportTeamToLie(Team team, GameRound round, Location lie) {
        for (UUID id : team.getTeamMembers()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                Location destination = watchingPosition((RoundImpl)round, player, lie);
                destination.setYaw(player.getLocation().getYaw());
                destination.setPitch(player.getLocation().getPitch());
                player.teleport(destination);
            }
        }
    }
    private static boolean playHolePreview(Plugin plugin, Player player, RoundImpl round, Location destination) {
        CourseImpl course = round.getCourse();
        int hole = round.getCurrentHole();
        HoleFlyover flyover = round.play().flyover(destination.getWorld(), hole);
        int ticks = Bounds.clamp(plugin.getConfig().getInt("preview.seconds", 6), 2, 10) * 20;
        GameMode mode = player.getGameMode();
        boolean allowFlight = player.getAllowFlight(), flying = player.isFlying();
        if (!moveToCourse(player, flyover.frame(0))) return false;
        player.setGameMode(GameMode.SPECTATOR);
        player.sendTitle("§aHole " + (hole + 1) + " • " + course.grid().holeName(hole),
                "§f" + flyover.subtitle(), 5, Math.min(60, ticks - 15), 10);
        BukkitTask task = new BukkitRunnable() {
            private int elapsed = 1;
            public void run() {
                if (!player.isOnline() || round.isOver() || !round.containsPlayer(player.getUniqueId()) || round.getCurrentHole() != hole) {
                    RoundPresentation.cancel(player);
                    return;
                }
                if (elapsed >= ticks) {
                    skip(player);
                    return;
                }
                double progress = elapsed / (double)(ticks - 1);
                Location camera = flyover.frame(progress);
                if (!moveToCourse(player, camera)) {
                    skip(player);
                    return;
                }
                if (elapsed++ % 8 == 0) flyover.markRoute(player, camera, progress);
            }
        }.runTaskTimer(plugin, 1L, 1L);
        PREVIEWS.put(player.getUniqueId(), new Preview(round, player, destination, mode, allowFlight, flying,
                flyover.guidance(), task));
        return true;
    }

    private static boolean moveToCourse(Player player, Location destination) {
        return player.teleport(destination) && player.getWorld() == destination.getWorld();
    }

    static boolean returnToRound(Player player, RoundImpl round) {
        var play = round.play();
        UUID id = player.getUniqueId();
        Team current = play.currentTeam();
        boolean active = id.equals(play.thrower(current)) && !play.turnBlocked();
        Location lie = play.lie(current == null ? play.team(id) : current);
        if (lie == null) return false;
        Location destination = active ? aimAtBasket(round, lie) : watchingPosition(round, player, lie);
        if (!moveToCourse(player, destination)) return false;
        RoundFormat format = RoundFormat.of(round);
        boolean spectator = format != null && format.usesDoublesTeams() && !active;
        player.setGameMode(spectator ? GameMode.SPECTATOR : GameMode.ADVENTURE);
        if (!spectator) player.setAllowFlight(false);
        player.setInvulnerable(true);
        player.setCollidable(false);
        player.setFoodLevel(20);
        player.setFireTicks(0);
        player.closeInventory();
        normalmanv2.normalDiscGolf.impl.listener.RoundPlayerListener.equipRoundKit(player, round);
        return true;
    }

    private static Location aimAtBasket(RoundImpl round, Location lie) {
        var tee = round.getCourse().tee(lie.getWorld(), round.getCurrentHole());
        if (lie.distanceSquared(tee) < .01) return tee;
        return lie.clone().setDirection(round.getCourse().basket(lie.getWorld(), round.getCurrentHole())
                .toVector().subtract(lie.toVector()));
    }

    public static void skip(Player player) {
        Preview preview = PREVIEWS.get(player.getUniqueId());
        if (preview == null) return;
        cancel(player);
        if (!moveToCourse(player, preview.destination())) {
            reportBlockedTee(preview.round(), player);
            NDGManager.getInstance().getRoundHandler().cancelRound(preview.round());
        } else {
            RoundImpl round = preview.round();
            syncTurnModes(round, round.play().thrower(round.play().currentTeam()));
        }
    }

    private static void reportBlockedTee(RoundImpl round, Player player) {
        recordFailedHandoff(round, Stage.PREVIEW);
        round.play().message(ChatColor.RED + "Could not move " + player.getName() + " to the tee. You can queue again.");
    }

    private static void recordFailedHandoff(RoundImpl round, Stage stage) {
        NormalDiscGolfPlugin.getPlugin(NormalDiscGolfPlugin.class).diagnosticReports()
                .noteRoundEvent(round, RoundEvent.HANDOFF_FAILED, stage);
    }
    public static void cancel(Player player) {
        Preview preview = PREVIEWS.remove(player.getUniqueId());
        if (preview == null) return;
        preview.task().cancel();
        player.resetTitle();
        if (player.getGameMode() == GameMode.SPECTATOR) player.setSpectatorTarget(null);
        player.setGameMode(preview.mode());
        player.setAllowFlight(preview.allowFlight());
        player.setFlying(preview.allowFlight() && preview.flying());
    }
    public static Location teePosition(GameRound round, Player player, World world) {
        var impl = (RoundImpl)round;
        Location tee = impl.getCourse().tee(world, round.getCurrentHole());
        UUID active = impl.play().thrower(impl.play().currentTeam());
        if (player.getUniqueId().equals(active)) return tee;
        Location position = watchingPosition(impl, player, tee);
        if (!impl.getCourse().isCustom() && impl.getCourse().grid().woodlandHole(round.getCurrentHole()) != null) {
            position.setYaw(tee.getYaw());
            position.setPitch(tee.getPitch());
        }
        return position;
    }

    private static Location watchingPosition(RoundImpl round, Player player, Location lie) {
        List<UUID> ids = round.getTeams().stream().flatMap(t -> t.getTeamMembers().stream()).toList();
        int index = Math.max(0, ids.indexOf(player.getUniqueId()));
        var direction = round.getCourse().basket(lie.getWorld(),round.getCurrentHole()).toVector().subtract(lie.toVector()).setY(0);
        if (direction.lengthSquared() < .001) direction.setZ(1);
        direction.normalize();
        var side = new org.bukkit.util.Vector(-direction.getZ(),0,direction.getX());
        Location position = lie.clone().subtract(direction.multiply(3.5 + (index/3)*3)).add(side.multiply((index%3-1)*2.5));
        if (round.getCourse().isCustom()) {
            position = round.getCourse().safeLie(position, lie);
            return position.setDirection(round.getCourse().basket(lie.getWorld(), round.getCurrentHole()).toVector().subtract(position.toVector()));
        }
        int x = position.getBlockX(), z = position.getBlockZ();
        position.setY(round.getCourse().grid().surfaceHeight(x,z)+1);
        var grid = round.getCourse().grid();
        if (grid.surfaceType(x, z).isHazard()) return lie.clone();
        if (!position.getBlock().isPassable() || !position.clone().add(0,1,0).getBlock().isPassable()) {
            position = lie.clone().add(0,0,-4);
            if (grid.surfaceType(position.getBlockX(), position.getBlockZ()).isHazard()) return lie.clone();
            position.setY(round.getCourse().grid().surfaceHeight(position.getBlockX(),position.getBlockZ())+1);
        }
        position.setDirection(round.getCourse().basket(lie.getWorld(),round.getCurrentHole()).toVector().subtract(position.toVector()));
        return position;
    }

    /** Clear the throwing lane and return the next thrower to the server-owned lie. */
    public static void prepareTurn(RoundImpl round) {
        Team teamOnTurn = round.play().currentTeam();
        UUID active = round.play().thrower(teamOnTurn);
        syncTurnModes(round, active);
        if (active == null || isPreviewing(round)) return;
        Location lie = round.play().lie(teamOnTurn);
        if (lie == null) return;
        for (Team team : round.getTeams()) for (UUID id : team.getTeamMembers()) {
            Player player = Bukkit.getPlayer(id);
            if (player == null) continue;
            if (!id.equals(active) && player.getWorld()==lie.getWorld() && player.getLocation().distanceSquared(lie)<9)
                player.teleport(watchingPosition(round,player,lie));
        }
        Player thrower = Bukkit.getPlayer(active);
        if (thrower != null && !moveToCourse(thrower, aimAtBasket(round, lie))) {
            recordFailedHandoff(round, Stage.TURN);
            thrower.sendMessage(ChatColor.RED + "Could not move you to your lie. Use /ndg lie to retry.");
        }
    }

    static void syncTurnModes(RoundImpl round, UUID active) {
        RoundFormat format = RoundFormat.of(round);
        if (round.isOver() || format == null || !format.usesDoublesTeams()) return;
        for (Team team : round.getTeams()) for (UUID id : team.getTeamMembers()) {
            Player player = Bukkit.getPlayer(id);
            if (player == null || isPreviewing(player) || round.play().spectating().viewing(id)) continue;
            GameMode desired = id.equals(active) ? GameMode.ADVENTURE : GameMode.SPECTATOR;
            if (player.getGameMode() == desired) continue;
            if (player.getGameMode() == GameMode.SPECTATOR) player.setSpectatorTarget(null);
            player.setGameMode(desired);
        }
    }

    public static void cancelRound(GameRound round) {
        for (Preview preview : new ArrayList<>(PREVIEWS.values()))
            if (preview.round() == round) cancel(preview.player());
    }
    public static void cancelAll() { for (Preview preview : new ArrayList<>(PREVIEWS.values())) cancel(preview.player()); }
}
