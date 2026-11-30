package normalmanv2.normalDiscGolf.impl.resourcepack;

import normalmanv2.normalDiscGolf.impl.disc.DiscCatalog;
import normalmanv2.normalDiscGolf.impl.disc.DiscModel;
import org.bukkit.NamespacedKey;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.util.zip.ZipOutputStream;

/** Experimental item vertex shader for the exact native 26.3 resource format. */
final class NativeDiscShaders {
    private static final String OVERLAY = "ndg_shaders_26_3";
    static final String ROOT = OVERLAY + "/";
    static final String OVERLAY_METADATA = """
            ,"overlays":{"entries":[{"directory":"ndg_shaders_26_3","min_format":[97,1],"max_format":[97,1]}]}
            """;
    private static final String FLIGHT = "flight/";

    // Exact unlit vertex colors identify NDG faces before vanilla lighting is applied.
    private static final int GLOSS_TINT = 0x2b49d3;
    private static final int RIM_TINT = 0x51e62a;
    static final int MENU_TINT = 0xcb397b;

    private NativeDiscShaders() {}

    static NamespacedKey model(DiscModel disc, boolean night) {
        return new NamespacedKey("ndg", FLIGHT + (night ? "night/" : "") + disc.id());
    }

    static boolean isFlight(NamespacedKey key) {
        return key != null && key.getNamespace().equals("ndg") && key.getKey().startsWith(FLIGHT);
    }

    static void writeShader(ZipOutputStream zip, Plugin plugin) throws IOException {
        try (var shader = plugin.getResource("ndg/shaders/26.3/item.vsh")) {
            if (shader == null) throw new IOException("Missing the NDG 26.3 item shader");
            PackedIntegration.entry(zip, ROOT + "assets/minecraft/shaders/core/item.vsh", shader.readAllBytes());
        }
    }

    static void writeDiscs(ZipOutputStream zip, DiscCatalog catalog) throws IOException {
        for (DiscModel disc : DiscPackModels.models(catalog)) {
            CustomDiscAssets custom = catalog.assets(disc);
            writeModel(zip, disc, custom, false);
            writeModel(zip, disc, custom, true);
        }
        PackedIntegration.entry(zip, ROOT + "assets/ndg/textures/item/flight/night_band.png",
                DiscPackModels.nightBand());
    }

    private static void writeModel(ZipOutputStream zip, DiscModel disc, CustomDiscAssets custom, boolean night)
            throws IOException {
        String id = model(disc, night).getKey();
        boolean sprite = custom != null && !custom.hasGeometry();
        int first = sprite && night ? RIM_TINT : GLOSS_TINT;
        int second = sprite && !night ? GLOSS_TINT : RIM_TINT;
        // The special item keys also resolve for earlier modern clients that skip the overlay.
        DiscPackModels.modelEntry(zip, id, disc.id());
        PackedIntegration.entry(zip, ROOT + "assets/ndg/items/" + id + ".json", """
                {"model":{"type":"minecraft:model","model":"ndg:item/%s","tints":[
                  {"type":"minecraft:constant","value":%d},{"type":"minecraft:constant","value":%d},
                  {"type":"minecraft:constant","value":%d},{"type":"minecraft:constant","value":%d},
                  {"type":"minecraft:constant","value":%d}]}}
                """.formatted(id, first, second, first, first, first));
        PackedIntegration.entry(zip, ROOT + "assets/ndg/models/item/" + id + ".json",
                custom == null ? DiscPackModels.flightModel(disc, night) : custom.shaderModel(night));
    }
}
