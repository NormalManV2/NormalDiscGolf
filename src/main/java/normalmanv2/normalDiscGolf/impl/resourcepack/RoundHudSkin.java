package normalmanv2.normalDiscGolf.impl.resourcepack;

public enum RoundHudSkin {
    BANNER, HOLE, DISTANCE, STROKES, SCORE, TURN, TIME, STANDINGS, DISC, ANGLE, WIND, LANDING, HAZARD;

    char glyph() { return (char) (0xe750 + ordinal()); }

    public String label(String text) { return "§f" + glyph() + " " + text; }

    public String label(String text, boolean textured) { return textured ? label(text) : text; }
}
