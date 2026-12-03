package normalmanv2.normalDiscGolf.impl;

import normalmanv2.normalDiscGolf.NormalDiscGolfPlugin;
import normalmanv2.normalDiscGolf.common.division.Division;
import normalmanv2.normalDiscGolf.impl.clubhouse.Clubhouse;
import normalmanv2.normalDiscGolf.impl.course.creator.CourseCreator;
import normalmanv2.normalDiscGolf.impl.competition.DailyCompetition;
import normalmanv2.normalDiscGolf.impl.competition.RankedSeasons;
import normalmanv2.normalDiscGolf.impl.competition.WeeklyTournaments;
import normalmanv2.normalDiscGolf.impl.course.custom.CustomCourseStore;
import normalmanv2.normalDiscGolf.impl.course.library.CourseLibraryStore;
import normalmanv2.normalDiscGolf.impl.course.library.CourseRecords;
import normalmanv2.normalDiscGolf.impl.course.library.FeaturedChallenge;
import normalmanv2.normalDiscGolf.impl.course.library.FileCourseLibraryStore;
import normalmanv2.normalDiscGolf.impl.course.library.FriendChallenges;
import normalmanv2.normalDiscGolf.impl.course.library.SignatureRecords;
import normalmanv2.normalDiscGolf.impl.course.library.ClubhouseTours;
import normalmanv2.normalDiscGolf.impl.course.difficulty.CourseDifficulty;
import normalmanv2.normalDiscGolf.impl.course.obstacle.ObstacleImpl;
import normalmanv2.normalDiscGolf.impl.disc.DiscModel;
import normalmanv2.normalDiscGolf.impl.disc.DiscCatalog;
import normalmanv2.normalDiscGolf.impl.manager.file.FileManager;
import normalmanv2.normalDiscGolf.impl.manager.gui.GuiManager;
import normalmanv2.normalDiscGolf.impl.manager.course.ObstacleManager;
import normalmanv2.normalDiscGolf.impl.manager.party.PartyManager;
import normalmanv2.normalDiscGolf.impl.registry.CourseDivisionRegistry;
import normalmanv2.normalDiscGolf.impl.registry.ObstacleRegistry;
import normalmanv2.normalDiscGolf.impl.resourcepack.PackedIntegration;
import normalmanv2.normalDiscGolf.impl.service.InviteService;
import normalmanv2.normalDiscGolf.impl.registry.DiscRegistry;
import normalmanv2.normalDiscGolf.impl.player.PlayerDataManager;
import normalmanv2.normalDiscGolf.impl.player.profile.PlayerProfileStore;
import normalmanv2.normalDiscGolf.impl.player.session.PlayerSessionManager;
import normalmanv2.normalDiscGolf.impl.manager.round.lifecycle.RoundHandler;
import normalmanv2.normalDiscGolf.impl.registry.ThrowTechniqueRegistry;
import normalmanv2.normalDiscGolf.impl.manager.round.queue.RoundQueueManager;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import normalmanv2.normalDiscGolf.impl.registry.GameRegistry;

import java.io.IOException;
import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;

public class NDGManager {
    private final PlayerDataManager playerDataManager;
    private final PlayerSessionManager playerSessionManager;
    private final RoundHandler roundHandler;
    private final DiscRegistry discRegistry = new DiscRegistry();
    private final DiscCatalog discCatalog;
    private final CustomCourseStore customCourses;
    private final CourseLibraryStore courseLibrary;
    private final CourseRecords courseRecords;
    private final FeaturedChallenge featuredChallenge;
    private final FriendChallenges friendChallenges;
    private final SignatureRecords signatureRecords;
    private final ClubhouseTours clubhouseTours;
    private final DailyCompetition dailyCompetition;
    private final Clubhouse clubhouse;
    private final RankedSeasons rankedSeasons;
    private final WeeklyTournaments weeklyTournaments;
    private final ThrowTechniqueRegistry throwTechniqueRegistry = new ThrowTechniqueRegistry();
    private final InviteService inviteService = new InviteService();
    private final GameRegistry<String, ObstacleImpl> obstacleRegistry;
    private final FileManager fileManager;
    private final ObstacleManager obstacleManager;
    private final GuiManager guiManager = new GuiManager();
    private final RoundQueueManager roundQueueManager;
    private final GameRegistry<Division, CourseDifficulty> divisionCourseRegistry = new CourseDivisionRegistry();
    private final PartyManager partyManager = new PartyManager();
    private PackedIntegration packed;
    private final NormalDiscGolfPlugin plugin;
    private static NDGManager instance;

    private static boolean initializing = false;

    private NDGManager() {
        this.plugin = NormalDiscGolfPlugin.getPlugin(NormalDiscGolfPlugin.class);
        this.playerSessionManager = new PlayerSessionManager(this.plugin);
        this.discCatalog = DiscCatalog.load(plugin.getDataFolder().toPath().resolve("custom-discs"), plugin.getLogger());
        this.customCourses = new CustomCourseStore(plugin.getDataFolder().toPath().resolve("custom-courses"), plugin.getLogger());
        this.courseLibrary = new FileCourseLibraryStore(plugin.getDataFolder().toPath().resolve("course-library"), plugin.getLogger());
        this.courseRecords = new CourseRecords(plugin.getDataFolder().toPath().resolve("course-library").resolve("records"));
        this.featuredChallenge = new FeaturedChallenge(plugin.getDataFolder().toPath().resolve("course-library/challenges"),
                courseLibrary, java.time.Clock.systemUTC());
        var clubEvents = plugin.getDataFolder().toPath().resolve("course-library/clubhouse");
        this.friendChallenges = new FriendChallenges(clubEvents.resolve("friends"));
        this.signatureRecords = new SignatureRecords(clubEvents.resolve("signature"));
        this.clubhouseTours = new ClubhouseTours(clubEvents.resolve("tours"), java.time.Clock.systemUTC());
        this.dailyCompetition = new DailyCompetition(plugin.getDataFolder().toPath().resolve("daily-courses"),
                plugin::getConfig, java.time.Clock.systemUTC());
        this.clubhouse = new Clubhouse(plugin);
        this.playerDataManager = new PlayerDataManager(new PlayerProfileStore(this.plugin, discCatalog));
        this.rankedSeasons = new RankedSeasons(plugin, this.playerDataManager, java.time.Clock.systemUTC());
        this.obstacleRegistry = Bukkit.getPluginManager().isPluginEnabled("WorldEdit")
                ? new ObstacleRegistry() : new GameRegistry<>();
        this.fileManager = new FileManager(plugin);
        this.obstacleManager = new ObstacleManager(this.fileManager);
        this.roundHandler = new RoundHandler(plugin);
        this.roundQueueManager = new RoundQueueManager(this.roundHandler, this.playerDataManager);
        this.weeklyTournaments = new WeeklyTournaments(plugin, this.playerDataManager, this.roundHandler,
                this.roundQueueManager, java.time.Clock.systemUTC());

        this.registerDefaultDiscs();
        Bukkit.getScheduler().runTaskLater(plugin, this::registerDefaultCourseDifficulty, 20);
    }

    public static NDGManager getInstance() {
        if (instance == null) {
            if (initializing) {
                throw new IllegalStateException("NDGManager is being initialized");
            }
            initializing = true;
            try { instance = new NDGManager(); }
            finally { initializing = false; }
        }
        return instance;
    }

    public PackedIntegration getPacked() throws IOException {
        if (packed == null) {
            packed = new PackedIntegration(this.plugin, discCatalog);
        }

        return packed;
    }

    public void closeResourcePack() { if (this.packed != null) this.packed.close(); }

    public PartyManager getPartyManager() {
        return this.partyManager;
    }

    public CourseCreator courseCreator() {
        return new CourseCreator();
    }

    public GameRegistry<Division, CourseDifficulty> getDivisionCourseRegistry() {
        return this.divisionCourseRegistry;
    }

    public PlayerDataManager getPlayerDataManager() {
        return this.playerDataManager;
    }

    public PlayerSessionManager getPlayerSessionManager() {
        return this.playerSessionManager;
    }

    public RoundHandler getRoundHandler() {
        return this.roundHandler;
    }

    public ThrowTechniqueRegistry getThrowTechniqueRegistry() {
        return this.throwTechniqueRegistry;
    }

    public DiscRegistry getDiscRegistry() {
        return this.discRegistry;
    }

    public DiscCatalog getDiscCatalog() { return discCatalog; }
    public CustomCourseStore getCustomCourses() { return customCourses; }
    public CourseLibraryStore getCourseLibrary() { return courseLibrary; }
    public CourseRecords getCourseRecords() { return courseRecords; }
    public FriendChallenges getFriendChallenges() { return friendChallenges; }
    public SignatureRecords getSignatureRecords() { return signatureRecords; }
    public ClubhouseTours getClubhouseTours() { return clubhouseTours; }
    public FeaturedChallenge getFeaturedChallenge() { return featuredChallenge; }
    public DailyCompetition getDailyCompetition() { return dailyCompetition; }
    public Clubhouse getClubhouse() { return clubhouse; }
    public RankedSeasons getRankedSeasons() { return rankedSeasons; }
    public WeeklyTournaments getWeeklyTournaments() { return weeklyTournaments; }

    public InviteService getInviteService() {
        return this.inviteService;
    }

    public GameRegistry<String, ObstacleImpl> getObstacleRegistry() {
        return this.obstacleRegistry;
    }

    public FileManager getFileManager() {
        return this.fileManager;
    }

    public ObstacleManager getObstacleManager() {
        return this.obstacleManager;
    }

    public GuiManager getGuiManager() {
        return this.guiManager;
    }

    public RoundQueueManager getRoundQueueManager() {
        return this.roundQueueManager;
    }

    private void registerDefaultDiscs() {
        for (DiscModel model : discCatalog.models()) {
            this.discRegistry.register(model.displayName(), model.createDisc());
        }
    }

    private void registerDefaultCourseDifficulty() {
        Map<Division, CourseDifficulty> defaultMapping = Arrays.stream(Division.values())
                .collect(Collectors.toMap(
                        division -> division,
                        Division::getDifficulty
                ));

        this.divisionCourseRegistry.set(defaultMapping);
    }

    public void initializeOnlinePlayers() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            this.playerDataManager.getOrCreatePlayerData(player.getUniqueId());
            this.playerSessionManager.recoverOnJoin(player);
        }
    }
}
