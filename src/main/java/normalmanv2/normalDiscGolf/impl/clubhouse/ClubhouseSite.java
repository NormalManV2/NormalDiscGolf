package normalmanv2.normalDiscGolf.impl.clubhouse;

import org.bukkit.ChatColor;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.util.BoundingBox;

import static normalmanv2.normalDiscGolf.impl.clubhouse.ClubhouseDisplays.Station.*;
import static normalmanv2.normalDiscGolf.impl.clubhouse.ClubhouseDisplays.Style.*;

record ClubhouseSite(World world, int x, int y, int z) {
    private static final int HALF_WIDTH = 12;
    private static final int LENGTH = 24;
    private static final int BASKET_Z = 20;
    private static final int MAX_ENTRANCE_STEPS = 12;
    private static final PracticeTee[] PUTTS = {PracticeTee.PUTT_4, PracticeTee.PUTT_8, PracticeTee.PUTT_12};

    static ClubhouseSite find(World world) {
        var spawn = world.getSpawnLocation();
        ClubhouseSite fallback = null;
        for (int[] offset : new int[][]{{0, 18}, {30, -5}, {-30, -5}, {0, -42}}) {
            int x = spawn.getBlockX() + offset[0], z = spawn.getBlockZ() + offset[1];
            if (!world.getWorldBorder().isInside(new Location(world, x - HALF_WIDTH, spawn.getY(), z))
                    || !world.getWorldBorder().isInside(new Location(world, x + HALF_WIDTH, spawn.getY(), z + LENGTH))) continue;
            int y = world.getMinHeight();
            for (int dx = -HALF_WIDTH; dx <= HALF_WIDTH; dx++) for (int dz = 0; dz <= LENGTH; dz++)
                y = Math.max(y, world.getHighestBlockYAt(x + dx, z + dz, HeightMap.WORLD_SURFACE) + 1);
            if (y + 7 >= world.getMaxHeight()) continue;
            var candidate = new ClubhouseSite(world, x, y, z);
            if (candidate.entranceDepth() > 0) return candidate;
            if (fallback == null) fallback = candidate;
        }
        return fallback;
    }

    void build() {
        int entranceDepth = entranceDepth();
        for (int dx = -HALF_WIDTH; dx <= HALF_WIDTH; dx++) for (int dz = 0; dz <= LENGTH; dz++) {
            boolean edge = Math.abs(dx) == HALF_WIDTH || dz == 0 || dz == LENGTH;
            Material floor = edge ? Material.MOSSY_STONE_BRICKS : dz < 7 ? Material.SPRUCE_PLANKS
                    : Math.abs(dx) < 7 ? Material.MOSS_BLOCK : Material.GRASS_BLOCK;
            place(dx, 0, dz, floor);
            if (edge && !(entranceDepth > 0 && dz == 0 && Math.abs(dx) < 2))
                place(dx, 1, dz, Material.SPRUCE_FENCE);
        }
        for (int side : new int[]{-HALF_WIDTH, HALF_WIDTH}) for (int dz : new int[]{0, 12, LENGTH}) {
            for (int dy = -1; dy >= -12 && y + dy >= world.getMinHeight() && block(side, dy, dz).isEmpty(); dy--)
                place(side, dy, dz, Material.SPRUCE_LOG);
        }
        buildEntrance(entranceDepth);

        counter(-8, Material.DARK_OAK_PLANKS);
        counter(8, Material.OAK_PLANKS);
        place(0, 1, 5, Material.STRIPPED_SPRUCE_WOOD);

        for (var tee : PUTTS) {
            int dz = BASKET_Z - tee.distance();
            for (int dx = -1; dx <= 1; dx++) set(dx, 0, dz, Material.SMOOTH_STONE);
        }

        set(0, 0, BASKET_Z, Material.GREEN_TERRACOTTA);
        place(0, 1, BASKET_Z, Material.IRON_BARS);
        place(0, 2, BASKET_Z, Material.CHAIN);
        place(0, 3, BASKET_Z, Material.YELLOW_CONCRETE);
        for (int[] arm : new int[][]{{-1, 0}, {1, 0}, {0, -1}, {0, 1}}) {
            place(arm[0], 1, BASKET_Z + arm[1], Material.IRON_TRAPDOOR);
            place(arm[0], 3, BASKET_Z + arm[1], Material.YELLOW_STAINED_GLASS);
        }
        for (int side : new int[]{-1, 1}) for (int dz : new int[]{9, 15, 22}) {
            place(side * 9, 1, dz, Material.MOSSY_COBBLESTONE_WALL);
            place(side * 9, 2, dz, Material.LANTERN);
            place(side * 10, 1, dz, Material.AZALEA);
            place(side * 10, 1, dz - 1, Material.FERN);
        }
    }

    private int entranceDepth() {
        for (int step = 1; step <= MAX_ENTRANCE_STEPS; step++) {
            if (y - step < world.getMinHeight()
                    || !world.getWorldBorder().isInside(new Location(world, x + .5, y - step, z - step + .5))) break;
            Block tread = block(0, -step, -step);
            if (!tread.getRelative(BlockFace.UP).isEmpty() || !tread.getRelative(0, 2, 0).isEmpty()) break;
            if (tread.getType().isSolid()) return step;
            if (!tread.isEmpty()) break;
        }
        return 0;
    }

    private void buildEntrance(int depth) {
        var stairs = (Stairs) Material.SPRUCE_STAIRS.createBlockData();
        stairs.setFacing(BlockFace.SOUTH);
        for (int step = depth - 1; step >= 1; step--) {
            for (int dx = -1; dx <= 1; dx++) {
                Block tread = block(dx, -step, -step);
                if (tread.isEmpty() && tread.getRelative(BlockFace.UP).isEmpty()
                        && tread.getRelative(0, 2, 0).isEmpty()) tread.setBlockData(stairs, false);
            }
        }
        for (int side : new int[]{-2, 2}) {
            place(side, 2, 0, Material.SPRUCE_FENCE);
            place(side, 3, 0, Material.LANTERN);
        }
    }

    private void counter(int center, Material timber) {
        for (int dx = -2; dx <= 2; dx++) place(center + dx, 1, 3, timber);
        for (int side : new int[]{-2, 2}) for (int dy = 2; dy <= 4; dy++)
            place(center + side, dy, 4, Material.STRIPPED_SPRUCE_LOG);
        for (int dx = -3; dx <= 3; dx++) for (int dz = 2; dz <= 6; dz++)
            place(center + dx, dz == 2 || dz == 6 ? 4 : 5, dz, Material.SPRUCE_SLAB);
        place(center, 1, 4, Material.BARREL);
        place(center - 2, 2, 3, Material.LANTERN);
    }

    void addDisplays(ClubhouseDisplays displays) {
        ClubhouseDisplays.removeLegacySign(block(-8, 2, 3), "Pro Shop");
        ClubhouseDisplays.removeLegacySign(block(8, 2, 3), "Daily Course");
        ClubhouseDisplays.removeLegacySign(block(10, 1, 4), "Daily Top 3");
        ClubhouseDisplays.removeLegacySign(block(0, 2, 5), "Putting Green");

        displays.add(new ClubhouseDisplays.Panel(at(.5, 3.9, 2.25), 4.9f, .64f, 1.7f, 1, GOLD,
                "PARKLAND CLUBHOUSE", "", null, null));
        displays.add(new ClubhouseDisplays.Panel(at(-7.5, 2.06, 3.20), 3.5f, 1.28f, 1.55f, .92f, GOLD,
                "PRO SHOP", ChatColor.WHITE + "Rotating discs & gear\n" + ChatColor.YELLOW + "Right-click to shop", SHOP, null));
        displays.add(new ClubhouseDisplays.Panel(at(8.5, 2.06, 3.20), 3.5f, 1.70f, 1.25f, .88f, AQUA,
                "DAILY LEADERBOARD", ChatColor.GRAY + "No scores yet\n" + ChatColor.AQUA + "Right-click for standings", DAILY, null));

        kiosk(displays, 4.25, AQUA, "COURSE LIBRARY", "Find a saved layout", LIBRARY);
        kiosk(displays, .5, GREEN, "PRACTICE", "Putting & practice lanes", PRACTICE);
        kiosk(displays, -3.25, GOLD, "PLAY A ROUND", "Browse round lobbies", QUEUE);

        for (var tee : PUTTS) {
            int dz = BASKET_Z - tee.distance();
            String label = tee.distance() + " blocks";
            ClubhouseDisplays.removeLegacySign(block(2, 1, dz), label);
            displays.add(new ClubhouseDisplays.Panel(at(2.5, 1.26, dz + .25), 1.85f, .73f, .92f, .65f, GREEN,
                    label, ChatColor.WHITE + "Right-click to aim", PRACTICE, tee));
        }
    }

    private void kiosk(ClubhouseDisplays displays, double dx, ClubhouseDisplays.Style style, String title,
                       String body, ClubhouseDisplays.Station station) {
        displays.add(new ClubhouseDisplays.Panel(at(dx, 2.06, 5.20), 2.72f, 1.10f, 1.04f, .82f, style,
                title, ChatColor.WHITE + body + "\n" + style.heading() + "Right-click to open", station, null));
    }

    private void place(int dx, int dy, int dz, Material material) {
        Block block = block(dx, dy, dz);
        if (block.isEmpty()) block.setType(material, false);
    }

    private void set(int dx, int dy, int dz, Material material) {
        Block block = block(dx, dy, dz);
        if (block.getType() == Material.MOSS_BLOCK) block.setType(material, false);
    }

    private Block block(int dx, int dy, int dz) { return world.getBlockAt(x + dx, y + dy, z + dz); }
    private Location at(double dx, double dy, double dz) { return new Location(world, x + dx, y + dy, z + dz); }

    Location entrance() { return new Location(world, x + .5, y + 1, z + 1.5, 0, 0); }
    Location tee(int distance) { return new Location(world, x + .5, y + 1, z + BASKET_Z - distance + .5, 0, 0); }
    Location basket() { return new Location(world, x + .5, y + 1.9, z + BASKET_Z + .5); }
    BoundingBox flightBounds() { return new BoundingBox(x - 11, y, z + 7, x + 12, y + 10, z + LENGTH); }

    boolean owns(Block block) {
        return block.getWorld().equals(world) && Math.abs(block.getX() - x) <= HALF_WIDTH
                && block.getY() >= y && block.getY() <= y + 5 && block.getZ() >= z && block.getZ() <= z + LENGTH;
    }

}
