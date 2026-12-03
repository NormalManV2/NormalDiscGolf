package normalmanv2.normalDiscGolf.common.mechanic;

import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;
import normalmanv2.normalDiscGolf.impl.util.Bounds;
import com.google.common.util.concurrent.AtomicDouble;
import normalmanv2.normalDiscGolf.NormalDiscGolfPlugin;
import normalmanv2.normalDiscGolf.api.mechanic.ThrowMechanic;
import normalmanv2.normalDiscGolf.api.round.GameRound;
import normalmanv2.normalDiscGolf.common.disc.DiscImpl;
import normalmanv2.normalDiscGolf.api.disc.DiscType;
import normalmanv2.normalDiscGolf.impl.NDGManager;
import normalmanv2.normalDiscGolf.impl.disc.DiscFlightEngine;
import normalmanv2.normalDiscGolf.impl.disc.ArcadeDisc;
import normalmanv2.normalDiscGolf.impl.disc.FlightPreview;
import normalmanv2.normalDiscGolf.impl.disc.HoleWind;
import normalmanv2.normalDiscGolf.impl.disc.ShotSetup;
import normalmanv2.normalDiscGolf.impl.disc.ThrowFeedback.Release;
import normalmanv2.normalDiscGolf.impl.player.PlayerSkills;
import normalmanv2.normalDiscGolf.impl.resourcepack.MenuSkin;
import normalmanv2.normalDiscGolf.impl.resourcepack.RoundHudSkin;
import normalmanv2.normalDiscGolf.impl.resourcepack.ShotMeterSkin;
import normalmanv2.normalDiscGolf.impl.round.RoundImpl;
import normalmanv2.normalDiscGolf.impl.event.ThrowMechanicEvent;
import normalmanv2.normalDiscGolf.impl.manager.task.TaskManager;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.block.BlockFace;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.UUID;

public class ThrowMechanicImpl implements ThrowMechanic {

    private final UUID playerId;
    private BossBar bossBar;
    private final Plugin plugin;
    private final FlightPreview preview;
    private final AtomicDouble power = new AtomicDouble(.15);
    private final DiscImpl disc;
    private final ArcadeDisc arcadeDisc;
    private final GameRound round;
    private final String throwTechnique;
    private final ShotSetup setup;
    private final ShotSetup.Stance stance;
    private final PlayerSkills skills;
    private final PlayerSkills.PracticeContext practice;
    private final boolean practiceThrow;
    private BukkitTask task;
    private boolean disposed;

    private boolean increasing = true;
    private boolean timing;
    private double marker;
    private double spreadMultiplier = 1;
    private Release release = Release.UNRECORDED;
    private int elapsed;
    private int lastPracticeClickTick = -1;

    public ThrowMechanicImpl(UUID playerId, Plugin plugin, DiscImpl disc, GameRound round, String throwTechnique) {
        this(playerId, plugin, disc, round, throwTechnique, null);
    }

    public ThrowMechanicImpl(UUID playerId, Plugin plugin, DiscImpl disc, GameRound round, String throwTechnique, ArcadeDisc arcadeDisc) {
        this(playerId, plugin, disc, round, throwTechnique, arcadeDisc, false, false);
    }

    public static void forPractice(UUID playerId, NormalDiscGolfPlugin plugin, DiscImpl disc, String technique, boolean puttingTee) {
        new ThrowMechanicImpl(playerId, plugin, disc, null, technique, null, true, puttingTee);
    }

    private ThrowMechanicImpl(UUID playerId, Plugin plugin, DiscImpl disc, GameRound round, String throwTechnique,
                              ArcadeDisc arcadeDisc, boolean practiceThrow, boolean puttingTee) {
        this.playerId = playerId;
        this.plugin = plugin;
        this.preview = new FlightPreview(plugin);
        this.disc = disc;
        this.arcadeDisc = arcadeDisc;
        this.round = round;
        this.throwTechnique = throwTechnique;
        this.practiceThrow = practiceThrow;
        RoundImpl liveRound = round instanceof RoundImpl impl ? impl : null;
        this.setup = practiceThrow ? new ShotSetup(ShotSetup.Angle.FLAT,
                puttingTee && disc.getType() == DiscType.PUTTER ? ShotSetup.Stance.PUTT : ShotSetup.Stance.NORMAL, true, true)
                : liveRound == null ? ShotSetup.DEFAULT : liveRound.play().setup(playerId);
        this.stance = setup.stance() == ShotSetup.Stance.PUTT
                && !practiceThrow && (liveRound == null || !setup.usesPutting(disc.getType() == DiscType.PUTTER, liveRound.play().distanceToBasket(playerId)))
                ? ShotSetup.Stance.NORMAL : setup.stance();
        var personal = NDGManager.getInstance().getPlayerDataManager().getOrCreatePlayerData(playerId).getSkills();
        this.skills = liveRound == null ? personal : liveRound.play().effectiveSkills(personal);
        this.practice = liveRound == null ? PlayerSkills.PracticeContext.OPEN_LIE : liveRound.play().practiceContext(playerId);

        this.use();
    }

    public String getThrowTechnique() {
        return this.throwTechnique;
    }

    public DiscImpl getDisc() {
        return this.disc;
    }

    public ArcadeDisc arcadeDisc() { return arcadeDisc; }

    public GameRound getRound() {
        return this.round;
    }

    @Override
    public BlockFace getDirection() {
        Player player = Bukkit.getPlayer(playerId);

        if (player == null) return null;

        return player.getFacing();
    }

    @Override
    public Location getThrowLocation() {
        Player player = Bukkit.getPlayer(playerId);

        if (player == null) return null;

        return player.getLocation();
    }

    @Override
    public UUID getPlayerId() {
        return this.playerId;
    }

    public AtomicDouble getPower() {
        return this.power;
    }

    public ShotSetup.Angle releaseAngle() {
        return round instanceof RoundImpl liveRound ? liveRound.play().setup(playerId).angle() : setup.angle();
    }
    public ShotSetup.Stance stance() { return stance; }
    public boolean isPutting() { return stance == ShotSetup.Stance.PUTT; }
    public boolean isPractice() { return practiceThrow; }
    public boolean isDisposed() { return disposed; }
    public double spreadMultiplier() { return spreadMultiplier; }
    public Release releaseQuality() { return release; }
    public PlayerSkills effectiveSkills() { return skills; }
    public boolean recoveryLie() { return practice.recovery(); }

    /** Returns true when the player has finished the release sequence. */
    public boolean click(Player player) {
        if (practiceThrow) {
            int tick = player.getTicksLived();
            if (lastPracticeClickTick == tick) return false;
            lastPracticeClickTick = tick;
        }
        if (timing) {
            double error = skills.timingError(marker, stance, practice.pressure());
            spreadMultiplier = .12 + error * 3.38;
            release = error == 0 ? Release.CLEAN : marker < .5 ? Release.EARLY : Release.LATE;
            player.sendMessage(ChatColor.YELLOW + release.label());
            return true;
        }
        player.sendMessage(ChatColor.GRAY + "Power locked: " + Math.round(power.get() * 100) + "%");
        if (!setup.timing()) {
            release = Release.UNTIMED;
            return true;
        }
        timing = true;
        updateTimingBar(player);
        showAimHint(player);
        return false;
    }

    private void updateTimingBar(Player player) {
        bossBar.setProgress(marker);
        bossBar.setColor(cleanRelease(marker) ? BarColor.GREEN : BarColor.YELLOW);
        updateBarTitle(player);
    }

    private boolean cleanRelease(double position) {
        return skills.timingError(position, stance, practice.pressure()) == 0;
    }

    public void dispose() {
        if (this.disposed) {
            return;
        }

        this.disposed = true;
        TaskManager.unregisterTask(this.task);
        this.task = null;
        preview.clear();

        if (this.bossBar != null) {
            this.bossBar.removeAll();
            this.bossBar.setVisible(false);
            this.bossBar = null;
        }
    }

    // Intentional power algo
    protected void use() {
        Player player = Bukkit.getPlayer(playerId);
        if (player == null) return;
        boolean putting = isPutting();

        if (putting) power.set(.10);
        this.bossBar = Bukkit.createBossBar(meterTitle(player), BarColor.BLUE, BarStyle.SEGMENTED_10);
        this.bossBar.setProgress(this.power.get());
        this.bossBar.setVisible(true);
        this.bossBar.addPlayer(player);

        this.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (this.disposed || this.bossBar == null) {
                return;
            }

            if (round instanceof RoundImpl liveRound && liveRound.play().validate(player) != null) {
                dispose();
                return;
            }
            if (practiceThrow && !NDGManager.getInstance().getClubhouse().atTee(player)) {
                dispose();
                return;
            }
            if (timing) {
                marker = marker >= .99 ? 0 : marker + .1;
                updateTimingBar(player);
            } else if (elapsed % (putting ? 4 : 8) == 0) {
                double step = putting ? .025 : .05;
                double minimum = putting ? .10 : .15;
                double newPower = Bounds.clamp(power.get() + (increasing ? step : -step), minimum, 1);
                if (newPower >= 1) increasing = false;
                if (newPower <= minimum) increasing = true;
                power.set(newPower);
                bossBar.setProgress(newPower);
            }
            if (!timing) updateBarTitle(player);
            if (setup.preview() && elapsed % 6 == 0) {
                if (practiceThrow) NDGManager.getInstance().getClubhouse().preview(player, this, preview);
                else if (round instanceof RoundImpl liveRound) DiscFlightEngine.preview(player, this, liveRound, preview);
            }
            elapsed += 2;
        }, 0, 2);

        if (setup.stance() == ShotSetup.Stance.PUTT && !putting)
            player.sendMessage(ChatColor.GRAY + "Putting stance needs a putter within 15 blocks. Using full throw.");
        String hint = switch (stance) {
            case ROLLER -> "Aim along open ground. Grass rolls farther than sand, and the release angle steers the roll.";
            case FLEX -> "Aim through open air. The disc bends out early and fades back late.";
            case TOMAHAWK -> "Aim over the obstacle. The tomahawk climbs high, pans, and drops steeply.";
            case THUMBER -> "Aim over the obstacle. The thumber climbs steeper and pans opposite the tomahawk.";
            default -> null;
        };
        if (hint != null) player.sendMessage(ChatColor.GRAY + hint);
        player.sendMessage(ChatColor.YELLOW + (setup.timing() ? "Click to lock power, then click when the timing bar is green."
                : "Aim your throw, then click once to release."));
        player.sendMessage(ChatColor.GRAY + (practiceThrow ? "Cancel with /ndg shot cancel."
                : "Use your drop key or /ndg shot cancel to stop aiming."));

        TaskManager.registerTask(this.task, playerId);

        if (practiceThrow) {
            lastPracticeClickTick = player.getTicksLived();
            ((NormalDiscGolfPlugin)plugin).trackPracticeMeter(this);
            return;
        }

        ThrowMechanicEvent event = new ThrowMechanicEvent(ThrowState.POWER, player, this);
        Bukkit.getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            this.dispose();
        } else {
            showAimHint(player);
        }
    }

    public String aimHint(boolean textured) {
        String technique = throwTechnique.equals("forehand") ? "Forehand" : "Backhand";
        String instruction = timing ? "Click in the green" : setup.timing() ? "Click to lock power" : "Click to throw";
        String route = round instanceof RoundImpl live && live.play().mandatoryPending(live.play().currentTeam())
                ? "  §6Clear the gold gate" : "";
        return RoundHudSkin.DISC.label("§f" + disc.getName(), textured) + "  §7" + technique + "  §a" + instruction + route;
    }

    private void showAimHint(Player player) {
        if (!practiceThrow) player.spigot().sendMessage(ChatMessageType.ACTION_BAR, new TextComponent(aimHint(MenuSkin.available(player))));
    }

    private String meterTitle(Player player) {
        boolean textured = MenuSkin.available(player);
        HoleWind wind = round instanceof RoundImpl live ? live.play().wind() : HoleWind.CALM;
        float yaw = player.getLocation().getYaw();
        String direction = "Wind: " + (textured ? wind.hudDirection(yaw) : wind.relativeDirection(yaw));
        String angle = releaseAngle().label();
        String title = timing ? "Release Timing: " + Math.round(marker * 100) + "%"
                : stance.label() + " Power: " + Math.round(power.get() * 100) + "%";
        if (!textured) {
            return title + (timing ? "  |  Click in the green" : "") + "  |  " + angle + "  |  " + direction;
        }
        String track = timing ? ShotMeterSkin.timing(marker, this::cleanRelease) : ShotMeterSkin.power(power.get());
        return (timing && cleanRelease(marker) ? "§a" : "§f") + title + "  " + track + "  "
                + RoundHudSkin.ANGLE.label("§e" + angle) + "  " + RoundHudSkin.WIND.label("§b" + direction);
    }

    private void updateBarTitle(Player player) {
        String title = meterTitle(player);
        if (!title.equals(bossBar.getTitle())) bossBar.setTitle(title);
    }

    public BossBar getBossBar() {
        return this.bossBar;
    }
}
