package normalmanv2.normalDiscGolf.impl.gui;

import normalmanv2.normalDiscGolf.impl.NDGManager;
import normalmanv2.normalDiscGolf.impl.disc.DiscFlightEngine.PracticeResult;
import normalmanv2.normalDiscGolf.impl.disc.ThrowFeedback.Release;
import normalmanv2.normalDiscGolf.impl.resourcepack.MenuSkin;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;

import java.util.Locale;

public final class PuttingLessonMenu extends InventoryGUI {
    private static final int TRY = 20;
    private static final int SKIP = 24;
    private static final int GUIDE = 27;
    private final PracticeResult flight;
    private final Release release;

    private PuttingLessonMenu(PracticeResult flight, Release release) {
        super(MenuSkin.GUIDE, flight == null ? "First Putt" : "Putting Lesson Result");
        this.flight = flight;
        this.release = release;
    }

    public static void intro(Player player) {
        NDGManager.getInstance().getGuiManager().openGUI(new PuttingLessonMenu(null, null), player);
    }

    public static void result(Player player, PracticeResult flight, Release release) {
        NDGManager.getInstance().getGuiManager().openGUI(new PuttingLessonMenu(flight, release), player);
    }

    @Override public void onOpen(InventoryOpenEvent event) {
        if (flight == null) {
            add(4, Material.SLIME_BALL, "Your First Putt", "Borrow a starter putter on the clubhouse green.");
            add(11, Material.TARGET, "Aim", "Point your crosshair at the basket chains.");
            add(13, Material.REDSTONE, "Power", "Left-click when the blue power bar is around 55%.");
            add(15, Material.LIME_DYE, "Release", "Left-click again when the timing bar turns green.");
            add(TRY, Material.EMERALD, "Begin Lesson");
            add(SKIP, Material.FEATHER, "Skip Lesson", "You can replay it from /ndg guide.");
        } else {
            add(4, flight.goal() ? Material.GOLD_INGOT : Material.TARGET, flight.goal() ? "Basket!" : "Putt complete",
                    release.label(), String.format(Locale.ROOT, "Distance: %.1f blocks", flight.distance()));
            add(TRY, Material.SLIME_BALL, "Try Again", "Replay from the same four-block tee.");
            add(SKIP, Material.COMPASS, "Find a Round", "Open the round picker. You can practice while queued.");
        }
        add(GUIDE, Material.ARROW, "Back to Guide");
    }

    @Override public void onClick(InventoryClickEvent event) {
        if (!event.isLeftClick() || !(event.getWhoClicked() instanceof Player player)) return;
        var clubhouse = NDGManager.getInstance().getClubhouse();
        switch (event.getRawSlot()) {
            case TRY -> ShopItems.navigate(player, getInventory(), () -> clubhouse.startLesson(player));
            case SKIP -> ShopItems.navigate(player, getInventory(), () -> {
                if (flight == null) {
                    player.closeInventory();
                    clubhouse.skipLesson(player);
                } else {
                    player.performCommand("ndg menu");
                }
            });
            case GUIDE -> ShopItems.navigate(player, getInventory(), () -> PlayGuide.open(player));
            default -> { }
        }
    }

    private void add(int slot, Material material, String title, String... details) {
        getInventory().setItem(slot, ShopItems.icon(material, ChatColor.AQUA + title, details));
    }
}
