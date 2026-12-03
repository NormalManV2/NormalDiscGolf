package normalmanv2.normalDiscGolf.common.command;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

public interface PluginCommandHandler extends TabExecutor {
    void execute(CommandSender sender, String[] args);

    List<String> suggestions(CommandSender sender, String[] args);

    default void register(JavaPlugin plugin, String name) {
        var command = Objects.requireNonNull(plugin.getCommand(name), "Missing plugin.yml command " + name);
        command.setExecutor(this);
        command.setTabCompleter(this);
    }

    @Override
    default boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.testPermission(sender)) execute(sender, args);
        return true;
    }

    @Override
    default List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 0 || !command.testPermissionSilent(sender)) return List.of();
        String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
        return suggestions(sender, args).stream()
                .filter(option -> option.toLowerCase(Locale.ROOT).startsWith(prefix))
                .distinct()
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
    }
}
