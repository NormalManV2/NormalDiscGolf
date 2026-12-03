package normalmanv2.normalDiscGolf.impl.disc;

import normalmanv2.normalDiscGolf.impl.resourcepack.DiscItems;
import normalmanv2.normalDiscGolf.impl.util.Bounds;
import normalmanv2.normalDiscGolf.impl.util.BukkitCompatibility;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.Locale;

/** The display follows simulation samples. Its orientation never feeds back into physics. */
public final class DiscRenderer {
    public static final int FOLLOW_INTERPOLATION_TICKS = 2;
    private static final double DASH_SPACING = 1.10;
    private static final Particle.DustOptions AIR_DASH = new Particle.DustOptions(Color.fromRGB(FlightPalette.AIR), .58f);
    private static final Particle.DustOptions GROUND_DASH = new Particle.DustOptions(Color.fromRGB(FlightPalette.CONTACT), .65f);

    public enum Trail {
        OFF, CLASSIC, DISC_COLOR;

        public static Trail parse(String value) {
            return switch (value.toLowerCase(Locale.ROOT)) {
                case "off" -> OFF;
                case "classic" -> CLASSIC;
                case "disc-color" -> DISC_COLOR;
                default -> null;
            };
        }
    }

    public record Frame(Location position, float pitch, float bank, float spin, float lift, boolean grounded) {
        public Frame(Location position, float pitch, float bank, float spin, float lift) {
            this(position, pitch, bank, spin, lift, false);
        }

        public Frame interpolate(Frame next, double fraction) {
            Location point = position.clone().add(next.position.toVector().subtract(position.toVector()).multiply(fraction));
            point.setYaw(blend(position.getYaw(),
                    position.getYaw() + (float) Math.IEEEremainder(next.position.getYaw() - position.getYaw(), 360), fraction));
            return new Frame(point, blend(pitch, next.pitch, fraction), blend(bank, next.bank, fraction),
                    blend(spin, next.spin, fraction), blend(lift, next.lift, fraction),
                    fraction < .5 ? grounded : next.grounded);
        }

        private static float blend(float from, float to, double fraction) {
            return (float) (from + (to - from) * fraction);
        }
    }

    private final ItemDisplay display;
    private final boolean modeled;
    private final Trail trail;
    private final Particle.DustOptions dust;
    private Frame frame;
    private Location trailStart;
    private double distanceToDash = DASH_SPACING;
    private int ticks;

    public DiscRenderer(ItemDisplay display, DiscModel model, boolean night, ConfigurationSection config) {
        this.display = display;
        modeled = DiscItems.hasVisualModel(display.getItemStack()) && DiscItems.hasGeometry(model);
        Trail configured = Trail.parse(config.getString("flight.trail", "disc-color"));
        trail = configured == null ? Trail.DISC_COLOR : configured;
        dust = new Particle.DustOptions(Color.fromRGB(model.appearance().plate()), .49f);
        display.setBillboard(modeled ? Display.Billboard.FIXED : Display.Billboard.CENTER);
        if (modeled) {
            display.setCustomNameVisible(false);
            display.setInterpolationDuration(FOLLOW_INTERPOLATION_TICKS);
        }
        BukkitCompatibility.teleportDuration(display, FOLLOW_INTERPOLATION_TICKS);
        if (night) {
            boolean shader = DiscItems.hasShaderFlightModel(display.getItemStack());
            int light = shader ? 5 : 15;
            display.setBrightness(new Display.Brightness(light, light));
            if (!shader) {
                display.setGlowColorOverride(Color.AQUA);
                display.setGlowing(true);
            }
        }
        frame = new Frame(display.getLocation(), 0, 0, 0, 0);
    }

    public void begin(float yaw, int releaseBank, ShotSetup.Stance stance, int spinDirection) {
        Location position = frame.position().clone();
        position.setYaw(yaw);
        position.setPitch(0);
        float bank = stance.isOverhand() ? overhandBank(stance, spinDirection, 0) : releaseBank * 24;
        Frame initial = new Frame(position, 0, bank, 0, 0);
        pose(initial);
        if (modeled) display.teleport(position);
        frame = initial;
    }

    public Frame frame() { return frame; }

    public Frame advance(DiscTrajectory.Step step, int releaseBank, int spinDirection, ShotSetup.Stance stance) {
        Location position = step.location().clone();
        var movement = position.toVector().subtract(frame.position().toVector());
        if (movement.getX() * movement.getX() + movement.getZ() * movement.getZ() > .0001)
            position.setDirection(movement);
        else position.setYaw(frame.position().getYaw());
        boolean airborne = step.motion() == GroundPhysics.Motion.AIR;
        double turn = ticks == 0 ? 0 : Math.IEEEremainder(position.getYaw() - frame.position().getYaw(), 360);
        boolean rolling = step.motion() == GroundPhysics.Motion.ROLL;
        float bank = 0;
        if (rolling) bank = frame.bank() < 0 ? -80 : 80;
        else if (airborne) bank = stance.isOverhand() ? overhandBank(stance, spinDirection, ticks)
                : (float) Bounds.clamp(releaseBank * 24 * Math.max(0, 1 - ticks / 36.0) + turn * 4, -36, 36);
        float pitch = (float) (airborne ? Bounds.clamp(position.getPitch() * .35, -13, 13) : 0);
        float speed = rolling ? (float) Bounds.clamp(movement.length() / .4, .15, 1.3) : airborne ? .68f : .2f;
        float spin = frame.spin() + spinDirection * speed;
        position.setPitch(0);
        ticks++;
        Frame next = new Frame(position, pitch, bank, spin, rolling ? .34f : 0, !airborne);
        show(next);
        frame = next;
        return next;
    }

    public boolean show(Frame next) {
        pose(next);
        if (!display.teleport(next.position())) return false;
        if (trail == Trail.CLASSIC) {
            Location position = next.position();
            position.getWorld().spawnParticle(Particle.END_ROD, position, 1, 0, 0, 0, 0);
        } else if (trail == Trail.DISC_COLOR) {
            // Emit the last completed segment behind the client-interpolated disc.
            if (trailStart != null) dash(trailStart, frame.position(), frame.grounded());
            trailStart = frame.position();
        }
        frame = next;
        return true;
    }

    private void dash(Location from, Location to, boolean grounded) {
        var segment = to.toVector().subtract(from.toVector());
        double length = segment.length();
        if (length < .025) return;
        var direction = segment.multiply(1 / length);
        var world = from.getWorld();
        for (int emitted = 0; distanceToDash <= length && emitted < 3; emitted++) {
            var tip = from.clone().add(direction.clone().multiply(distanceToDash)).add(0, grounded ? .14 : 0, 0);
            world.spawnParticle(BukkitCompatibility.DUST, tip, 1, 0, 0, 0, 0, grounded ? GROUND_DASH : AIR_DASH);
            if (!grounded) {
                var tail = tip.clone().subtract(direction.clone().multiply(.26));
                world.spawnParticle(BukkitCompatibility.DUST, tail, 1, 0, 0, 0, 0, dust);
            }
            distanceToDash += DASH_SPACING;
        }
        distanceToDash -= length;
        if (distanceToDash <= 0) distanceToDash = DASH_SPACING;
    }

    private void pose(Frame next) {
        if (!modeled) return;
        var tilt = new Quaternionf().rotateX((float) Math.toRadians(next.pitch()))
                .rotateZ((float) Math.toRadians(next.bank()));
        display.setInterpolationDelay(0);
        display.setTransformation(new Transformation(new Vector3f(0, next.lift(), 0), tilt, new Vector3f(.87f),
                new Quaternionf().rotationY(next.spin())));
    }

    private static float overhandBank(ShotSetup.Stance stance, int spinDirection, int tick) {
        int side = stance == ShotSetup.Stance.THUMBER ? -spinDirection : spinDirection;
        return (float) (side * (76 - Math.min(1, tick / 34.0) * 132));
    }
}
