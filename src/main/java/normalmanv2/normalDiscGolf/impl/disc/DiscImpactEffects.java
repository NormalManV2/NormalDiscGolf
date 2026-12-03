package normalmanv2.normalDiscGolf.impl.disc;

import normalmanv2.normalDiscGolf.impl.util.BukkitCompatibility;
import org.bukkit.ChatColor;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;

public final class DiscImpactEffects {
    private static final Particle.DustOptions SKIP = tint(FlightPalette.CONTACT, 1.05f);
    private static final Particle.DustOptions BARK = tint(0xd0935b, 1.05f);
    private static final Particle.DustOptions LIE = tint(FlightPalette.LIE, .85f);
    private static final Particle.DustOptions CHAINS = tint(FlightPalette.BASKET, 1.05f);

    private DiscImpactEffects() {}

    static void contact(Player player, Location previous, DiscTrajectory.Step step, boolean legalLanding) {
        Location point = step.location();
        var struck = step.solidContact();
        boolean tree = struck != null && (step.impact() == GroundPhysics.Impact.TREE_KICK
                || step.finished() && (step.motion() == GroundPhysics.Motion.AIR || struck.face() != BlockFace.UP)
                && (GroundPhysics.isTrunk(struck.material()) || struck.material().name().endsWith("_LEAVES")));
        if (tree) {
            treeHit(point, struck.face(), struck.material());
            player.sendMessage(ChatColor.GRAY + (step.finished() ? "Tree hit" : "Tree kick"));
            return;
        }
        switch (step.impact()) {
            case SKIP -> {
                skip(previous, point);
                player.sendMessage(ChatColor.GRAY + "Ground skip");
            }
            case ROLL -> {
                point.getWorld().playSound(point, Sound.BLOCK_GRASS_STEP, SoundCategory.PLAYERS, .5f, 1.5f);
                player.sendMessage(ChatColor.GRAY + "Disc is rolling");
            }
            case NONE, SLIDE -> {}
        }
        if (legalLanding && step.finished() && !step.goal() && !step.hazard() && !step.reachedLimit() && !step.expiredInAir()
                && (step.motion() != GroundPhysics.Motion.AIR || struck != null && struck.face() == BlockFace.UP))
            landing(point);
    }

    private static void skip(Location previous, Location impact) {
        double heading = Math.atan2(impact.getZ() - previous.getZ(), impact.getX() - previous.getX());
        for (int i = -3; i <= 3; i++) {
            double angle = heading + .28 * i;
            dust(impact.clone().add(.85 * Math.cos(angle), .1, .85 * Math.sin(angle)), SKIP);
        }
        var world = impact.getWorld();
        world.spawnParticle(Particle.CRIT, impact.clone().add(0, .12, 0), 5, .15, .06, .15, .035);
        world.playSound(impact, Sound.BLOCK_STONE_HIT, SoundCategory.PLAYERS, .6f, 1.65f);
    }

    private static void treeHit(Location impact, BlockFace face, Material material) {
        var outward = face == null ? BlockFace.SELF.getDirection() : face.getDirection();
        Location center = impact.clone().add(outward.multiply(.18));
        var world = center.getWorld();
        world.spawnParticle(BukkitCompatibility.BLOCK_PARTICLE, center, 10, .18, .34, .18, .15, material.createBlockData());
        world.spawnParticle(BukkitCompatibility.DUST, center, 6, .14, .37, .14, 0, BARK);
        world.playSound(center, Sound.BLOCK_WOOD_HIT, SoundCategory.PLAYERS, .7f, .85f);
    }

    private static void landing(Location at) {
        Location center = at.clone().add(0, .14, 0);
        dust(center, LIE);
        for (int x = -1; x <= 1; x += 2) for (int z = -1; z <= 1; z += 2) {
            dust(center.clone().add(.57 * x, 0, .34 * z), LIE);
            dust(center.clone().add(.34 * x, 0, .57 * z), LIE);
        }
    }

    public static void basket(Location basket) {
        var world = basket.getWorld();
        world.playSound(basket, Sound.BLOCK_CHAIN_HIT, SoundCategory.PLAYERS, .9f, 1.3f);
        world.spawnParticle(Particle.ELECTRIC_SPARK, basket.clone().add(0, .25, 0), 12, .28, .37, .28, .045, null, true);
        basketRing(basket, .64, .30);
    }

    public static void basketRing(Location basket, double radius, double height) {
        for (int i = 0; i < 12; i++) {
            double angle = i * Math.PI / 6;
            dust(basket.clone().add(Math.cos(angle) * radius, height, Math.sin(angle) * radius), CHAINS);
        }
    }

    private static Particle.DustOptions tint(int rgb, float size) {
        return new Particle.DustOptions(Color.fromRGB(rgb), size);
    }

    private static void dust(Location at, Particle.DustOptions tint) {
        at.getWorld().spawnParticle(BukkitCompatibility.DUST, at, 1, 0, 0, 0, 0, tint, true);
    }
}
