package normalmanv2.normalDiscGolf.impl.clubhouse;

import normalmanv2.normalDiscGolf.impl.util.BukkitCompatibility;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Sign;
import org.bukkit.block.data.Rotatable;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.util.BoundingBox;

record PracticeLaneSite(PracticeTee lane, World world, int x, int y, int z) {
    private static final int TEE_Z = 4;
    private static final int FLIGHT_HEIGHT = 24;

    private boolean wooded() { return lane == PracticeTee.GAP; }
    private int width() { return wooded() ? 10 : 12; }
    private int length() { return TEE_Z + lane.distance() + 8; }

    static PracticeLaneSite find(ClubhouseSite clubhouse, PracticeTee lane) {
        var world = clubhouse.world();
        int side = lane == PracticeTee.DRIVE ? -1 : 1;
        for (int offset : new int[]{28, 44}) {
            var between = new PracticeLaneSite(lane, world, clubhouse.x() + side * offset, clubhouse.y(), clubhouse.z());
            if (!between.insideBorder()) continue;
            int y = world.getMinHeight();
            for (int dx = -between.width(); dx <= between.width(); dx++) {
                for (int dz = 0; dz <= between.length(); dz++) {
                    y = Math.max(y, world.getHighestBlockYAt(between.x + dx, between.z + dz, HeightMap.WORLD_SURFACE) + 1);
                }
            }
            var result = new PracticeLaneSite(lane, world, between.x, y, between.z);
            if (result.fits()) return result;
        }
        return null;
    }

    boolean fits() { return y >= world.getMinHeight() && y + FLIGHT_HEIGHT < world.getMaxHeight() && insideBorder(); }

    private boolean insideBorder() {
        return world.getWorldBorder().isInside(new Location(world, x - width(), y, z))
                && world.getWorldBorder().isInside(new Location(world, x + width() + 1, y, z + length() + 1));
    }

    Location tee() { return new Location(world, x + .5, y + 1, z + TEE_Z + .5, 0, 0); }
    Location basket() { return new Location(world, x + .5, y + 1.9, z + TEE_Z + lane.distance() + .5); }
    BoundingBox flightBounds() {
        return new BoundingBox(x - width(), y, z, x + width() + 1, y + FLIGHT_HEIGHT, z + length() + 1);
    }

    void build() {
        int target = TEE_Z + lane.distance();
        for (int dx = -width(); dx <= width(); dx++) for (int dz = 0; dz <= length(); dz++) {
            boolean edge = Math.abs(dx) == width() || dz == 0 || dz == length();
            boolean pad = Math.abs(dx) <= 1 && Math.abs(dz - TEE_Z) <= 1;
            boolean green = Math.abs(dx) <= 3 && Math.abs(dz - target) <= 3;
            Material floor = edge ? Material.MOSSY_STONE_BRICKS : pad ? Material.SMOOTH_STONE
                    : green ? Material.MOSS_BLOCK : wooded() && Math.abs(dx) >= 4 ? Material.PODZOL : Material.GRASS_BLOCK;
            if (!wooded() && Math.abs(dx) >= 8 && dz > TEE_Z && (dz - TEE_Z) % 24 == 0 && !edge)
                floor = Material.WHITE_CONCRETE;
            place(dx, 0, dz, floor);
            if (edge) place(dx, 1, dz, Material.SPRUCE_FENCE);
        }
        for (int dx : new int[]{-width(), width()}) for (int dz = 0; dz <= length(); dz += 12) {
            for (int dy = -1; dy >= -20 && y + dy >= world.getMinHeight() && block(dx, dy, dz).isEmpty(); dy--)
                place(dx, dy, dz, Material.SPRUCE_LOG);
            place(dx, 2, dz, Material.LANTERN);
        }
        place(0, 1, target, Material.IRON_BARS);
        place(0, 2, target, Material.CHAIN);
        place(0, 3, target, Material.YELLOW_CONCRETE);
        for (int dx : new int[]{-1, 1}) place(dx, 3, target, Material.YELLOW_STAINED_GLASS);
        sign(2, TEE_Z, wooded() ? "Wooded Gap" : "Driving Lane", lane.distance() + " blocks",
                "Right-click", "to aim again");
        if (wooded()) {
            for (int[] tree : new int[][]{{-6, 9}, {6, 11}, {-3, 18}, {3, 18}, {-7, 27}, {7, 33}, {-5, 39}})
                tree(tree[0], tree[1]);
            for (int dx = -2; dx <= 2; dx++) leaf(dx, 5, 18);
        } else {
            for (int distance : new int[]{24, 48, 72})
                sign(8, TEE_Z + distance, distance + " blocks", "", "", "");
        }
    }

    private void tree(int x, int z) {
        for (int dy = 1; dy <= 6; dy++) place(x, dy, z, Material.SPRUCE_LOG);
        for (int dy = 5; dy <= 8; dy++) {
            int radius = dy <= 6 ? 2 : dy == 7 ? 1 : 0;
            for (int dx = -radius; dx <= radius; dx++) for (int dz = -radius; dz <= radius; dz++)
                if (Math.abs(dx) + Math.abs(dz) <= radius + 1) leaf(x + dx, dy, z + dz);
        }
    }

    private void leaf(int dx, int dy, int dz) {
        Block block = block(dx, dy, dz);
        if (!block.isEmpty()) return;
        var leaves = (Leaves) Material.SPRUCE_LEAVES.createBlockData();
        leaves.setPersistent(true);
        block.setBlockData(leaves, false);
    }

    private void sign(int dx, int dz, String... lines) {
        Block block = block(dx, 1, dz);
        if (!block.isEmpty()) return;
        block.setType(Material.SPRUCE_SIGN, false);
        var rotation = (Rotatable) block.getBlockData();
        rotation.setRotation(BlockFace.NORTH);
        block.setBlockData(rotation, false);
        if (block.getState() instanceof Sign sign) {
            for (int i = 0; i < lines.length; i++) sign.setLine(i, lines[i]);
            BukkitCompatibility.setWaxed(sign, true);
            sign.update(false, false);
        }
    }

    boolean owns(Block block) {
        return block.getWorld().equals(world) && Math.abs(block.getX() - x) <= width()
                && block.getY() >= y && block.getY() <= y + 8 && block.getZ() >= z && block.getZ() <= z + length();
    }

    boolean isTeeSign(Block block) {
        return block.getWorld().equals(world) && block.getType() == Material.SPRUCE_SIGN
                && block.getX() == x + 2 && block.getY() == y + 1 && block.getZ() == z + TEE_Z;
    }

    private void place(int dx, int dy, int dz, Material material) {
        Block block = block(dx, dy, dz);
        if (block.isEmpty()) block.setType(material, false);
    }

    private Block block(int dx, int dy, int dz) { return world.getBlockAt(x + dx, y + dy, z + dz); }
}
