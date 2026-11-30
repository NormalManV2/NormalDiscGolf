package normalmanv2.normalDiscGolf;

import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.ItemStack;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

final class TeeTeleportGuard implements Listener {
    static final Path MODE_FILE = Path.of("tee-guard.txt");
    private final Set<String> blockedCamera = new HashSet<>();

    @EventHandler(priority = EventPriority.HIGH)
    public void equip(PlayerJoinEvent event) {
        if (event.getPlayer().getName().startsWith("Tee_Check_"))
            event.getPlayer().getInventory().setItem(0, new ItemStack(Material.APPLE, 3));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void teleport(PlayerTeleportEvent event) {
        if (!event.getPlayer().getName().equals("Tee_Check_B") || event.getTo() == null) return;
        var destination = event.getTo().getWorld();
        if (destination == null || !destination.getName().startsWith("ndg_match_")) return;
        boolean entering = event.getFrom().getWorld() != destination;
        event.setCancelled(switch (mode()) {
            case "entry" -> entering;
            case "camera" -> entering && blockedCamera.add(destination.getName());
            case "landing" -> !entering && event.getPlayer().getGameMode() != GameMode.SPECTATOR;
            default -> false;
        });
    }

    private static String mode() {
        try {
            return Files.readString(MODE_FILE).strip();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }
}
