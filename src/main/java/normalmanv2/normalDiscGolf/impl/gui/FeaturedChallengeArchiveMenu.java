package normalmanv2.normalDiscGolf.impl.gui;

import normalmanv2.normalDiscGolf.impl.NDGManager;
import normalmanv2.normalDiscGolf.impl.course.library.FeaturedChallenge;
import normalmanv2.normalDiscGolf.impl.resourcepack.MenuSkin;
import normalmanv2.normalDiscGolf.impl.util.Bounds;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;

public final class FeaturedChallengeArchiveMenu extends InventoryGUI {
    private static final int FIRST_ENTRY = 9;
    private static final int PAGE_SIZE = 36;
    private final FeaturedChallenge challenges;
    private final List<LocalDate> weeks;
    private int page;

    private FeaturedChallengeArchiveMenu(FeaturedChallenge challenges, List<LocalDate> weeks) {
        super(MenuSkin.SCORECARD, "Featured Challenge Archive");
        this.challenges = challenges;
        this.weeks = weeks;
    }

    public static void open(Player player, FeaturedChallenge challenges, List<LocalDate> weeks) {
        NDGManager.getInstance().getGuiManager().openGUI(new FeaturedChallengeArchiveMenu(challenges, weeks), player);
    }

    @Override public void onOpen(InventoryOpenEvent event) { render(); }

    @Override public void onClick(InventoryClickEvent event) {
        if (event.getClick() != ClickType.LEFT || !(event.getWhoClicked() instanceof Player player)) return;
        int slot = event.getRawSlot();
        if (slot == 45) {
            ShopItems.navigate(player, getInventory(), () -> player.performCommand("ndg featured challenge"));
        } else if (slot == 48 && page > 0) {
            page--;
            render();
        } else if (slot == 50 && page + 1 < pages()) {
            page++;
            render();
        } else if (slot >= FIRST_ENTRY && slot < FIRST_ENTRY + PAGE_SIZE) {
            int index = page * PAGE_SIZE + slot - FIRST_ENTRY;
            if (index < weeks.size()) ShopItems.navigate(player, getInventory(),
                    () -> player.performCommand("ndg featured challenge archive " + weeks.get(index)));
        }
    }

    private void render() {
        var menu = getInventory();
        menu.clear();
        menu.setItem(4, ShopItems.icon(Material.WRITTEN_BOOK, ChatColor.GOLD + "Past Featured Challenges",
                ChatColor.GRAY + "Page " + (page + 1) + "/" + pages()));
        if (weeks.isEmpty()) menu.setItem(22, ShopItems.icon(Material.BOOK, ChatColor.YELLOW + "No past weeks yet"));
        int start = page * PAGE_SIZE;
        for (int index = start; index < Math.min(start + PAGE_SIZE, weeks.size()); index++) {
            LocalDate week = weeks.get(index);
            int slot = FIRST_ENTRY + index - start;
            try {
                var archived = challenges.archived(week).orElse(null);
                if (archived == null) continue;
                menu.setItem(slot, ShopItems.icon(Material.FILLED_MAP, ChatColor.AQUA + archived.entry().displayName(),
                        ChatColor.GRAY + "Week of " + week + " UTC",
                        ChatColor.GRAY + archived.course().label() + " • Par " + archived.course().par(),
                        ChatColor.GREEN + "Click for standings"));
            } catch (IOException failure) {
                menu.setItem(slot, ShopItems.icon(Material.PAPER, ChatColor.YELLOW + "Week of " + week + " UTC",
                        ChatColor.GRAY + "Layout unavailable"));
            }
        }
        menu.setItem(45, ShopItems.icon(Material.ARROW, ChatColor.YELLOW + "Back to Featured Challenge"));
        if (page > 0) menu.setItem(48, ShopItems.icon(Material.ARROW, ChatColor.YELLOW + "Previous Page"));
        if (page + 1 < pages()) menu.setItem(50, ShopItems.icon(Material.ARROW, ChatColor.YELLOW + "Next Page"));
    }

    private int pages() { return Math.max(1, Bounds.ceilDiv(weeks.size(), PAGE_SIZE)); }
}
