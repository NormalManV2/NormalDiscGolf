package normalmanv2.normalDiscGolf.impl.manager.round.queue;

import normalmanv2.normalDiscGolf.impl.util.Bounds;
import normalmanv2.normalDiscGolf.NormalDiscGolfPlugin;
import normalmanv2.normalDiscGolf.api.round.GameRound;
import normalmanv2.normalDiscGolf.api.round.delegate.settings.DelegateRoundSettings;
import normalmanv2.normalDiscGolf.api.round.settings.RoundType;
import normalmanv2.normalDiscGolf.api.team.Team;
import normalmanv2.normalDiscGolf.common.round.*;
import normalmanv2.normalDiscGolf.common.division.Division;
import normalmanv2.normalDiscGolf.impl.course.creator.CourseCreator;
import normalmanv2.normalDiscGolf.impl.course.grid.CourseGrid;
import normalmanv2.normalDiscGolf.impl.course.grid.CourseGenerationSettings;
import normalmanv2.normalDiscGolf.impl.course.grid.CourseGenerationProfile;
import normalmanv2.normalDiscGolf.impl.course.grid.CourseTerrain;
import normalmanv2.normalDiscGolf.impl.course.CourseImpl;
import normalmanv2.normalDiscGolf.impl.course.custom.CustomCourse;
import normalmanv2.normalDiscGolf.impl.course.library.FeaturedChallenge;
import normalmanv2.normalDiscGolf.impl.course.library.SavedCourse;
import normalmanv2.normalDiscGolf.impl.competition.DailyCourse;
import normalmanv2.normalDiscGolf.impl.course.tile.TileTypes;
import normalmanv2.normalDiscGolf.impl.NDGManager;
import normalmanv2.normalDiscGolf.impl.admin.DiagnosticReports.RoundEvent;
import normalmanv2.normalDiscGolf.impl.admin.DiagnosticReports.Stage;
import normalmanv2.normalDiscGolf.impl.manager.round.lifecycle.RoundHandler;
import normalmanv2.normalDiscGolf.impl.player.PlayerDataManager;
import normalmanv2.normalDiscGolf.impl.player.score.RoundSummary;
import normalmanv2.normalDiscGolf.impl.round.DoublesRound;
import normalmanv2.normalDiscGolf.impl.round.FFARound;
import normalmanv2.normalDiscGolf.impl.round.MatchPlayRound;
import normalmanv2.normalDiscGolf.impl.round.EliminationRound;
import normalmanv2.normalDiscGolf.impl.round.RoundFormat;
import normalmanv2.normalDiscGolf.impl.round.DailyRound;
import normalmanv2.normalDiscGolf.impl.round.FeaturedChallengeRound;
import normalmanv2.normalDiscGolf.impl.round.ClubhouseRound;
import normalmanv2.normalDiscGolf.impl.team.TeamImpl;
import normalmanv2.normalDiscGolf.impl.util.Constants;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

import java.util.*;

public class RoundQueueManager {

    public enum QueueResult {
        SUCCESS,
        INVALID_FORMAT,
        RESOURCE_PACK_REQUIRED,
        PLAYER_DATA_MISSING,
        PLAYER_OFFLINE,
        PLAYER_IN_ACTIVE_ROUND,
        PLAYER_ALREADY_QUEUED,
        DIVISION_MISMATCH,
        PARTY_TOO_LARGE,
        PARTY_LEADER_REQUIRED,
        PRIVATE_PARTY_INCOMPLETE,
        ROUND_FULL,
        CUSTOM_COURSE_BUSY,
        DAILY_UNAVAILABLE,
        LOBBY_UNAVAILABLE,
        TERRAIN_UNAVAILABLE,
        PRESET_UNAVAILABLE;

        public String message() {
            return switch (this) {
                case INVALID_FORMAT -> "Unknown round format. Available formats: " + String.join(", ",
                        Arrays.stream(RoundFormat.values()).filter(RoundFormat::canQueueDirectly).map(RoundFormat::id).toList()) + ".";
                case RESOURCE_PACK_REQUIRED -> "A party member must finish loading the server resource pack.";
                case PLAYER_DATA_MISSING -> "A party member is missing player data. Have them rejoin and try again.";
                case PLAYER_OFFLINE -> "All party members must be online before queueing.";
                case PLAYER_IN_ACTIVE_ROUND -> "A party member is already in an active or preparing round.";
                case PLAYER_ALREADY_QUEUED -> "A party member is already queued.";
                case DIVISION_MISMATCH -> "All party members must be in the same division to queue together.";
                case PARTY_TOO_LARGE -> "That party is too large for this round format.";
                case PARTY_LEADER_REQUIRED -> "Only the party leader can queue the party.";
                case PRIVATE_PARTY_INCOMPLETE -> "Invite enough players to form complete sides before creating this private lobby.";
                case ROUND_FULL -> "No queued round has enough space for your party yet.";
                case CUSTOM_COURSE_BUSY -> "A round is already using that course.";
                case DAILY_UNAVAILABLE -> "The Daily Course is currently unavailable.";
                case LOBBY_UNAVAILABLE -> "That lobby has already started or closed. Choose an open lobby.";
                case TERRAIN_UNAVAILABLE -> "That terrain is unavailable for this mode or course preset.";
                case PRESET_UNAVAILABLE -> "That course preset is unavailable. Choose a preset from the lobby menu.";
                case SUCCESS -> "Queued.";
            };
        }
    }

    public record Lobby(String id, CourseTerrain terrain, long seed, int holes, String preset, int capacity,
                        List<String> players, String status) {}
    public record ReadyPlayer(UUID id, String name, boolean ready) {}
    public record ReadyCheck(String id, UUID leader, boolean courseReady, boolean canStart, List<ReadyPlayer> players) {}

    private static final class PrivateLobby {
        private final Set<UUID> ready = new HashSet<>();
        private UUID leader;

        private PrivateLobby(UUID leader) {
            this.leader = leader;
            ready.add(leader);
        }
    }

    private final RoundHandler roundHandler;
    private final Set<GameRound> queuedRounds;
    private final PlayerDataManager playerDataManager;
    private final Map<GameRound, Long> readySince = new HashMap<>();
    private final Map<GameRound, PrivateLobby> privateLobbies = new HashMap<>();

    public RoundQueueManager(RoundHandler roundHandler, PlayerDataManager playerDataManager) {
        this.roundHandler = roundHandler;
        this.playerDataManager = playerDataManager;
        this.queuedRounds = new LinkedHashSet<>();
    }

    public void clear() {
        this.queuedRounds.clear();
        this.readySince.clear();
        this.privateLobbies.clear();
    }

    public boolean addPlayerToQueue(UUID player, String roundFormat) {
        return addPartyToQueue(List.of(player), roundFormat) == QueueResult.SUCCESS;
    }

    public QueueResult addPartyToQueue(Collection<UUID> players, String roundFormat) {
        return addPartyToQueue(players, roundFormat, null, null);
    }

    public QueueResult addPartyToQueue(Collection<UUID> players, String roundFormat, String lobby, CourseTerrain terrain) {
        return addPartyToQueue(players, roundFormat, lobby, terrain, null);
    }

    public QueueResult addPartyToQueue(Collection<UUID> players, String roundFormat, String lobby, CourseTerrain terrain,
                                      String preset) {
        return addPartyToQueue(players, roundFormat, lobby, terrain, preset, false);
    }

    public QueueResult addPartyToQueue(Collection<UUID> players, String roundFormat, String lobby, CourseTerrain terrain,
                                      String preset, boolean privateLobby) {
        RoundFormat format = RoundFormat.parse(roundFormat);
        if (format == null || !format.canQueueDirectly()) return QueueResult.INVALID_FORMAT;
        String normalizedFormat = format.id();

        List<UUID> playerIds = players.stream().distinct().toList();
        if (playerIds.isEmpty()) {
            return QueueResult.PLAYER_DATA_MISSING;
        }

        if (format.usesDoublesTeams() && playerIds.size() > Constants.MAXIMUM_PARTY_MEMBERS) {
            return QueueResult.PARTY_TOO_LARGE;
        }

        if (format.usesIndividualTeams()
                && playerIds.size() > Constants.FFA_ROUND_MAX_PLAYERS) {
            return QueueResult.PARTY_TOO_LARGE;
        }
        if (format == RoundFormat.MATCH && playerIds.size() > MatchPlayRound.PLAYERS) {
            return QueueResult.PARTY_TOO_LARGE;
        }
        if (privateLobby && !"new".equalsIgnoreCase(lobby)) return QueueResult.LOBBY_UNAVAILABLE;
        if (privateLobby && !completePrivateParty(format, playerIds.size())) return QueueResult.PRIVATE_PARTY_INCOMPLETE;

        QueueResult ready = validatePlayers(playerIds, true, true);
        if (ready != QueueResult.SUCCESS) return ready;
        if (lobby == null && playerIds.stream().anyMatch(id -> getQueuedRound(id)
                .map(round -> RoundFormat.of(round) == format).orElse(false))) return QueueResult.PLAYER_ALREADY_QUEUED;
        if (preset != null && (format == RoundFormat.DAILY || terrain == null || !"new".equalsIgnoreCase(lobby)))
            return QueueResult.PRESET_UNAVAILABLE;
        var config = config();
        var profile = preset == null ? CourseGenerationProfile.serverDefault(config)
                : CourseGenerationProfile.selectable(config, preset);
        if (profile == null) return QueueResult.PRESET_UNAVAILABLE;
        DailyCourse.Definition daily = format == RoundFormat.DAILY ? currentDaily() : null;
        if (format == RoundFormat.DAILY && daily == null) return QueueResult.DAILY_UNAVAILABLE;
        if (terrain != null && (format == RoundFormat.DAILY || !profile.terrains().contains(terrain)))
            return QueueResult.TERRAIN_UNAVAILABLE;
        Division division = Division.JUNIOR; // Recreational matchmaking keeps friends together regardless of rating.
        DefaultRoundSettings settings = this.createSettings(normalizedFormat, division, privateLobby);
        if (lobby != null && !lobby.equalsIgnoreCase("new")) {
            return queuedRounds.stream()
                    .filter(round -> round.getId().equals(lobby))
                    .filter(round -> matchesQueuedRound(round, normalizedFormat, RoundType.RECREATIONAL, division, daily))
                    .findFirst().map(round -> commitParty(round, playerIds, normalizedFormat))
                    .orElse(QueueResult.LOBBY_UNAVAILABLE);
        }

        if (lobby == null) {
            var existing = queuedRounds.stream()
                    .filter(round -> matchesQueuedRound(round, normalizedFormat, RoundType.RECREATIONAL, division, daily))
                    .filter(round -> hasCapacityForParty(round, normalizedFormat, playerIds.size())).findFirst();
            if (existing.isPresent()) return commitParty(existing.get(), playerIds, normalizedFormat);
        }
        GameRound round = createLobby(normalizedFormat, division, settings, daily, terrain, profile);
        QueueResult joined = commitParty(round, playerIds, normalizedFormat);
        if (joined == QueueResult.SUCCESS) addPlayerLobby(round, playerIds);
        else roundHandler.discardRound(round);
        return joined;
    }

    public QueueResult rematch(Player leader, RoundSummary summary, boolean replayLayout, boolean privateLobby) {
        var party = NDGManager.getInstance().getPartyManager().getPartyById(leader.getUniqueId());
        if (party != null && !party.getOwner().equals(leader.getUniqueId())) {
            return QueueResult.PARTY_LEADER_REQUIRED;
        }
        var ids = party == null ? List.of(leader.getUniqueId()) : List.copyOf(party.getTeamMembers());
        RoundFormat format = summary.rematch().format();
        if (privateLobby && !completePrivateParty(format, ids.size())) return QueueResult.PRIVATE_PARTY_INCOMPLETE;
        QueueResult ready = validatePlayers(ids);
        if (ready != QueueResult.SUCCESS) return ready;
        var recipe = summary.generatedCourse();
        var settings = createSettings(format.id(), Division.JUNIOR, privateLobby);
        String world = createWorldName(format.id(), settings.division());
        long seed = replayLayout ? recipe.seed() : java.util.concurrent.ThreadLocalRandom.current().nextLong();
        if (!replayLayout && seed == recipe.seed()) seed ^= 1;
        CourseImpl course = replayLayout && summary.rematch().libraryReplay() ? recipe.instantiate(settings.division(), world)
                : new CourseImpl(settings.division(), recipe.grid(seed), world, recipe.preset());
        GameRound round = roundHandler.createQueuedRound(format.id(), course, world, settings);
        QueueResult joined = commitParty(round, ids, format.id());
        if (joined != QueueResult.SUCCESS) roundHandler.discardRound(round);
        else {
            addPlayerLobby(round, ids);
            notifyPlayers(round, "§a" + (replayLayout ? "Rematch queued on the same layout." : "Rematch queued on a new layout.")
                    + " " + course.generationInfo(), false);
        }
        return joined;
    }

    private void addPlayerLobby(GameRound round, List<UUID> players) {
        addRoundToQueue(round);
        if (!round.isPrivate()) return;
        privateLobbies.put(round, new PrivateLobby(players.get(0)));
        if (players.size() > 1) notifyPlayers(round, "§bPrivate lobby ready check. Open /ndg lobby or use /ndg lobby ready.", false);
    }

    public List<CourseTerrain> availableTerrains() {
        var config = config();
        var terrains = new LinkedHashSet<>(CourseGenerationProfile.serverDefault(config).terrains());
        CourseGenerationProfile.selectable(config).forEach(profile -> terrains.addAll(profile.terrains()));
        return List.copyOf(terrains);
    }

    public List<CourseGenerationProfile> lobbyProfiles(CourseTerrain terrain) {
        var config = config();
        var profiles = new ArrayList<CourseGenerationProfile>();
        var serverDefault = CourseGenerationProfile.serverDefault(config);
        if (serverDefault.terrains().contains(terrain)) profiles.add(serverDefault);
        CourseGenerationProfile.selectable(config).stream().filter(profile -> profile.terrains().contains(terrain))
                .forEach(profiles::add);
        return List.copyOf(profiles);
    }

    public int lobbyHoles(RoundFormat format, CourseGenerationProfile profile) {
        return format == RoundFormat.ACE_RACE || format == RoundFormat.CLOSEST_TO_PIN
                ? Bounds.clamp(config().getInt(format.id() + ".holes", 6), 1, 18) : profile.holes();
    }

    private ConfigurationSection config() {
        return NormalDiscGolfPlugin.getPlugin(NormalDiscGolfPlugin.class).getConfig();
    }

    public List<Lobby> lobbies(RoundFormat format) {
        return queuedRounds.stream()
                .filter(round -> !round.isPrivate() && !(round.getCourse() instanceof CustomCourse)
                        && RoundFormat.of(round) == format)
                .filter(round -> !round.getTeams().isEmpty())
                .map(round -> {
                    var course = (CourseImpl) round.getCourse();
                    List<String> names = round.getTeams().stream().flatMap(team -> team.getTeamMembers().stream())
                            .map(Bukkit::getPlayer).filter(Objects::nonNull).map(Player::getName).toList();
                    int capacity = round.getSettings().maxTeams() * (format.usesDoublesTeams() ? 2 : 1);
                    Long since = readySince.get(round);
                    String status = roundHandler.isBuildingCourse(round) ? "Preparing course"
                            : !roundHandler.courseReady(round) ? "Waiting to prepare course"
                            : since == null ? "Course ready · Waiting for players" : "Starting in " + secondsRemaining(round, since) + "s";
                    return new Lobby(round.getId(), course.grid().terrain(), course.seed(), course.holes(),
                            course.generationPreset(), capacity, names, status);
                }).toList();
    }

    public QueueResult addPlayersToCustomCourse(Collection<UUID> players, CustomCourse course) {
        List<UUID> playerIds = players.stream().distinct().toList();
        if (playerIds.isEmpty()) return QueueResult.PLAYER_DATA_MISSING;
        if (playerIds.size() > Constants.FFA_ROUND_MAX_PLAYERS) return QueueResult.PARTY_TOO_LARGE;
        QueueResult ready = validatePlayers(playerIds);
        if (ready != QueueResult.SUCCESS) return ready;
        if (roundHandler.getActiveRounds().stream().anyMatch(round -> usesCustomCourse(round, course)))
            return QueueResult.CUSTOM_COURSE_BUSY;
        for (GameRound queued : queuedRounds) {
            if (!usesCustomCourse(queued, course)) continue;
            if (queued.getCourse() != course) return QueueResult.CUSTOM_COURSE_BUSY;
            return commitParty(queued, playerIds, RoundFormat.FFA.id());
        }
        var settings = new DefaultRoundSettings(Constants.FFA_ROUND_MAX_PLAYERS, RoundType.RECREATIONAL, Division.JUNIOR, true);
        GameRound round = roundHandler.createCustomRound(course, settings);
        QueueResult joined = commitParty(round, playerIds, RoundFormat.FFA.id());
        if (joined == QueueResult.SUCCESS) addRoundToQueue(round);
        else roundHandler.discardRound(round);
        return joined;
    }

    private static boolean usesCustomCourse(GameRound round, CustomCourse course) {
        return round.getCourse() instanceof CustomCourse other && other.id().equals(course.id());
    }

    public QueueResult addPlayersToSavedCourse(Collection<UUID> players, SavedCourse saved, boolean forRecord) {
        List<UUID> playerIds = players.stream().distinct().toList();
        if (playerIds.isEmpty()) return QueueResult.PLAYER_DATA_MISSING;
        if (playerIds.size() > Constants.FFA_ROUND_MAX_PLAYERS) return QueueResult.PARTY_TOO_LARGE;
        QueueResult ready = validatePlayers(playerIds);
        if (ready != QueueResult.SUCCESS) return ready;

        String format = (forRecord ? RoundFormat.FFA : saved.replayFormat()).id();
        String worldName = createWorldName(format, Division.JUNIOR);
        var settings = new DefaultRoundSettings(Constants.FFA_ROUND_MAX_PLAYERS, RoundType.RECREATIONAL, Division.JUNIOR, true);
        GameRound round = roundHandler.createQueuedRound(format, saved.instantiate(settings.division(), worldName), worldName, settings);
        QueueResult joined = commitParty(round, playerIds, format);
        if (joined == QueueResult.SUCCESS) addRoundToQueue(round);
        else roundHandler.discardRound(round);
        return joined;
    }

    public QueueResult addPlayersToFeaturedChallenge(Collection<UUID> players, FeaturedChallenge.Definition challenge) {
        List<UUID> ids = players.stream().distinct().toList();
        if (ids.isEmpty()) return QueueResult.PLAYER_DATA_MISSING;
        if (ids.size() > Constants.FFA_ROUND_MAX_PLAYERS) return QueueResult.PARTY_TOO_LARGE;
        QueueResult ready = validatePlayers(ids);
        if (ready != QueueResult.SUCCESS) return ready;

        String format = RoundFormat.FEATURED.id();
        for (GameRound queued : queuedRounds) {
            if (queued instanceof FeaturedChallengeRound featured && featured.definition().equals(challenge)
                    && hasCapacityForParty(queued, format, ids.size())) return commitParty(queued, ids, format);
        }
        String worldName = createWorldName(format, Division.JUNIOR);
        var settings = new DefaultRoundSettings(Constants.FFA_ROUND_MAX_PLAYERS, RoundType.RECREATIONAL, Division.JUNIOR, true);
        var round = roundHandler.createQueuedFeaturedChallenge(challenge, worldName, settings);
        QueueResult joined = commitParty(round, ids, format);
        if (joined == QueueResult.SUCCESS) addRoundToQueue(round);
        else roundHandler.discardRound(round);
        return joined;
    }

    private QueueResult validatePlayers(List<UUID> playerIds) {
        return validatePlayers(playerIds, true, false);
    }

    public QueueResult addClubhouseEvent(UUID player, ClubhouseRound.Event event) {
        var ids = List.of(player);
        QueueResult ready = validatePlayers(ids);
        if (ready != QueueResult.SUCCESS) return ready;
        String format = RoundFormat.CLUBHOUSE.id();
        String worldName = createWorldName(format, Division.JUNIOR);
        var settings = new DefaultRoundSettings(1, RoundType.RECREATIONAL, Division.JUNIOR, true);
        var round = roundHandler.createQueuedClubhouseEvent(event, worldName, settings);
        QueueResult joined = commitParty(round, ids, format);
        if (joined == QueueResult.SUCCESS) addRoundToQueue(round);
        else roundHandler.discardRound(round);
        return joined;
    }

    public QueueResult addSetupTest(UUID owner, CourseGenerationSettings generation, long seed) {
        List<UUID> players = List.of(owner);
        QueueResult ready = validatePlayers(players, false, false);
        if (ready != QueueResult.SUCCESS) return ready;
        Division division = Division.JUNIOR;
        String world = createWorldName("setup", division);
        var grid = new CourseGrid(23, 9, List.of(TileTypes.values()), 1, seed, CourseGrid.Layout.PARKLAND, generation);
        var settings = new DefaultRoundSettings(1, RoundType.RECREATIONAL, division, true);
        var round = roundHandler.createQueuedSetupTest(new CourseImpl(division, grid, world), world, settings);
        QueueResult joined = commitParty(round, players, RoundFormat.FFA.id());
        if (joined == QueueResult.SUCCESS) addRoundToQueue(round);
        else roundHandler.discardRound(round);
        return joined;
    }

    private QueueResult validatePlayers(List<UUID> playerIds, boolean requirePack, boolean allowQueueSwitch) {
        for (UUID playerId : playerIds) {
            if (Bukkit.getPlayer(playerId) == null) {
                return QueueResult.PLAYER_OFFLINE;
            }
            if (requirePack && !packReady(playerId)) return QueueResult.RESOURCE_PACK_REQUIRED;

            if (this.isPlayerInActiveRound(playerId)) {
                return QueueResult.PLAYER_IN_ACTIVE_ROUND;
            }

            if (!allowQueueSwitch && this.isPlayerQueued(playerId)) {
                return QueueResult.PLAYER_ALREADY_QUEUED;
            }

            if (this.playerDataManager.getDataByPlayer(playerId) == null) {
                return QueueResult.PLAYER_DATA_MISSING;
            }

        }
        return QueueResult.SUCCESS;
    }

    public boolean readyForScheduledRound(UUID id) {
        return validatePlayers(List.of(id)) == QueueResult.SUCCESS;
    }

    private QueueResult commitParty(GameRound round, List<UUID> playerIds, String format) {
        if (playerIds.stream().anyMatch(round::containsPlayer)) return QueueResult.PLAYER_ALREADY_QUEUED;
        if (!this.addPartyToQueuedRound(round, playerIds, format)) return QueueResult.ROUND_FULL;
        // Release an old spot only after the destination has accepted the entire party.
        removePlayersFromQueuedRounds(Set.copyOf(playerIds), round);
        return QueueResult.SUCCESS;
    }

    public boolean removePlayerFromQueue(UUID player) {
        return removePlayersFromQueuedRounds(Set.of(player), null);
    }

    public boolean isPlayerQueued(UUID player) {
        return getQueuedRound(player).isPresent();
    }

    public Optional<GameRound> getQueuedRound(UUID player) {
        return queuedRounds.stream().filter(round -> round.containsPlayer(player)).findFirst();
    }

    public Optional<String> getQueuedRoundFormat(UUID player) {
        return getQueuedRound(player).map(this::formatForRound);
    }

    public Optional<CustomCourse> getQueuedCustomCourse(UUID id) {
        return getQueuedRound(id).map(GameRound::getCourse).filter(CustomCourse.class::isInstance).map(CustomCourse.class::cast);
    }

    public void addRoundToQueue(GameRound round) {
        this.queuedRounds.add(round);
    }

    public void removeRoundFromQueue(GameRound round) {
        this.queuedRounds.remove(round);
        this.readySince.remove(round);
        this.privateLobbies.remove(round);
    }

    public ReadyCheck readyCheck(UUID player) {
        GameRound round = getQueuedRound(player).orElse(null);
        PrivateLobby lobby = privateLobbies.get(round);
        if (lobby == null) return null;
        List<ReadyPlayer> roster = lobbyRoster(round, lobby);
        boolean courseReady = roundHandler.courseReady(round);
        return new ReadyCheck(round.getId(), lobby.leader, courseReady,
                courseReady && shouldStartRound(round) && roster.stream().allMatch(ReadyPlayer::ready), roster);
    }

    public boolean setReady(Player player, boolean ready) {
        UUID id = player.getUniqueId();
        GameRound round = getQueuedRound(id).orElse(null);
        PrivateLobby lobby = privateLobbies.get(round);
        if (lobby == null) return false;
        boolean changed = ready ? lobby.ready.add(id) : lobby.ready.remove(id);
        if (changed) {
            if (!ready) readySince.remove(round);
            notifyPlayers(round, "§b" + player.getName() + (ready ? " is ready." : " is no longer ready."), false);
        }
        return true;
    }

    public String startPrivateLobby(Player player) {
        UUID id = player.getUniqueId();
        var status = readyCheck(id);
        if (status == null) return "You do not have a private lobby.";
        if (!status.leader().equals(id)) return "Only the private lobby leader can start now.";
        if (!status.courseReady()) return "Wait for the course to finish preparing.";
        if (!status.canStart()) return "The lobby needs enough players for this mode, and everyone must be ready.";
        GameRound round = getQueuedRound(id).orElseThrow();
        NormalDiscGolfPlugin.getPlugin(NormalDiscGolfPlugin.class).diagnosticReports().noteRoundEvent(round, RoundEvent.STARTED_EARLY, Stage.QUEUE);
        notifyPlayers(round, "§aStarting private round now.", false);
        removeRoundFromQueue(round);
        roundHandler.startRound(round);
        return null;
    }

    private List<ReadyPlayer> lobbyRoster(GameRound round, PrivateLobby lobby) {
        var roster = round.getTeams().stream().flatMap(team -> team.getTeamMembers().stream()).toList();
        lobby.ready.retainAll(roster);
        if (!roster.isEmpty() && !roster.contains(lobby.leader)) lobby.leader = roster.get(0);
        return roster.stream().map(id -> {
            Player player = Bukkit.getPlayer(id);
            return new ReadyPlayer(id, player == null ? "Disconnected" : player.getName(), player != null && lobby.ready.contains(id));
        }).toList();
    }

    public boolean isRoundQueued(GameRound round) {
        return this.queuedRounds.contains(round);
    }

    public Set<GameRound> getQueuedRounds() {
        return Collections.unmodifiableSet(this.queuedRounds);
    }

    public boolean hasReadyRoster(GameRound round) {
        if (!shouldStartRound(round)) return false;
        PrivateLobby lobby = privateLobbies.get(round);
        return lobby == null || lobbyRoster(round, lobby).stream().allMatch(ReadyPlayer::ready);
    }

    public void tickRoundQueue() {
        Iterator<GameRound> iterator = this.queuedRounds.iterator();
        while (iterator.hasNext()) {
            GameRound round = iterator.next();

            round.getRoundTeamManager().tick();
            if (round.getTeams().isEmpty()) {
                iterator.remove();
                readySince.remove(round);
                privateLobbies.remove(round);
                this.roundHandler.discardRound(round);
                continue;
            }
            if (!this.shouldStartRound(round)) {
                readySince.remove(round);
                if (round.isPrivate() && RoundFormat.of(round).canQueueDirectly()) {
                    notifyPlayers(round, "§ePrivate lobby closed because there are too few players. You can queue again.", false);
                    iterator.remove();
                    privateLobbies.remove(round);
                    this.roundHandler.discardRound(round);
                }
                continue;
            }
            PrivateLobby lobby = privateLobbies.get(round);
            boolean courseReady = roundHandler.courseReady(round);
            if (lobby != null) {
                List<ReadyPlayer> roster = lobbyRoster(round, lobby);
                long ready = roster.stream().filter(ReadyPlayer::ready).count();
                if (ready < roster.size() || !courseReady) {
                    readySince.remove(round);
                    notifyPlayers(round, "§e" + (courseReady ? "Course ready" : "Preparing course") + " §7• " + ready + "/"
                            + roster.size() + " ready §7• /ndg lobby", true);
                    continue;
                }
            } else if (!courseReady) {
                notifyPlayers(round, "§eWaiting for the course to be ready", true);
                continue;
            }
            long since = readySince.computeIfAbsent(round, ignored -> System.nanoTime());
            long remaining = secondsRemaining(round, since);
            notifyPlayers(round, "§a" + (round.isPrivate() ? "Private round" : "Round") + " starts in " + remaining + "s", true);
            if (remaining > 0 && (round.isPrivate() || !round.isFull())) continue;
            readySince.remove(round);
            privateLobbies.remove(round);

            iterator.remove();
            this.roundHandler.startRound(round);
            return;
        }
    }

    private static void notifyPlayers(GameRound round, String message, boolean actionBar) {
        for (Team team : round.getTeams()) for (UUID id : team.getTeamMembers()) {
            Player player = Bukkit.getPlayer(id);
            if (player == null) continue;
            if (actionBar) player.spigot().sendMessage(net.md_5.bungee.api.ChatMessageType.ACTION_BAR,
                    new net.md_5.bungee.api.chat.TextComponent(message + " §7• " + round.getTeams().size() + " teams"));
            else player.sendMessage(message);
        }
    }

    private long secondsRemaining(GameRound round, long since) {
        int seconds = round.isPrivate() ? config().getInt("private-queue-countdown-seconds", 3)
                : config().getInt("queue-countdown-seconds", 15);
        return Math.max(0, seconds - (System.nanoTime() - since) / 1_000_000_000L);
    }

    private static boolean completePrivateParty(RoundFormat format, int size) {
        if (format.usesDoublesTeams()) return size >= Constants.DOUBLES_ROUND_MIN_TEAMS * 2 && size % 2 == 0;
        if (format == RoundFormat.MATCH || format == RoundFormat.ELIMINATION) return size >= 2;
        return true;
    }

    private boolean shouldStartRound(GameRound round) {
        if (round instanceof EliminationRound elimination) return elimination.hasOpponents();
        if (round instanceof MatchPlayRound) {
            return round.getTeams().size() == MatchPlayRound.PLAYERS && round.getTeams().stream().allMatch(Team::isFull);
        }
        if (round instanceof FFARound) {
            return !round.getTeams().isEmpty();
        }

        if (round instanceof DoublesRound) {
            return round.getTeams().size() >= Constants.DOUBLES_ROUND_MIN_TEAMS
                    && round.getTeams().stream().allMatch(Team::isFull);
        }

        return !round.getTeams().isEmpty() && round.getTeams().stream().allMatch(Team::isFull);
    }

    private boolean removePlayersFromQueuedRounds(Set<UUID> playerIds, GameRound keep) {
        boolean removed = false;
        Iterator<GameRound> roundIterator = this.queuedRounds.iterator();
        while (roundIterator.hasNext()) {
            GameRound round = roundIterator.next();
            if (round == keep) continue;
            List<Team> teams = round.getTeams();

            for (Team team : teams) {
                var leaving = team.getTeamMembers().stream().filter(playerIds::contains).toList();
                if (leaving.isEmpty()) continue;
                leaving.forEach(team::removePlayer);
                readySince.remove(round);
                if (team.getTeamMembers().isEmpty()) {
                    round.removeTeam(team);
                }
                removed = true;
            }

            if (round.getTeams().isEmpty()) {
                roundIterator.remove();
                readySince.remove(round);
                privateLobbies.remove(round);
                this.roundHandler.discardRound(round);
            }
        }

        return removed;
    }

    private GameRound createLobby(String roundFormat, Division division, DefaultRoundSettings settings,
                                  DailyCourse.Definition daily, CourseTerrain terrain, CourseGenerationProfile profile) {
        String worldName = this.createWorldName(roundFormat, division);
        CourseImpl course = this.createCourse(roundFormat, division, worldName, daily, terrain, profile);
        return this.roundHandler.createQueuedRound(roundFormat, course, worldName, settings);
    }

    private boolean addPlayerToQueuedRound(GameRound round, UUID playerId) {
        if (round instanceof FFARound || round instanceof MatchPlayRound) {
            return round.addTeam(new TeamImpl(playerId, 1));
        }

        if (round instanceof DoublesRound) {
            for (Team team : round.getTeams()) {
                if (!team.isFull()) {
                    team.addPlayer(playerId);
                    return true;
                }
            }

            if (round.isFull()) {
                return false;
            }

            return round.addTeam(new TeamImpl(playerId, 2));
        }

        return false;
    }

    private boolean addPartyToQueuedRound(GameRound round, List<UUID> playerIds, String roundFormat) {
        if (round instanceof FFARound || round instanceof MatchPlayRound) {
            if (!this.hasCapacityForParty(round, roundFormat, playerIds.size())) {
                return false;
            }

            List<Team> added = new ArrayList<>();
            for (UUID playerId : playerIds) {
                Team team = new TeamImpl(playerId, 1);
                if (!round.addTeam(team)) {
                    added.forEach(round::removeTeam);
                    return false;
                }
                added.add(team);
            }
            return true;
        }

        if (round instanceof DoublesRound) {
            if (!this.hasCapacityForParty(round, roundFormat, playerIds.size())) {
                return false;
            }

            if (playerIds.size() == 1) {
                return this.addPlayerToQueuedRound(round, playerIds.get(0));
            }

            List<Team> added = new ArrayList<>();
            for (int i = 0; i < playerIds.size(); i += 2) {
                TeamImpl team = new TeamImpl(playerIds.get(i), 2);
                if (i + 1 < playerIds.size()) team.addPlayer(playerIds.get(i + 1));
                if (!round.addTeam(team)) {
                    added.forEach(round::removeTeam);
                    return false;
                }
                added.add(team);
            }
            return true;
        }

        return false;
    }

    private boolean hasCapacityForParty(GameRound round, String roundFormat, int partySize) {
        if (round instanceof FFARound || round instanceof MatchPlayRound) {
            return round.getTeams().size() + partySize <= round.getSettings().maxTeams();
        }

        if (RoundFormat.parse(roundFormat).usesDoublesTeams()) {
            if (partySize == 1) {
                return round.getTeams().stream().anyMatch(team -> !team.isFull())
                        || round.getTeams().size() < round.getSettings().maxTeams();
            }

            return partySize <= Constants.MAXIMUM_PARTY_MEMBERS
                    && round.getTeams().size() + (partySize + 1) / 2 <= round.getSettings().maxTeams();
        }

        return false;
    }

    private DefaultRoundSettings createSettings(String roundFormat, Division division, boolean privateLobby) {
        if (RoundFormat.parse(roundFormat).usesDoublesTeams()) {
            return (DefaultRoundSettings) DelegateRoundSettings.create(
                    Constants.DOUBLES_ROUND_MAX_TEAMS,
                    RoundType.RECREATIONAL,
                    division,
                    privateLobby);
        }

        return (DefaultRoundSettings) DelegateRoundSettings.create(
                roundFormat.equalsIgnoreCase("MATCH") ? MatchPlayRound.PLAYERS : Constants.FFA_ROUND_MAX_PLAYERS,
                RoundType.RECREATIONAL,
                division,
                privateLobby);
    }

    private boolean matchesQueuedRound(GameRound round, String roundFormat, RoundType type, Division division,
                                       DailyCourse.Definition daily) {
        if (round.type() != type || round.division() != division || round.isPrivate() || round.getCourse() instanceof CustomCourse) {
            return false;
        }

        RoundFormat requested = RoundFormat.parse(roundFormat);
        return requested != null && requested == RoundFormat.of(round)
                && (daily == null || round instanceof DailyRound existing && daily.equals(existing.definition()));
    }

    private CourseImpl createCourse(String roundFormat, Division division, String worldName, DailyCourse.Definition daily,
                                    CourseTerrain terrain, CourseGenerationProfile profile) {
        if (daily != null) return new DailyCourse(daily, division, worldName);
        RoundFormat format = RoundFormat.parse(roundFormat);
        boolean shortLayout = format == RoundFormat.ACE_RACE || format == RoundFormat.CLOSEST_TO_PIN;
        int holes = lobbyHoles(format, profile);
        var layout = shortLayout ? CourseGrid.Layout.SHORT : CourseGrid.Layout.PARKLAND;
        long seed = profile.nextSeed();
        CourseGrid grid = new CourseGrid(23, ((holes + 2) / 3) * 7 + 2, List.of(TileTypes.values()),
                holes, seed, layout, terrain == null ? profile.settings(seed) : profile.settings(terrain),
                !shortLayout && profile.mandatoryRoutes());
        return new CourseCreator().create(division, grid, worldName, profile.id() == null ? null : profile.label());
    }

    private DailyCourse.Definition currentDaily() {
        try {
            return NDGManager.getInstance().getDailyCompetition().today().course();
        } catch (java.io.IOException failure) {
            normalmanv2.normalDiscGolf.NormalDiscGolfPlugin.getPlugin(normalmanv2.normalDiscGolf.NormalDiscGolfPlugin.class)
                    .getLogger().log(java.util.logging.Level.WARNING, "Could not load the Daily Course", failure);
            return null;
        }
    }

    private String createWorldName(String roundFormat, Division division) {
        return "ndg_"
                + roundFormat.toLowerCase(Locale.ROOT)
                + "_"
                + division.name().toLowerCase(Locale.ROOT)
                + "_"
                + UUID.randomUUID();
    }

    private boolean isPlayerInActiveRound(UUID playerId) {
        return this.roundHandler.getActiveRounds()
                .stream()
                .anyMatch(round -> round.containsPlayer(playerId))
                || this.roundHandler.getPreparingRounds()
                .stream()
                .filter(round -> !this.isRoundQueued(round))
                .anyMatch(round -> round.containsPlayer(playerId));
    }

    private boolean packReady(UUID id) {
        Player player = Bukkit.getPlayer(id);
        if (player == null) return false;
        try {
            if (NDGManager.getInstance().getPacked().ready(player)) return true;
        } catch (java.io.IOException | RuntimeException exception) {
            if (!normalmanv2.normalDiscGolf.NormalDiscGolfPlugin.getPlugin(normalmanv2.normalDiscGolf.NormalDiscGolfPlugin.class).getConfig().getBoolean("resource-pack.required", false)) return true;
        }
        player.sendMessage("§eAccept the server resource pack and wait for it to finish loading before queueing.");
        return false;
    }

    private String formatForRound(GameRound round) {
        RoundFormat format = RoundFormat.of(round);
        return format == null ? "FFA" : format.name();
    }
}
