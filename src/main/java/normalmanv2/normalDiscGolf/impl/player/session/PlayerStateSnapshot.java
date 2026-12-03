package normalmanv2.normalDiscGolf.impl.player.session;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public final class PlayerStateSnapshot {

    // Paper's item bytes preserve native metadata across supported server versions.
    private static final Method SERIALIZE_ITEM = itemMethod("serializeAsBytes");
    private static final Method DESERIALIZE_ITEM = itemMethod("deserializeBytes", byte[].class);

    private final Location location;
    private final GameMode gameMode;
    private final boolean allowFlight;
    private final boolean flying;
    private final boolean gliding;
    private final boolean invulnerable;
    private final boolean collidable;
    private final int foodLevel;
    private final float saturation;
    private final float exhaustion;
    private final double health;
    private final int fireTicks;
    private final float fallDistance;
    private final int maximumAir;
    private final int remainingAir;
    private final int totalExperience;
    private final int level;
    private final float exp;
    private final int heldItemSlot;
    private final ItemStack[] storageContents;
    private final ItemStack[] armorContents;
    private final ItemStack offHandItem;
    private final List<PotionEffect> potionEffects;

    private PlayerStateSnapshot(Player player) {
        this.location = player.getLocation().clone();
        this.gameMode = player.getGameMode();
        this.allowFlight = player.getAllowFlight();
        this.flying = player.isFlying();
        this.gliding = player.isGliding();
        this.invulnerable = player.isInvulnerable();
        this.collidable = player.isCollidable();
        this.foodLevel = player.getFoodLevel();
        this.saturation = player.getSaturation();
        this.exhaustion = player.getExhaustion();
        this.health = player.getHealth();
        this.fireTicks = player.getFireTicks();
        this.fallDistance = player.getFallDistance();
        this.maximumAir = player.getMaximumAir();
        this.remainingAir = player.getRemainingAir();
        this.totalExperience = player.getTotalExperience();
        this.level = player.getLevel();
        this.exp = player.getExp();
        this.heldItemSlot = player.getInventory().getHeldItemSlot();
        this.storageContents = cloneItems(player.getInventory().getStorageContents());
        this.armorContents = cloneItems(player.getInventory().getArmorContents());
        this.offHandItem = cloneItem(player.getInventory().getItemInOffHand());
        this.potionEffects = new ArrayList<>(player.getActivePotionEffects());
    }

    public static PlayerStateSnapshot capture(Player player) {
        return new PlayerStateSnapshot(player);
    }

    PlayerStateSnapshot(ConfigurationSection data) {
        var world = Bukkit.getWorld(UUID.fromString(data.getString("world")));
        this.location = new Location(world, number(data, "x"), number(data, "y"), number(data, "z"),
                (float) number(data, "yaw"), (float) number(data, "pitch"));
        this.gameMode = GameMode.valueOf(data.getString("game-mode"));
        this.allowFlight = data.getBoolean("allow-flight");
        this.flying = data.getBoolean("flying");
        this.gliding = data.getBoolean("gliding");
        this.invulnerable = data.getBoolean("invulnerable");
        this.collidable = data.getBoolean("collidable");
        this.foodLevel = (int) number(data, "food");
        this.saturation = (float) number(data, "saturation");
        this.exhaustion = (float) number(data, "exhaustion");
        this.health = number(data, "health");
        this.fireTicks = (int) number(data, "fire-ticks");
        this.fallDistance = (float) number(data, "fall-distance");
        this.maximumAir = (int) number(data, "maximum-air");
        this.remainingAir = (int) number(data, "remaining-air");
        this.totalExperience = (int) number(data, "total-experience");
        this.level = (int) number(data, "level");
        this.exp = (float) number(data, "experience");
        this.heldItemSlot = (int) number(data, "held-slot");
        this.storageContents = readItems(data.getList("storage"), 36);
        this.armorContents = readItems(data.getList("armor"), 4);
        this.offHandItem = readItem(data.get("offhand"));
        this.potionEffects = data.getList("effects").stream().map(PotionEffect.class::cast).toList();
    }

    void write(ConfigurationSection data) {
        data.set("world", location.getWorld().getUID().toString());
        data.set("x", location.getX());
        data.set("y", location.getY());
        data.set("z", location.getZ());
        data.set("yaw", location.getYaw());
        data.set("pitch", location.getPitch());
        data.set("game-mode", gameMode.name());
        data.set("allow-flight", allowFlight);
        data.set("flying", flying);
        data.set("gliding", gliding);
        data.set("invulnerable", invulnerable);
        data.set("collidable", collidable);
        data.set("food", foodLevel);
        data.set("saturation", saturation);
        data.set("exhaustion", exhaustion);
        data.set("health", health);
        data.set("fire-ticks", fireTicks);
        data.set("fall-distance", fallDistance);
        data.set("maximum-air", maximumAir);
        data.set("remaining-air", remainingAir);
        data.set("total-experience", totalExperience);
        data.set("level", level);
        data.set("experience", exp);
        data.set("held-slot", heldItemSlot);
        data.set("storage", Arrays.stream(storageContents).map(PlayerStateSnapshot::writeItem).toList());
        data.set("armor", Arrays.stream(armorContents).map(PlayerStateSnapshot::writeItem).toList());
        data.set("offhand", writeItem(offHandItem));
        data.set("effects", potionEffects);
    }

    private static double number(ConfigurationSection data, String key) {
        if (!(data.get(key) instanceof Number value) || !Double.isFinite(value.doubleValue()))
            throw new IllegalArgumentException("Missing or invalid player state field " + key);
        return value.doubleValue();
    }

    private static Method itemMethod(String name, Class<?>... parameters) {
        try { return ItemStack.class.getMethod(name, parameters); }
        catch (NoSuchMethodException absent) { return null; }
    }

    private static Object writeItem(ItemStack item) {
        if (item == null || item.getType().isAir() || SERIALIZE_ITEM == null) return item;
        try { return Base64.getEncoder().encodeToString((byte[]) SERIALIZE_ITEM.invoke(item)); }
        catch (ReflectiveOperationException failure) { throw new IllegalStateException("Could not encode an inventory item", failure); }
    }

    private static ItemStack readItem(Object value) {
        if (value == null) return null;
        if (value instanceof ItemStack item) return item;
        if (!(value instanceof String encoded) || DESERIALIZE_ITEM == null)
            throw new IllegalArgumentException("Unsupported saved inventory item");
        try { return (ItemStack) DESERIALIZE_ITEM.invoke(null, Base64.getDecoder().decode(encoded)); }
        catch (ReflectiveOperationException failure) { throw new IllegalStateException("Could not decode an inventory item", failure); }
    }

    private static ItemStack[] readItems(List<?> list, int size) {
        if (list == null || list.size() != size) throw new IllegalArgumentException("Invalid saved inventory size");
        return list.stream().map(PlayerStateSnapshot::readItem).toArray(ItemStack[]::new);
    }

    public void restore(Player player) {
        player.leaveVehicle();

        if (this.location.isWorldLoaded()) {
            player.teleport(this.location);
        } else {
            player.teleport(Bukkit.getWorlds().get(0).getSpawnLocation());
        }

        player.setGameMode(this.gameMode);
        player.setAllowFlight(this.allowFlight);
        player.setFlying(this.allowFlight && this.flying);
        player.setGliding(this.gliding);
        player.setInvulnerable(this.invulnerable);
        player.setCollidable(this.collidable);
        player.setFoodLevel(this.foodLevel);
        player.setSaturation(this.saturation);
        player.setExhaustion(this.exhaustion);
        player.setFireTicks(this.fireTicks);
        player.setFallDistance(this.fallDistance);
        player.setMaximumAir(this.maximumAir);
        player.setRemainingAir(Math.min(this.remainingAir, this.maximumAir));
        player.setTotalExperience(this.totalExperience);
        player.setLevel(this.level);
        player.setExp(this.exp);
        player.setHealth(Math.min(this.health, player.getMaxHealth()));

        player.getInventory().setStorageContents(cloneItems(this.storageContents));
        player.getInventory().setArmorContents(cloneItems(this.armorContents));
        player.getInventory().setItemInOffHand(cloneItem(this.offHandItem));
        player.getInventory().setHeldItemSlot(this.heldItemSlot);
        player.updateInventory();

        restorePotionEffects(player, this.potionEffects);
    }

    private static void restorePotionEffects(Player player, Collection<PotionEffect> potionEffects) {
        for (PotionEffect potionEffect : player.getActivePotionEffects()) {
            player.removePotionEffect(potionEffect.getType());
        }

        player.addPotionEffects(potionEffects);
    }

    private static ItemStack[] cloneItems(ItemStack[] items) {
        ItemStack[] clonedItems = new ItemStack[items.length];
        for (int index = 0; index < items.length; index++) {
            clonedItems[index] = cloneItem(items[index]);
        }
        return clonedItems;
    }

    private static ItemStack cloneItem(ItemStack itemStack) {
        return itemStack == null ? null : itemStack.clone();
    }
}
