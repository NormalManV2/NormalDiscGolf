package normalmanv2.normalDiscGolf.impl.command;

import normalmanv2.normalDiscGolf.api.round.GameRound;
import normalmanv2.normalDiscGolf.api.team.Team;
import normalmanv2.normalDiscGolf.common.command.PluginCommandHandler;
import normalmanv2.normalDiscGolf.common.invite.Invite;
import normalmanv2.normalDiscGolf.impl.NDGManager;
import normalmanv2.normalDiscGolf.impl.admin.AdminSettings;
import normalmanv2.normalDiscGolf.impl.clubhouse.PracticeTee;
import normalmanv2.normalDiscGolf.impl.cosmetic.ScoreDecal;
import normalmanv2.normalDiscGolf.impl.course.grid.CourseGenerationProfile;
import normalmanv2.normalDiscGolf.impl.course.grid.CourseTerrain;
import normalmanv2.normalDiscGolf.impl.disc.DiscModel;
import normalmanv2.normalDiscGolf.impl.gui.DiscShop;
import normalmanv2.normalDiscGolf.impl.gui.DecalShop;
import normalmanv2.normalDiscGolf.impl.gui.BagMenu;
import normalmanv2.normalDiscGolf.impl.gui.ClubhouseMenu;
import normalmanv2.normalDiscGolf.impl.gui.FeaturedCoursesMenu;
import normalmanv2.normalDiscGolf.impl.gui.PlayGuide;
import normalmanv2.normalDiscGolf.impl.gui.PrivateLobbyMenu;
import normalmanv2.normalDiscGolf.impl.gui.RoundScorecardMenu;
import normalmanv2.normalDiscGolf.impl.gui.RoundSummaryMenu;
import normalmanv2.normalDiscGolf.impl.event.PlayerQueueRoundEvent;
import normalmanv2.normalDiscGolf.impl.gui.round.RoundPickerGUI;
import normalmanv2.normalDiscGolf.impl.manager.party.PartyManager;
import normalmanv2.normalDiscGolf.impl.manager.round.queue.RoundQueueManager;
import normalmanv2.normalDiscGolf.impl.round.*;
import normalmanv2.normalDiscGolf.impl.player.PlayerData;
import normalmanv2.normalDiscGolf.impl.player.PlayerSkills;
import normalmanv2.normalDiscGolf.impl.player.score.PDGARating;
import normalmanv2.normalDiscGolf.impl.player.score.ScoreCard;
import normalmanv2.normalDiscGolf.impl.skill.Skill;
import normalmanv2.normalDiscGolf.impl.team.TeamImpl;
import normalmanv2.normalDiscGolf.impl.util.Constants;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class DiscGolfCommand implements PluginCommandHandler {

    private static final Duration PARTY_INVITE_DURATION = Duration.ofSeconds(60);
    private static final List<String> GHOST_ACTIONS = List.of("on", "off", "play", "compare");
    private static final Predicate<CommandSender> PLAYER = sender -> sender instanceof Player;
    private static final Predicate<CommandSender> FEATURED_MANAGER =
            sender -> sender.hasPermission(FeaturedCoursesMenu.MANAGE_PERMISSION);
    private static final Predicate<CommandSender> PROFILE_ADMIN =
            sender -> sender.hasPermission(ProfileAdminCommand.PERMISSION);

    private final Map<String, Route> routes = new LinkedHashMap<>();

    public DiscGolfCommand() {
        player("rounds", "menu", "", "Open the round picker.", (player, args) -> openMenu(player), none(), "play");
        player("rounds", "queue", " [mode] [new [public|private] [terrain [preset]]]", "Join the queue or create a lobby.",
                this::queuePlayer, DiscGolfCommand::queueSuggestions, "join");
        player("rounds", "leave", "", "Leave the round queue.", (player, args) -> leaveQueue(player), none(), "dequeue");
        player("rounds", "status", "", "Show your queue or round status.", (player, args) -> sendStatus(player), none());
        player("rounds", "lobby", " [status|ready|unready|start]", "Open the private lobby ready check.",
                this::privateLobby, options("status", "ready", "unready", "start"));
        player("rounds", "party", " [invite|accept|decline|leave|status]", "Manage your party.",
                this::handleParty, DiscGolfCommand::partySuggestions);
        player("rounds", "score", " [text]", "Show your scorecard.", (player, args) -> sendScore(player, textView(args)),
                options("text"), "scorecard");
        player("rounds", "summary", " [text]", "Show your latest completed round.", this::summary, options("text"));
        player("rounds", "rematch", " [same|new] [public|private]", "Queue another round from your latest generated course.",
                this::rematch, (sender, args) -> {
                    if (args.length == 2) return List.of("same", "new");
                    if (args.length == 3 && (args[1].equalsIgnoreCase("same") || args[1].equalsIgnoreCase("new")))
                        return List.of("public", "private");
                    return List.of();
                });
        player("rounds", "shot", " [menu|angle|stance|timing|preview|wind|cancel]", "Set up a shot or check wind.",
                (player, args) -> ShotCommand.execute(player, findActiveRound(player.getUniqueId()) instanceof RoundImpl round ? round : null, args),
                (sender, args) -> ShotCommand.complete(args));
        player("rounds", "camera", " [on|off]", "Toggle the disc-follow camera.", this::spectating, options("on", "off"));
        player("rounds", "replay", " [on|off]", "Toggle automatic instant replays.", this::spectating, options("on", "off"));
        player("rounds", "skip", "", "Exit a flyover, disc camera, or replay.", (player, args) -> skip(player), none());
        player("rounds", "lie", " [1|2]", "Return to your lie or choose a lie in Best Shot Doubles.",
                this::lie, this::lieSuggestions);
        player("rounds", "concede", "", "Concede the current hole.", (player, args) -> {
            if (findActiveRound(player.getUniqueId()) instanceof RoundImpl round) round.play().concede(player);
        }, none());
        player("rounds", "quit", "", "Forfeit and leave your round.",
                (player, args) -> NDGManager.getInstance().getRoundHandler().leavePlayer(player), none());
        player("rounds", "cancel", "", "Cancel a solo round. Multiplayer cancellation requires permission.",
                (player, args) -> cancelRound(player), none());

        player("clubhouse", "clubhouse", " [visit]", "Open the clubhouse or travel there.",
                this::clubhouse, options("visit"));
        player("clubhouse", "guide", " [lesson|retry|skip]", "Review controls or replay the putting lesson.",
                this::guide, options("lesson", "retry", "skip"));
        player("clubhouse", "practice", " [tee <id>|repeat|compare|ladder|targets|leave]", "Practice between rounds.",
                this::practice, DiscGolfCommand::practiceSuggestions);
        player("clubhouse", "shop", " [buy|pack <disc>]", "Browse rotating stock, buy discs, or add one to your bag.",
                this::shop, DiscGolfCommand::shopSuggestions);
        player("clubhouse", "bag", "", "Pack owned discs or select one for your shot.",
                (player, args) -> BagMenu.open(player), none());
        player("clubhouse", "decals", " [buy|equip|preview <decal>]", "Browse and equip score decals.",
                this::decals, DiscGolfCommand::decalSuggestions);
        player("clubhouse", "pack", " [status|retry]", "Check or retry resource pack delivery.",
                this::resourcePack, options("status", "retry"));
        player("clubhouse", "career", "", "Show your division, rating, and skills.",
                (player, args) -> sendProfile(player), none());
        route("clubhouse", "profile", "", "Show player progress or administer profiles with permission.",
                PLAYER.or(PROFILE_ADMIN), this::profile, ProfileAdminCommand::complete, "stats");

        player("courses", "course", " [list|play|create|edit]", "Browse or edit custom courses.",
                (player, args) -> CourseCommand.execute(player, args, RoundQueueManager.QueueResult::message),
                (sender, args) -> CourseCommand.complete((Player) sender, args));
        player("courses", "library", " [code <code>|ghost]", "Browse saved courses, preview a share code, or view your ghost.",
                this::library, DiscGolfCommand::librarySuggestions);
        route("courses", "featured", " [action]", "Browse featured layouts or manage the shelf with permission.",
                PLAYER.or(FEATURED_MANAGER), (sender, args) -> FeaturedCoursesCommand.execute(sender, args, RoundQueueManager.QueueResult::message),
                DiscGolfCommand::featuredSuggestions);
        player("courses", "friend", " [record|preview|play|ghost]", "Create or play a friend challenge.",
                ClubhouseEventCommand::execute, DiscGolfCommand::friendSuggestions);
        route("courses", "tour", " [action]", "Play a clubhouse tour or schedule one with permission.",
                PLAYER.or(FEATURED_MANAGER), ClubhouseEventCommand::execute, DiscGolfCommand::tourSuggestions);

        player("competition", "daily", " [play|leaderboard|ghost]", "Play today's course or view the daily leaderboard.",
                this::daily, (sender, args) -> DailyCourseCommand.complete(args));
        player("competition", "tournament", " [signup|withdraw|standings|status]", "Enter the weekly tournament or view standings.",
                WeeklyTournamentCommand::execute, (sender, args) -> WeeklyTournamentCommand.complete(args));
        player("competition", "season", " [leaderboard|history]", "View season standings, rewards, and history.",
                RankedSeasonCommand::execute, (sender, args) -> RankedSeasonCommand.complete(args));
        route("server", "admin", " [action]", "Configure NDG, run setup, and manage backups.",
                sender -> sender.hasPermission(AdminSettings.PERMISSION), AdminCommand::execute, AdminCommand::complete);
        route("", "help", " [topic|command]", "Find commands and syntax.",
                sender -> true, this::help, this::helpSuggestions);
    }

    @Override
    public void execute(CommandSender sender, String[] args) {
        if (args.length == 0) {
            help(sender, args);
            return;
        }
        Route route = routes.get(args[0].toLowerCase(Locale.ROOT));
        if (route == null) {
            sender.sendMessage(ChatColor.YELLOW + "Unknown disc golf command. Use /ndg help for command topics.");
            return;
        }
        route.action().accept(sender, args);
    }

    @Override
    public List<String> suggestions(CommandSender sender, String[] args) {
        if (args.length == 1) {
            return routes.entrySet().stream().filter(entry -> entry.getValue().visible().test(sender))
                    .map(Map.Entry::getKey).toList();
        }
        Route route = routes.get(args[0].toLowerCase(Locale.ROOT));
        if (route == null || !route.visible().test(sender)) return List.of();
        return route.suggestions().apply(sender, args);
    }

    private void player(String topic, String name, String parameters, String description,
                        BiConsumer<Player, String[]> action, BiFunction<CommandSender, String[], List<String>> suggestions,
                        String... aliases) {
        route(topic, name, parameters, description, PLAYER, (sender, args) -> {
            if (sender instanceof Player player) action.accept(player, args);
            else sender.sendMessage(ChatColor.RED + "Only players can use /ndg " + name + ".");
        }, suggestions, aliases);
    }

    private void route(String topic, String name, String parameters, String description, Predicate<CommandSender> visible,
                       BiConsumer<CommandSender, String[]> action, BiFunction<CommandSender, String[], List<String>> suggestions,
                       String... aliases) {
        Route route = new Route(topic, name, parameters, description, visible, action, suggestions);
        addRoute(name, route);
        for (String alias : aliases) addRoute(alias, route);
    }

    private void addRoute(String name, Route route) {
        if (routes.putIfAbsent(name, route) != null) throw new IllegalStateException("Duplicate NDG subcommand " + name);
    }

    private record Route(String topic, String name, String parameters, String description, Predicate<CommandSender> visible,
                         BiConsumer<CommandSender, String[]> action, BiFunction<CommandSender, String[], List<String>> suggestions) {
        void showUsage(CommandSender sender) {
            sender.sendMessage(ChatColor.AQUA + "/ndg " + name + parameters + ChatColor.GRAY + " - " + description);
        }
    }

    private static BiFunction<CommandSender, String[], List<String>> none() {
        return (sender, args) -> List.of();
    }

    private static BiFunction<CommandSender, String[], List<String>> options(String... values) {
        List<String> options = List.of(values);
        return (sender, args) -> args.length == 2 ? options : List.of();
    }

    private List<Route> visibleRoutes(CommandSender sender) {
        return routes.values().stream().distinct().filter(route -> route.visible().test(sender)).toList();
    }

    private List<String> helpSuggestions(CommandSender sender, String[] args) {
        if (args.length != 2) return List.of();
        return visibleRoutes(sender).stream()
                .flatMap(route -> Stream.of(route.topic(), route.name())).filter(option -> !option.isEmpty()).toList();
    }

    private void help(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(ChatColor.GOLD + "NormalDiscGolf commands");
            if (sender instanceof Player) {
                sender.sendMessage(ChatColor.GRAY + "Use /ndg menu to play or /ndg guide to learn the controls.");
            }
            String topics = visibleRoutes(sender).stream().map(Route::topic).filter(topic -> !topic.isEmpty())
                    .distinct().collect(Collectors.joining("|"));
            if (!topics.isEmpty()) sender.sendMessage(ChatColor.AQUA + "/ndg help <" + topics + "> or /ndg help <command>");
            return;
        }

        String target = args[1].toLowerCase(Locale.ROOT);
        var topicRoutes = visibleRoutes(sender).stream().filter(route -> route.topic().equals(target)).toList();
        if (!topicRoutes.isEmpty()) {
            topicRoutes.forEach(route -> route.showUsage(sender));
            if (target.equals("rounds")) sender.sendMessage(ChatColor.AQUA + "/throwdisc [disc] [backhand|forehand]");
            return;
        }
        Route route = routes.get(target);
        if (route == null || !route.visible().test(sender)) {
            sender.sendMessage(ChatColor.YELLOW + "Command or topic unavailable. Use /ndg help for available topics.");
            return;
        }
        route.showUsage(sender);
        switch (route.name()) {
            case "queue" -> sender.sendMessage(ChatColor.GRAY + "Modes available through the queue: " + String.join(", ", queueFormats()));
            case "profile" -> {
                if (PROFILE_ADMIN.test(sender)) ProfileAdminCommand.help(sender);
            }
            case "admin" -> sender.sendMessage(ChatColor.GRAY + "Actions: " + String.join(", ", AdminCommand.ACTIONS));
            case "featured" -> {
                if (FEATURED_MANAGER.test(sender)) {
                    sender.sendMessage(ChatColor.GRAY + "/ndg featured <pin|unpin> <code>");
                }
            }
            case "tour" -> {
                if (FEATURED_MANAGER.test(sender)) {
                    sender.sendMessage(ChatColor.GRAY + "/ndg tour schedule <code> <code> <code>");
                }
            }
        }
    }

    private void profile(CommandSender sender, String[] args) {
        if (args.length > 1) ProfileAdminCommand.execute(sender, args);
        else if (sender instanceof Player player) sendProfile(player);
        else help(sender, new String[]{"help", "profile"});
    }

    private void summary(Player player, String[] args) {
        var summary = NDGManager.getInstance().getPlayerDataManager().getOrCreatePlayerData(player.getUniqueId()).getLatestRoundSummary();
        if (summary == null) player.sendMessage(ChatColor.YELLOW + "Finish a round to see a round summary.");
        else if (textView(args)) summary.sendTo(player);
        else RoundSummaryMenu.open(player, summary);
    }

    private void privateLobby(Player player, String[] args) {
        if (args.length == 1) {
            PrivateLobbyMenu.open(player);
            return;
        }
        var queue = NDGManager.getInstance().getRoundQueueManager();
        String action = args[1].toLowerCase(Locale.ROOT);
        if (args.length != 2) {
            player.sendMessage(ChatColor.YELLOW + "Use /ndg lobby [status|ready|unready|start].");
            return;
        }
        switch (action) {
            case "status" -> {
                var status = queue.readyCheck(player.getUniqueId());
                if (status == null) player.sendMessage(ChatColor.YELLOW + "You do not have a private lobby.");
                else {
                    player.sendMessage(ChatColor.AQUA + (status.courseReady() ? "Course ready" : "Preparing course"));
                    for (var member : status.players()) player.sendMessage(ChatColor.GRAY + member.name()
                            + (status.leader().equals(member.id()) ? " (leader)" : "")
                            + " • " + (member.ready() ? "Ready" : "Waiting"));
                }
            }
            case "ready", "unready" -> {
                if (!queue.setReady(player, action.equals("ready")))
                    player.sendMessage(ChatColor.YELLOW + "You do not have a private lobby.");
            }
            case "start" -> {
                String failure = queue.startPrivateLobby(player);
                if (failure != null) player.sendMessage(ChatColor.YELLOW + failure);
            }
            default -> player.sendMessage(ChatColor.YELLOW + "Use /ndg lobby [status|ready|unready|start].");
        }
    }

    private void rematch(Player player, String[] args) {
        if (args.length == 1) {
            summary(player, args);
            return;
        }
        boolean same = args[1].equalsIgnoreCase("same");
        if ((!same && !args[1].equalsIgnoreCase("new")) || args.length > 3 || args.length == 3 && !isVisibility(args[2])) {
            player.sendMessage(ChatColor.YELLOW + "Use /ndg rematch <same|new> [public|private].");
            return;
        }
        var manager = NDGManager.getInstance();
        var summary = manager.getPlayerDataManager().getOrCreatePlayerData(player.getUniqueId()).getLatestRoundSummary();
        if (summary == null || summary.rematch() == null) {
            player.sendMessage(ChatColor.YELLOW + "Finish a generated recreational round to use a rematch.");
            return;
        }
        boolean privateLobby = args.length == 3 ? args[2].equalsIgnoreCase("private") : summary.rematch().privateLobby();
        var result = manager.getRoundQueueManager().rematch(player, summary, same, privateLobby);
        if (result != RoundQueueManager.QueueResult.SUCCESS) player.sendMessage(ChatColor.RED + result.message());
    }

    private void clubhouse(Player player, String[] args) {
        if (args.length == 2 && args[1].equalsIgnoreCase("visit")) NDGManager.getInstance().getClubhouse().visit(player);
        else ClubhouseMenu.open(player);
    }

    private void library(Player player, String[] args) {
        if (args.length >= 2 && args[1].equalsIgnoreCase("ghost"))
            CourseRecordsCommand.ghost(player, findActiveRound(player.getUniqueId()), args);
        else CourseLibraryCommand.execute(player, args, RoundQueueManager.QueueResult::message);
    }

    private void daily(Player player, String[] args) {
        if (args.length == 2 && args[1].equalsIgnoreCase("play")) queuePlayer(player, new String[]{"queue", "daily"});
        else if (args.length >= 2 && args[1].equalsIgnoreCase("ghost"))
            DailyCourseCommand.ghost(player, findActiveRound(player.getUniqueId()), args);
        else DailyCourseCommand.leaderboard(player, args);
    }

    private void skip(Player player) {
        RoundPresentation.skip(player);
        if (findActiveRound(player.getUniqueId()) instanceof RoundImpl round) round.play().spectating().skip(player.getUniqueId());
        else NDGManager.getInstance().getClubhouse().skipRangeCamera(player.getUniqueId());
    }

    private void lie(Player player, String[] args) {
        if (!(findActiveRound(player.getUniqueId()) instanceof RoundImpl round)) return;
        if (args.length > 1) {
            int choice = switch (args[1]) {
                case "1" -> 1;
                case "2" -> 2;
                default -> 0;
            };
            if (args.length > 3) player.sendMessage(ChatColor.RED + "Use /ndg lie 1 or /ndg lie 2.");
            else round.play().chooseLie(player, choice, args.length == 3 ? args[2] : null);
            return;
        }
        if (round.play().showLieOptions(player)) return;
        if (round.play().inFlight()) {
            player.sendMessage(ChatColor.RED + "Wait for the disc to land.");
            return;
        }
        if (round.play().spectating().replaying()) {
            player.sendMessage(ChatColor.RED + "Wait for the instant replay to finish.");
            return;
        }
        RoundPresentation.skip(player);
        if (round.isOver()) return;
        var lie = round.play().lie(round.play().team(player.getUniqueId()));
        if (lie != null) player.teleport(lie);
    }

    private static List<String> librarySuggestions(CommandSender sender, String[] args) {
        if (args.length == 2) return CourseLibraryCommand.ACTIONS;
        if (args.length == 3 && args[1].equalsIgnoreCase("ghost")) return GHOST_ACTIONS;
        return List.of();
    }

    private static List<String> featuredSuggestions(CommandSender sender, String[] args) {
        if (args.length == 2) {
            var actions = new ArrayList<String>();
            if (sender instanceof Player) actions.addAll(List.of("challenge", "holes", "hole-play", "hole-records",
                    "hole-ghost", "preview", "save", "play", "board", "records", "play-record"));
            if (FEATURED_MANAGER.test(sender)) actions.addAll(List.of("pin", "unpin"));
            return actions;
        }
        if (!(sender instanceof Player)) return List.of();
        if (args.length == 3 && args[1].equalsIgnoreCase("hole-ghost")) return GHOST_ACTIONS;
        if (!args[1].equalsIgnoreCase("challenge")) return List.of();
        if (args.length == 3) return List.of("play", "records", "archive", "ghost");
        if (args.length == 4 && args[2].equalsIgnoreCase("ghost")) return GHOST_ACTIONS;
        return List.of();
    }

    private static List<String> friendSuggestions(CommandSender sender, String[] args) {
        if (args.length == 2) return List.of("record", "preview", "play", "ghost");
        if (args.length == 3 && args[1].equalsIgnoreCase("ghost")) return GHOST_ACTIONS;
        return List.of();
    }

    private static List<String> tourSuggestions(CommandSender sender, String[] args) {
        if (args.length != 2) return List.of();
        var actions = new ArrayList<String>();
        if (sender instanceof Player) actions.addAll(List.of("play", "board", "claim"));
        if (FEATURED_MANAGER.test(sender)) actions.add("schedule");
        return actions;
    }

    private static List<String> practiceSuggestions(CommandSender sender, String[] args) {
        if (args.length == 2) return List.of("tee", "repeat", "compare", "ladder", "targets", "leave");
        if (args.length == 3 && args[1].equalsIgnoreCase("tee")) {
            return Arrays.stream(PracticeTee.values()).filter(NDGManager.getInstance().getClubhouse()::available)
                    .map(PracticeTee::id).toList();
        }
        return List.of();
    }

    private static final List<String> SHOP_ACTIONS = List.of("buy", "pack", "equip");
    private static final List<String> DECAL_ACTIONS = List.of("buy", "equip", "preview");

    private static List<String> shopSuggestions(CommandSender sender, String[] args) {
        if (args.length == 2) return SHOP_ACTIONS;
        if (args.length == 3 && SHOP_ACTIONS.contains(args[1].toLowerCase(Locale.ROOT))) {
            return NDGManager.getInstance().getDiscCatalog().models().stream().map(DiscModel::id).toList();
        }
        return List.of();
    }

    private static List<String> decalSuggestions(CommandSender sender, String[] args) {
        if (args.length == 2) return DECAL_ACTIONS;
        if (args.length == 3 && DECAL_ACTIONS.contains(args[1].toLowerCase(Locale.ROOT))) {
            return Arrays.stream(ScoreDecal.values()).map(ScoreDecal::id).toList();
        }
        return List.of();
    }

    private static List<String> queueSuggestions(CommandSender sender, String[] args) {
        if (args.length == 2) return queueFormats();
        RoundFormat format = RoundFormat.parse(args[1]);
        if (format == null || !format.canQueueDirectly()) return List.of();
        if (args.length == 3) return List.of("new");
        if (!"new".equalsIgnoreCase(args[2])) return List.of();
        if (args.length == 4) {
            var choices = new ArrayList<>(List.of("public", "private"));
            if (format != RoundFormat.DAILY) NDGManager.getInstance().getRoundQueueManager().availableTerrains()
                    .stream().map(CourseTerrain::id).forEach(choices::add);
            return choices;
        }
        if (format == RoundFormat.DAILY) return List.of();
        int terrainIndex = isVisibility(args[3]) ? 4 : 3;
        var queue = NDGManager.getInstance().getRoundQueueManager();
        if (args.length == terrainIndex + 1) return queue.availableTerrains().stream().map(CourseTerrain::id).toList();
        CourseTerrain terrain = CourseTerrain.parse(args[terrainIndex]);
        if (args.length == terrainIndex + 2 && terrain != null) {
            return queue.lobbyProfiles(terrain).stream().map(CourseGenerationProfile::id).filter(Objects::nonNull).toList();
        }
        return List.of();
    }

    private static boolean isVisibility(String value) {
        return "public".equalsIgnoreCase(value) || "private".equalsIgnoreCase(value);
    }

    private List<String> lieSuggestions(CommandSender sender, String[] args) {
        if (args.length == 2 && sender instanceof Player player
                && findActiveRound(player.getUniqueId()) instanceof BestShotRound best
                && best.play().choosingLie() != null && best.play().choosingLie().contains(player.getUniqueId())) {
            return List.of("1", "2");
        }
        return List.of();
    }

    private static List<String> partySuggestions(CommandSender sender, String[] args) {
        if (args.length == 2) return List.of("invite", "accept", "decline", "leave", "status");
        if (args.length == 3 && args[1].equalsIgnoreCase("invite") && sender instanceof Player inviter) {
            return Bukkit.getOnlinePlayers().stream().filter(player -> !player.equals(inviter) && inviter.canSee(player))
                    .map(Player::getName).toList();
        }
        return List.of();
    }

    private void shop(Player player, String[] args) {
        if (args.length == 1) {
            DiscShop.open(player);
            return;
        }
        boolean buy = args[1].equalsIgnoreCase("buy");
        if (args.length != 3 || !SHOP_ACTIONS.contains(args[1].toLowerCase(Locale.ROOT))) {
            player.sendMessage(ChatColor.YELLOW + "Use /ndg shop or /ndg shop <buy|pack> <disc>.");
            return;
        }
        DiscModel model = NDGManager.getInstance().getDiscCatalog().find(args[2]);
        if (model == null) {
            player.sendMessage(ChatColor.RED + "Unknown disc. Open /ndg shop to see available discs.");
            return;
        }
        DiscShop.change(player, model, buy);
    }

    private void decals(Player player, String[] args) {
        if (args.length == 1) {
            DecalShop.open(player);
            return;
        }
        if (args.length != 3 || !DECAL_ACTIONS.contains(args[1].toLowerCase(Locale.ROOT))) {
            player.sendMessage(ChatColor.YELLOW + "Use /ndg decals or /ndg decals <buy|equip|preview> <decal>.");
            return;
        }
        ScoreDecal decal = ScoreDecal.find(args[2]);
        if (decal == null) {
            player.sendMessage(ChatColor.RED + "Unknown score decal. Open /ndg decals to see the selection.");
            return;
        }
        if (args[1].equalsIgnoreCase("preview")) DecalShop.preview(player, decal);
        else DecalShop.change(player, decal, args[1].equalsIgnoreCase("buy"));
    }

    private void resourcePack(Player player, String[] args) {
        try {
            var pack = NDGManager.getInstance().getPacked();
            if (args.length == 2 && args[1].equalsIgnoreCase("retry") && pack.send(player)) {
                player.sendMessage(ChatColor.GREEN + "Disc models offered again.");
                return;
            }
            player.sendMessage((pack.loaded(player) ? ChatColor.GREEN : ChatColor.GRAY) + pack.delivery(player).guidance());
        } catch (java.io.IOException | RuntimeException failure) {
            player.sendMessage(ChatColor.YELLOW + "The disc pack is unavailable. Vanilla disc icons are active.");
        }
    }

    private void queuePlayer(Player player, String[] args) {
        RoundFormat selected = args.length >= 2 ? RoundFormat.parse(args[1]) : RoundFormat.FFA;
        if (selected == null) {
            player.sendMessage(ChatColor.RED + RoundQueueManager.QueueResult.INVALID_FORMAT.message());
            return;
        }
        if (!selected.canQueueDirectly()) {
            player.sendMessage(ChatColor.YELLOW + "Use /ndg tournament signup for the weekly tournament.");
            return;
        }
        String roundFormat = selected.id();
        String lobby = args.length >= 3 ? args[2] : null;
        boolean hasVisibility = args.length >= 4 && "new".equalsIgnoreCase(lobby) && isVisibility(args[3]);
        int terrainIndex = hasVisibility ? 4 : 3;
        boolean privateLobby = hasVisibility && args[3].equalsIgnoreCase("private");
        CourseTerrain terrain = args.length > terrainIndex ? CourseTerrain.parse(args[terrainIndex]) : null;
        if (args.length > terrainIndex + 2 || args.length > terrainIndex && (!"new".equalsIgnoreCase(lobby) || terrain == null)) {
            player.sendMessage(ChatColor.RED + RoundQueueManager.QueueResult.TERRAIN_UNAVAILABLE.message());
            return;
        }
        String preset = args.length == terrainIndex + 2 ? args[terrainIndex + 1] : null;

        GameRound activeRound = this.findActiveRound(player.getUniqueId());
        if (activeRound != null) {
            player.sendMessage(ChatColor.RED + "You are already in an active round.");
            return;
        }

        GameRound preparingRound = this.findPreparingRound(player.getUniqueId());
        RoundQueueManager queueManager = NDGManager.getInstance().getRoundQueueManager();
        if (preparingRound != null && !queueManager.isRoundQueued(preparingRound)) {
            player.sendMessage(ChatColor.RED + "Your round is preparing. Please wait for the course to finish.");
            return;
        }

        Optional<String> queuedFormat = queueManager.getQueuedRoundFormat(player.getUniqueId());
        if (lobby == null && queuedFormat.map(RoundFormat::parse).orElse(null) == selected) {
            player.sendMessage(ChatColor.YELLOW + "You are already queued for " + this.displayFormat(roundFormat) + ".");
            return;
        }

        Team party = NDGManager.getInstance().getPartyManager().getPartyById(player.getUniqueId());
        if (party != null) {
            if (!party.getOwner().equals(player.getUniqueId())) {
                player.sendMessage(ChatColor.RED + "Only the party leader can queue the party.");
                return;
            }

            this.queueParty(player, party, roundFormat, lobby, terrain, preset, privateLobby);
            return;
        }
        if (lobby != null) {
            this.queueParty(player, null, roundFormat, lobby, terrain, preset, privateLobby);
            return;
        }

        Bukkit.getPluginManager().callEvent(new PlayerQueueRoundEvent(
                player.getUniqueId(),
                queueManager.getQueuedRounds(),
                roundFormat));
    }

    private void leaveQueue(Player player) {
        Team party = NDGManager.getInstance().getPartyManager().getPartyById(player.getUniqueId());
        if (party != null && party.getOwner().equals(player.getUniqueId())) {
            boolean removedAny = false;
            for (UUID playerId : party.getTeamMembers()) {
                removedAny |= NDGManager.getInstance()
                        .getRoundQueueManager()
                        .removePlayerFromQueue(playerId);
            }

            if (removedAny) {
                this.sendPartyMessage(party, ChatColor.GREEN + "Your party left the disc golf queue.");
                return;
            }
        }

        boolean removed = NDGManager.getInstance()
                .getRoundQueueManager()
                .removePlayerFromQueue(player.getUniqueId());

        if (removed) {
            player.sendMessage(ChatColor.GREEN + "You left the disc golf queue.");
            return;
        }

        player.sendMessage(ChatColor.YELLOW + "You are not currently queued.");
    }

    private void openMenu(Player player) {
        NDGManager.getInstance()
                .getGuiManager()
                .openGUI(new RoundPickerGUI(), player);
    }

    private void spectating(Player player, String[] args) {
        UUID id = player.getUniqueId();
        boolean live = args[0].equalsIgnoreCase("camera");
        if (!(findActiveRound(id) instanceof RoundImpl round)) {
            if (live) rangeCamera(player, args);
            else player.sendMessage(ChatColor.RED + "Instant replay settings are available during a round.");
            return;
        }
        var camera = round.play().spectating();
        String label = live ? "Disc camera" : "Instant replays";
        if (!(live ? camera.cameraAvailable() : camera.replaysAvailable())) {
            player.sendMessage(ChatColor.RED + label + " disabled by the server.");
            return;
        }
        if (args.length == 2 && (args[1].equalsIgnoreCase("on") || args[1].equalsIgnoreCase("off"))) {
            boolean enabled = args[1].equalsIgnoreCase("on");
            if (live) camera.follow(player, enabled);
            else camera.watchReplays(id, enabled);
        } else if (args.length != 1) {
            player.sendMessage(ChatColor.RED + "Use /ndg " + args[0].toLowerCase(Locale.ROOT) + " <on|off>.");
            return;
        }
        boolean enabled = live ? camera.follows(id) : camera.watchesReplays(id);
        player.sendMessage(ChatColor.AQUA + label + ": " + (enabled ? "on" : "off") + " for this round.");
    }

    private void rangeCamera(Player player, String[] args) {
        var clubhouse = NDGManager.getInstance().getClubhouse();
        if (!clubhouse.rangeCameraAvailable()) {
            player.sendMessage(ChatColor.RED + "Disc camera disabled by the server.");
            return;
        }
        UUID id = player.getUniqueId();
        if (args.length == 2 && (args[1].equalsIgnoreCase("on") || args[1].equalsIgnoreCase("off"))) {
            clubhouse.rangeCameraEnabled(id, args[1].equalsIgnoreCase("on"));
        } else if (args.length != 1) {
            player.sendMessage(ChatColor.RED + "Use /ndg camera <on|off>.");
            return;
        }
        player.sendMessage(ChatColor.AQUA + "Disc camera: " + (clubhouse.rangeCameraEnabled(id) ? "on" : "off")
                + " for practice range throws.");
    }

    private void sendStatus(Player player) {
        GameRound activeRound = this.findActiveRound(player.getUniqueId());
        if (activeRound != null) {
            player.sendMessage(ChatColor.GREEN + "You are in an active round.");
            if (activeRound instanceof MatchPlayRound match) {
                player.sendMessage(ChatColor.GRAY + "Mode: Match Play");
                player.sendMessage(ChatColor.GOLD + match.scoreLine());
            }
            if (activeRound instanceof EliminationRound elimination) {
                player.sendMessage(ChatColor.GRAY + "Mode: Elimination");
                player.sendMessage(ChatColor.GOLD + elimination.stageLine());
            }
            if (activeRound instanceof ArcadeRound arcade) {
                player.sendMessage(ChatColor.LIGHT_PURPLE + "Mode: Arcade");
                player.sendMessage(ChatColor.GRAY + arcade.chargeSummary(player.getUniqueId()));
            }
            if (activeRound instanceof AceRaceRound race) {
                Team side = race.play().team(player.getUniqueId());
                player.sendMessage(ChatColor.GRAY + "Mode: Ace Race");
                player.sendMessage(ChatColor.GOLD + "Aces: " + race.getScoreCardByTeam(side).getHoledOutCount()
                        + " • This hole: " + race.holeResult(side));
            }
            if (activeRound instanceof ClosestToPinRound closest) {
                Team side = closest.play().team(player.getUniqueId());
                player.sendMessage(ChatColor.GRAY + "Mode: Closest to Pin");
                player.sendMessage(ChatColor.GOLD + "Total: " + closest.total(side).label()
                        + " • This hole: " + closest.holeResult(side));
            }
            RoundFormat mode = RoundFormat.of(activeRound);
            if (mode != null && mode.usesPairedAttempts()) player.sendMessage(ChatColor.GRAY + "Mode: " + mode.label());
            if (mode == RoundFormat.ONE_DISC && activeRound instanceof normalmanv2.normalDiscGolf.impl.round.RoundImpl round) {
                var locked = round.play().lockedDisc(player.getUniqueId());
                player.sendMessage(ChatColor.GRAY + "Mode: " + mode.label());
                player.sendMessage(ChatColor.GRAY + (locked == null ? "Choose your disc in /ndg bag."
                        : "Locked disc: " + locked.displayName()));
            }
            if (mode == RoundFormat.DISC_ROULETTE && activeRound instanceof normalmanv2.normalDiscGolf.impl.round.RoundImpl round) {
                var drawn = round.play().rouletteDisc(player.getUniqueId());
                player.sendMessage(ChatColor.GRAY + "Mode: " + mode.label());
                player.sendMessage(ChatColor.GRAY + (drawn == null ? "Waiting for your next draw."
                        : "Drawn disc: " + drawn.displayName()));
            }
            player.sendMessage(ChatColor.GRAY + "Hole: " + (activeRound.getCurrentHole() + 1) + "/" + activeRound.getCourse().holes());
            if (activeRound instanceof normalmanv2.normalDiscGolf.impl.round.RoundImpl round)
                player.sendMessage(ChatColor.AQUA + round.play().courseEvents().current().status());
            if (activeRound.getCourse() instanceof normalmanv2.normalDiscGolf.impl.course.CourseImpl course) {
                if (activeRound instanceof FeaturedChallengeRound featured)
                    player.sendMessage(ChatColor.GOLD + featured.definition().description());
                player.sendMessage(ChatColor.AQUA + (activeRound instanceof DailyRound daily ? daily.definition().description() : course.generationInfo()));
                player.sendMessage(ChatColor.GRAY + "Layout: " + course.holeName(activeRound.getCurrentHole()));
            }
            player.sendMessage(ChatColor.GRAY + "Players: " + this.countPlayers(activeRound));
            player.sendMessage(ChatColor.GRAY + "Round: " + activeRound.getId());
            return;
        }

        var queue = NDGManager.getInstance().getRoundQueueManager();
        GameRound preparingRound = this.findPreparingRound(player.getUniqueId());
        if (preparingRound != null && !queue.isRoundQueued(preparingRound)) {
            player.sendMessage(ChatColor.YELLOW + "Your round is preparing.");
            if (preparingRound.getCourse() instanceof normalmanv2.normalDiscGolf.impl.course.CourseImpl course)
                player.sendMessage(ChatColor.AQUA + course.generationInfo());
            player.sendMessage(ChatColor.GRAY + "Round: " + preparingRound.getId());
            player.sendMessage(ChatColor.GRAY + "Players: " + this.countPlayers(preparingRound));
            player.sendMessage(ChatColor.GRAY + "You will be teleported when the course is ready.");
            return;
        }

        var custom = queue.getQueuedCustomCourse(player.getUniqueId());
        if (custom.isPresent()) {
            player.sendMessage(ChatColor.YELLOW + "You are queued for custom course " + custom.get().name() + ".");
            return;
        }
        GameRound queued = queue.getQueuedRound(player.getUniqueId()).orElse(null);
        if (queued != null) {
            var format = RoundFormat.of(queued);
            player.sendMessage(ChatColor.YELLOW + "You are queued for " + (format == null ? "FFA" : format.label()) + ".");
            if (queued.getCourse() instanceof normalmanv2.normalDiscGolf.impl.course.CourseImpl course)
                player.sendMessage(ChatColor.AQUA + course.generationInfo());
            player.sendMessage(ChatColor.GRAY + "Lobby: " + queued.getId());
            return;
        }

        player.sendMessage(ChatColor.YELLOW + "You are not in a round or queue.");
    }

    private void guide(Player player, String[] args) {
        if (args.length == 1) {
            PlayGuide.open(player);
            return;
        }
        var clubhouse = NDGManager.getInstance().getClubhouse();
        if (args.length == 2) switch (args[1].toLowerCase(Locale.ROOT)) {
            case "lesson" -> { clubhouse.openLesson(player); return; }
            case "retry" -> { clubhouse.startLesson(player); return; }
            case "skip" -> { clubhouse.skipLesson(player); return; }
            default -> { }
        }
        player.sendMessage(ChatColor.YELLOW + "Use /ndg guide [lesson|retry|skip].");
    }

    private void practice(Player player, String[] args) {
        var clubhouse = NDGManager.getInstance().getClubhouse();
        if (args.length == 1) clubhouse.openPractice(player);
        else if (args.length == 2 && args[1].equalsIgnoreCase("leave")) {
            boolean left = clubhouse.leavePractice(player.getUniqueId());
            player.sendMessage(ChatColor.GRAY + (left ? "Practice ended." : "Choose a trial disc with /ndg practice."));
        } else if (args.length == 2 && args[1].equalsIgnoreCase("repeat")) clubhouse.repeat(player);
        else if (args.length == 2 && args[1].equalsIgnoreCase("compare")) clubhouse.compare(player);
        else if (args.length == 2 && args[1].equalsIgnoreCase("ladder")) clubhouse.openPuttingLadder(player);
        else if (args.length == 2 && args[1].equalsIgnoreCase("targets")) clubhouse.openRangeTargets(player);
        else if (args.length == 3 && args[1].equalsIgnoreCase("tee") && PracticeTee.parse(args[2]) != null)
            clubhouse.takeTee(player, PracticeTee.parse(args[2]));
        else player.sendMessage(ChatColor.YELLOW + "Use /ndg practice [tee <4|8|12|drive|gap>|repeat|compare|ladder|leave].");
    }

    private static boolean textView(String[] args) {
        return args.length == 2 && args[1].equalsIgnoreCase("text");
    }

    private void sendScore(Player player, boolean text) {
        GameRound activeRound = this.findActiveRound(player.getUniqueId());
        if (activeRound == null) {
            player.sendMessage(ChatColor.RED + "You are not in an active round.");
            return;
        }
        if (!text && activeRound instanceof RoundImpl round && round.getScoreCardById(player.getUniqueId()) != null) {
            RoundScorecardMenu.open(player, round);
            return;
        }
        if (activeRound instanceof MatchPlayRound match) {
            sendMatchScore(player, match);
            return;
        }
        if (activeRound instanceof AceRaceRound race) {
            player.sendMessage(ChatColor.GREEN + "Ace Race scorecard");
            player.sendMessage(ChatColor.GRAY + "Hole: " + (race.getCurrentHole() + 1) + "/" + race.getCourse().holes());
            for (var entry : race.standings()) player.sendMessage(ChatColor.GOLD + entry.line());
            return;
        }
        if (activeRound instanceof ClosestToPinRound closest) {
            player.sendMessage(ChatColor.GREEN + "Closest to Pin scorecard");
            player.sendMessage(ChatColor.GRAY + "Hole: " + (closest.getCurrentHole() + 1) + "/" + closest.getCourse().holes());
            for (var entry : closest.standings()) player.sendMessage(ChatColor.GOLD + entry.line());
            return;
        }
        if (activeRound instanceof EliminationRound elimination) {
            int hole = elimination.getCurrentHole();
            player.sendMessage(ChatColor.GREEN + "Elimination scorecard");
            player.sendMessage(ChatColor.GRAY + "Hole: " + (hole + 1) + "/" + elimination.getCourse().holes());
            player.sendMessage(ChatColor.GOLD + elimination.stageLine());
            for (Team team : elimination.getTeams()) {
                var card = elimination.getScoreCardByTeam(team);
                var finished = card.getHoleScores().get(hole);
                String result = elimination.isSafe(team) ? "safe"
                        : finished == null ? card.getCurrentStrokes() + " so far" : finished + " (finished)";
                player.sendMessage(ChatColor.GRAY + formatTeamMembers(team) + ": " + result);
            }
            return;
        }

        Team playerTeam = this.findPlayerTeam(activeRound, player.getUniqueId());
        ScoreCard scoreCard = activeRound.getScoreCardById(player.getUniqueId());
        if (scoreCard == null) {
            player.sendMessage(ChatColor.YELLOW + "Your scorecard is not ready yet.");
            return;
        }

        boolean teamRound = playerTeam != null && playerTeam.getMaximumPlayers() > 1;
        RoundFormat mode = RoundFormat.of(activeRound);
        String title = mode != null && (mode.usesPairedAttempts() || mode == RoundFormat.ONE_DISC
                || mode == RoundFormat.DISC_ROULETTE || mode == RoundFormat.ARCADE)
                ? mode.label() + " scorecard"
                : teamRound ? "Doubles team scorecard" : "Disc golf scorecard";
        player.sendMessage(ChatColor.GREEN + title);
        if (teamRound) {
            player.sendMessage(ChatColor.GRAY + "Team: " + this.formatTeamMembers(playerTeam));
        }
        player.sendMessage(ChatColor.GRAY + "Hole: " + (activeRound.getCurrentHole() + 1) + "/" + activeRound.getCourse().holes());
        player.sendMessage(ChatColor.GRAY + (teamRound ? "Current hole team strokes: " : "Current hole strokes: ") + scoreCard.getCurrentStrokes());
        player.sendMessage(ChatColor.GRAY + (teamRound ? "Total team strokes: " : "Total strokes: ") + scoreCard.getTotalStrokes());
        player.sendMessage(ChatColor.GRAY + "Score: " + this.formatRelativeScore(scoreCard.getTotalScore()));

        if (!scoreCard.getHoleScores().isEmpty()) {
            player.sendMessage(ChatColor.GRAY + "Completed holes: " + this.formatHoleScores(scoreCard));
        }
        if (activeRound instanceof RoundImpl live && live.play().ghosts() != null)
            live.play().ghosts().sendComparison(player, false);

        if (activeRound.getScoreCards().size() > 1) {
            player.sendMessage(ChatColor.GRAY + "Standings:");
            activeRound.getScoreCards()
                    .entrySet()
                    .stream()
                    .sorted(Comparator
                            .comparingInt((Map.Entry<Team, ScoreCard> entry) -> entry.getValue().getTotalScore())
                            .thenComparingInt(entry -> entry.getValue().getTotalStrokes())
                            .thenComparing(entry -> this.formatTeamMembers(entry.getKey())))
                    .forEach(entry -> player.sendMessage(ChatColor.GRAY
                            + "- "
                            + this.formatTeamMembers(entry.getKey())
                            + ": "
                            + this.formatRelativeScore(entry.getValue().getTotalScore())
                            + " ("
                            + entry.getValue().getTotalStrokes()
                            + " strokes)"));
        }
    }

    private void sendProfile(Player player) {
        PlayerData playerData = NDGManager.getInstance()
                .getPlayerDataManager()
                .getOrCreatePlayerData(player.getUniqueId());
        PDGARating rating = playerData.getRating();

        player.sendMessage(ChatColor.GREEN + "Disc golf career");
        var division = rating.getCareerDivision();
        player.sendMessage(ChatColor.GOLD + "Division: " + division.label());
        player.sendMessage(ChatColor.GRAY + "Rating: " + (rating.getRating() == 0 ? "Unrated" : rating.getRating()));
        player.sendMessage(ChatColor.GRAY + "Rated rounds: " + rating.getTotalRounds());
        if (rating.getPeakRating() > 0) player.sendMessage(ChatColor.GRAY + "Peak rating: " + rating.getPeakRating());
        if (rating.getLastRoundRating() > 0) player.sendMessage(ChatColor.GRAY + "Last round rating: " + rating.getLastRoundRating());
        if (division.next() != null)
            player.sendMessage(ChatColor.GRAY + "Next division: " + division.next().label() + " at " + division.next().minimum());
        player.sendMessage(ChatColor.GOLD + "Disc shop balance: " + playerData.getDiscBag().credits() + " credits");
        player.sendMessage(ChatColor.GRAY + "Average score (18-hole pace): " + this.formatDecimal(rating.getAverageScore()));
        player.sendMessage(ChatColor.GRAY + "Skills:");
        this.sendSkillSummary(player, playerData.getSkills());
    }

    private void sendSkillSummary(Player player, PlayerSkills playerSkills) {
        for (String skill : List.of("power", "accuracy", "putting", "recovery", "forehand", "backhand",
                "wind-reading", "mental-focus", "form", "flex", "roller", "tomahawk", "thumber")) {
            String label = skill.equals("power") ? "Driving" : formatEnumName(skill);
            this.sendSkill(player, label, playerSkills.asMap().get(skill));
        }
    }

    private void sendSkill(Player player, String name, Skill skill) {
        String xpProgress = skill.getLevel() >= skill.getMaxLevel()
                ? "max"
                : this.formatDecimal(skill.getXp()) + "/" + this.formatDecimal(skill.getXpToNext()) + " XP";
        player.sendMessage(ChatColor.GRAY
                + "- "
                + name
                + ": "
                + skill.getLevel()
                + "/"
                + skill.getMaxLevel()
                + " ("
                + xpProgress
                + ")");
    }

    private void handleParty(Player player, String[] args) {
        if (args.length < 2) {
            this.sendPartyStatus(player);
            return;
        }

        switch (args[1].toLowerCase(Locale.ROOT)) {
            case "invite" -> this.inviteToParty(player, args);
            case "accept" -> this.acceptPartyInvite(player);
            case "decline", "deny", "reject" -> this.declinePartyInvite(player);
            case "leave" -> this.leaveParty(player);
            case "status" -> this.sendPartyStatus(player);
            default -> this.sendPartyHelp(player);
        }
    }

    private void inviteToParty(Player player, String[] args) {
        if (args.length < 3) {
            player.sendMessage(ChatColor.RED + "Use /ndg party invite <player>.");
            return;
        }

        Player invitee = Bukkit.getPlayer(args[2]);
        if (invitee == null) {
            player.sendMessage(ChatColor.RED + "That player is not online.");
            return;
        }

        if (invitee.getUniqueId().equals(player.getUniqueId())) {
            player.sendMessage(ChatColor.RED + "You cannot invite yourself.");
            return;
        }

        if (this.isBusy(player.getUniqueId()) || this.isBusy(invitee.getUniqueId())) {
            player.sendMessage(ChatColor.RED + "Party invites are only available before queueing or starting a round.");
            return;
        }

        PartyManager partyManager = NDGManager.getInstance().getPartyManager();
        Team party = partyManager.getPartyById(player.getUniqueId());
        if (party != null && !party.getOwner().equals(player.getUniqueId())) {
            player.sendMessage(ChatColor.RED + "Only the party leader can invite players.");
            return;
        }

        if (party != null && party.isFull()) {
            player.sendMessage(ChatColor.RED + "Your party is full.");
            return;
        }

        if (partyManager.getPartyById(invitee.getUniqueId()) != null) {
            player.sendMessage(ChatColor.RED + invitee.getName() + " is already in a party.");
            return;
        }

        NDGManager.getInstance()
                .getInviteService()
                .createInvite(player.getUniqueId(), invitee.getUniqueId(), PARTY_INVITE_DURATION);

        player.sendMessage(ChatColor.GREEN + "Party invite sent to " + invitee.getName() + ".");
        invitee.sendMessage(ChatColor.GREEN
                + player.getName()
                + " invited you to a disc golf party. Use /ndg party accept or /ndg party decline.");
    }

    private void acceptPartyInvite(Player player) {
        Optional<Invite> invite = NDGManager.getInstance()
                .getInviteService()
                .consumeInvite(player.getUniqueId());

        if (invite.isEmpty()) {
            player.sendMessage(ChatColor.YELLOW + "You do not have a pending party invite.");
            return;
        }

        Player inviter = Bukkit.getPlayer(invite.get().inviter());
        if (inviter == null) {
            player.sendMessage(ChatColor.RED + "The player who invited you is no longer online.");
            return;
        }

        if (this.isBusy(player.getUniqueId()) || this.isBusy(inviter.getUniqueId())) {
            player.sendMessage(ChatColor.RED + "Party invites must be accepted before queueing or starting a round.");
            return;
        }

        PartyManager partyManager = NDGManager.getInstance().getPartyManager();
        if (partyManager.getPartyById(player.getUniqueId()) != null) {
            player.sendMessage(ChatColor.YELLOW + "You are already in a party.");
            return;
        }

        Team party = partyManager.getPartyById(inviter.getUniqueId());
        if (party == null) {
            party = new TeamImpl(inviter.getUniqueId(), Constants.MAXIMUM_PARTY_MEMBERS);
            partyManager.addParty(party);
        }

        if (party.isFull()) {
            player.sendMessage(ChatColor.RED + "That party is full.");
            return;
        }

        party.addPlayer(player.getUniqueId());
        this.sendPartyMessage(party, ChatColor.GREEN + player.getName() + " joined the party.");
    }

    private void declinePartyInvite(Player player) {
        boolean declined = NDGManager.getInstance()
                .getInviteService()
                .rejectInvite(player.getUniqueId());

        player.sendMessage(declined
                ? ChatColor.GREEN + "Party invite declined."
                : ChatColor.YELLOW + "You do not have a pending party invite.");
    }

    private void leaveParty(Player player) {
        PartyManager partyManager = NDGManager.getInstance().getPartyManager();
        Team party = partyManager.getPartyById(player.getUniqueId());
        if (party == null) {
            player.sendMessage(ChatColor.YELLOW + "You are not in a party.");
            return;
        }

        boolean leaderLeaving = party.getOwner().equals(player.getUniqueId());
        partyManager.leaveParty(player.getUniqueId());

        if (leaderLeaving) {
            this.sendPartyMessage(party, ChatColor.YELLOW + "The party was disbanded.");
            return;
        }

        player.sendMessage(ChatColor.GREEN + "You left the party.");
        this.sendPartyMessage(party, ChatColor.YELLOW + player.getName() + " left the party.");
    }

    private void sendPartyStatus(Player player) {
        Team party = NDGManager.getInstance().getPartyManager().getPartyById(player.getUniqueId());
        if (party == null) {
            player.sendMessage(ChatColor.YELLOW + "You are not in a party.");
            player.sendMessage(ChatColor.GRAY + "/ndg party invite <player> - Invite a player.");
            return;
        }

        player.sendMessage(ChatColor.GREEN + "Party");
        player.sendMessage(ChatColor.GRAY + "Leader: " + this.formatPlayerName(party.getOwner()));
        player.sendMessage(ChatColor.GRAY + "Members: " + this.formatTeamMembers(party));
    }

    private void sendPartyHelp(Player player) {
        player.sendMessage(ChatColor.GRAY + "/ndg party invite <player> - Invite a player.");
        player.sendMessage(ChatColor.GRAY + "/ndg party accept - Accept an invite.");
        player.sendMessage(ChatColor.GRAY + "/ndg party decline - Decline an invite.");
        player.sendMessage(ChatColor.GRAY + "/ndg party leave - Leave or disband your party.");
        player.sendMessage(ChatColor.GRAY + "/ndg party status - Show your party.");
    }

    private void queueParty(Player player, Team party, String roundFormat, String lobby, CourseTerrain terrain, String preset,
                            boolean privateLobby) {
        RoundQueueManager.QueueResult result = NDGManager.getInstance()
                .getRoundQueueManager()
                .addPartyToQueue(party == null ? List.of(player.getUniqueId()) : party.getTeamMembers(), roundFormat, lobby,
                        terrain, preset, privateLobby);

        if (result == RoundQueueManager.QueueResult.SUCCESS) {
            String message = " been queued for " + this.displayFormat(roundFormat) + ".";
            if (party == null) player.sendMessage(ChatColor.GREEN + "You have" + message);
            else this.sendPartyMessage(party, ChatColor.GREEN + "Your party has" + message);
            if (privateLobby) {
                String privacy = ChatColor.AQUA + "Private lobby • Party only • Shorter countdown once the course is ready.";
                if (party == null) player.sendMessage(privacy);
                else this.sendPartyMessage(party, privacy);
            }
            return;
        }

        player.sendMessage(ChatColor.RED + result.message());
    }

    private void cancelRound(Player player) {
        GameRound activeRound = this.findActiveRound(player.getUniqueId());
        GameRound round = activeRound != null ? activeRound : this.findPreparingRound(player.getUniqueId());
        if (round == null) {
            player.sendMessage(ChatColor.RED + "You are not in an active or preparing round.");
            return;
        }

        boolean canCancel = player.hasPermission("ndg.commands.cancel") || this.countPlayers(round) <= 1;
        if (!canCancel) {
            player.sendMessage(ChatColor.RED + "Only a solo player or someone with cancel permission can cancel this round.");
            return;
        }

        NDGManager.getInstance().getRoundHandler().cancelRound(round);
        player.sendMessage(ChatColor.GREEN + "Round canceled.");
    }

    private GameRound findActiveRound(UUID playerId) {
        return NDGManager.getInstance()
                .getRoundHandler()
                .getActiveRounds()
                .stream()
                .filter(round -> round.containsPlayer(playerId))
                .findFirst()
                .orElse(null);
    }

    private GameRound findPreparingRound(UUID playerId) {
        return NDGManager.getInstance()
                .getRoundHandler()
                .getPreparingRounds()
                .stream()
                .filter(round -> round.containsPlayer(playerId))
                .findFirst()
                .orElse(null);
    }

    private int countPlayers(GameRound round) {
        int players = 0;
        for (Team team : round.getTeams()) {
            players += team.getTeamMembers().size();
        }
        return players;
    }

    private boolean isBusy(UUID playerId) {
        return this.findActiveRound(playerId) != null
                || this.findPreparingRound(playerId) != null
                || NDGManager.getInstance().getRoundQueueManager().isPlayerQueued(playerId);
    }

    private void sendPartyMessage(Team party, String message) {
        for (UUID playerId : party.getTeamMembers()) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null) {
                player.sendMessage(message);
            }
        }
    }

    private Team findPlayerTeam(GameRound round, UUID playerId) {
        for (Team team : round.getTeams()) {
            if (team.contains(playerId)) {
                return team;
            }
        }

        return null;
    }

    private String formatTeamMembers(Team team) {
        StringJoiner joiner = new StringJoiner(", ");
        for (UUID playerId : team.getTeamMembers()) {
            joiner.add(this.formatPlayerName(playerId));
        }
        return joiner.toString();
    }

    private String formatPlayerName(UUID playerId) {
        Player player = Bukkit.getPlayer(playerId);
        if (player != null) {
            return player.getName();
        }

        String playerName = Bukkit.getOfflinePlayer(playerId).getName();
        return playerName != null ? playerName : playerId.toString();
    }

    private String formatHoleScores(ScoreCard scoreCard) {
        return scoreCard.getHoleScores()
                .entrySet()
                .stream()
                .sorted(Map.Entry.comparingByKey())
                .map(entry -> "Hole " + (entry.getKey() + 1) + ": " + entry.getValue())
                .collect(Collectors.joining(", "));
    }

    private void sendMatchScore(Player player, MatchPlayRound match) {
        int hole = match.getCurrentHole();
        player.sendMessage(ChatColor.GREEN + "Match Play scorecard");
        player.sendMessage(ChatColor.GRAY + "Hole: " + (hole + 1) + "/" + match.getCourse().holes());
        player.sendMessage(ChatColor.GOLD + match.scoreLine());
        player.sendMessage(ChatColor.GRAY + match.resultsLine());
        for (UUID id : List.of(match.score().first(), match.score().second())) {
            ScoreCard card = match.getScoreCardById(id);
            Integer finished = card.getHoleScores().get(hole);
            player.sendMessage(ChatColor.GRAY + match.playerName(id) + ": "
                    + (finished == null ? MatchPlayRound.strokeCount(card.getCurrentStrokes()) + " this hole"
                    : MatchPlayRound.strokeCount(finished) + " (holed out)"));
        }
        for (var result : match.score().holes()) player.sendMessage(ChatColor.GRAY + match.describe(result));
    }

    private String displayFormat(String format) {
        return RoundFormat.parse(format).label();
    }

    private String formatRelativeScore(int score) {
        if (score > 0) {
            return "+" + score;
        }
        return String.valueOf(score);
    }

    private String formatDecimal(double value) {
        if (value == Math.rint(value)) {
            return String.valueOf((int) value);
        }

        return String.format(Locale.ROOT, "%.1f", value);
    }

    private String formatEnumName(String value) {
        return Arrays.stream(value.toLowerCase(Locale.ROOT).split("[-_]"))
                .map(part -> part.substring(0, 1).toUpperCase(Locale.ROOT) + part.substring(1))
                .collect(Collectors.joining(" "));
    }

    private static List<String> queueFormats() {
        return Arrays.stream(RoundFormat.values()).filter(RoundFormat::canQueueDirectly).map(RoundFormat::id).toList();
    }
}
