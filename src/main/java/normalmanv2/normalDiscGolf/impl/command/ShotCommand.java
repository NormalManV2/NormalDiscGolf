package normalmanv2.normalDiscGolf.impl.command;

import normalmanv2.normalDiscGolf.NormalDiscGolfPlugin;
import normalmanv2.normalDiscGolf.impl.disc.ShotSetup;
import normalmanv2.normalDiscGolf.impl.NDGManager;
import normalmanv2.normalDiscGolf.impl.gui.ShotSetupMenu;
import normalmanv2.normalDiscGolf.impl.round.RoundImpl;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

final class ShotCommand {
    private ShotCommand() {}

    static void execute(Player player, RoundImpl round, String[] args) {
        if (args.length == 2 && args[1].equalsIgnoreCase("cancel")) {
            var plugin = NormalDiscGolfPlugin.getPlugin(NormalDiscGolfPlugin.class);
            player.sendMessage(plugin.cancelMeter(player.getUniqueId())
                    ? ChatColor.YELLOW + "Aim cancelled. Your lie and turn are unchanged."
                    : ChatColor.GRAY + "You are not aiming a throw.");
            return;
        }
        if (round == null) {
            player.sendMessage(ChatColor.RED + "Shot settings are available during a round.");
            return;
        }
        var play = round.play();
        ShotSetup current = play.setup(player.getUniqueId());
        if (args.length == 1) {
            show(player, current);
            player.sendMessage(ChatColor.GRAY + "/ndg shot menu - Open the shot setup panel.");
            player.sendMessage(ChatColor.GRAY + "/ndg shot stance <" + String.join("|", values("stance")) + ">");
            player.sendMessage(ChatColor.GRAY + "/ndg shot angle <flat|hyzer|anhyzer>, timing <on|off>, preview <on|off>, wind");
            player.sendMessage(ChatColor.GRAY + "/ndg shot cancel - Close the aiming meter.");
            return;
        }
        String option = args[1].toLowerCase(Locale.ROOT);
        if (option.equals("menu") && args.length == 2) {
            ShotSetupMenu.open(player, round);
            return;
        }
        if (option.equals("wind") && args.length == 2) {
            var personal = NDGManager.getInstance().getPlayerDataManager().getOrCreatePlayerData(player.getUniqueId()).getSkills();
            var wind = play.wind();
            player.sendMessage(ChatColor.AQUA + wind.description(play.effectiveSkills(personal).getWindReading().getLevel())
                    + " • Relative to aim: " + wind.relativeDirection(player.getLocation().getYaw()));
            return;
        }
        if (args.length != 3) {
            player.sendMessage(ChatColor.RED + "Use /ndg shot for the available settings.");
            return;
        }
        String value = args[2].toLowerCase(Locale.ROOT);
        if (!values(option).contains(value)) {
            player.sendMessage(ChatColor.RED + "Use /ndg shot for the available settings.");
            return;
        }
        ShotSetup next = switch (option) {
            case "angle" -> current.withAngle(ShotSetup.Angle.valueOf(value.toUpperCase(Locale.ROOT)));
            case "stance" -> current.withStance(ShotSetup.Stance.valueOf(value.toUpperCase(Locale.ROOT)));
            case "timing" -> current.withTiming(value.equals("on"));
            case "preview" -> current.withPreview(value.equals("on"));
            default -> throw new IllegalArgumentException(option);
        };
        if (!next.equals(current)) play.setSetup(player.getUniqueId(), next);
        show(player, next);
    }

    static List<String> complete(String[] args) {
        return switch (args.length) {
            case 2 -> List.of("menu", "angle", "stance", "timing", "preview", "wind", "cancel");
            case 3 -> values(args[1].toLowerCase(Locale.ROOT));
            default -> List.of();
        };
    }

    private static List<String> values(String option) {
        return switch (option) {
            case "angle" -> List.of("flat", "hyzer", "anhyzer");
            case "stance" -> Arrays.stream(ShotSetup.Stance.values()).map(ShotSetup.Stance::id).toList();
            case "timing", "preview" -> List.of("on", "off");
            default -> List.of();
        };
    }

    private static void show(Player player, ShotSetup setup) {
        player.sendMessage(ChatColor.AQUA + "Shot setup · " + setup.angle().name().toLowerCase(Locale.ROOT)
                + " · " + setup.stance().id() + " stance · timing "
                + (setup.timing() ? "on" : "off") + " · preview " + (setup.preview() ? "on" : "off"));
    }
}
