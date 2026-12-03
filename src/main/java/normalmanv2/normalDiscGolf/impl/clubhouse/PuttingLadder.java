package normalmanv2.normalDiscGolf.impl.clubhouse;

import java.util.ArrayList;
import java.util.List;

/** One player's card on the clubhouse putting green. */
public final class PuttingLadder {
    private static final List<PracticeTee> TEES = List.of(PracticeTee.PUTT_4, PracticeTee.PUTT_8, PracticeTee.PUTT_12);
    private static final int PUTTS_PER_TEE = 2;
    public static final int PUTTS = TEES.size() * PUTTS_PER_TEE;

    private final List<Boolean> card = new ArrayList<>(PUTTS);
    private int baskets;

    public static PracticeTee teeFor(int puttIndex) { return TEES.get(puttIndex / PUTTS_PER_TEE); }

    public int played() { return card.size(); }
    public int baskets() { return baskets; }
    public boolean complete() { return played() == PUTTS; }
    public List<Boolean> card() { return List.copyOf(card); }

    void record(boolean basket) {
        card.add(basket);
        if (basket) baskets++;
    }
}
