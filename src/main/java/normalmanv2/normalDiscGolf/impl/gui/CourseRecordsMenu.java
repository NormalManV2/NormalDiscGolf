package normalmanv2.normalDiscGolf.impl.gui;

import normalmanv2.normalDiscGolf.impl.util.Bounds;
import normalmanv2.normalDiscGolf.impl.NDGManager;
import normalmanv2.normalDiscGolf.impl.competition.StrokeStandings;
import normalmanv2.normalDiscGolf.impl.course.library.CourseLibraryEntry;
import normalmanv2.normalDiscGolf.impl.course.library.FeaturedChallenge;
import normalmanv2.normalDiscGolf.impl.resourcepack.MenuSkin;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class CourseRecordsMenu extends InventoryGUI {
    private static final int FIRST_ENTRY = 9;
    private static final int PAGE_SIZE = 36;
    private final CourseLibraryEntry entry;
    private final List<StrokeStandings.Standing> standings;
    private final String backCommand;
    private final String textCommand;
    private final FeaturedChallenge.Definition challenge;
    private final boolean archived;
    private final FeaturedChallenge.PersonalBest personalBest;
    private int page;

    private CourseRecordsMenu(CourseLibraryEntry entry, List<StrokeStandings.Standing> standings,
                              String backCommand, String textCommand, FeaturedChallenge.Definition challenge,
                              boolean archived, FeaturedChallenge.PersonalBest personalBest) {
        super(challenge == null ? MenuSkin.SCORECARD : MenuSkin.CHALLENGE,
                archived ? "Archived Challenge" : challenge == null ? "Course Records" : "Featured Challenge");
        this.entry = entry;
        this.standings = standings;
        this.backCommand = backCommand;
        this.textCommand = textCommand;
        this.challenge = challenge;
        this.archived = archived;
        this.personalBest = personalBest;
    }

    public static void open(Player player, CourseLibraryEntry entry, List<StrokeStandings.Standing> standings,
                            String backCommand, String textCommand) {
        NDGManager.getInstance().getGuiManager()
                .openGUI(new CourseRecordsMenu(entry, standings, backCommand, textCommand, null, false, null), player);
    }

    public static void openChallenge(Player player, FeaturedChallenge.Definition challenge,
                                     List<StrokeStandings.Standing> standings, FeaturedChallenge.PersonalBest personalBest) {
        NDGManager.getInstance().getGuiManager().openGUI(new CourseRecordsMenu(challenge.entry(), standings,
                "ndg featured", "ndg featured challenge records", challenge, false, personalBest), player);
    }

    public static void openArchivedChallenge(Player player, FeaturedChallenge.Definition challenge,
                                     List<StrokeStandings.Standing> standings) {
        String archive = "ndg featured challenge archive";
        NDGManager.getInstance().getGuiManager().openGUI(new CourseRecordsMenu(challenge.entry(), standings,
                archive, archive + " " + challenge.week() + " text", challenge, true, null), player);
    }

    @Override public void onOpen(InventoryOpenEvent event) { render(event.getPlayer().getUniqueId()); }

    @Override public void onClick(InventoryClickEvent event) {
        if (event.getClick() != ClickType.LEFT || !(event.getWhoClicked() instanceof Player player)) return;
        switch (event.getRawSlot()) {
            case 45 -> ShopItems.navigate(player, getInventory(), () -> player.performCommand(backCommand));
            case 46 -> {
                if (challenge != null && !archived) ShopItems.navigate(player, getInventory(),
                        () -> player.performCommand("ndg featured challenge play " + challenge.week()));
            }
            case 47 -> {
                if (challenge != null && !archived) ShopItems.navigate(player, getInventory(),
                        () -> player.performCommand("ndg featured challenge archive"));
            }
            case 48 -> {
                if (page > 0) {
                    page--;
                    render(player.getUniqueId());
                }
            }
            case 50 -> {
                if (page + 1 < pages()) {
                    page++;
                    render(player.getUniqueId());
                }
            }
            case 53 -> ShopItems.navigate(player, getInventory(), () -> player.performCommand(textCommand));
            default -> { }
        }
    }

    private void render(UUID viewer) {
        var menu = getInventory();
        menu.clear();
        var details = challenge == null ? new ArrayList<String>() : CourseDetailsMenu.layoutLore(entry);
        if (challenge != null) {
            details.add(ChatColor.GRAY + "Week of " + challenge.week() + " UTC");
            details.add(ChatColor.GRAY + (archived ? "Week ended on " + challenge.nextWeek() + " at 00:00 UTC"
                    : "Next layout on " + challenge.nextWeek() + " at 00:00 UTC"));
        }
        details.add(ChatColor.GRAY + "Stroke play • Page " + (page + 1) + "/" + pages());
        menu.setItem(4, ShopItems.icon(Material.WRITTEN_BOOK, ChatColor.GOLD + entry.displayName(), details.toArray(String[]::new)));
        if (standings.isEmpty()) menu.setItem(22, ShopItems.icon(Material.BOOK, ChatColor.YELLOW + "No completed cards yet",
                ChatColor.GRAY + (archived ? "Nobody posted a score that week."
                        : challenge == null ? "Hole out on every hole in a saved-layout stroke round."
                        : "Hole out on every hole in the Featured Challenge.")));
        int start = page * PAGE_SIZE;
        for (int index = start; index < Math.min(start + PAGE_SIZE, standings.size()); index++) {
            var row = standings.get(index);
            boolean own = viewer.equals(row.entry().player());
            menu.setItem(FIRST_ENTRY + index - start, ShopItems.icon(own ? Material.GOLD_NUGGET : Material.PAPER,
                    (own ? ChatColor.GOLD : ChatColor.AQUA) + Integer.toString(row.place()) + ". " + row.entry().name(),
                    ChatColor.WHITE + row.entry().score()));
        }
        var best = standings.stream().filter(row -> viewer.equals(row.entry().player())).findFirst().orElse(null);
        menu.setItem(49, ShopItems.icon(Material.FIREWORK_STAR, ChatColor.GOLD + (challenge == null ? "Your Course Best" : "Your Weekly Best"),
                ChatColor.WHITE + (best == null ? "No completed card yet" : best.entry().score() + " • Place " + best.place())));
        menu.setItem(45, ShopItems.icon(Material.ARROW, ChatColor.YELLOW + (archived ? "Back to Archive"
                : challenge == null ? "Back to Course" : "Back to Featured Courses")));
        if (challenge != null && !archived) {
            menu.setItem(46, ShopItems.icon(Material.EMERALD, ChatColor.GREEN + "Play Featured Challenge",
                    ChatColor.GRAY + "Queue solo or with your party.",
                    ChatColor.GRAY + "Starter discs, equal skills, and calm wind.",
                    ChatColor.AQUA + "Replay your personal-best ghost from the scorecard."));
            menu.setItem(47, ShopItems.icon(Material.WRITTEN_BOOK, ChatColor.AQUA + "Past Featured Challenges"));
            var score = personalBest == null ? null : personalBest.score();
            menu.setItem(51, ShopItems.icon(Material.SPYGLASS, ChatColor.GOLD + "Your Challenge Best",
                    ChatColor.WHITE + (personalBest == null ? "Personal best unavailable"
                            : score == null ? "No completed challenge card on this layout" : score.score()),
                    personalBest != null && personalBest.hasGhost() ? ChatColor.GREEN + "Personal ghost ready"
                            : ChatColor.GRAY + "No personal ghost available"));
        }
        if (page > 0) menu.setItem(48, ShopItems.icon(Material.ARROW, ChatColor.YELLOW + "Previous Page"));
        if (page + 1 < pages()) menu.setItem(50, ShopItems.icon(Material.ARROW, ChatColor.YELLOW + "Next Page"));
        menu.setItem(53, ShopItems.icon(Material.PAPER, ChatColor.AQUA + "Show in Chat"));
    }

    private int pages() { return Math.max(1, Bounds.ceilDiv(standings.size(), PAGE_SIZE)); }
}
