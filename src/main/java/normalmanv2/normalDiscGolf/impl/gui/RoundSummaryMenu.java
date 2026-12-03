package normalmanv2.normalDiscGolf.impl.gui;

import normalmanv2.normalDiscGolf.NormalDiscGolfPlugin;
import normalmanv2.normalDiscGolf.impl.NDGManager;
import normalmanv2.normalDiscGolf.impl.gui.round.RoundPickerGUI;
import normalmanv2.normalDiscGolf.impl.manager.round.queue.RoundQueueManager.QueueResult;
import normalmanv2.normalDiscGolf.impl.player.score.RoundSummary;
import normalmanv2.normalDiscGolf.impl.resourcepack.MenuSkin;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;

import java.io.IOException;
import java.util.logging.Level;

public final class RoundSummaryMenu extends InventoryGUI {
    private static final Material[] METRIC_ICONS = {Material.COMPASS, Material.LIGHT_BLUE_DYE,
            Material.MOSS_BLOCK, Material.TARGET, Material.REDSTONE};
    private final RoundSummary summary;
    private boolean courseSaved;
    private boolean privateRematch;

    private RoundSummaryMenu(RoundSummary summary) {
        super(MenuSkin.SUMMARY);
        this.summary = summary;
        this.privateRematch = summary.rematch() != null && summary.rematch().privateLobby();
    }

    public static void open(Player player, RoundSummary summary) {
        NDGManager.getInstance().getGuiManager().openGUI(new RoundSummaryMenu(summary), player);
    }

    @Override public void onOpen(InventoryOpenEvent event) {
        getInventory().setItem(4, ShopItems.icon(Material.WRITTEN_BOOK, ChatColor.GOLD + "Round Result",
                ChatColor.GRAY + summary.roundLabel(), ChatColor.WHITE + summary.scoreLine()));
        var metrics = summary.metrics();
        for (int i = 0; i < metrics.size(); i++) {
            var metric = metrics.get(i);
            getInventory().setItem(11 + i, ShopItems.icon(METRIC_ICONS[i], ChatColor.AQUA + metric.name(),
                    ChatColor.WHITE + metric.value()));
        }
        getInventory().setItem(27, ShopItems.icon(Material.ARROW, ChatColor.YELLOW + "Close"));
        getInventory().setItem(31, ShopItems.icon(Material.PAPER, ChatColor.AQUA + "Show in Chat"));
        var featured = summary.featuredResult();
        if (featured == null) {
            getInventory().setItem(35, ShopItems.icon(Material.EMERALD, ChatColor.GREEN
                    + (summary.rematch() == null ? "Play Another Round" : "Change Mode or Preset")));
        } else {
            getInventory().setItem(21, ShopItems.icon(Material.GOLD_INGOT, ChatColor.GOLD + "Weekly Placement",
                    ChatColor.GRAY + "Week of " + featured.week() + " UTC", ChatColor.WHITE + featured.weeklyResult()));
            getInventory().setItem(23, ShopItems.icon(Material.CLOCK, ChatColor.AQUA + "Challenge Personal Best",
                    ChatColor.WHITE + featured.personalResult()));
            getInventory().setItem(29, ShopItems.icon(Material.BOOK, ChatColor.AQUA + "View Challenge Leaderboard",
                    ChatColor.GRAY + "See the standings for this round's week"));
            getInventory().setItem(35, isCurrentChallengeWeek()
                    ? ShopItems.icon(Material.EMERALD, ChatColor.GREEN + "Retry Featured Challenge",
                            ChatColor.GRAY + "Queue this layout again", ChatColor.GRAY + "Party leaders queue for their group")
                    : ShopItems.icon(Material.EMERALD, ChatColor.GREEN + "View Current Challenge"));
        }
        if (summary.generatedCourse() != null) {
            try {
                courseSaved = NDGManager.getInstance().getCourseLibrary()
                        .find(event.getPlayer().getUniqueId(), summary.generatedCourse().id()).isPresent();
            } catch (IOException failure) {
                NormalDiscGolfPlugin.getPlugin(NormalDiscGolfPlugin.class).getLogger()
                        .log(Level.WARNING, "Could not check saved course status", failure);
            }
            renderSaveButton();
        }
        if (summary.rematch() != null) renderRematch();
        applyTextures();
    }

    @Override public void onClick(InventoryClickEvent event) {
        if (!event.isLeftClick() || !(event.getWhoClicked() instanceof Player player)) return;
        switch (event.getRawSlot()) {
            case 20, 24 -> {
                if (summary.rematch() == null) return;
                boolean replay = event.getRawSlot() == 20;
                ShopItems.navigate(player, getInventory(), () -> {
                    var queue = NDGManager.getInstance().getRoundQueueManager();
                    var result = queue.rematch(player, summary, replay, privateRematch);
                    if (result == QueueResult.SUCCESS) {
                        player.closeInventory();
                        if (privateRematch) PrivateLobbyMenu.open(player);
                    } else player.sendMessage(ChatColor.RED + result.message());
                });
            }
            case 22 -> {
                if (summary.rematch() == null) return;
                privateRematch = !privateRematch;
                renderRematch();
                applyTextures();
            }
            case 27 -> ShopItems.navigate(player, getInventory(), player::closeInventory);
            case 29 -> {
                if (summary.featuredResult() != null) ShopItems.navigate(player, getInventory(), () -> player.performCommand(
                        isCurrentChallengeWeek() ? "ndg featured challenge"
                                : "ndg featured challenge archive " + summary.featuredResult().week()));
            }
            case 31 -> ShopItems.navigate(player, getInventory(), () -> {
                player.closeInventory();
                summary.sendTo(player);
            });
            case 33 -> {
                if (summary.generatedCourse() != null) ShopItems.navigate(player, getInventory(), () -> saveCourse(player));
            }
            case 35 -> ShopItems.navigate(player, getInventory(), () -> {
                if (summary.rematch() != null) NDGManager.getInstance().getGuiManager()
                        .openGUI(new RoundPickerGUI(privateRematch), player);
                else if (summary.featuredResult() == null) player.performCommand("ndg menu");
                else if (isCurrentChallengeWeek()) player.performCommand("ndg featured challenge play " + summary.featuredResult().week());
                else player.performCommand("ndg featured challenge");
            });
            default -> { }
        }
    }

    private void renderRematch() {
        var recipe = summary.generatedCourse();
        String preset = recipe.preset() == null ? "Server Default" : recipe.preset();
        String detail = ChatColor.GRAY + summary.rematch().format().label() + " • " + recipe.label() + " • " + preset;
        getInventory().setItem(20, ShopItems.icon(Material.MAP, ChatColor.AQUA + "Replay This Layout",
                detail, ChatColor.GRAY + "Seed " + recipe.seed()));
        getInventory().setItem(22, ShopItems.icon(privateRematch ? Material.IRON_DOOR : Material.OAK_DOOR,
                (privateRematch ? ChatColor.AQUA + "Rematch: Private" : ChatColor.GREEN + "Rematch: Public"),
                ChatColor.GRAY + "Click to change visibility"));
        getInventory().setItem(24, ShopItems.icon(Material.COMPASS, ChatColor.AQUA + "Roll a New Course",
                detail, ChatColor.GRAY + "Generate a new seed with the same course settings"));
    }

    private boolean isCurrentChallengeWeek() {
        return NDGManager.getInstance().getFeaturedChallenge().isCurrentWeek(summary.featuredResult().week());
    }

    private void renderSaveButton() {
        getInventory().setItem(33, courseSaved
                ? ShopItems.icon(Material.MAP, ChatColor.GREEN + "Course Saved", ChatColor.GRAY + "Open your Course Library")
                : ShopItems.icon(Material.FILLED_MAP, ChatColor.AQUA + "Save Course",
                        ChatColor.GRAY + summary.generatedCourse().label(), ChatColor.GRAY + "Replay this layout from the clubhouse"));
    }

    private void saveCourse(Player player) {
        if (courseSaved) {
            CourseLibraryMenu.open(player);
            return;
        }
        try {
            boolean added = NDGManager.getInstance().getCourseLibrary().save(player.getUniqueId(), summary.generatedCourse());
            courseSaved = true;
            renderSaveButton();
            applyTextures();
            player.sendMessage(ChatColor.GREEN + (added ? "Course saved to your Course Library." : "This course is already in your Course Library."));
        } catch (IOException failure) {
            player.sendMessage(ChatColor.RED + "Could not save the course. Please try again.");
            NormalDiscGolfPlugin.getPlugin(NormalDiscGolfPlugin.class).getLogger()
                    .log(Level.WARNING, "Could not save course " + summary.generatedCourse().id(), failure);
        }
    }
}
