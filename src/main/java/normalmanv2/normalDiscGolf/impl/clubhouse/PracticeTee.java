package normalmanv2.normalDiscGolf.impl.clubhouse;

import java.util.Arrays;

public enum PracticeTee {
    PUTT_4("4", "4-block Putt", 4),
    PUTT_8("8", "8-block Putt", 8),
    PUTT_12("12", "12-block Putt", 12),
    DRIVE("drive", "Driving Lane", 96),
    GAP("gap", "Wooded Gap", 44);

    private final String id;
    private final String label;
    private final int distance;

    PracticeTee(String id, String label, int distance) {
        this.id = id;
        this.label = label;
        this.distance = distance;
    }

    public String id() { return id; }
    public String label() { return label; }
    public int distance() { return distance; }
    public boolean putting() { return distance <= 12; }

    public static PracticeTee parse(String id) {
        return Arrays.stream(values()).filter(tee -> tee.id.equalsIgnoreCase(id)).findFirst().orElse(null);
    }
}
