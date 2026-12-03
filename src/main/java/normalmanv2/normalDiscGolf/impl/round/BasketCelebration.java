package normalmanv2.normalDiscGolf.impl.round;

import normalmanv2.normalDiscGolf.impl.disc.DiscImpactEffects;
import normalmanv2.normalDiscGolf.impl.util.BukkitCompatibility;
import normalmanv2.normalDiscGolf.impl.util.Bounds;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;

final class BasketCelebration {
    private static final Particle.DustOptions GOLD = new Particle.DustOptions(Color.fromRGB(255, 203, 64), 1.45f);

    private BasketCelebration() {}

    static void beat(Location basket, boolean ace, int tick) {
        var world = basket.getWorld();
        switch (tick) {
            case 0 -> DiscImpactEffects.basket(basket);
            case 4 -> {
                world.playSound(basket, Sound.BLOCK_CHAIN_FALL, SoundCategory.PLAYERS, .65f, 1.55f);
                DiscImpactEffects.basketRing(basket, .95, .67);
            }
            case 8 -> {
                world.playSound(basket, Sound.BLOCK_IRON_TRAPDOOR_CLOSE, SoundCategory.PLAYERS, .36f, 1.22f);
                DiscImpactEffects.basketRing(basket, 1.3, .95);
                if (ace) {
                    world.spawnParticle(BukkitCompatibility.FIREWORK, basket.clone().add(0, 2.5, 0), 30, .2, .18, .2, .19);
                    ring(basket, 1.3, 2.45, GOLD);
                }
            }
            case 12, 16 -> {
                if (ace) ring(basket, 1.3 + (tick - 8) * .1, 2 + tick * .08, GOLD);
            }
        }
    }

    private static void ring(Location basket, double radius, double height, Particle.DustOptions color) {
        for (int i = 0; i < 12; i++) {
            double angle = i * Bounds.TAU / 12;
            var point = basket.clone().add(Math.cos(angle) * radius, height, Math.sin(angle) * radius);
            basket.getWorld().spawnParticle(BukkitCompatibility.DUST, point, 1, 0, 0, 0, 0, color);
        }
    }
}
