package normalmanv2.normalDiscGolf.impl.resourcepack;

import normalmanv2.normalDiscGolf.api.disc.DiscType;
import normalmanv2.normalDiscGolf.impl.disc.DiscModel;
import normalmanv2.normalDiscGolf.impl.disc.ArcadeDisc;
import normalmanv2.normalDiscGolf.impl.NDGManager;
import normalmanv2.normalDiscGolf.impl.util.BukkitCompatibility;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

public final class DiscItems {
    private DiscItems() {}
    public static ItemStack discItem(DiscType type, String name) {
        return namedItem(discMaterial(type), name);
    }

    static Material discMaterial(DiscType type) {
        return type == DiscType.PUTTER ? Material.SLIME_BALL : type == DiscType.MID_RANGE ? Material.HEART_OF_THE_SEA : Material.FIRE_CHARGE;
    }

    private static ItemStack namedItem(Material material, String name) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName("§a" + name);
        item.setItemMeta(meta);
        return item;
    }
    public static ItemStack discItem(DiscType type, String name, Player player, boolean display) {
        return applyModel(discItem(type, name), findModel(type, name), player, display, false);
    }

    public static ItemStack flightItem(DiscModel model, Player player, boolean night) {
        return applyModel(discItem(model.type(), model.displayName()), model, player, true, night);
    }

    public static boolean hasVisualModel(ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        NamespacedKey key = BukkitCompatibility.itemModel(meta);
        return (key != null && key.getNamespace().equals("ndg")) || meta.hasCustomModelData();
    }

    public static boolean hasGeometry(DiscModel model) {
        var custom = NDGManager.getInstance().getDiscCatalog().assets(model);
        return custom == null || custom.hasGeometry();
    }

    public static boolean hasShaderFlightModel(ItemStack item) {
        NamespacedKey key = BukkitCompatibility.itemModel(item.getItemMeta());
        return NativeDiscShaders.isFlight(key);
    }

    public static DiscModel findModel(DiscType type, String name) {
        return NDGManager.getInstance().getDiscCatalog().models().stream()
                .filter(disc -> disc.type() == type && disc.displayName().equals(name))
                .findFirst().orElse(DiscModel.starter(type));
    }

    public static ItemStack discItem(DiscModel model, org.bukkit.entity.Player player, boolean display) {
        return applyModel(discItem(model.type(), model.displayName()), model, player, display, false);
    }

    public static ItemStack arcadeItem(ArcadeDisc disc, org.bukkit.entity.Player player, boolean display) {
        return applyModel(namedItem(disc.icon(), disc.model().displayName()), disc.model(), player, display, false);
    }

    public static ItemStack arcadeFlightItem(ArcadeDisc disc, Player player, boolean night) {
        return applyModel(namedItem(disc.icon(), disc.model().displayName()), disc.model(), player, true, night);
    }

    private static ItemStack applyModel(ItemStack item, DiscModel model, Player player, boolean display,
                                        boolean night) {
        try {
            var pack = NDGManager.getInstance().getPacked();
            boolean available = display ? player.getWorld().getPlayers().stream().allMatch(pack::loaded) : pack.loaded(player);
            if (available) {
                var meta = item.getItemMeta();
                if (pack.legacyModels() != null) meta.setCustomModelData(pack.legacyModels().modelData(model));
                else if (pack.nativeDiscShaders()) BukkitCompatibility.itemModel(meta, NativeDiscShaders.model(model, night));
                else BukkitCompatibility.itemModel(meta, new NamespacedKey("ndg", model.id()));
                item.setItemMeta(meta);
            }
        } catch (java.io.IOException ignored) { /* The labeled vanilla item remains usable. */ }
        return item;
    }
}
