package normalmanv2.normalDiscGolf.impl.gui;

import normalmanv2.normalDiscGolf.impl.NDGManager;
import normalmanv2.normalDiscGolf.impl.clubhouse.PracticeTee;
import normalmanv2.normalDiscGolf.impl.disc.DiscModel;
import normalmanv2.normalDiscGolf.impl.resourcepack.MenuSkin;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;

import java.util.Map;

public final class PracticeMenu extends InventoryGUI {
    private static final int FIRST_TEE_SLOT = 37;
    private static final int PUTTING_LADDER = 51;
    private PracticeTee tee;
    private Map<Integer, DiscModel> shown = Map.of();
    private int page;
    private int lastPage;

    private PracticeMenu(PracticeTee tee) {
        super(MenuSkin.PRACTICE);
        this.tee = tee;
    }

    public static void open(Player player, PracticeTee tee) {
        NDGManager.getInstance().getGuiManager().openGUI(new PracticeMenu(tee), player);
    }

    @Override public void onOpen(InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player player) refresh(player);
    }

    @Override public void refreshForPack(Player player) { refresh(player); }

    @Override public void onClick(InventoryClickEvent event) {
        if (event.getClick() != ClickType.LEFT || !(event.getWhoClicked() instanceof Player player)) return;
        int slot = event.getRawSlot();
        var clubhouse = NDGManager.getInstance().getClubhouse();
        if (slot == 45) {
            ShopItems.navigate(player, getInventory(), () -> ClubhouseMenu.open(player));
            return;
        }
        if (slot == 48) {
            ShopItems.navigate(player, getInventory(), () -> clubhouse.repeat(player));
            return;
        }
        if (slot == 49) {
            ShopItems.navigate(player, getInventory(), () -> clubhouse.compare(player));
            return;
        }
        if (slot == PUTTING_LADDER) {
            ShopItems.navigate(player, getInventory(), () -> clubhouse.openPuttingLadder(player));
            return;
        }
        if (slot == 53 && clubhouse.available(PracticeTee.DRIVE) && clubhouse.available(PracticeTee.GAP)) {
            ShopItems.navigate(player, getInventory(), () -> clubhouse.openRangeTargets(player));
            return;
        }
        var tees = PracticeTee.values();
        int index = slot - FIRST_TEE_SLOT;
        if (index >= 0 && index < tees.length && clubhouse.available(tees[index])) {
            tee = tees[index];
            refresh(player);
            return;
        }
        DiscModel disc = shown.get(slot);
        if (disc != null) {
            PracticeTee selected = tee;
            ShopItems.navigate(player, getInventory(), () -> clubhouse.tryDisc(player, disc, selected));
        } else if (slot == CatalogPages.PREVIOUS && page > 0) {
            page--;
            refresh(player);
        } else if (slot == CatalogPages.NEXT && page < lastPage) {
            page++;
            refresh(player);
        }
    }

    private void refresh(Player player) {
        var menu = getInventory();
        menu.clear();
        var custom = CatalogPages.custom(model -> true);
        lastPage = CatalogPages.lastPage(custom);
        shown = CatalogPages.entries(page, custom, model -> true);
        menu.setItem(4, ShopItems.icon(Material.TARGET, ChatColor.GREEN + "Try a Disc",
                ChatColor.AQUA + tee.label() + " · " + tee.distance() + " blocks to basket",
                ChatColor.GRAY + "Your queue spot stays active"));
        shown.forEach((slot, model) -> menu.setItem(slot, ShopItems.disc(player, model, ChatColor.YELLOW + "Click to take a practice throw")));
        var clubhouse = NDGManager.getInstance().getClubhouse();
        var tees = PracticeTee.values();
        for (int i = 0; i < tees.length; i++) {
            var option = tees[i];
            if (!clubhouse.available(option)) continue;
            Material material = option.putting() ? Material.LIGHT_BLUE_DYE
                    : option == PracticeTee.DRIVE ? Material.COMPASS : Material.SPRUCE_SAPLING;
            menu.setItem(FIRST_TEE_SLOT + i, ShopItems.icon(material, (tee == option ? ChatColor.GREEN : ChatColor.AQUA) + option.label(),
                    ChatColor.GRAY + (tee == option ? "Selected" : "Click to select")));
        }
        CatalogPages.controls(menu, page, lastPage);
        menu.setItem(45, ShopItems.icon(Material.ARROW, ChatColor.YELLOW + "Back to Clubhouse"));
        menu.setItem(48, ShopItems.icon(Material.COMPASS, ChatColor.AQUA + "Repeat from Current Tee"));
        menu.setItem(49, ShopItems.icon(Material.SPYGLASS, ChatColor.AQUA + "Compare Last Two Throws",
                ChatColor.GRAY + "Earlier path in aqua · Latest path in gold"));
        menu.setItem(PUTTING_LADDER, ShopItems.icon(Material.IRON_BARS, ChatColor.GOLD + "Putting Ladder",
                ChatColor.GRAY + "Score six putts across three tees"));
        if (clubhouse.available(PracticeTee.DRIVE) && clubhouse.available(PracticeTee.GAP))
            menu.setItem(53, ShopItems.icon(Material.TARGET, ChatColor.GOLD + "Range Target Challenge",
                    ChatColor.GRAY + "Six marked landing zones"));
    }
}
