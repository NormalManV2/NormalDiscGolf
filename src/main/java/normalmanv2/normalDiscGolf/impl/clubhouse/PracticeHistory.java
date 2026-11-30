package normalmanv2.normalDiscGolf.impl.clubhouse;

import normalmanv2.normalDiscGolf.impl.disc.DiscFlightEngine.PracticeResult;
import normalmanv2.normalDiscGolf.impl.disc.DiscModel;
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
    private record Attempt(DiscModel disc, String technique, PracticeResult flight) {
        String summary() {
            return String.format(Locale.ROOT, "%s · %s · %.1f blocks", disc.displayName(), technique, flight.distance());
        }

        String finish(Location basket) {
            if (flight.goal()) return "basket";
            Location end = flight.path().get(flight.path().size() - 1);
            return String.format(Locale.ROOT, "%.1f blocks from the basket",
                    Math.hypot(end.getX() - basket.getX(), end.getZ() - basket.getZ()));
        }
    }

    private final DiscModel offer;
    private Attempt earlier;
    private Attempt latest;
    private Attempt loaner;
    private Attempt packed;
    private BukkitTask comparison;

    PracticeHistory(DiscModel offer) { this.offer = offer; }

    DiscModel offer() { return offer; }

    void record(DiscModel disc, String technique, PracticeResult flight) {
        earlier = latest;
        latest = new Attempt(disc, technique, flight);
        if (offer == null) return;
        if (offer.equals(disc)) loaner = latest;
        else packed = latest;
    }

    String technique() { return latest == null ? "backhand" : latest.technique(); }
    boolean ready() { return offer == null ? earlier != null : loaner != null && packed != null; }

    void show(Player player, Plugin plugin, Location basket) {
        stop();
        if (offer == null) {
            player.sendMessage(ChatColor.AQUA + "Earlier path · " + earlier.summary());
            player.sendMessage(ChatColor.GOLD + "Latest path · " + latest.summary());
        } else {
            player.sendMessage(ChatColor.AQUA + "Shop path · " + loaner.summary() + " · " + loaner.finish(basket));
            player.sendMessage(ChatColor.GOLD + "Bag path · " + packed.summary() + " · " + packed.finish(basket));
        }
        var aquaPath = (offer == null ? earlier : loaner).flight().path();
        var goldPath = (offer == null ? latest : packed).flight().path();
        comparison = new BukkitRunnable() {
            private int frames;

            @Override public void run() {
                draw(player, aquaPath, EARLIER);
                draw(player, goldPath, LATEST);
                if (offer != null) {
                    markFinish(player, aquaPath, EARLIER);
                    markFinish(player, goldPath, LATEST);
                }
                if (++frames >= 12) stop();
            }
        }.runTaskTimer(plugin, 0, 10);
    }

    private static void draw(Player player, List<Location> path, Particle.DustOptions color) {
        int stride = Math.max(1, (path.size() + 31) / 32);
        for (int i = 0; i < path.size() - 1; i += stride) particle(player, path.get(i), color);
        particle(player, path.get(path.size() - 1), color);
    }

    private static void markFinish(Player player, List<Location> path, Particle.DustOptions color) {
        Location mark = path.get(path.size() - 1).clone();
        for (int i = 0; i < 3; i++) particle(player, mark.add(0, .25, 0), color);
    }

    private static void particle(Player player, Location point, Particle.DustOptions color) {
        player.spawnParticle(BukkitCompatibility.DUST, point, 1, 0, 0, 0, 0, color);
    }

    void stop() {
        if (comparison != null) comparison.cancel();
        comparison = null;
    }
}
