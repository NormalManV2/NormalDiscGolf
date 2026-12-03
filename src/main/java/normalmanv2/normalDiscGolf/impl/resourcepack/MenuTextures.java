package normalmanv2.normalDiscGolf.impl.resourcepack;

import normalmanv2.normalDiscGolf.impl.util.BukkitCompatibility;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;

import javax.imageio.ImageIO;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipOutputStream;

public final class MenuTextures {
    private static final int WIDTH = 176;
    private static final String MODEL_PATH = "gui/";
    private static final Map<Material, Icon> ICONS = icons();

    private enum Icon {
        CLUBHOUSE(0xccae76, "....#..|...###.|..#####|.######|#######|.##+##.|.##+##.", Material.SPRUCE_SIGN),
        CLOCK(0xf4c46d, "..###..|.#...#.|#..+..#|#..++.#|#.....#|.#...#.|..###..", Material.CLOCK),
        BASKET(0xa3e0b4, ".#####.|..#+#..|..#+#..|.+###+.|..###..|...#...|..###..", Material.TARGET, Material.IRON_BARS),
        BAG(0x8ecded, "..###..|.#+.+#.|.#####.|##+++##|##+.+##|#######|.#####.", Material.BUNDLE),
        COMPASS(0x91e0cd, "..###..|.##.+#.|##.++.#|#..+..#|#.++..#|.#.###.|..###..", Material.COMPASS),
        NAV(0xebce9c, "...#...|..###..|.+###+.|#######|.+###+.|..###..|...#...", Material.ARROW),
        ROUNDS(0x79deb4, "######.|#+++.##|#++...#|#######|#......|#......|###....", Material.EMERALD),
        BOOK(0xe3ce9d, "..#.#..|###.###|#++#++#|#+.#.+#|#++#++#|#######|..###..", Material.WRITTEN_BOOK, Material.WRITABLE_BOOK, Material.BOOK),
        CARD(0xefdcb2, ".#####.|.#+++##|.#++++#|.#+##+#|.#+##+#|.#++++#|.######", Material.PAPER),
        CREDIT(0xf4bc5b, "..###..|.#####.|##+####|##+++##|####+##|.#####.|..###..", Material.GOLD_NUGGET),
        MATCH(0xffcc78, "#.....#|##...##|.##.##.|..###..|..###..|.+#.#.+|#+...+#", Material.GOLD_INGOT),
        TEAM(0x92d5ff, "..#.#..|.##.##.|.+#.#+.|.......|.##.##.|#######|#######", Material.DIAMOND),
        DISC(0x99e6a8, ".......|..###..|.##+##.|#######|.#####.|..###..|.......", Material.SLIME_BALL, Material.LIME_DYE),
        TURN(0xf2a96b, ".###...|.#.##..|.+.###.|....###|.+.###.|.#.##..|.###...", Material.ORANGE_DYE),
        CRYSTAL(0xe4b6ff, "...#...|..#+#..|.##+##.|###++##|.##+##.|..###..|...#...", Material.AMETHYST_SHARD),
        STAR(0xf4b6e7, "...#...|...#...|..###..|#######|..###..|...#...|...#...", Material.FIREWORK_STAR, Material.EXPERIENCE_BOTTLE),
        FLAME(0xf8ac72, "...#...|..##...|..###..|.####..|.##+##.|##+++##|.#####.", Material.BLAZE_POWDER, Material.FIREWORK_ROCKET),
        PIN(0xeaa867, "#######|#+++++#|#+++++#|#######|#......|#......|###....", Material.GOLDEN_HELMET, Material.ENDER_EYE),
        IMAGE(0x9bcbec, "#######|#+++++#|#+#+++#|#+++#.#|#.###.#|#+++++#|#######", Material.PAINTING, Material.SPYGLASS),
        CLOSE(0xf09990, ".......|.#...#.|..#.#..|...#...|..#.#..|.#...#.|.......", Material.BARRIER),
        TREE(0x9fdf9c, "...#...|..###..|...#...|.#####.|...#...|#######|...+...", Material.SPRUCE_SAPLING, Material.GRASS_BLOCK),
        MOUNTAIN(0xbed5e7, "...#...|..#+#..|..#+##.|.##.#+#|.##.###|#######|#######", Material.SNOW_BLOCK),
        DESERT(0xe6aa7a, "...#...|...#+..|..###..|..###..|.#####.|#######|#######", Material.RED_SAND),
        ISLAND(0x8ad9d7, "...#...|..###..|.#....#|...#...|.#####.|#######|.+.+.+.", Material.HEART_OF_THE_SEA),
        NETHER(0xf59a93, ".#...#.|.##.##.|.#####.|#.+.+.#|#######|.#####.|..###..", Material.CRIMSON_FUNGUS),
        SKY(0xc3d1fa, "..###..|.#####.|#######|#######|.#####.|...+...|.......", Material.FEATHER),
        LOCK(0x9aa8ad, "..###..|..#.#..|..#.#..|.#####.|.##+##.|.##+##.|.#####.", Material.BLACK_STAINED_GLASS_PANE),
        UNDER_PAR(0x85dead, ".......|......#|.....##|#...##.|##.##..|.###...|..#....", Material.GREEN_STAINED_GLASS_PANE),
        EVEN_PAR(0xf4c46d, ".......|.#####.|.......|.......|.#####.|.......|.......", Material.YELLOW_STAINED_GLASS_PANE),
        OVER_PAR(0xf4a29e, ".......|...#...|...#...|.#####.|...#...|...#...|.......", Material.RED_STAINED_GLASS_PANE),
        UPCOMING(0x9eafa6, ".......|.......|.......|.#####.|.......|.......|.......", Material.GRAY_STAINED_GLASS_PANE),
        FAIRWAY(0x7ac9ab, "...#...|..###..|..#+#..|...+...|..+++..|.+++++.|#######", Material.MOSS_BLOCK),
        PUTT(0xa4d8f5, "....+#.|..+...#|.+.....|..###..|.##+##.|#######|.#####.", Material.LIGHT_BLUE_DYE),
        PENALTY(0xf09990, "...#...|..#+#..|..#+#..|.##+##.|.#####.|###+###|#######", Material.REDSTONE),
        LANDING(0x61ddc3, ".#...#.|##...##|.......|...+...|.......|##...##|.#...#.");

        private final int color;
        private final String pixels;
        private final NamespacedKey key = new NamespacedKey("ndg", MODEL_PATH + name().toLowerCase(Locale.ROOT));
        private final Material[] materials;

        Icon(int color, String pixels, Material... materials) {
            this.color = color;
            this.pixels = pixels;
            this.materials = materials;
        }
    }

    private MenuTextures() {}

    private static Map<Material, Icon> icons() {
        Map<Material, Icon> icons = new EnumMap<>(Material.class);
        for (Icon icon : Icon.values()) for (Material material : icon.materials) icons.put(material, icon);
        return icons;
    }

    public static ItemStack apply(ItemStack item, boolean textured) {
        if (item == null || !BukkitCompatibility.hasItemModels()) return item;
        Icon icon = ICONS.get(item.getType());
        if (icon == null) return item;
        var meta = item.getItemMeta();
        if (meta == null) return item;
        NamespacedKey current = BukkitCompatibility.itemModel(meta);
        boolean menuIcon = current != null && "ndg".equals(current.getNamespace()) && current.getKey().startsWith(MODEL_PATH);
        if (current != null && !menuIcon) return item;
        NamespacedKey model = textured ? icon.key : null;
        if (java.util.Objects.equals(current, model)) return item;
        BukkitCompatibility.itemModel(meta, model);
        ItemStack updated = item.clone();
        updated.setItemMeta(meta);
        return updated;
    }

    static void write(ZipOutputStream zip) throws IOException {
        var providers = new ArrayList<String>();
        // Chest titles start at x=8. Move to x=0 for the bitmap, then return to x=12 for readable text.
        providers.add("{\"type\":\"space\",\"advances\":{\"%s\":-8,\"%s\":%d}}"
                .formatted(MenuSkin.LEFT, MenuSkin.LABEL, 12 - (WIDTH + 1)));
        for (MenuSkin skin : MenuSkin.values()) {
            String path = "gui/panel/" + skin.id() + ".png";
            int height = 18 + skin.rows() * 18;
            providers.add("""
                    {"type":"bitmap","file":"ndg:%s","ascent":13,"height":%d,"chars":["%s"]}
                    """.formatted(path, height, skin.glyph()).strip());
            png(zip, "assets/ndg/", path, panel(skin, height, false));
        }
        for (RoundHudSkin badge : RoundHudSkin.values()) {
            String path = "gui/hud/" + badge.name().toLowerCase(Locale.ROOT) + ".png";
            providers.add("""
                    {"type":"bitmap","file":"ndg:%s","ascent":8,"height":10,"chars":["%s"]}
                    """.formatted(path, badge.glyph()).strip());
            png(zip, "assets/ndg/", path, hudBadge(switch (badge) {
                case BANNER -> Icon.CLUBHOUSE;
                case HOLE -> Icon.ROUNDS;
                case DISTANCE -> Icon.BASKET;
                case STROKES -> Icon.CARD;
                case SCORE -> Icon.STAR;
                case TURN -> Icon.NAV;
                case TIME -> Icon.CLOCK;
                case STANDINGS -> Icon.MATCH;
                case DISC -> Icon.DISC;
                case ANGLE -> Icon.TURN;
                case WIND -> Icon.COMPASS;
                case LANDING -> Icon.LANDING;
                case HAZARD -> Icon.PENALTY;
            }));
        }
        String meterPath = "gui/hud/shot_meters.png";
        providers.add("""
                {"type":"bitmap","file":"ndg:%s","ascent":8,"height":9,"chars":["%s"]}
                """.formatted(meterPath, ShotMeterSkin.CELLS).strip());
        png(zip, "assets/ndg/", meterPath, shotMeterCells());
        ResourcePackExport.entry(zip, "assets/minecraft/font/default.json",
                "{\"providers\":[" + String.join(",", providers) + "]}");
        for (Icon icon : Icon.values()) {
            if (icon.materials.length == 0) continue;
            String model = icon.key.getKey();
            png(zip, "assets/ndg/", "item/" + model + ".png", iconTexture(icon));
            ResourcePackExport.entry(zip, "assets/ndg/models/item/" + model + ".json",
                    "{\"parent\":\"minecraft:item/generated\",\"textures\":{\"layer0\":\"ndg:item/" + model + "\"}}");
            ResourcePackExport.entry(zip, "assets/ndg/items/" + model + ".json",
                    "{\"model\":{\"type\":\"minecraft:model\",\"model\":\"ndg:item/" + model + "\"}}");
        }
    }

    static void writeShaderIcons(ZipOutputStream zip) throws IOException {
        String root = NativeDiscShaders.ROOT + "assets/ndg/";
        for (MenuSkin skin : MenuSkin.values()) {
            int height = 18 + skin.rows() * 18;
            png(zip, root, "gui/panel/" + skin.id() + ".png", panel(skin, height, true));
        }
        for (Icon icon : Icon.values()) {
            if (icon.materials.length == 0) continue;
            String model = icon.key.getKey();
            int frames = 12;
            BufferedImage accent = new BufferedImage(32, 32 * frames, BufferedImage.TYPE_INT_ARGB);
            Graphics2D art = accent.createGraphics();
            for (int frame = 0; frame < frames; frame++) {
                rect(art, icon.color, 7, 26, 18, 2);
                if (frame < 9) rect(art, blend(icon.color, 0xfff0cb, .7), 7 + frame * 2, 26, 2, 1);
                art.translate(0, 32);
            }
            art.dispose();
            png(zip, root, "item/" + model + "_accent.png", accent);
            ResourcePackExport.entry(zip, root + "textures/item/" + model + "_accent.png.mcmeta",
                    "{\"animation\":{\"frametime\":3,\"interpolate\":true}}");
            ResourcePackExport.entry(zip, root + "models/item/" + model + ".json", """
                    {"parent":"minecraft:item/generated","textures":{"layer0":"ndg:item/%1$s","layer1":"ndg:item/%1$s_accent"}}
                    """.formatted(model));
            ResourcePackExport.entry(zip, root + "items/" + model + ".json", """
                    {"model":{"type":"minecraft:model","model":"ndg:item/%s","tints":[
                      {"type":"minecraft:constant","value":16777215},{"type":"minecraft:constant","value":%d}]}}
                    """.formatted(model, NativeDiscShaders.MENU_TINT));
        }
    }

    private static BufferedImage panel(MenuSkin skin, int height, boolean solidWells) {
        var image = new BufferedImage(WIDTH, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D art = image.createGraphics();
        int accent = skin.accent();
        rect(art, 0x0b1315, 0, 0, WIDTH, height);
        rect(art, blend(0x344349, accent, .22), 1, 1, WIDTH - 2, height - 2);
        rect(art, 0x142024, 2, 2, WIDTH - 4, height - 4);
        for (int y = 3; y <= 15; y++)
            rect(art, blend(0x17262a, accent, .34 - y * .012), 3, y, WIDTH - 6, 1);
        rect(art, accent, 3, 3, 2, 13);
        rect(art, blend(0x142024, accent, .55), 5, 16, WIDTH - 10, 1);
        for (int row = 0; row < skin.rows(); row++) {
            for (int col = 0; col < 9; col++) {
                int x = 8 + col * 18;
                int y = 18 + row * 18;
                int edge = blend(0x29373b, accent, row == skin.rows() - 1 ? .26 : .12);
                rect(art, edge, x - 1, y, 1, 17);
                rect(art, edge, x, y + 16, 16, 1);
                if (solidWells) {
                    double tone = row == skin.rows() - 1 ? .15 : .055;
                    rect(art, blend(0x0c151b, accent, tone), x, y, 16, 16);
                    rect(art, blend(0x122128, accent, tone), x, y + 15, 16, 1);
                }
            }
        }
        rect(art, accent, WIDTH - 10, 7, 4, 4);
        // Other clients can use a different title draw order, so their wells expose the vanilla slots.
        if (!solidWells) {
            art.setComposite(AlphaComposite.Clear);
            for (int row = 0; row < skin.rows(); row++) for (int col = 0; col < 9; col++)
                art.fillRect(8 + col * 18, 18 + row * 18, 16, 16);
        }
        art.dispose();
        return image;
    }

    private static BufferedImage iconTexture(Icon icon) {
        var image = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
        Graphics2D art = image.createGraphics();
        rect(art, 0x0b1315, 3, 1, 26, 30);
        rect(art, 0x0b1315, 1, 3, 30, 26);
        for (int y = 3; y <= 28; y++)
            rect(art, blend(0x17252b, icon.color, .30 - (y - 3) * .008), 3, y, 26, 1);
        rect(art, blend(0x17252b, icon.color, .36), 4, 3, 24, 1);
        paintSymbol(art, icon, 9, 7, 2);
        iconAccent(art, icon);
        art.dispose();
        return image;
    }

    private static void iconAccent(Graphics2D art, Icon icon) {
        rect(art, icon.color, 7, 26, 18, 2);
        rect(art, 0xfff0cb, 7, 26, 5, 1);
    }

    private static int blend(int base, int accent, double amount) {
        int red = (int) (((base >> 16) & 255) * (1 - amount) + ((accent >> 16) & 255) * amount);
        int green = (int) (((base >> 8) & 255) * (1 - amount) + ((accent >> 8) & 255) * amount);
        int blue = (int) ((base & 255) * (1 - amount) + (accent & 255) * amount);
        return red << 16 | green << 8 | blue;
    }

    private static BufferedImage hudBadge(Icon icon) {
        var image = new BufferedImage(11, 10, BufferedImage.TYPE_INT_ARGB);
        Graphics2D art = image.createGraphics();
        rect(art, 0x344e45, 0, 0, 11, 10);
        rect(art, 0x172725, 1, 1, 9, 8);
        paintSymbol(art, icon, 2, 1, 1);
        art.dispose();
        return image;
    }

    private static void paintSymbol(Graphics2D art, Icon icon, int left, int top, int size) {
        String[] rows = icon.pixels.split("\\|");
        for (int y = 0; y < rows.length; y++) for (int x = 0; x < rows[y].length(); x++) {
            char pixel = rows[y].charAt(x);
            if (pixel != '.') rect(art, pixel == '+' ? 0xfff2ce : icon.color, left + size * x, top + size * y, size, size);
        }
    }

    private static BufferedImage shotMeterCells() {
        int width = 5;
        var image = new BufferedImage(width * ShotMeterSkin.CELLS.length(), 9, BufferedImage.TYPE_INT_ARGB);
        Graphics2D art = image.createGraphics();
        int[] face = {0x263b42, 0x4ecdb6, 0x34444a, 0x72cc75, 0x34444a, 0x72cc75};
        for (int cell = 0; cell < face.length; cell++) {
            int x = cell * width;
            rect(art, 0x132529, x, 2, width, 5);
            rect(art, face[cell], x, 3, width, 3);
            if (cell == 1 || cell == 3 || cell == 5) {
                rect(art, cell == 1 ? 0xa8f6df : 0xb9f6aa, x, 2, width, 1);
            }
            if (cell >= 4) {
                rect(art, 0x182b2d, x + 1, 0, 3, 2);
                rect(art, 0x182b2d, x + 1, 7, 3, 2);
                rect(art, 0xfff4d4, x + 2, 0, 1, 9);
            }
        }
        art.dispose();
        return image;
    }

    private static void rect(Graphics2D art, int color, int x, int y, int width, int height) {
        art.setColor(new Color(color));
        art.fillRect(x, y, width, height);
    }

    private static void png(ZipOutputStream zip, String root, String path, BufferedImage image) throws IOException {
        var output = new ByteArrayOutputStream();
        ImageIO.write(image, "png", output);
        ResourcePackExport.entry(zip, root + "textures/" + path, output.toByteArray());
    }
}
