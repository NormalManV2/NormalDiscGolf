package normalmanv2.normalDiscGolf.impl.round;

import normalmanv2.normalDiscGolf.impl.util.BukkitCompatibility;
import normalmanv2.normalDiscGolf.impl.util.Bounds;
import normalmanv2.normalDiscGolf.impl.course.CourseImpl;
import normalmanv2.normalDiscGolf.impl.course.grid.CourseGrid;
import normalmanv2.normalDiscGolf.impl.course.grid.CourseTerrain;
import normalmanv2.normalDiscGolf.impl.course.grid.MandatoryGate;
import normalmanv2.normalDiscGolf.impl.course.tile.TileTypes;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

final class HoleFlyover {
    private static final Particle.DustOptions FAIRWAY = new Particle.DustOptions(Color.fromRGB(255, 205, 95), 1.3f);
    private static final Particle.DustOptions WATER = new Particle.DustOptions(Color.fromRGB(74, 211, 255), 1.4f);
    private static final Particle.DustOptions LAVA = new Particle.DustOptions(Color.fromRGB(255, 108, 50), 1.4f);
    private static final Particle.DustOptions VOID = new Particle.DustOptions(Color.fromRGB(197, 125, 255), 1.4f);
    private static final Particle.DustOptions BASKET = new Particle.DustOptions(Color.fromRGB(236, 255, 191), 1.55f);
    private static final Particle.DustOptions GATE = new Particle.DustOptions(Color.fromRGB(255, 161, 34), 1.55f);
    private static final Particle.DustOptions DROP = new Particle.DustOptions(Color.fromRGB(44, 255, 229), 1.55f);

    private record RoutePoint(double x, double z, double sidewaysX, double sidewaysZ, double routeHeight) {}
    private record Hazard(Location marker, Particle.DustOptions color, String caption) {}

    private final HolePreviewPath path;
    private final boolean showcase;
    private final List<Location> fairway;
    private final Hazard hazard;
    private final Location landmarkFocus;
    private final Location basket;
    private final MandatoryGate gate;
    private final Location dropZone;
    private final String subtitle;

    HoleFlyover(CourseImpl course, World world, int hole) {
        CourseGrid grid = course.grid();
        Location tee = course.tee(world, hole);
        basket = course.basket(world, hole);
        var route = grid.centerline(hole);
        gate = grid.mandatoryGate(hole);
        dropZone = gate == null ? null : gate.dropLie(world);
        String hint = grid.holeHint(hole);
        showcase = hint != null;
        subtitle = gate != null ? "Gold gate required • Miss goes to aqua drop zone"
                : showcase ? hint : grid.terrain().label() + " • Par " + course.holePars().get(hole);
        var waypoints = new ArrayList<Location>();
        waypoints.add(tee);
        for (int i = 1; i < route.size() - 1; i++) {
            var point = route.get(i);
            double height = grid.surfaceType(point.x(), point.z()).isHazard()
                    ? tee.getY() + (basket.getY() - tee.getY()) * i / (route.size() - 1)
                    : grid.surfaceHeight(point.x(), point.z()) + 1;
            waypoints.add(new Location(world, point.x() + .5, height, point.z() + .5));
        }
        waypoints.add(basket);
        path = new HolePreviewPath(waypoints);
        var samples = samples(waypoints);
        var line = new ArrayList<Location>();
        for (RoutePoint point : samples) {
            int x = floor(point.x()), z = floor(point.z());
            var type = grid.surfaceType(x, z);
            if (!type.isHazard()) {
                line.add(new Location(world, point.x(), grid.surfaceHeight(x, z) + 1.6, point.z()));
            } else if (showcase && carriesHere(grid.terrain(), type)) {
                double height = type == TileTypes.OUT_OF_BOUNDS ? point.routeHeight()
                        : Math.max(point.routeHeight(), grid.surfaceHeight(x, z));
                line.add(new Location(world, point.x(), height + 1.6, point.z()));
            }
        }
        fairway = List.copyOf(line);
        hazard = nearestHazard(grid, world, hole, samples);
        var landmark = grid.showcaseFocus(hole);
        landmarkFocus = gate != null ? new Location(world, gate.center().x() + .5, gate.top(), gate.center().z() + .5)
                : landmark == null ? null : new Location(world, landmark.x() + .5, landmark.y(), landmark.z() + .5);
    }

    private static boolean carriesHere(CourseTerrain terrain, TileTypes type) {
        return switch (terrain) {
            case ISLAND -> type == TileTypes.WATER;
            case NETHER -> type == TileTypes.LAVA;
            case SKY -> type == TileTypes.OUT_OF_BOUNDS;
            default -> false;
        };
    }

    String subtitle() { return subtitle; }

    String guidance() {
        if (gate != null) return "§6Gold gate required §b• Aqua drop zone §7• Sneak to skip";
        return hazard == null ? "§6Gold marks the fairway §7• Sneak to skip" : hazard.caption() + " §7• Sneak to skip";
    }

    Location frame(double progress) {
        return path.previewFrame(progress, showcase, hazard == null ? null : hazard.marker(), landmarkFocus);
    }

    void markRoute(Player player, Location camera, double progress) {
        for (Location marker : fairway) if (marker.distanceSquared(camera) <= 32 * 32) dot(player, marker, FAIRWAY);
        if (gate != null && dropZone.distanceSquared(camera) <= 40 * 40) markMandatory(player);
        if (hazard != null && hazard.marker().distanceSquared(camera) <= 38 * 38 && progress < .9) {
            Location marker = hazard.marker();
            ring(player, marker, 2.1, hazard.color());
            dot(player, marker.clone().add(0, 1.5, 0), hazard.color());
        }
        if (progress >= .58 && basket.distanceSquared(camera) <= 32 * 32) {
            ring(player, basket.clone().add(0, 2.4, 0), 1.35, BASKET);
            for (int i = 1; i <= 4; i++) dot(player, basket.clone().add(0, 2.65 + i * .55, 0), BASKET);
        }
    }

    private void markMandatory(Player player) {
        var center = gate.center();
        for (int i = -gate.postOffset(); i <= gate.postOffset(); i++) {
            double x = center.x() + .5 - gate.forwardZ() * i;
            double z = center.z() + .5 + gate.forwardX() * i;
            dot(player, new Location(dropZone.getWorld(), x, gate.top() + .55, z), GATE);
        }
        ring(player, dropZone.clone().add(0, .4, 0), 1.7, DROP);
        for (int height = 1; height <= 4; height++) dot(player, dropZone.clone().add(0, height, 0), DROP);
    }

    private static List<RoutePoint> samples(List<Location> waypoints) {
        List<RoutePoint> result = new ArrayList<>();
        for (int i = 1; i < waypoints.size(); i++) {
            var start = waypoints.get(i - 1);
            var end = waypoints.get(i);
            double dx = end.getX() - start.getX(), dz = end.getZ() - start.getZ();
            double length = Math.hypot(dx, dz);
            int steps = (int)Math.ceil(length / 3);
            for (int step = 0; step < steps; step++) {
                double t = step / (double)steps;
                result.add(new RoutePoint(start.getX() + dx * t, start.getZ() + dz * t, -dz / length, dx / length,
                        start.getY() + (end.getY() - start.getY()) * t));
            }
        }
        return result;
    }

    /** Inspect the actual generated surface, giving a crossing priority over a feature beside the route. */
    private static Hazard nearestHazard(CourseGrid grid, World world, int hole, List<RoutePoint> samples) {
        int reach = grid.terrain() == CourseTerrain.ISLAND || grid.terrain() == CourseTerrain.SKY ? 36 : 24;
        for (int offset = 0; offset <= reach; offset += 2) {
            for (RoutePoint point : samples) {
                int leftX = floor(point.x() + point.sidewaysX() * offset);
                int leftZ = floor(point.z() + point.sidewaysZ() * offset);
                Hazard left = hazardAt(grid, world, hole, leftX, leftZ, point.routeHeight(), offset == 0);
                if (left != null) return left;
                if (offset == 0) continue;
                int rightX = floor(point.x() - point.sidewaysX() * offset);
                int rightZ = floor(point.z() - point.sidewaysZ() * offset);
                Hazard right = hazardAt(grid, world, hole, rightX, rightZ, point.routeHeight(), false);
                if (right != null) return right;
            }
        }
        return null;
    }

    private static Hazard hazardAt(CourseGrid grid, World world, int hole, int x, int z, double routeHeight, boolean crossing) {
        if (!grid.inHoleCell(hole, x, z)) return null;
        TileTypes type = grid.surfaceType(x, z);
        if (!type.isHazard() || type == TileTypes.OUT_OF_BOUNDS && grid.terrain() != CourseTerrain.SKY) return null;
        double height = type == TileTypes.OUT_OF_BOUNDS ? routeHeight - 1.5 : grid.surfaceHeight(x, z) + 1.1;
        var marker = new Location(world, x + .5, height, z + .5);
        return switch (type) {
            case WATER -> new Hazard(marker, WATER, crossing ? "§bWater carry" : "§bWater beside the fairway");
            case LAVA -> new Hazard(marker, LAVA, crossing ? "§cLava carry" : "§cLava beside the fairway");
            case OUT_OF_BOUNDS -> new Hazard(marker, VOID, crossing ? "§dVoid carry" : "§dVoid beside the fairway");
            default -> throw new IllegalStateException("Unexpected hole hazard " + type);
        };
    }

    private static int floor(double value) { return (int)Math.floor(value); }

    private static void ring(Player player, Location center, double radius, Particle.DustOptions color) {
        for (int i = 0; i < 8; i++) {
            double angle = i * Bounds.TAU / 8;
            dot(player, center.clone().add(Math.cos(angle) * radius, 0, Math.sin(angle) * radius), color);
        }
    }

    private static void dot(Player player, Location point, Particle.DustOptions color) {
        player.spawnParticle(BukkitCompatibility.DUST, point, 1, 0, 0, 0, 0, color);
    }
}
