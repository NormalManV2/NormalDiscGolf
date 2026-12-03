package normalmanv2.normalDiscGolf.impl.gui;

import normalmanv2.normalDiscGolf.impl.NDGManager;
import normalmanv2.normalDiscGolf.impl.clubhouse.PuttingLadder;
import normalmanv2.normalDiscGolf.impl.resourcepack.MenuSkin;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;

import java.util.List;

public final class PuttingLadderMenu extends InventoryGUI {
    private static final List<Integer> PUTT_SLOTS = List.of(10, 11, 13, 14, 16, 17);
    private static final int BACK = 27;
    private static final int PLAY = 29;
    private static final int QUEUE = 33;
    private static final int END = 35;

    private final PuttingLadder ladder;

    private PuttingLadderMenu(PuttingLadder ladder) {
        super(MenuSkin.GUIDE, "Putting Ladder");
        this.ladder = ladder;
    }

    public static void open(Player player, PuttingLadder ladder) {
        NDGManager.getInstance().getGuiManager().openGUI(new PuttingLadderMenu(ladder), player);
    }

    @Override public void onOpen(InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player player) refresh(player);
    }

    @Override public void refreshForPack(Player player) { refresh(player); }

    private void refresh(Player player) {
        var menu = getInventory();
        menu.clear();
        Integer best = NDGManager.getInstance().getPlayerDataManager().getOrCreatePlayerData(player.getUniqueId())
                .getPuttingLadderBest();
        List<Boolean> card = ladder == null ? List.of() : ladder.card();
        boolean complete = ladder != null && ladder.complete();
        String score = ladder == null ? "Two putts from 4, 8, and 12 blocks"
                : ladder.baskets() + "/" + ladder.played() + " baskets";
        menu.setItem(4, ShopItems.icon(Material.TARGET, ChatColor.GOLD + (complete ? "Putting Ladder Complete" : "Putting Ladder"),
                ChatColor.GRAY + score,
                ChatColor.AQUA + (best == null ? "Set your first record" : "Personal best " + best + "/" + PuttingLadder.PUTTS)));
        for (int i = 0; i < PUTT_SLOTS.size(); i++) {
            int distance = PuttingLadder.teeFor(i).distance();
            Material icon;
            String status;
            if (i < card.size()) {
                boolean basket = card.get(i);
                icon = basket ? Material.LIME_DYE : Material.RED_DYE;
                status = basket ? ChatColor.GREEN + "Basket" : ChatColor.RED + "Miss";
            } else {
                boolean next = i == card.size();
                icon = next ? Material.YELLOW_DYE : Material.LIGHT_GRAY_DYE;
                status = next ? ChatColor.YELLOW + "Next putt" : ChatColor.GRAY + "Upcoming";
            }
            menu.setItem(PUTT_SLOTS.get(i), ShopItems.icon(icon, ChatColor.AQUA + "Putt " + (i + 1),
                    ChatColor.GRAY + "From " + distance + " blocks", status));
        }
        menu.setItem(BACK, ShopItems.icon(Material.ARROW, ChatColor.YELLOW + "Back to Practice"));
        menu.setItem(PLAY, ShopItems.icon(Material.EMERALD, ChatColor.GREEN
                + (ladder == null ? "Start Ladder" : complete ? "Play Again" : "Next Putt")));
        menu.setItem(QUEUE, ShopItems.icon(Material.COMPASS, ChatColor.AQUA + "Find a Round"));
        if (ladder != null && !complete) menu.setItem(END, ShopItems.icon(Material.BARRIER, ChatColor.RED + "End Ladder"));
    }

    @Override public void onClick(InventoryClickEvent event) {
        if (!event.isLeftClick() || !(event.getWhoClicked() instanceof Player player)) return;
        var clubhouse = NDGManager.getInstance().getClubhouse();
        switch (event.getRawSlot()) {
            case BACK -> ShopItems.navigate(player, getInventory(), () -> clubhouse.openPractice(player));
            case PLAY -> ShopItems.navigate(player, getInventory(), () -> clubhouse.playPuttingLadder(player));
            case QUEUE -> ShopItems.navigate(player, getInventory(), () -> player.performCommand("ndg menu"));
            case END -> {
                if (ladder != null && !ladder.complete())
                    ShopItems.navigate(player, getInventory(), () -> clubhouse.endPuttingLadder(player));
            }
            default -> { }
        }
    }
}
