package normalmanv2.normalDiscGolf.impl.listener;

import normalmanv2.normalDiscGolf.impl.NDGManager;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

public class PlayerJoinListener implements Listener {
    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        NDGManager manager = NDGManager.getInstance();
        if (!manager.getPlayerSessionManager().recoverOnJoin(player)) return;
        manager.getPlayerDataManager().getOrCreatePlayerData(player.getUniqueId());
        if (manager.getPlayerDataManager().isProfileReadOnly(player.getUniqueId())) {
            player.sendMessage(ChatColor.YELLOW + "NDG could not load your profile. Profile progress is temporary until a server admin restores it.");
        }
        manager.getRoundHandler().reconnectPlayer(player);
        try { manager.getPacked().send(player); } catch (java.io.IOException | RuntimeException exception) {
            org.bukkit.Bukkit.getLogger().warning("Could not send disc golf pack: " + exception.getMessage());
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        NDGManager manager = NDGManager.getInstance();
        manager.getCustomCourses().closeDraft(player.getUniqueId());
        manager.getRoundQueueManager().removePlayerFromQueue(player.getUniqueId());
        manager.getRoundHandler().disconnectPlayer(player);
        manager.getPlayerSessionManager().restorePlayer(player);
        manager.getPlayerDataManager().releasePlayerData(player.getUniqueId());
    }
}
