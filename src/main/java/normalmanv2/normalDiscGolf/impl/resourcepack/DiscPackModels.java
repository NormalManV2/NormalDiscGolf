package normalmanv2.normalDiscGolf.impl.resourcepack;

import normalmanv2.normalDiscGolf.api.disc.DiscType;
import normalmanv2.normalDiscGolf.impl.disc.DiscModel;
import normalmanv2.normalDiscGolf.impl.disc.DiscCatalog;
import normalmanv2.normalDiscGolf.impl.disc.DiscAppearance;
import normalmanv2.normalDiscGolf.impl.disc.ArcadeDisc;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipOutputStream;

final class DiscPackModels {
    private static final double SLICE_DEPTH = .5;
    private static final double WIDTH_INCREMENT = .125;

    private DiscPackModels() {}

    static void write(ZipOutputStream zip, DiscCatalog catalog) throws IOException {
        for (DiscModel disc : models(catalog)) {
            String id = disc.id();
            modelEntry(zip, id, id);
            CustomDiscAssets custom = catalog.assets(disc);
            if (custom != null) {
                custom.write(zip, id);
                continue;
            }
            DiscAppearance colors = disc.appearance();
            boolean starterDriver = id.equals(DiscModel.STARTER_DRIVER.id());
            ResourcePackExport.entry(zip, "assets/ndg/textures/item/" + id + "_plate.png",
                    starterDriver ? plateTexture(disc, 0xc97a4c, 0xb46a41, 0xe3ac7a, 0xead3aa)
                            : plateTexture(disc, colors.plate(), mix(colors.plate(), colors.rim(), .28),
                            mix(colors.plate(), colors.accent(), .55), colors.accent()));
            ResourcePackExport.entry(zip, "assets/ndg/textures/item/" + id + "_rim.png",
                    rimTexture(starterDriver ? 0xb66b42 : colors.rim()));
            ResourcePackExport.entry(zip, "assets/ndg/models/item/" + id + ".json",
                    starterDriver ? driverModel(disc, false, false) : model(disc));
        }
        modelEntry(zip, "putter", DiscModel.STARTER_PUTTER.id());
        modelEntry(zip, "midrange", DiscModel.STARTER_MIDRANGE.id());
        modelEntry(zip, "driver", DiscModel.STARTER_DRIVER.id());
    }

    static List<DiscModel> models(DiscCatalog catalog) {
        var models = new ArrayList<>(catalog.models());
        models.addAll(ArcadeDisc.models());
        return models;
    }

    static void modelEntry(ZipOutputStream zip, String item, String model) throws IOException {
        ResourcePackExport.entry(zip, "assets/ndg/items/" + item + ".json",
                "{\"model\":{\"type\":\"minecraft:model\",\"model\":\"ndg:item/" + model + "\"}}");
    }

    static String flightModel(DiscModel disc, boolean night) {
        if (disc.id().equals(DiscModel.STARTER_DRIVER.id())) return driverModel(disc, true, night);
        List<Layer> profile = layers(disc);
        Layer rim = profile.stream().filter(layer -> layer.texture.equals("#rim"))
                .max(java.util.Comparator.comparingDouble(Layer::outer)).orElseThrow();
        List<String> elements = new ArrayList<>();
        for (Layer layer : profile) {
            if (night && layer == rim) {
                double bandStart = layer.toY - .18;
                addLayer(elements, new Layer(layer.outer, layer.inner, layer.fromY, bandStart, "#rim"), -1);
                addLayer(elements, new Layer(layer.outer, layer.inner, bandStart, layer.toY, "#band"), 1, true);
            } else {
                addLayer(elements, layer, layer.texture.equals("#plate") ? 0 : -1);
            }
        }
        return modelJson(disc, elements, night);
    }

    static byte[] nightBand() throws IOException {
        return solidTexture(0xbed9ac);
    }

    private static String model(DiscModel disc) {
        List<String> elements = new ArrayList<>();
        for (Layer layer : layers(disc)) addLayer(elements, layer, -1);
        return modelJson(disc, elements, false);
    }

    private static String driverModel(DiscModel disc, boolean gloss, boolean night) {
        // A low dome over the scooped underside and a tapered wing. Only the
        // narrow outermost band uses the night material.
        List<Layer> profile = List.of(
                new Layer(6.1, 5.35, 7.18, 7.43, "#rim"),
                new Layer(6.85, 5.35, 7.43, 7.71, "#rim"),
                new Layer(7.4, 5.35, 7.71, 7.94, "#rim"),
                new Layer(7.5, 5.35, 7.94, 8.06, "#band"),
                new Layer(7.28, 0, 8.06, 8.25, "#rim"),
                new Layer(6.82, 0, 8.25, 8.42, "#plate"),
                new Layer(4.95, 0, 8.42, 8.52, "#plate"));
        List<String> elements = new ArrayList<>();
        for (Layer layer : profile) {
            int tint = layer.texture.equals("#plate") && gloss ? 0 : layer.texture.equals("#band") && night ? 1 : -1;
            addLayer(elements, layer, tint, night && tint == 1);
        }
        return modelJson(disc, elements, night);
    }

    private static String modelJson(DiscModel disc, List<String> elements, boolean night) {
        return """
                {"textures":{"plate":"ndg:item/%1$s_plate","rim":"ndg:item/%1$s_rim","band":"%3$s","particle":"#plate"},
                "display":{
                  "gui":{"rotation":[52,30,0],"scale":[1.12,1.12,1.12],"translation":[0,-0.5,0]},
                  "firstperson_righthand":{"rotation":[5,0,-16],"translation":[0,1,0],"scale":[0.68,0.68,0.68]},
                  "firstperson_lefthand":{"rotation":[5,0,16],"translation":[0,1,0],"scale":[0.68,0.68,0.68]},
                  "ground":{"scale":[0.62,0.62,0.62]}},
                "elements":[%2$s]}
                """.formatted(disc.id(), String.join(",", elements), night ? "ndg:item/flight/night_band" : "#rim");
    }

    private record Layer(double outer, double inner, double fromY, double toY, String texture) {}

    private static List<Layer> layers(DiscModel disc) {
        var shape = disc.appearance().shape();
        if (disc.type() == DiscType.DRIVER
                && (shape == DiscAppearance.Shape.DOME || shape == DiscAppearance.Shape.LOW_PROFILE)) {
            double crown = shape == DiscAppearance.Shape.DOME ? 8.78 : 8.43;
            return List.of(
                    new Layer(6.05, 4.85, 7.12, 7.38, "#rim"),
                    new Layer(6.92, 4.85, 7.38, 7.68, "#rim"),
                    new Layer(7.53, 4.85, 7.68, 7.98, "#rim"),
                    new Layer(7.45, 0, 7.98, 8.17, "#rim"),
                    new Layer(6.84, 0, 8.17, crown - .12, "#plate"),
                    new Layer(4.9, 0, crown - .12, crown, "#plate"));
        }
        return switch (shape) {
            case CLASSIC -> List.of(new Layer(6.65, 6.13, 6.05, 6.45, "#rim"),
                    new Layer(7.11, 6.13, 6.45, 7.02, "#rim"), new Layer(7.26, 6.13, 7.02, 8.1, "#rim"),
                    new Layer(7.04, 0, 8.1, 8.46, "#rim"), new Layer(6.62, 0, 8.46, 8.66, "#plate"));
            case ROUNDED -> List.of(new Layer(6.26, 5.7, 6.58, 7, "#rim"),
                    new Layer(7.07, 5.7, 7, 7.38, "#rim"), new Layer(7.43, 0, 7.38, 8.08, "#rim"),
                    new Layer(7.3, 0, 8.08, 8.37, "#rim"), new Layer(6.85, 0, 8.37, 8.66, "#plate"));
            case DOME -> List.of(new Layer(6.8, 6.05, 6.72, 7.07, "#rim"),
                    new Layer(7.32, 6.05, 7.07, 7.81, "#rim"), new Layer(7.13, 0, 7.81, 8.1, "#rim"),
                    new Layer(6.78, 0, 8.1, 8.42, "#plate"), new Layer(5.45, 0, 8.42, 8.76, "#plate"),
                    new Layer(3.55, 0, 8.76, 8.94, "#plate"));
            case PUDDLE -> List.of(new Layer(6.7, 5.96, 6.36, 6.82, "#rim"),
                    new Layer(7.32, 5.96, 6.82, 8.04, "#rim"), new Layer(7.26, 0, 8.04, 8.37, "#plate"),
                    new Layer(7.08, 5.58, 8.37, 8.63, "#plate"));
            case BEVELED -> List.of(new Layer(5.9, 5.1, 6.73, 7.17, "#rim"),
                    new Layer(6.88, 5.1, 7.17, 7.58, "#rim"), new Layer(7.46, 0, 7.58, 8.02, "#rim"),
                    new Layer(6.97, 0, 8.02, 8.4, "#plate"), new Layer(5.27, 0, 8.4, 8.58, "#plate"));
            case LOW_PROFILE -> List.of(new Layer(6.8, 5.7, 7.05, 7.39, "#rim"),
                    new Layer(7.6, 5.7, 7.39, 7.95, "#rim"), new Layer(7.43, 0, 7.95, 8.15, "#rim"),
                    new Layer(6.85, 0, 8.15, 8.4, "#plate"));
        };
    }

    private static void addLayer(List<String> elements, Layer layer, int tint) {
        addLayer(elements, layer, tint, false);
    }

    private static void addLayer(List<String> elements, Layer layer, int tint, boolean edgesOnly) {
        for (double z = 0; z < 16; z += SLICE_DEPTH) {
            double dz = z + SLICE_DEPTH / 2 - 8;
            double half = crossSection(layer.outer, dz);
            if (half == 0) continue;
            double inner = crossSection(layer.inner, dz);
            double endZ = z + SLICE_DEPTH;
            if (inner == 0) {
                elements.add(element(8 - half, layer.fromY, z, 8 + half, layer.toY, endZ, layer.texture, tint, edgesOnly));
            } else if (inner < half) {
                elements.add(element(8 - half, layer.fromY, z, 8 - inner, layer.toY, endZ, layer.texture, tint, edgesOnly));
                elements.add(element(8 + inner, layer.fromY, z, 8 + half, layer.toY, endZ, layer.texture, tint, edgesOnly));
            }
        }
    }

    private static double crossSection(double radius, double dz) {
        return Math.abs(dz) >= radius ? 0
                : Math.round(Math.sqrt(radius * radius - dz * dz) / WIDTH_INCREMENT) * WIDTH_INCREMENT;
    }

    private static String element(double x, double y, double z, double xx, double yy, double zz, String texture,
                                  int tint, boolean edgesOnly) {
        String face = "\"texture\":\"" + texture + "\"" + (tint < 0 ? "" : ",\"tintindex\":" + tint);
        String capMaterial = edgesOnly ? "\"texture\":\"#rim\"" : face;
        String cap = "{\"uv\":[" + x + "," + z + "," + xx + "," + zz + "]," + capMaterial + "}";
        String edge = "{" + face + "}";
        return "{\"from\":[" + x + "," + y + "," + z + "],\"to\":[" + xx + "," + yy + "," + zz + "],"
                + "\"faces\":{\"up\":" + cap + ",\"down\":" + cap + ",\"north\":" + edge + ",\"south\":"
                + edge + ",\"east\":" + edge + ",\"west\":" + edge + "}}";
    }

    private static byte[] plateTexture(DiscModel disc, int base, int outerRing, int innerRing, int foil) throws IOException {
        BufferedImage image = new BufferedImage(128, 128, BufferedImage.TYPE_INT_ARGB);
        int stampSeed = disc.id().hashCode();
        double stampWidth = 1.4 + Math.floorMod(stampSeed, 3) * .35;
        for (int y = 0; y < 128; y++) for (int x = 0; x < 128; x++) {
            double radius = Math.hypot(x - 63.5, y - 63.5);
            int grain = Math.floorMod(x * 37 ^ y * 61 ^ stampSeed, 5) - 2;
            int rgb = shade(base, grain + (int) (4 * Math.cos(radius * .13) - radius * .12));
            if (Math.abs(radius - 53) < .65) rgb = outerRing;
            if (Math.abs(radius - 46) < .55 || Math.abs(radius - 43.5) < .45) rgb = innerRing;
            double dx = x - 63.5, dy = y - 55.5;
            boolean stamp = switch (disc.type()) {
                case DRIVER -> Math.abs(dx - dy * .6) < stampWidth && Math.abs(dy) < 11
                        || Math.abs(dx - dy * .6 - 9) < stampWidth && Math.abs(dy) < 8;
                case MID_RANGE -> Math.abs(Math.abs(dx) + Math.abs(dy) * 1.4 - 14) < stampWidth;
                case PUTTER -> Math.abs(Math.hypot(dx, dy) - 12) < stampWidth && dy > -8
                        || Math.abs(dx) < stampWidth && dy > -10 && dy < 2;
            };
            if (stamp || y >= 73 && y <= 74 && x >= 57 && x <= 77) rgb = shade(foil, (int) ((x - y) * .14));
            image.setRGB(x, y, 0xff000000 | rgb);
        }
        return png(image);
    }

    private static byte[] rimTexture(int color) throws IOException {
        var image = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 32; y++) for (int x = 0; x < 32; x++) {
            int shade = (int) (19 * Math.sin(y * Math.PI / 31) - 13 + Math.sin(x * .6) * 1.5);
            image.setRGB(x, y, 0xff000000 | shade(color, shade));
        }
        return png(image);
    }

    private static int shade(int rgb, int offset) {
        int shaded = 0;
        for (int shift = 0; shift <= 16; shift += 8) {
            int channel = (rgb >>> shift) & 0xff;
            shaded |= Math.max(0, Math.min(255, channel + offset)) << shift;
        }
        return shaded;
    }

    private static int mix(int base, int accent, double weight) {
        int mixed = 0;
        for (int shift = 0; shift <= 16; shift += 8) {
            int from = (base >>> shift) & 0xff;
            int to = (accent >>> shift) & 0xff;
            mixed |= (int) Math.round(from + (to - from) * weight) << shift;
        }
        return mixed;
    }

    private static byte[] solidTexture(int rgb) throws IOException {
        BufferedImage image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) image.setRGB(x, y, 0xff000000 | rgb);
        return png(image);
    }

    private static byte[] png(BufferedImage image) throws IOException {
        var png = new ByteArrayOutputStream();
        ImageIO.write(image, "png", png);
        return png.toByteArray();
    }

}
