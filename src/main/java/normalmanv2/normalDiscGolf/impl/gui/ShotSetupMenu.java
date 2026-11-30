package normalmanv2.normalDiscGolf.impl.gui;

import normalmanv2.normalDiscGolf.NormalDiscGolfPlugin;
import normalmanv2.normalDiscGolf.impl.NDGManager;
import normalmanv2.normalDiscGolf.impl.disc.DiscFlightResolver;
import normalmanv2.normalDiscGolf.impl.disc.ShotSetup;
import normalmanv2.normalDiscGolf.impl.resourcepack.MenuSkin;
import normalmanv2.normalDiscGolf.impl.round.RoundImpl;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;

import java.util.List;
import java.util.Locale;

public final class ShotSetupMenu extends InventoryGUI {
    private record StanceOption(ShotSetup.Stance stance, Material icon, String description) {}

    private static final int ANGLE = 1;
    private static final int TIMING = 3;
    private static final int PREVIEW = 5;
    private static final int WIND = 7;
    private static final int FIRST_STANCE = 11;
    private static final int BAG = 18;
    private static final int CLOSE = 26;
    private static final List<StanceOption> STANCES = List.of(
            new StanceOption(ShotSetup.Stance.NORMAL, Material.SLIME_BALL, "Standard full throw"),
            new StanceOption(ShotSetup.Stance.PUTT, Material.LIGHT_BLUE_DYE,
                    "Use a putter within " + (int) ShotSetup.PUTTING_RANGE + " blocks for finer power control"),
            new StanceOption(ShotSetup.Stance.ROLLER, Material.MOSS_BLOCK, "Roll the disc along the ground"),
            new StanceOption(ShotSetup.Stance.FLEX, Material.ORANGE_DYE, "Bend one way early and fade back late"),
            new StanceOption(ShotSetup.Stance.TOMAHAWK, Material.FIREWORK_STAR, "High overhand with a wide bend"),
            new StanceOption(ShotSetup.Stance.THUMBER, Material.AMETHYST_SHARD, "Steeper overhand that bends the other way"));

    private final RoundImpl round;

    private ShotSetupMenu(RoundImpl round) {
        super(MenuSkin.ROUND_BAG, "Shot Setup");
        this.round = round;
    }

    public static void open(Player player, RoundImpl round) {
        if (round.isOver() || DiscFlightResolver.findActiveRound(player) != round) return;
        NDGManager.getInstance().getGuiManager().openGUI(new ShotSetupMenu(round), player);
    }

    @Override public void onOpen(InventoryOpenEvent event) {
        if (!(event.getPlayer() instanceof Player player)) return;
        if (NormalDiscGolfPlugin.getPlugin(NormalDiscGolfPlugin.class).cancelMeter(player.getUniqueId())) {
            player.sendMessage(ChatColor.YELLOW + "Aim cancelled. Your lie and turn are unchanged.");
        }
        refreshForPack(player);
    }

    @Override public void refreshForPack(Player player) {
        var play = round.play();
        var setup = play.setup(player.getUniqueId());
        var inventory = getInventory();
        inventory.setItem(ANGLE, ShopItems.icon(Material.COMPASS,
                ChatColor.AQUA + "Release Angle • " + setup.angle().name().toLowerCase(Locale.ROOT),
                ChatColor.GRAY + "Click to cycle flat, hyzer, and anhyzer"));
        inventory.setItem(TIMING, ShopItems.icon(Material.CLOCK, setting("Release Timing", setup.timing()),
                ChatColor.GRAY + "Lock power, then click again to release"));
        inventory.setItem(PREVIEW, ShopItems.icon(Material.SPYGLASS, setting("Flight Preview", setup.preview()),
                ChatColor.GRAY + "Show the predicted path while aiming"));
        var skills = round.getPlayerDataManager().getOrCreatePlayerData(player.getUniqueId()).getSkills();
        var wind = play.wind();
        inventory.setItem(WIND, ShopItems.icon(Material.FEATHER, ChatColor.AQUA + "Hole " + (round.getCurrentHole() + 1) + " Wind",
                ChatColor.WHITE + wind.description(play.effectiveSkills(skills).getWindReading().getLevel()),
                ChatColor.GRAY + "Relative to aim: " + wind.relativeDirection(player.getLocation().getYaw())));
        for (int i = 0; i < STANCES.size(); i++) {
            var option = STANCES.get(i);
            boolean selected = setup.stance() == option.stance();
            inventory.setItem(FIRST_STANCE + i, ShopItems.icon(option.icon(),
                    (selected ? ChatColor.GREEN : ChatColor.AQUA) + option.stance().label(),
                    ChatColor.GRAY + option.description(), selected ? ChatColor.GREEN + "Selected" : ChatColor.GRAY + "Click to select"));
        }
        inventory.setItem(BAG, ShopItems.icon(Material.ARROW, ChatColor.YELLOW + "Round Disc Bag"));
        inventory.setItem(CLOSE, ShopItems.icon(Material.BARRIER, ChatColor.YELLOW + "Return to Play"));
    }

    @Override public void onClick(InventoryClickEvent event) {
        if (event.getClick() != ClickType.LEFT || !(event.getWhoClicked() instanceof Player player)) return;
        int slot = event.getRawSlot();
        if (slot == CLOSE) {
            ShopItems.navigate(player, getInventory(), player::closeInventory);
            return;
        }
        if (round.isOver() || DiscFlightResolver.findActiveRound(player) != round) return;
        if (slot == BAG) {
            ShopItems.navigate(player, getInventory(), () -> BagMenu.open(player));
            return;
        }
        var play = round.play();
        var setup = play.setup(player.getUniqueId());
        int stance = slot - FIRST_STANCE;
        var next = switch (slot) {
            case ANGLE -> setup.withAngle(setup.angle().next());
            case TIMING -> setup.withTiming(!setup.timing());
            case PREVIEW -> setup.withPreview(!setup.preview());
            default -> stance >= 0 && stance < STANCES.size() ? setup.withStance(STANCES.get(stance).stance()) : setup;
        };
        if (!next.equals(setup)) play.setSetup(player.getUniqueId(), next);
        refreshForPack(player);
    }

    private static String setting(String title, boolean enabled) {
        return (enabled ? ChatColor.GREEN : ChatColor.GRAY) + title + (enabled ? " • On" : " • Off");
    }
}
