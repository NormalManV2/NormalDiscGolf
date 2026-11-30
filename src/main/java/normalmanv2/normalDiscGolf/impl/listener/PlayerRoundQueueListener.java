package normalmanv2.normalDiscGolf.impl.listener;

import normalmanv2.normalDiscGolf.impl.NDGManager;
import normalmanv2.normalDiscGolf.impl.event.PlayerQueueRoundEvent;
import normalmanv2.normalDiscGolf.impl.manager.round.queue.RoundQueueManager.QueueResult;
import normalmanv2.normalDiscGolf.impl.round.RoundFormat;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;

import java.util.List;

public class PlayerRoundQueueListener implements Listener {
    @EventHandler
    public void onRoundQueue(PlayerQueueRoundEvent event) {
        var player = Bukkit.getPlayer(event.getPlayerId());
        if (player == null) return;

        var queue = NDGManager.getInstance().getRoundQueueManager();
        var result = queue.addPartyToQueue(List.of(event.getPlayerId()), event.getRoundFormat());
        if (result == QueueResult.SUCCESS) {
            player.sendMessage(ChatColor.GREEN + "You have been queued for " + RoundFormat.parse(event.getRoundFormat()).label() + ".");
        } else player.sendMessage(ChatColor.RED + result.message());
    }
}
