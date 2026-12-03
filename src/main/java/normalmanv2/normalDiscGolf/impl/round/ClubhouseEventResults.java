package normalmanv2.normalDiscGolf.impl.round;

import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.TextComponent;
import normalmanv2.normalDiscGolf.NormalDiscGolfPlugin;
import normalmanv2.normalDiscGolf.impl.NDGManager;
import normalmanv2.normalDiscGolf.impl.cosmetic.ScoreDecal;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.util.logging.Level;

public final class ClubhouseEventResults {
    private ClubhouseEventResults() {}

    public static void start(ClubhouseRound round) {
        round.play().message(ChatColor.GOLD + round.event().title() + " • " + round.event().entry().displayName());
        round.play().message(ChatColor.GRAY + "Starter discs, equal skills, and calm wind.");
        var manager = NDGManager.getInstance();
        if (round.event() instanceof ClubhouseRound.Friend friend) {
            var ghosts = round.play().enableGhosts("Friend challenge", "/ndg friend ghost");
            if (friend.target() != null) for (var team : round.getTeams()) {
                var ghost = friend.target().ghost();
                ghosts.setBaseline(team.getOwner(), Math.toIntExact(ghost.totalStrokes()), 0, ghost, true);
            }
        } else if (round.event() instanceof ClubhouseRound.Signature signature) {
            var ghosts = round.play().enableGhosts("Signature hole", "/ndg featured hole-ghost");
            int hole = signature.hole();
            try {
                var course = signature.entry().course();
                var records = manager.getSignatureRecords();
                var standings = records.standings(course, hole, round.getCourse().holePars().get(hole));
                for (var team : round.getTeams()) for (var standing : standings) {
                    var score = standing.entry();
                    if (!score.player().equals(team.getOwner())) continue;
                    ghosts.setBaseline(score.player(), score.strokes(), hole,
                            records.ghost(course, hole, score.player(), score.strokes()), false);
                    break;
                }
            } catch (IOException failure) {
                log("Could not load signature hole records", failure);
            }
        }
    }

    public static void finish(ClubhouseRound round) {
        if (round.event() instanceof ClubhouseRound.Signature) {
            publishSignatureHoles(round);
            return;
        }
        for (var team : round.getTeams()) {
            var id = team.getOwner();
            Player player = Bukkit.getPlayer(id);
            if (player == null) continue;
            var card = round.getScoreCardByTeam(team);
            if (!round.eligible(card, id)) {
                player.sendMessage(ChatColor.YELLOW + "Hole out on every hole to complete this event card.");
                continue;
            }
            try {
                if (round.event() instanceof ClubhouseRound.Friend friend) {
                    if (friend.target() == null) {
                        var ghost = round.play().ghosts().completed(id, card);
                        if (ghost == null) {
                            player.sendMessage(ChatColor.YELLOW + "The card finished, but its full flight recording was unavailable.");
                            continue;
                        }
                        String code = NDGManager.getInstance().getFriendChallenges().publish(friend.entry(), player.getName(), ghost);
                        player.sendMessage(ChatColor.GREEN + "Friend challenge code: " + code);
                        var link = new TextComponent("[Copy /ndg friend play " + code + "]");
                        link.setColor(net.md_5.bungee.api.ChatColor.AQUA);
                        link.setClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, "/ndg friend play " + code));
                        player.spigot().sendMessage(link);
                    } else {
                        round.play().ghosts().sendComparison(player, false);
                    }
                } else if (round.event() instanceof ClubhouseRound.TourLeg leg) {
                    var tours = NDGManager.getInstance().getClubhouseTours();
                    if (!tours.open(leg.tour())) {
                        player.sendMessage(ChatColor.YELLOW + "The tour closed before this leg finished.");
                        continue;
                    }
                    var result = tours.submit(leg.tour(), leg.leg(), id, player.getName(), card.getTotalStrokes());
                    player.sendMessage(ChatColor.GREEN + "Tour leg " + (leg.leg() + 1) + " best: " + result.strokes().get(leg.leg()) + " strokes.");
                    if (result.complete()) {
                        player.sendMessage(ChatColor.GOLD + "Tour complete • " + result.total() + " combined strokes.");
                        awardLaurel(player);
                    }
                }
            } catch (IOException failure) {
                log("Could not save clubhouse event result", failure);
                player.sendMessage(ChatColor.RED + "Could not save the event result. Check the server log.");
            }
        }
    }

    public static void publishSignatureHoles(RoundImpl round) {
        var course = round.getCourse().libraryCourse();
        var records = NDGManager.getInstance().getSignatureRecords();
        var ghosts = round.play().ghosts();
        if (course == null || ghosts == null) return;
        for (var team : round.getTeams()) {
            var card = round.getScoreCardByTeam(team);
            Player player = Bukkit.getPlayer(team.getOwner());
            if (card == null || player == null) continue;
            if (round instanceof ClubhouseRound) ghosts.sendComparison(player, false);
            try {
                for (var hole : card.getBaskets().entrySet()) {
                    int number = hole.getKey();
                    int strokes = hole.getValue().strokes();
                    if (records.submit(course, number, player.getUniqueId(), player.getName(), strokes,
                            ghosts.recordedHole(player.getUniqueId(), number, strokes)))
                        player.sendMessage(ChatColor.GREEN + "New signature best on hole " + (number + 1) + ": " + strokes + " strokes.");
                }
            } catch (IOException failure) {
                log("Could not save signature hole records", failure);
                player.sendMessage(ChatColor.RED + "Could not save the signature record.");
            }
        }
    }

    public static void awardLaurel(Player player) {
        var profiles = NDGManager.getInstance().getPlayerDataManager();
        var data = profiles.getOrCreatePlayerData(player.getUniqueId());
        var previous = data.getDecalLocker();
        if (previous.owns(ScoreDecal.TOUR_LAUREL)) return;
        data.setDecalLocker(previous.unlock(ScoreDecal.TOUR_LAUREL));
        if (profiles.savePlayerData(player.getUniqueId())) {
            player.sendMessage(ChatColor.GOLD + "Tour Laurel unlocked. Equip it with /ndg decals equip tour-laurel.");
        } else {
            data.setDecalLocker(previous);
            player.sendMessage(ChatColor.YELLOW + "Your tour score is safe. Use /ndg tour claim to retry the reward.");
        }
    }

    private static void log(String message, IOException failure) {
        NormalDiscGolfPlugin.getPlugin(NormalDiscGolfPlugin.class).getLogger().log(Level.WARNING, message, failure);
    }
}
