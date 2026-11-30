package normalmanv2.normalDiscGolf.impl.disc;

import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.Locale;

public final class ThrowFeedback {
    public enum Release {
        CLEAN("Clean release"), EARLY("Early release"), LATE("Late release"),
        UNTIMED("Timing off"), UNRECORDED("Release unrecorded");

        private final String label;

        Release(String label) { this.label = label; }
        public String label() { return label; }
    }

    private ThrowFeedback() {}

    public static double distance(Location from, Location to) {
        return Math.hypot(to.getX() - from.getX(), to.getZ() - from.getZ());
    }

    public static void send(Player player, Release release, double distance, String result) {
        player.sendMessage(ChatColor.AQUA + "Throw result • " + release.label() + " • "
                + String.format(Locale.ROOT, "%.1f blocks", distance) + " • " + result);
    }
}
