package normalmanv2.normalDiscGolf.impl.resourcepack;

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
            PackedIntegration.entry(zip, "assets/ndg/textures/item/" + id + "_plate.png",
                    starterDriver ? plateTexture(0xc97a4c, 0xb46a41, 0xe3ac7a, 0xead3aa)
                            : plateTexture(colors.plate(), mix(colors.plate(), colors.rim(), .28),
                            mix(colors.plate(), colors.accent(), .55), colors.accent()));
            PackedIntegration.entry(zip, "assets/ndg/textures/item/" + id + "_rim.png",
                    solidTexture(starterDriver ? 0xb66b42 : colors.rim()));
            PackedIntegration.entry(zip, "assets/ndg/models/item/" + id + ".json",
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
        PackedIntegration.entry(zip, "assets/ndg/items/" + item + ".json",
                "{\"model\":{\"type\":\"minecraft:model\",\"model\":\"ndg:item/" + model + "\"}}");
    }

    static String flightModel(DiscModel disc, boolean night) {
        if (disc.id().equals(DiscModel.STARTER_DRIVER.id())) return driverModel(disc, true, night);
        List<Layer> profile = layers(disc.appearance().shape());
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
        for (Layer layer : layers(disc.appearance().shape())) addLayer(elements, layer, -1);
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

    private static List<Layer> layers(DiscAppearance.Shape shape) {
        return switch (shape) {
            case CLASSIC -> List.of(new Layer(7, 0, 6, 8.5, "#rim"), new Layer(6.2, 0, 8.5, 9.4, "#plate"));
            case ROUNDED -> List.of(new Layer(6.2, 0, 6.2, 7, "#rim"), new Layer(7.35, 0, 7, 8.1, "#rim"),
                    new Layer(6.55, 0, 8.1, 8.9, "#plate"));
            case DOME -> List.of(new Layer(7.3, 0, 6.9, 7.8, "#rim"), new Layer(6.8, 0, 7.8, 8.5, "#plate"),
                    new Layer(5.4, 0, 8.5, 9.12, "#plate"), new Layer(3.65, 0, 9.12, 9.5, "#plate"));
            case PUDDLE -> List.of(new Layer(7.2, 0, 6.3, 7.7, "#rim"), new Layer(6.85, 0, 7.7, 8.15, "#plate"),
                    new Layer(7.2, 5.35, 8.15, 9.2, "#plate"));
            case BEVELED -> List.of(new Layer(5.35, 0, 6.25, 6.9, "#rim"), new Layer(7.45, 0, 6.9, 7.7, "#rim"),
                    new Layer(6.25, 0, 7.7, 8.55, "#plate"));
            case LOW_PROFILE -> List.of(new Layer(7.6, 0, 7.25, 7.95, "#rim"),
                    new Layer(6.8, 0, 7.95, 8.4, "#plate"));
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

    private static byte[] plateTexture(int base, int outerRing, int innerRing, int foil) throws IOException {
        BufferedImage image = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 64; y++) for (int x = 0; x < 64; x++) {
            double radius = Math.hypot(x - 31.5, y - 31.5);
            int shade = (int) (5 * Math.cos(radius * .22) + (x + y) / 24.0);
            int rgb = shade(base, shade);
            // Fine molded rings and an off-center foil stamp make spin visible.
            if (Math.abs(radius - 22) < .65) rgb = outerRing;
            if (Math.abs(radius - 18.5) < .55) rgb = innerRing;
            double stampX = x - (y - 21) * .43;
            boolean stamp = y >= 21 && y <= 34 && (Math.abs(stampX - 23) < 1.2 || Math.abs(stampX - 30) < 1.2);
            boolean underline = y >= 35 && y <= 36 && x >= 28 && x <= 42;
            if (stamp || underline) rgb = foil;
            image.setRGB(x, y, 0xff000000 | rgb);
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
