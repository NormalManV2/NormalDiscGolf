package normalmanv2.normalDiscGolf.impl.disc;

import normalmanv2.normalDiscGolf.impl.resourcepack.MenuSkin;
import normalmanv2.normalDiscGolf.impl.resourcepack.RoundHudSkin;
import normalmanv2.normalDiscGolf.impl.util.BukkitCompatibility;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import static normalmanv2.normalDiscGolf.impl.util.BukkitCompatibility.previewDust;

/** The private line and landing tag for one aiming session. */
public final class FlightPreview {
    private static final int MAX_DASHES = 36;
    private static final Particle.DustOptions AIR = new Particle.DustOptions(Color.fromRGB(FlightPalette.AIR), .9f);
    private static final Particle.DustOptions PUTT_AIR = new Particle.DustOptions(AIR.getColor(), .6f);
    private static final Particle.DustOptions CONTACT = new Particle.DustOptions(Color.fromRGB(FlightPalette.CONTACT), .8f);
    private static final Color PANEL = Color.fromARGB(224, 18, 37, 41);

    private enum Outcome {
        LIE("§bPredicted lie", RoundHudSkin.LANDING, FlightPalette.LIE),
        BASKET("§aBasket line", RoundHudSkin.DISTANCE, FlightPalette.BASKET),
        HAZARD("§cHazard", RoundHudSkin.HAZARD, FlightPalette.HAZARD);

        private final String title;
        private final RoundHudSkin badge;
        private final Particle.DustOptions dust;

        Outcome(String title, RoundHudSkin badge, int color) {
            this.title = title;
            this.badge = badge;
            dust = new Particle.DustOptions(Color.fromRGB(color), 1.1f);
        }
    }

    private final Plugin plugin;
    private TextDisplay tag;
    private String tagText;
    private long tagDistance;

    public FlightPreview(Plugin plugin) {
        this.plugin = plugin;
    }

    public void draw(Player player, DiscTrajectory trajectory, boolean putting) {
        Location origin = trajectory.location();
        Location previous = origin;
        int tickLimit = putting ? 30 : 64;
        double range = putting ? 18 : 72;
        Particle.DustOptions flightDust = putting ? PUTT_AIR : AIR;
        double toDash = putting ? 1.1 : 2.75;
        int dashes = 0;
        for (int tick = 0; tick < tickLimit; tick++) {
            DiscTrajectory.Step step = trajectory.advance();
            Location point = step.location();
            if (step.reachedLimit() || point.distanceSquared(origin) > range * range) break;
            double length = point.distance(previous);
            boolean contact = step.motion() != GroundPhysics.Motion.AIR;
            while (dashes < MAX_DASHES && toDash <= length) {
                double fraction = toDash / length;
                Location dash = previous.clone().add((point.getX() - previous.getX()) * fraction,
                        (point.getY() - previous.getY()) * fraction + (contact ? .10 : 0),
                        (point.getZ() - previous.getZ()) * fraction);
                previewDust(player, dash, contact ? CONTACT : flightDust);
                dashes++;
                toDash += dashes < 10 ? 1.1 : 2.25;
            }
            toDash -= length;
            if (step.impact() != GroundPhysics.Impact.NONE) previewDust(player, point.clone().add(0, .10, 0), CONTACT);
            if (step.finished()) {
                if (!step.expiredInAir()) {
                    mark(player, origin, point, step.goal() ? Outcome.BASKET : step.hazard() ? Outcome.HAZARD : Outcome.LIE);
                    return;
                }
                break;
            }
            previous = point;
        }
        clear();
    }

    private void mark(Player player, Location origin, Location point, Outcome outcome) {
        Location reticle = point.clone().add(0, .13, 0);
        previewDust(player, reticle, outcome.dust);
        for (int x = -1; x <= 1; x += 2) for (int z = -1; z <= 1; z += 2) {
            previewDust(player, reticle.clone().add(.66 * x, 0, .38 * z), outcome.dust);
            previewDust(player, reticle.clone().add(.38 * x, 0, .66 * z), outcome.dust);
        }

        long distance = Math.round(Math.hypot(point.getX() - origin.getX(), point.getZ() - origin.getZ()));
        Location position = reticle.add(0, .58 + .010 * distance, 0);
        String text = outcome.badge.label(outcome.title, MenuSkin.available(player)) + "  §f" + distance + " blocks";
        if (tag == null || !tag.isValid() || !tag.getWorld().equals(point.getWorld())) {
            clear();
            tag = BukkitCompatibility.spawn(position, TextDisplay.class, display -> {
                display.setBillboard(Display.Billboard.CENTER);
                display.setShadowed(true);
                display.setSeeThrough(true);
                display.setDefaultBackground(false);
                display.setBackgroundColor(PANEL);
                display.setBrightness(new Display.Brightness(15, 15));
                display.setViewRange(1.5f);
                display.setPersistent(false);
                display.setVisibleByDefault(false);
                display.setText(text);
                display.setTransformation(scale(distance));
                BukkitCompatibility.teleportDuration(display, 2);
            });
            tagText = text;
            tagDistance = distance;
            player.showEntity(plugin, tag);
            return;
        }
        if (!position.equals(tag.getLocation()) && !tag.teleport(position)) {
            clear();
            return;
        }
        if (!text.equals(tagText)) {
            tag.setText(text);
            tagText = text;
        }
        if (distance != tagDistance) {
            tag.setTransformation(scale(distance));
            tagDistance = distance;
        }
    }

    private static Transformation scale(long distance) {
        return new Transformation(new Vector3f(), new Quaternionf(),
                new Vector3f(.85f + .072f * distance), new Quaternionf());
    }

    public void clear() {
        if (tag == null) return;
        tag.remove();
        tag = null;
    }
}
