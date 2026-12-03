package normalmanv2.normalDiscGolf.impl.clubhouse;

import java.util.ArrayList;
import java.util.List;

public final class RangeTargetChallenge {
    public record Target(String name, PracticeTee lane, int forward, int side) {}
    public record Attempt(double distance, int points, boolean fault) {}

    public static final List<Target> TARGETS = List.of(
            new Target("Straight drive", PracticeTee.DRIVE, 32, 0),
            new Target("Left landing", PracticeTee.DRIVE, 48, 6),
            new Target("Right landing", PracticeTee.DRIVE, 55, -6),
            new Target("Short gap", PracticeTee.GAP, 25, 0),
            new Target("Gap to the left", PracticeTee.GAP, 31, 4),
            new Target("Deep gap", PracticeTee.GAP, 37, -3));
    public static final int MAX_SCORE = TARGETS.size() * 5;

    private final List<Attempt> attempts = new ArrayList<>(TARGETS.size());

    public List<Attempt> attempts() { return List.copyOf(attempts); }
    public int score() { return attempts.stream().mapToInt(Attempt::points).sum(); }
    public boolean complete() { return attempts.size() == TARGETS.size(); }
    public Target current() { return TARGETS.get(attempts.size()); }

    public static int points(double distance, boolean fault) {
        if (fault || !Double.isFinite(distance) || distance < 0) return 0;
        if (distance <= 2) return 5;
        if (distance <= 5) return 3;
        return distance <= 9 ? 1 : 0;
    }

    Attempt record(double distance, boolean fault) {
        var attempt = new Attempt(distance, points(distance, fault), fault);
        attempts.add(attempt);
        return attempt;
    }
}
