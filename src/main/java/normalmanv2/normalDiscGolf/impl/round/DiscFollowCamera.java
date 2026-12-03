package normalmanv2.normalDiscGolf.impl.round;

import normalmanv2.normalDiscGolf.impl.disc.DiscRenderer;
import normalmanv2.normalDiscGolf.impl.util.BukkitCompatibility;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/** A trailing view of a disc with independent restore state for each viewer. */
public final class DiscFollowCamera {
    private record Viewer(Player player, Location origin, GameMode mode, boolean allowFlight, boolean flying) {}

    private final Map<UUID, Viewer> viewers = new HashMap<>();
    private final Predicate<UUID> mayReturnAcrossWorlds;
    private ItemDisplay anchor;
    private Location discPosition;
    private Vector heading;
    private double trailingDistance;
    private boolean clearTitleOnExit;

    public DiscFollowCamera(Predicate<UUID> mayReturnAcrossWorlds) {
        this.mayReturnAcrossWorlds = mayReturnAcrossWorlds;
    }

    public void start(Location position, Vector direction, boolean clearTitleOnExit) {
        discPosition = position;
        heading = direction.clone().setY(0);
        heading = heading.lengthSquared() > .001 ? heading.normalize() : new Vector(0, 0, 1);
        trailingDistance = Double.POSITIVE_INFINITY;
        this.clearTitleOnExit = clearTitleOnExit;
    }

    public boolean viewing(UUID id) { return viewers.containsKey(id); }
    public boolean hasViewers() { return !viewers.isEmpty(); }

    public boolean permitsSpectatorTeleport(UUID id, Location to) {
        return !viewing(id) || (anchor != null && to != null && anchor.getWorld().equals(to.getWorld())
                && to.distanceSquared(anchor.getLocation()) < .25);
    }

    public boolean attach(Player player) {
        UUID id = player.getUniqueId();
        if (player.getWorld() != discPosition.getWorld() || viewing(id))
            return false;
        if (anchor == null) {
            // The client can track this entity even though there is no item to render.
            anchor = BukkitCompatibility.spawn(cameraPosition(), ItemDisplay.class, display -> {
                display.setInvulnerable(true);
                display.setPersistent(false);
                BukkitCompatibility.teleportDuration(display, DiscRenderer.FOLLOW_INTERPOLATION_TICKS);
            });
        }
        viewers.put(id, new Viewer(player, player.getLocation(), player.getGameMode(), player.getAllowFlight(), player.isFlying()));
        if (player.getGameMode() != GameMode.SPECTATOR) player.setGameMode(GameMode.SPECTATOR);
        else player.setSpectatorTarget(null);
        if (player.getGameMode() != GameMode.SPECTATOR || !player.teleport(anchor.getLocation())) {
            skip(id);
            return false;
        }
        player.setSpectatorTarget(anchor);
        return true;
    }

    public void move(Location position) {
        Vector movement = position.toVector().subtract(discPosition.toVector()).setY(0);
        if (movement.lengthSquared() > .008) {
            Vector next = heading.clone().multiply(.7).add(movement.normalize().multiply(.3));
            if (next.lengthSquared() > .001) heading = next.normalize();
        }
        discPosition = position;
        for (Viewer viewer : List.copyOf(viewers.values())) {
            Player player = viewer.player();
            if (!player.isOnline() || player.getGameMode() != GameMode.SPECTATOR
                    || player.getWorld() != position.getWorld() || !anchor.equals(player.getSpectatorTarget()))
                skip(player.getUniqueId());
        }
        if (anchor != null && !anchor.teleport(cameraPosition())) close();
    }

    private Location cameraPosition() {
        Location look = discPosition.clone().add(0, .12, 0);
        Vector trailing = heading.clone().multiply(-3.4).setY(1.55);
        double length = trailing.length();
        Vector direction = trailing.clone().normalize();
        var obstruction = look.getWorld().rayTraceBlocks(look, direction, length, FluidCollisionMode.NEVER, true);
        double clearance = obstruction == null ? length : Math.max(0, obstruction.getHitPosition().distance(look.toVector()) - .22);
        // Move inward as soon as there is an obstruction and ease back out once the line is clear.
        trailingDistance = Math.min(clearance, trailingDistance + .35);
        return look.add(direction.clone().multiply(trailingDistance)).setDirection(direction.multiply(-1));
    }

    public void skip(UUID id) { detach(id, true); }

    public void close() {
        for (UUID id : List.copyOf(viewers.keySet())) skip(id);
    }

    /** End a practice view after another plugin moves the player to a different world. */
    public void detachAfterTeleport(UUID id) { detach(id, false); }

    private void detach(UUID id, boolean returnToOrigin) {
        Viewer viewer = viewers.remove(id);
        if (viewer == null) return;
        Player player = viewer.player();
        boolean restore = !returnToOrigin || player.getWorld().equals(viewer.origin().getWorld())
                || mayReturnAcrossWorlds.test(id);
        if (restore && player.getGameMode() == GameMode.SPECTATOR) {
            player.setSpectatorTarget(null);
            if (viewer.mode() != GameMode.SPECTATOR) player.setGameMode(viewer.mode());
            player.setAllowFlight(viewer.allowFlight());
            player.setFlying(viewer.allowFlight() && viewer.flying());
            if (returnToOrigin) player.teleport(viewer.origin());
            if (clearTitleOnExit) player.resetTitle();
        }
        if (viewers.isEmpty()) {
            anchor.remove();
            anchor = null;
        }
    }
}
