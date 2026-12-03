package normalmanv2.normalDiscGolf.impl.resourcepack;

import java.util.function.DoublePredicate;

/** Bitmap cells for the aiming meters. Their white text color preserves the artwork's palette. */
public final class ShotMeterSkin {
    static final String CELLS = "\ue760\ue761\ue762\ue763\ue764\ue765";
    private static final int POWER_SEGMENTS = 10;
    private static final int TIMING_STEPS = 10;

    private ShotMeterSkin() {}

    public static String power(double power) {
        int filled = (int) Math.round(power * POWER_SEGMENTS);
        return "§f" + String.valueOf(CELLS.charAt(1)).repeat(filled)
                + String.valueOf(CELLS.charAt(0)).repeat(POWER_SEGMENTS - filled);
    }

    public static String timing(double marker, DoublePredicate clean) {
        int cursor = (int) Math.round(marker * TIMING_STEPS);
        StringBuilder track = new StringBuilder("§f");
        for (int cell = 0; cell <= TIMING_STEPS; cell++) {
            boolean target = clean.test((double) cell / TIMING_STEPS);
            int glyph = 2 + (target ? 1 : 0) + (cell == cursor ? 2 : 0);
            track.append(CELLS.charAt(glyph));
        }
        return track.toString();
    }
}
