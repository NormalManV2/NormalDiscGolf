package normalmanv2.normalDiscGolf.impl.command;

import normalmanv2.normalDiscGolf.NormalDiscGolfPlugin;
import normalmanv2.normalDiscGolf.impl.NDGManager;
import normalmanv2.normalDiscGolf.impl.course.library.ClubhouseTours;
import normalmanv2.normalDiscGolf.impl.course.library.CourseLibraryEntry;
import normalmanv2.normalDiscGolf.impl.disc.DiscFlightResolver;
import normalmanv2.normalDiscGolf.impl.gui.ClubhouseEventMenu;
import normalmanv2.normalDiscGolf.impl.gui.FeaturedCoursesMenu;
import normalmanv2.normalDiscGolf.impl.manager.round.queue.RoundQueueManager.QueueResult;
import normalmanv2.normalDiscGolf.impl.round.ClubhouseEventResults;
import normalmanv2.normalDiscGolf.impl.round.ClubhouseRound;
import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.TextComponent;

import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Locale;
import java.util.UUID;
import java.util.logging.Level;

final class ClubhouseEventCommand {
    private ClubhouseEventCommand() {}

    static void execute(CommandSender sender, String[] args) {
        String category = args[0].toLowerCase(Locale.ROOT);
        String action = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        try {
            if (category.equals("tour") && action.equals("schedule")) {
                schedule(sender, args);
                return;
            }
            if (!(sender instanceof Player player)) {
                sender.sendMessage("This event command requires a player.");
                return;
            }
            switch (category) {
                case "friend" -> friend(player, action, args);
                case "featured" -> signature(player, action, args);
                case "tour" -> tour(player, action, args);
                default -> throw new IllegalArgumentException("Unknown clubhouse event.");
            }
        } catch (DateTimeParseException invalid) {
            sender.sendMessage(ChatColor.RED + "Use a Friday date in YYYY-MM-DD format.");
        } catch (IllegalArgumentException invalid) {
            sender.sendMessage(ChatColor.RED + invalid.getMessage());
        } catch (IOException failure) {
            sender.sendMessage(ChatColor.RED + "Could not read or save the clubhouse event. Check the server log.");
            NormalDiscGolfPlugin.getPlugin(NormalDiscGolfPlugin.class).getLogger().log(Level.WARNING, "Clubhouse event failed", failure);
        }
    }

    private static void friend(Player player, String action, String[] args) throws IOException {
        if (action.equals("ghost")) {
            ghost(player, args, ClubhouseRound.Friend.class);
            return;
        }
        var manager = NDGManager.getInstance();
        if (action.equals("record") && args.length == 3) {
            UUID id;
            try { id = UUID.fromString(args[2]); }
            catch (IllegalArgumentException invalid) { throw new IllegalArgumentException("Choose a saved course from your Course Library."); }
            var entry = manager.getCourseLibrary().find(player.getUniqueId(), id)
                    .orElseThrow(() -> new IllegalArgumentException("That course is unavailable in your library."));
            queue(player, new ClubhouseRound.Friend(entry, null));
            return;
        }
        if ((action.equals("play") || action.equals("preview")) && args.length == 3) {
            var card = manager.getFriendChallenges().resolve(args[2]);
            if (card == null) throw new IllegalArgumentException("That friend challenge code is unavailable.");
            if (action.equals("play")) queue(player, new ClubhouseRound.Friend(card.entry(), card));
            else {
                player.sendMessage(ChatColor.GOLD + card.entry().displayName() + " • " + card.author() + "'s challenge");
                player.sendMessage(ChatColor.AQUA.toString() + card.entry().course().holes() + " holes • Target " + card.ghost().totalStrokes() + " strokes");
                var play = new TextComponent("[Play Challenge]");
                play.setColor(net.md_5.bungee.api.ChatColor.GREEN);
                play.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/ndg friend play " + card.code()));
                player.spigot().sendMessage(play);
            }
            return;
        }
        player.sendMessage(ChatColor.GOLD + "Challenge a Friend");
        player.sendMessage(ChatColor.GRAY + "Choose Record Friend Challenge on a saved course, then hole out on every hole for a share code.");
        player.sendMessage(ChatColor.GRAY + "Use /ndg friend preview <code> or /ndg friend play <code>.");
    }

    private static void signature(Player player, String action, String[] args) throws IOException {
        if (action.equals("hole-ghost")) {
            ghost(player, args, ClubhouseRound.Signature.class);
            return;
        }
        if (args.length < 3 || args.length > 4) throw new IllegalArgumentException("Open Signature Holes from a Featured Course preview.");
        var manager = NDGManager.getInstance();
        var entry = manager.getCourseLibrary().resolveFeatured(args[2])
                .orElseThrow(() -> new IllegalArgumentException("That layout is no longer featured."));
        if (action.equals("holes") && args.length == 3) {
            ClubhouseEventMenu.holes(player, entry, args[2]);
            return;
        }
        if (args.length != 4) throw new IllegalArgumentException("Choose a hole number.");
        int hole = index(args[3], entry.course().holes(), "hole");
        if (action.equals("hole-play")) queue(player, new ClubhouseRound.Signature(entry, hole));
        else if (action.equals("hole-records")) {
            var rows = manager.getSignatureRecords().standings(entry.course(), hole, 0);
            player.closeInventory();
            player.sendMessage(ChatColor.GOLD + entry.displayName() + " • Hole " + (hole + 1) + " records");
            if (rows.isEmpty()) player.sendMessage(ChatColor.GRAY + "Hole out to post the first record.");
            for (var row : rows.stream().limit(10).toList()) player.sendMessage(ChatColor.GRAY + "" + row.place() + ". "
                    + row.entry().name() + " • " + row.entry().strokes() + " strokes");
            for (var row : rows) if (row.entry().player().equals(player.getUniqueId())) {
                player.sendMessage(ChatColor.AQUA + "Your best: " + row.entry().strokes() + " strokes.");
                break;
            }
            player.sendMessage(ChatColor.GRAY + "Replay with /ndg featured hole-play " + args[2] + " " + (hole + 1));
        }
    }

    private static void tour(Player player, String action, String[] args) throws IOException {
        var tours = NDGManager.getInstance().getClubhouseTours();
        boolean historic = args.length == 3 && (action.equals("board") || action.equals("claim"));
        var tour = tours.find(historic ? LocalDate.parse(args[2]) : tours.weekend());
        if (tour == null) {
            player.sendMessage(ChatColor.YELLOW + "No Clubhouse Tour is scheduled for that weekend.");
            return;
        }
        if (args.length == 1) {
            ClubhouseEventMenu.tour(player, tour, tours.card(tour, player.getUniqueId()), tours.open(tour));
        } else if (action.equals("play") && args.length == 3) {
            int leg = index(args[2], ClubhouseTours.LEGS, "leg");
            if (tours.open(tour)) queue(player, new ClubhouseRound.TourLeg(tour, leg));
            else player.sendMessage(ChatColor.YELLOW + "This tour opens Friday " + tour.friday() + " at 00:00 UTC.");
        } else if (action.equals("board") && args.length <= 3) {
            player.closeInventory();
            player.sendMessage(ChatColor.GOLD + "Clubhouse Tour • " + tour.friday() + " UTC");
            var standings = tours.standings(tour);
            if (standings.isEmpty()) player.sendMessage(ChatColor.GRAY + "Finish all three legs to place on the leaderboard.");
            for (var row : standings.stream().limit(10).toList()) player.sendMessage(ChatColor.GRAY + row.line());
            for (var row : standings) if (row.entry().player().equals(player.getUniqueId())) {
                player.sendMessage(ChatColor.AQUA + "Your place " + row.place() + " • " + row.entry().score());
                break;
            }
        } else if (action.equals("claim") && args.length <= 3) {
            if (tours.card(tour, player.getUniqueId()).complete()) ClubhouseEventResults.awardLaurel(player);
            else player.sendMessage(ChatColor.YELLOW + "Finish all three legs to earn Tour Laurel.");
        } else throw new IllegalArgumentException("Use /ndg tour [play <1-3>|board [Friday]|claim [Friday]].");
    }

    private static void schedule(CommandSender sender, String[] args) throws IOException {
        if (!sender.hasPermission(FeaturedCoursesMenu.MANAGE_PERMISSION)) {
            sender.sendMessage(ChatColor.RED + "You do not have permission to schedule tours.");
            return;
        }
        if (args.length != 5) throw new IllegalArgumentException("Use /ndg tour schedule <featured code> <featured code> <featured code>.");
        var manager = NDGManager.getInstance();
        var layouts = new ArrayList<CourseLibraryEntry>(ClubhouseTours.LEGS);
        for (int i = 2; i < args.length; i++) layouts.add(manager.getCourseLibrary().resolveFeatured(args[i])
                .orElseThrow(() -> new IllegalArgumentException("All three layouts must be on the Featured Courses shelf.")));
        var tour = manager.getClubhouseTours().schedule(layouts);
        sender.sendMessage(ChatColor.GREEN + "Tour scheduled for " + tour.friday() + " through " + tour.closes().minusDays(1) + " UTC.");
    }

    private static void ghost(Player player, String[] args, Class<? extends ClubhouseRound.Event> event) {
        if (DiscFlightResolver.findActiveRound(player) instanceof ClubhouseRound round
                && event.isInstance(round.event()) && round.play().ghosts() != null) {
            round.play().ghosts().command(player, args.length == 2 ? "status" : args.length == 3 ? args[2].toLowerCase(Locale.ROOT) : "");
        } else player.sendMessage(ChatColor.YELLOW + "Join that event to view its ghost.");
    }

    private static int index(String value, int limit, String label) {
        try {
            int selected = Integer.parseInt(value);
            if (selected >= 1 && selected <= limit) return selected - 1;
        } catch (NumberFormatException ignored) { }
        throw new IllegalArgumentException("Choose a " + label + " from 1 to " + limit + ".");
    }

    private static void queue(Player player, ClubhouseRound.Event event) {
        var result = NDGManager.getInstance().getRoundQueueManager().addClubhouseEvent(player.getUniqueId(), event);
        if (result == QueueResult.SUCCESS) {
            player.closeInventory();
            player.sendMessage(ChatColor.GREEN + "Queued for " + event.title() + ".");
        } else player.sendMessage(ChatColor.YELLOW + result.message());
    }
}
