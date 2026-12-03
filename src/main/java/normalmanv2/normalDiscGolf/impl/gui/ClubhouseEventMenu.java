package normalmanv2.normalDiscGolf.impl.gui;

import normalmanv2.normalDiscGolf.impl.NDGManager;
import normalmanv2.normalDiscGolf.impl.course.library.ClubhouseTours;
import normalmanv2.normalDiscGolf.impl.course.library.CourseLibraryEntry;
import normalmanv2.normalDiscGolf.impl.resourcepack.MenuSkin;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;

public final class ClubhouseEventMenu extends InventoryGUI {
    private final CourseLibraryEntry entry;
    private final String code;
    private final ClubhouseTours.Tour tour;
    private final ClubhouseTours.Card card;
    private final boolean open;

    private ClubhouseEventMenu(CourseLibraryEntry entry, String code, ClubhouseTours.Tour tour, ClubhouseTours.Card card, boolean open) {
        super(MenuSkin.CLUBHOUSE, tour == null ? "Signature Holes" : "Clubhouse Tour");
        this.entry = entry;
        this.code = code;
        this.tour = tour;
        this.card = card;
        this.open = open;
    }

    public static void holes(Player player, CourseLibraryEntry entry, String code) {
        NDGManager.getInstance().getGuiManager().openGUI(new ClubhouseEventMenu(entry, code, null, null, false), player);
    }

    public static void tour(Player player, ClubhouseTours.Tour tour, ClubhouseTours.Card card, boolean open) {
        NDGManager.getInstance().getGuiManager().openGUI(new ClubhouseEventMenu(null, null, tour, card, open), player);
    }

    @Override public void onOpen(InventoryOpenEvent event) {
        var menu = getInventory();
        if (tour == null) {
            menu.setItem(4, ShopItems.icon(Material.FILLED_MAP, ChatColor.GOLD + entry.displayName(), "Signature hole records"));
            for (int hole = 1; hole <= entry.course().holes(); hole++)
                menu.setItem(8 + hole, ShopItems.icon(Material.TARGET, ChatColor.AQUA + "Hole " + hole,
                        "Left-click to view records", "Right-click to play this hole"));
        } else {
            menu.setItem(4, ShopItems.icon(Material.CLOCK, ChatColor.GOLD + "Clubhouse Tour", "Friday " + tour.friday() + " UTC",
                    open ? "Open until Monday " + tour.closes() + " at 00:00 UTC" : "Opens Friday at 00:00 UTC",
                    card.complete() ? "Combined score " + card.total() + " strokes" : "Complete all three legs to place"));
            for (int i = 0; i < tour.courses().size(); i++) {
                var layout = tour.courses().get(i);
                int score = card.strokes().get(i);
                menu.setItem(20 + i * 2, ShopItems.icon(Material.FILLED_MAP, ChatColor.AQUA + "Leg " + (i + 1) + " • " + layout.displayName(),
                        layout.course().holes() + " holes • Par " + layout.course().par(),
                        score == 0 ? "Awaiting a completed card" : "Best " + score + " strokes",
                        open ? "Click to queue this leg" : "Tour opens on Friday"));
            }
            menu.setItem(49, ShopItems.icon(Material.WRITTEN_BOOK, ChatColor.AQUA + "Tour Standings"));
            if (card.complete()) menu.setItem(51, ShopItems.icon(Material.OAK_LEAVES, ChatColor.GOLD + "Claim Tour Laurel"));
        }
        menu.setItem(45, ShopItems.icon(Material.ARROW, ChatColor.YELLOW + "Back to Featured Courses"));
    }

    @Override public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        int slot = event.getRawSlot();
        if (slot == 45 && event.isLeftClick()) {
            ShopItems.navigate(player, getInventory(), () -> FeaturedCoursesMenu.open(player));
        } else if (tour == null) {
            int hole = slot - 8;
            if (hole >= 1 && hole <= entry.course().holes()) {
                if (event.isLeftClick()) run(player, "featured hole-records " + code + " " + hole);
                else if (event.isRightClick()) run(player, "featured hole-play " + code + " " + hole);
            }
        } else if (event.isLeftClick()) {
            if (slot == 49) run(player, "tour board " + tour.friday());
            else if (slot == 51 && card.complete()) run(player, "tour claim " + tour.friday());
            else if (slot >= 20 && slot <= 24 && slot % 2 == 0) run(player, "tour play " + ((slot - 20) / 2 + 1));
        }
    }

    private void run(Player player, String command) {
        ShopItems.navigate(player, getInventory(), () -> player.performCommand("ndg " + command));
    }
}
