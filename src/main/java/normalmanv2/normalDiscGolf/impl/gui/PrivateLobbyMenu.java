package normalmanv2.normalDiscGolf.impl.gui;

import normalmanv2.normalDiscGolf.NormalDiscGolfPlugin;
import normalmanv2.normalDiscGolf.impl.NDGManager;
import normalmanv2.normalDiscGolf.impl.manager.round.queue.RoundQueueManager;
import normalmanv2.normalDiscGolf.impl.resourcepack.MenuSkin;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.scheduler.BukkitTask;

public final class PrivateLobbyMenu extends InventoryGUI {
    private final RoundQueueManager queue = NDGManager.getInstance().getRoundQueueManager();
    private final String lobby;
    private RoundQueueManager.ReadyCheck displayed;
    private BukkitTask refresh;

    private PrivateLobbyMenu(String lobby) {
        super(MenuSkin.PARTY, "Private Lobby");
        this.lobby = lobby;
    }

    public static void open(Player player) {
        var status = NDGManager.getInstance().getRoundQueueManager().readyCheck(player.getUniqueId());
        if (status == null) player.sendMessage(ChatColor.YELLOW + "You do not have a private lobby.");
        else NDGManager.getInstance().getGuiManager().openGUI(new PrivateLobbyMenu(status.id()), player);
    }

    @Override public void onOpen(InventoryOpenEvent event) {
        if (!(event.getPlayer() instanceof Player player)) return;
        refresh = Bukkit.getScheduler().runTaskTimer(NormalDiscGolfPlugin.getPlugin(NormalDiscGolfPlugin.class),
                () -> draw(player), 1L, 10L);
    }

    @Override public void onClose(InventoryCloseEvent event) {
        if (refresh != null) refresh.cancel();
    }

    private void draw(Player player) {
        var status = queue.readyCheck(player.getUniqueId());
        if (status == null || !status.id().equals(lobby)) {
            player.closeInventory();
            return;
        }
        if (status.equals(displayed)) return;
        displayed = status;
        getInventory().clear();
        getInventory().setItem(4, ShopItems.icon(Material.COMPASS,
                status.courseReady() ? ChatColor.GREEN + "Course ready" : ChatColor.YELLOW + "Preparing course"));
        int slot = 9;
        boolean ready = false;
        for (var member : status.players()) {
            getInventory().setItem(slot++, ShopItems.icon(member.ready() ? Material.LIME_DYE : Material.GRAY_DYE,
                    ChatColor.WHITE + member.name() + (status.leader().equals(member.id()) ? " • Leader" : ""),
                    member.ready() ? ChatColor.GREEN + "Ready" : ChatColor.YELLOW + "Waiting"));
            if (member.id().equals(player.getUniqueId())) ready = member.ready();
        }
        getInventory().setItem(21, ShopItems.icon(ready ? Material.YELLOW_DYE : Material.LIME_DYE,
                ready ? ChatColor.YELLOW + "Mark Not Ready" : ChatColor.GREEN + "Mark Ready"));
        if (status.leader().equals(player.getUniqueId()))
            getInventory().setItem(23, ShopItems.icon(status.canStart() ? Material.EMERALD : Material.GRAY_DYE,
                    ChatColor.GREEN + "Start Now", status.canStart() ? ChatColor.GRAY + "Skip the remaining countdown"
                            : ChatColor.GRAY + "Available when the course and all players are ready"));
        applyTextures();
    }

    @Override public void onClick(InventoryClickEvent event) {
        if (!event.isLeftClick() || !(event.getWhoClicked() instanceof Player player)) return;
        ShopItems.navigate(player, getInventory(), () -> {
            var current = queue.readyCheck(player.getUniqueId());
            if (current == null || !current.id().equals(lobby)) return;
            if (event.getRawSlot() == 21) {
                boolean ready = displayed != null && displayed.players().stream()
                        .anyMatch(member -> member.id().equals(player.getUniqueId()) && member.ready());
                queue.setReady(player, !ready);
                draw(player);
            } else if (event.getRawSlot() == 23 && current.leader().equals(player.getUniqueId())) {
                String failure = queue.startPrivateLobby(player);
                if (failure != null) player.sendMessage(ChatColor.YELLOW + failure);
            }
        });
    }
}
