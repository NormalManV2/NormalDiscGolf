package normalmanv2.normalDiscGolf.impl.gui;

import normalmanv2.normalDiscGolf.impl.NDGManager;
import normalmanv2.normalDiscGolf.impl.clubhouse.RangeTargetChallenge;
import normalmanv2.normalDiscGolf.impl.resourcepack.MenuSkin;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;

import java.util.List;
import java.util.Locale;

public final class RangeTargetMenu extends InventoryGUI {
    private final RangeTargetChallenge challenge;

    private RangeTargetMenu(RangeTargetChallenge challenge) {
        super(MenuSkin.GUIDE, "Range Target Challenge");
        this.challenge = challenge;
    }

    public static void open(Player player, RangeTargetChallenge challenge) {
        NDGManager.getInstance().getGuiManager().openGUI(new RangeTargetMenu(challenge), player);
    }

    @Override public void onOpen(InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player player) refreshForPack(player);
    }

    @Override public void refreshForPack(Player player) {
        var menu = getInventory();
        menu.clear();
        var attempts = challenge == null ? List.<RangeTargetChallenge.Attempt>of() : challenge.attempts();
        boolean complete = challenge != null && challenge.complete();
        Integer best = NDGManager.getInstance().getPlayerDataManager().getOrCreatePlayerData(player.getUniqueId()).getRangeTargetBest();
        menu.setItem(4, ShopItems.icon(Material.TARGET, ChatColor.GOLD + "Range Target Challenge",
                "5 points within 2 blocks, 3 within 5, 1 within 9",
                "Score " + (challenge == null ? 0 : challenge.score()) + "/" + RangeTargetChallenge.MAX_SCORE,
                best == null ? "Set your first record" : "Personal best " + best + "/" + RangeTargetChallenge.MAX_SCORE));
        for (int i = 0; i < RangeTargetChallenge.TARGETS.size(); i++) {
            var target = RangeTargetChallenge.TARGETS.get(i);
            var attempt = i < attempts.size() ? attempts.get(i) : null;
            menu.setItem(11 + i, ShopItems.icon(attempt == null ? Material.LIGHT_GRAY_DYE :
                            attempt.points() == 0 ? Material.RED_DYE : Material.LIME_DYE,
                    ChatColor.AQUA + target.name(), target.lane().label(), attempt == null ? "Upcoming"
                            : String.format(Locale.ROOT, "%d points • %.1f blocks%s", attempt.points(), attempt.distance(),
                                    attempt.fault() ? " • out of bounds" : "")));
        }
        menu.setItem(27, ShopItems.icon(Material.ARROW, ChatColor.YELLOW + "Back to Practice"));
        menu.setItem(29, ShopItems.icon(Material.EMERALD, ChatColor.GREEN +
                (challenge == null ? "Start Challenge" : complete ? "Play Again" : "Next Target")));
        menu.setItem(33, ShopItems.icon(Material.COMPASS, ChatColor.AQUA + "Find a Round"));
        if (challenge != null && !complete) menu.setItem(35, ShopItems.icon(Material.BARRIER, ChatColor.RED + "End Challenge"));
    }

    @Override public void onClick(InventoryClickEvent event) {
        if (!event.isLeftClick() || !(event.getWhoClicked() instanceof Player player)) return;
        var clubhouse = NDGManager.getInstance().getClubhouse();
        switch (event.getRawSlot()) {
            case 27 -> ShopItems.navigate(player, getInventory(), () -> clubhouse.openPractice(player));
            case 29 -> ShopItems.navigate(player, getInventory(), () -> clubhouse.playRangeTargets(player));
            case 33 -> ShopItems.navigate(player, getInventory(), () -> player.performCommand("ndg menu"));
            case 35 -> ShopItems.navigate(player, getInventory(), () -> clubhouse.endRangeTargets(player));
            default -> { }
        }
    }
}
