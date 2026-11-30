package normalmanv2.normalDiscGolf.impl.course.grid;

import normalmanv2.normalDiscGolf.impl.course.grid.CourseGrid.GridPoint;
import org.bukkit.Location;
import org.bukkit.World;

/** The opening is the vertical plane between the inside edges of the two marked posts. */
public record MandatoryGate(GridPoint center, int forwardX, int forwardZ, int postOffset, int bottom, int top,
                            GridPoint dropZone) {
    public enum Crossing { NONE, PASSED, MISSED }

    public double side(double x, double z) {
        return (x - center.x() - .5) * forwardX + (z - center.z() - .5) * forwardZ;
    }

    public Crossing crossing(Location from, Location to) {
        double start = side(from.getX(), from.getZ());
        double end = side(to.getX(), to.getZ());
        if (start > 0 || end <= 0) return Crossing.NONE;
        double t = -start / (end - start);
        double y = from.getY() + (to.getY() - from.getY()) * t;
        double x = from.getX() + (to.getX() - from.getX()) * t - center.x() - .5;
        double z = from.getZ() + (to.getZ() - from.getZ()) * t - center.z() - .5;
        double across = -x * forwardZ + z * forwardX;
        return Math.abs(across) < postOffset - .5 && y >= bottom && y < top ? Crossing.PASSED : Crossing.MISSED;
    }

    public Location dropLie(World world) {
        return new Location(world, dropZone.x() + .5, dropZone.y(), dropZone.z() + .5,
                (float) Math.toDegrees(Math.atan2(-forwardX, forwardZ)), 0);
    }
}
