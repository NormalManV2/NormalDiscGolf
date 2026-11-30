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

import java.util.List;

public final class RangeTrialMenu extends InventoryGUI {
    private static final int DRIVING_LANE = 20;
    private static final int WOODED_GAP = 24;
    private static final int LOANER = 22;
    private static final int FIRST_BAG_SLOT = 36;
    private static final int BACK_TO_OFFER = 45;
    private static final int COMPARE = 49;
    private static final int PRACTICE_CATALOG = 53;

    private final DiscModel offer;
    private PracticeTee tee;
    private List<DiscModel> packed = List.of();

    private RangeTrialMenu(DiscModel offer, PracticeTee tee) {
        super(MenuSkin.PRACTICE, "Try on the Range");
        this.offer = offer;
        this.tee = tee;
    }

    public static void open(Player player, DiscModel offer, PracticeTee tee) {
        NDGManager.getInstance().getGuiManager().openGUI(new RangeTrialMenu(offer, tee), player);
    }

    @Override public void onOpen(InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player player) refreshForPack(player);
    }

    @Override public void onClick(InventoryClickEvent event) {
        if (event.getClick() != ClickType.LEFT || !(event.getWhoClicked() instanceof Player player)) return;
        var clubhouse = NDGManager.getInstance().getClubhouse();
        int slot = event.getRawSlot();
        if (slot == DRIVING_LANE || slot == WOODED_GAP) {
            PracticeTee lane = slot == DRIVING_LANE ? PracticeTee.DRIVE : PracticeTee.GAP;
            if (clubhouse.available(lane)) {
                tee = lane;
                refreshForPack(player);
            }
            return;
        }

        PracticeTee selected = tee;
        if (slot == BACK_TO_OFFER) {
            ShopItems.navigate(player, getInventory(), () -> DiscShop.openOffer(player, offer));
        } else if (slot == PRACTICE_CATALOG) {
            ShopItems.navigate(player, getInventory(), () -> PracticeMenu.open(player, selected));
        } else if (slot == COMPARE) {
            ShopItems.navigate(player, getInventory(), () -> {
                if (clubhouse.hasRangeComparison(player, offer, selected)) clubhouse.compare(player);
            });
        } else {
            int bagSlot = slot - FIRST_BAG_SLOT;
            DiscModel disc = slot == LOANER ? offer
                    : bagSlot >= 0 && bagSlot < packed.size() ? packed.get(bagSlot) : null;
            if (disc != null)
                ShopItems.navigate(player, getInventory(), () -> clubhouse.tryRangeDisc(player, offer, disc, selected));
        }
    }

    @Override public void refreshForPack(Player player) {
        var menu = getInventory();
        menu.clear();
        menu.setItem(4, ShopItems.icon(Material.TARGET, ChatColor.GREEN + tee.label(),
                ChatColor.GRAY.toString() + tee.distance() + " blocks to the basket",
                ChatColor.GRAY + "Your queue spot stays active"));
        showLane(DRIVING_LANE, PracticeTee.DRIVE, Material.COMPASS);
        showLane(WOODED_GAP, PracticeTee.GAP, Material.SPRUCE_SAPLING);
        menu.setItem(LOANER, ShopItems.disc(player, offer, ChatColor.AQUA + "Shop loaner · free trial",
                ChatColor.GRAY + "Click to aim from the selected tee"));

        packed = ShopActions.bag(player).packed().stream().filter(disc -> !disc.equals(offer)).toList();
        if (packed.isEmpty()) {
            menu.setItem(FIRST_BAG_SLOT, ShopItems.icon(Material.BUNDLE, ChatColor.GRAY + "Pack another disc to compare"));
        }
        for (int i = 0; i < packed.size(); i++) {
            menu.setItem(FIRST_BAG_SLOT + i, ShopItems.disc(player, packed.get(i), ChatColor.GOLD + "From your bag",
                    ChatColor.GRAY + "Click to aim from the same tee"));
        }

        menu.setItem(BACK_TO_OFFER, ShopItems.icon(Material.ARROW, ChatColor.YELLOW + "Back to Shop Offer",
                ChatColor.GRAY + offer.displayName()));
        if (NDGManager.getInstance().getClubhouse().hasRangeComparison(player, offer, tee)) {
            menu.setItem(COMPARE, ShopItems.icon(Material.SPYGLASS, ChatColor.AQUA + "Compare Flight Paths",
                    ChatColor.GRAY + "Shop path in aqua · Bag path in gold"));
        } else {
            menu.setItem(COMPARE, ShopItems.icon(Material.GRAY_DYE, ChatColor.GRAY + "Compare Flight Paths",
                    ChatColor.GRAY + "Throw the loaner and a bag disc from this tee"));
        }
        menu.setItem(PRACTICE_CATALOG, ShopItems.icon(Material.BOOK, ChatColor.GREEN + "Practice Catalog"));
    }

    private void showLane(int slot, PracticeTee option, Material icon) {
        if (!NDGManager.getInstance().getClubhouse().available(option)) return;
        getInventory().setItem(slot, ShopItems.icon(icon, (tee == option ? ChatColor.GREEN : ChatColor.AQUA) + option.label(),
                ChatColor.GRAY + (tee == option ? "Selected" : "Click to select")));
    }
}
