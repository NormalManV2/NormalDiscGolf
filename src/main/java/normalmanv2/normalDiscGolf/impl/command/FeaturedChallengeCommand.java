package normalmanv2.normalDiscGolf.impl.command;

import normalmanv2.normalDiscGolf.NormalDiscGolfPlugin;
import normalmanv2.normalDiscGolf.impl.NDGManager;
import normalmanv2.normalDiscGolf.impl.competition.StrokeStandings;
import normalmanv2.normalDiscGolf.impl.course.library.FeaturedChallenge;
import normalmanv2.normalDiscGolf.impl.gui.CourseRecordsMenu;
import normalmanv2.normalDiscGolf.impl.gui.FeaturedChallengeArchiveMenu;
import normalmanv2.normalDiscGolf.impl.manager.round.queue.RoundQueueManager.QueueResult;
import normalmanv2.normalDiscGolf.impl.round.FeaturedChallengeRound;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.logging.Level;

final class FeaturedChallengeCommand {
    private FeaturedChallengeCommand() {}

    static void execute(Player player, String[] args, Function<QueueResult, String> queueMessage) {
        var manager = NDGManager.getInstance();
        String action = args.length == 2 ? "board" : args[2].toLowerCase(Locale.ROOT);
        if (action.equals("ghost")) {
            var playing = manager.getRoundHandler().getActiveRounds().stream()
                    .filter(round -> round.containsPlayer(player.getUniqueId())).findFirst().orElse(null);
            if (playing instanceof FeaturedChallengeRound challenge && challenge.play().ghosts() != null) {
                challenge.play().ghosts().command(player, args.length == 3 ? "status"
                        : args.length == 4 ? args[3].toLowerCase(Locale.ROOT) : "");
            } else {
                player.sendMessage(ChatColor.YELLOW + "Join a Featured Challenge round to use its personal ghost.");
            }
            return;
        }
        try {
            var challenges = manager.getFeaturedChallenge();
            if (action.equals("archive")) {
                archive(player, challenges, args);
                return;
            }
            if (!List.of("board", "play", "records").contains(action) || args.length > (action.equals("play") ? 4 : 3)) {
                player.sendMessage(ChatColor.YELLOW + "Use /ndg featured challenge [play|records|archive|ghost].");
                return;
            }
            var current = challenges.current();
            if (current == null) {
                player.sendMessage(ChatColor.YELLOW + "No Featured Challenge yet. A server admin can pin a shared layout.");
                return;
            }
            if (action.equals("play")) {
                if (args.length == 4 && !args[3].equals(current.week().toString())) {
                    player.sendMessage(ChatColor.YELLOW + "The Featured Challenge rotated. Open it again to see the new layout.");
                    return;
                }
                var id = player.getUniqueId();
                var party = manager.getPartyManager().getPartyById(id);
                if (!CourseLibraryCommand.canQueue(player, party)) return;
                var members = party == null ? List.of(id) : List.copyOf(party.getTeamMembers());
                var result = manager.getRoundQueueManager().addPlayersToFeaturedChallenge(members, current);
                if (result != QueueResult.SUCCESS) {
                    player.sendMessage(ChatColor.RED + queueMessage.apply(result));
                    return;
                }
                player.closeInventory();
                for (var member : members) {
                    Player online = Bukkit.getPlayer(member);
                    if (online != null)
                        online.sendMessage(ChatColor.GREEN + "Queued " + current.description() + ".");
                }
                return;
            }
            var standings = StrokeStandings.rank(challenges.leaderboard(current).scores(current.course()).values());
            if (action.equals("board")) {
                CourseRecordsMenu.openChallenge(player, current, standings, personalBest(player, challenges, current));
                return;
            }
            showStandings(player, current, standings, "Hole out on every hole to post a challenge score.");
        } catch (IOException failure) {
            player.sendMessage(ChatColor.RED + "Could not load the Featured Challenge. Please try again.");
            NormalDiscGolfPlugin.getPlugin(NormalDiscGolfPlugin.class).getLogger()
                    .log(Level.WARNING, "Could not load the Featured Challenge", failure);
        }
    }

    private static void archive(Player player, FeaturedChallenge challenges, String[] args) throws IOException {
        if (args.length == 3) {
            FeaturedChallengeArchiveMenu.open(player, challenges, challenges.archivedWeeks());
            return;
        }
        boolean text = args.length == 5 && args[4].equalsIgnoreCase("text");
        if (args.length != 4 && !text) {
            player.sendMessage(ChatColor.YELLOW + "Use /ndg featured challenge archive [YYYY-MM-DD].");
            return;
        }
        LocalDate week;
        try {
            week = LocalDate.parse(args[3]);
        } catch (DateTimeParseException invalid) {
            player.sendMessage(ChatColor.YELLOW + "Enter the Monday date of a past challenge in YYYY-MM-DD format.");
            return;
        }
        var archived = challenges.archived(week).orElse(null);
        if (archived == null) {
            player.sendMessage(ChatColor.YELLOW + "No archived Featured Challenge for " + week + " UTC.");
            return;
        }
        var rows = StrokeStandings.rank(challenges.leaderboard(archived).scores(archived.course()).values());
        if (text) showStandings(player, archived, rows, "Nobody posted a score that week.");
        else CourseRecordsMenu.openArchivedChallenge(player, archived, rows);
    }

    private static FeaturedChallenge.PersonalBest personalBest(Player player, FeaturedChallenge challenges,
                                                               FeaturedChallenge.Definition current) {
        try {
            return challenges.personalBest(current, player.getUniqueId());
        } catch (IOException failure) {
            NormalDiscGolfPlugin.getPlugin(NormalDiscGolfPlugin.class).getLogger()
                    .log(Level.WARNING, "Could not read challenge best for " + player.getUniqueId(), failure);
            return null;
        }
    }

    private static void showStandings(Player player, FeaturedChallenge.Definition challenge,
                                      List<StrokeStandings.Standing> standings, String emptyMessage) {
        player.closeInventory();
        player.sendMessage(ChatColor.GOLD + challenge.description());
        if (standings.isEmpty()) player.sendMessage(ChatColor.GRAY + emptyMessage);
        for (var row : standings.subList(0, Math.min(10, standings.size())))
            player.sendMessage(ChatColor.GRAY + row.line());
        standings.stream().filter(row -> row.entry().player().equals(player.getUniqueId())).findFirst()
                .ifPresent(row -> player.sendMessage(ChatColor.AQUA + "Your weekly best: " + row.entry().score()
                        + " • Place " + row.place()));
    }
}
