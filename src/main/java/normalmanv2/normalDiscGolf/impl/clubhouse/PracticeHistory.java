package normalmanv2.normalDiscGolf.impl.clubhouse;

import normalmanv2.normalDiscGolf.impl.disc.DiscFlightEngine.PracticeResult;
import normalmanv2.normalDiscGolf.impl.util.BukkitCompatibility;
import org.bukkit.ChatColor;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.util.List;
import java.util.Locale;

final class PracticeHistory {
    private static final Particle.DustOptions EARLIER = new Particle.DustOptions(Color.fromRGB(0x62ddec), 1.1f);
    private static final Particle.DustOptions LATEST = new Particle.DustOptions(Color.fromRGB(0xffbe55), 1.1f);
    private record Attempt(String disc, String technique, PracticeResult flight) {
        String summary() { return String.format(Locale.ROOT, "%s · %s · %.1f blocks", disc, technique, flight.distance()); }
    }

    private Attempt earlier;
    private Attempt latest;
    private BukkitTask comparison;

    void record(String disc, String technique, PracticeResult flight) {
        earlier = latest;
        latest = new Attempt(disc, technique, flight);
    }

    String technique() { return latest == null ? "backhand" : latest.technique(); }
    boolean ready() { return earlier != null; }

    void show(Player player, Plugin plugin) {
        stop();
        var olderPath = earlier.flight().path();
        var newerPath = latest.flight().path();
        player.sendMessage(ChatColor.AQUA + "Earlier path · " + earlier.summary());
        player.sendMessage(ChatColor.GOLD + "Latest path · " + latest.summary());
        comparison = new BukkitRunnable() {
            private int frames;

            @Override public void run() {
                draw(player, olderPath, EARLIER);
                draw(player, newerPath, LATEST);
                if (++frames >= 12) stop();
            }
        }.runTaskTimer(plugin, 0, 10);
    }

    private static void draw(Player player, List<Location> path, Particle.DustOptions color) {
        int stride = Math.max(1, (path.size() + 31) / 32);
        for (int i = 0; i < path.size() - 1; i += stride) particle(player, path.get(i), color);
        particle(player, path.get(path.size() - 1), color);
    }

    private static void particle(Player player, Location point, Particle.DustOptions color) {
        player.spawnParticle(BukkitCompatibility.DUST, point, 1, 0, 0, 0, 0, color);
    }

    void stop() {
        if (comparison != null) comparison.cancel();
        comparison = null;
    }
}
