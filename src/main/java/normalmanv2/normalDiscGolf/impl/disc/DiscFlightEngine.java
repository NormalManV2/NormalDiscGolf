package normalmanv2.normalDiscGolf.impl.disc;

import normalmanv2.normalDiscGolf.impl.util.BukkitCompatibility;
import normalmanv2.normalDiscGolf.NormalDiscGolfPlugin;
import normalmanv2.normalDiscGolf.common.disc.DiscImpl;
import normalmanv2.normalDiscGolf.common.mechanic.ThrowMechanicImpl;
import normalmanv2.normalDiscGolf.impl.NDGManager;
import normalmanv2.normalDiscGolf.impl.admin.DiagnosticReports.Phase;
import normalmanv2.normalDiscGolf.impl.course.event.CourseEvent;
import normalmanv2.normalDiscGolf.impl.disc.ShotSetup.Stance;
import normalmanv2.normalDiscGolf.impl.disc.util.MathUtil;
import normalmanv2.normalDiscGolf.impl.manager.flight.DiscFlightManager;
import normalmanv2.normalDiscGolf.impl.round.DiscFollowCamera;
import normalmanv2.normalDiscGolf.impl.player.PlayerSkills;
import normalmanv2.normalDiscGolf.impl.resourcepack.DiscItems;
import normalmanv2.normalDiscGolf.impl.round.RoundImpl;
import org.bukkit.*;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.*;
import org.bukkit.inventory.MainHand;
import org.bukkit.scheduler.*;
import org.bukkit.util.Vector;
import org.bukkit.util.BoundingBox;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;

public final class DiscFlightEngine {
    private DiscFlightEngine() {}

    static void launch(Player player, PlayerSkills skills, ThrowMechanicImpl mechanic) {
        DiscImpl disc = mechanic.getDisc();
        RoundImpl round = activeShot(player);
        Stance stance = mechanic.stance();
        double control = stance.isTrickShot() ? TrickFlight.releaseControl(skills.stanceLevel(stance)) : 1;
        double yaw = Math.toRadians(skills.releaseSpreadDegrees(mechanic.recoveryLie()))
                * control * mechanic.spreadMultiplier() * (2 * Math.random() - 1);
        DiscTrajectory trajectory = trajectory(player, skills, mechanic, round, yaw, false);
        boolean night = round.play().courseEvents().current() == CourseEvent.NIGHT_GOLF;
        var special = mechanic.arcadeDisc();
        var model = special == null ? DiscItems.findModel(disc.getType(), disc.getName()) : special.model();
        ItemDisplay display = BukkitCompatibility.spawn(trajectory.location(), ItemDisplay.class, item -> {
            item.setItemStack(special == null ? DiscItems.flightItem(model, player, night)
                    : DiscItems.arcadeFlightItem(special, player, night));
            item.setCustomName(ChatColor.translateAlternateColorCodes('&', disc.getName()));
            item.setCustomNameVisible(true);
            item.setPersistent(false);
        });
        int bank = mechanic.releaseAngle().signedBank(mechanic.getThrowTechnique().equals("forehand"));
        start(player, display, mechanic.getThrowTechnique(), round, trajectory, stance, bank, model);
    }

    public static void preview(Player player, ThrowMechanicImpl mechanic, RoundImpl round, FlightPreview preview) {
        preview.draw(player, trajectory(player, mechanic.effectiveSkills(), mechanic, round, 0, true), mechanic.isPutting());
    }

    public static void previewPractice(Player player, ThrowMechanicImpl mechanic, Location tee, Location basket,
                                       BoundingBox area, FlightPreview preview) {
        preview.draw(player, practiceTrajectory(player, mechanic, tee, basket, area, 0), mechanic.isPutting());
    }

    private static DiscTrajectory trajectory(Player player, PlayerSkills skills, ThrowMechanicImpl mechanic,
                                             RoundImpl round, double yaw, boolean preview) {
        return trajectory(player, player.getEyeLocation(), skills, mechanic, round.play().wind(),
                arcade -> collision(round, preview, arcade), yaw);
    }

    private static DiscTrajectory practiceTrajectory(Player player, ThrowMechanicImpl mechanic, Location tee, Location basket,
                                                     BoundingBox area, double yaw) {
        var target = BoundingBox.of(basket, 1.3, 1.0, 1.3);
        var aim = player.getLocation();
        var eye = tee.clone().add(0, player.getEyeHeight(true), 0);
        eye.setYaw(aim.getYaw());
        eye.setPitch(aim.getPitch());
        return trajectory(player, eye, mechanic.effectiveSkills(), mechanic, HoleWind.CALM,
                arcade -> (from, velocity) -> MathUtil.tracePractice(from, velocity, target, area), yaw);
    }

    private static DiscTrajectory trajectory(Player player, Location eye, PlayerSkills skills, ThrowMechanicImpl mechanic, HoleWind wind,
                                             Function<ArcadeFlight, BiFunction<Location, Vector, MathUtil.FlightHit>> collision,
                                             double yaw) {
        DiscImpl disc = mechanic.getDisc();
        String technique = mechanic.getThrowTechnique();
        var physics = NDGManager.getInstance().getThrowTechniqueRegistry().get(technique);
        BlockFace facing = player.getFacing();
        Stance stance = mechanic.stance();
        ShotSetup.Angle angle = mechanic.releaseAngle();
        boolean forehand = technique.equals("forehand");
        double drag = skills.flightDrag();
        double turn = skills.turnMultiplier(), fade = skills.fadeMultiplier(technique);
        boolean mirrored = stance.isOverhand() ? player.getMainHand() == MainHand.LEFT : forehand;
        TrickFlight trick = stance.isTrickShot() ? new TrickFlight(stance, disc, angle, mirrored, drag) : null;
        Vector direction = eye.getDirection().rotateAroundY(yaw);
        boolean putting = mechanic.isPutting();
        boolean roller = stance == Stance.ROLLER;
        if (trick != null) direction = trick.aim(direction);
        else if (roller && direction.getY() > -.22) direction.setY(-.22).normalize();
        Location origin = eye.add(direction.clone().multiply(.35));
        int maxTicks = DiscTrajectory.maxTicks(disc.getType(), putting);
        int rollerLevel = roller ? skills.getRoller().getLevel() : 0;
        double rollCurve = (angle.bank() == 0 ? .009 : angle.bank() * .028)
                * (forehand ? -1 : 1) / (1 + .12 * Math.max(0, rollerLevel - 1));
        GroundPhysics ground = new GroundPhysics(putting, rollerLevel, rollCurve);
        Vector velocity = direction.multiply(DiscTrajectory.launchSpeed(disc, skills, mechanic.getPower().get(), putting));
        if (trick != null) velocity.multiply(trick.speedScale());
        var arcade = mechanic.arcadeDisc() == null ? null : new ArcadeFlight(mechanic.arcadeDisc());
        return new DiscTrajectory(origin, velocity, maxTicks, collision.apply(arcade), (motion, tick) -> {
            if (trick != null) {
                trick.advance(motion, tick);
                motion.add(wind.acceleration(tick));
                return;
            }
            if (putting) {
                motion.multiply(.96);
                motion.setY(motion.getY() - .014);
            } else if (roller) {
                motion.multiply(drag);
                motion.setY(motion.getY() - .027);
            } else {
                physics.applyPhysics(disc, motion, tick, maxTicks, facing, drag, turn, fade);
            }
            DiscTrajectory.applyReleasePhysics(motion, tick, angle, forehand, putting, wind);
        }, ground, arcade);
    }

    private static BiFunction<Location, Vector, MathUtil.FlightHit> collision(RoundImpl round, boolean preview, ArcadeFlight arcade) {
        return (from, velocity) -> {
            if (preview) {
                Location to = from.clone().add(velocity);
                for (int x = Math.min(from.getBlockX(), to.getBlockX()) >> 4; x <= Math.max(from.getBlockX(), to.getBlockX()) >> 4; x++) {
                    for (int z = Math.min(from.getBlockZ(), to.getBlockZ()) >> 4; z <= Math.max(from.getBlockZ(), to.getBlockZ()) >> 4; z++) {
                        if (!from.getWorld().isChunkLoaded(x, z)) return new MathUtil.FlightHit(from, false);
                    }
                }
            }
            return MathUtil.trace(round, from, velocity, arcade);
        };
    }

    public record PracticeResult(boolean goal, boolean hazard, double distance, List<Location> path) {}

    public static void launchPractice(Player player, ThrowMechanicImpl mechanic, Location tee, Location basket, BoundingBox area,
                                      DiscFollowCamera camera, BooleanSupplier active, Consumer<PracticeResult> result) {
        double yaw = Math.toRadians(mechanic.effectiveSkills().releaseSpreadDegrees())
                * mechanic.spreadMultiplier() * (2 * Math.random() - 1);
        DiscTrajectory trajectory = practiceTrajectory(player, mechanic, tee, basket, area, yaw);
        Location origin = trajectory.location();
        var path = new ArrayList<Location>();
        path.add(origin);
        var plugin = NormalDiscGolfPlugin.getPlugin(NormalDiscGolfPlugin.class);
        var disc = mechanic.getDisc();
        var model = DiscItems.findModel(disc.getType(), disc.getName());
        ItemDisplay display = BukkitCompatibility.spawn(trajectory.location(), ItemDisplay.class, item -> {
            item.setItemStack(DiscItems.flightItem(model, player, false));
            item.setPersistent(false);
        });
        var renderer = new DiscRenderer(display, model, false, plugin.getConfig());
        String technique = mechanic.getThrowTechnique();
        int bank = mechanic.releaseAngle().signedBank(technique.equals("forehand"));
        int spin = spinDirection(player, technique);
        renderer.begin(player.getEyeLocation().getYaw(), bank, mechanic.stance(), spin);
        var flight = new BukkitRunnable() {
            private BukkitTask task;

            @Override public void run() {
                if (!active.getAsBoolean()) { finish(null); return; }
                DiscTrajectory.Step step;
                Location previous = renderer.frame().position();
                try {
                    step = trajectory.advance();
                    Location next = step.location();
                    path.add(next);
                    renderer.advance(step, bank, spin, mechanic.stance());
                    if (camera != null && camera.hasViewers()) camera.move(next);
                    DiscImpactEffects.contact(player, previous, step, true);
                } catch (RuntimeException failure) {
                    plugin.getLogger().log(java.util.logging.Level.WARNING, "Practice flight failed", failure);
                    finish(null);
                    return;
                }
                if (step.finished()) {
                    double distance = ThrowFeedback.distance(origin, step.goal() ? basket : step.location());
                    String result = step.goal() ? "Basket" : step.hazard() ? "Practice boundary" : "Practice throw complete";
                    ThrowFeedback.send(player, mechanic.releaseQuality(), distance, result + " • Play again from the tee");
                    finish(new PracticeResult(step.goal(), step.hazard(), distance, List.copyOf(path)));
                }
            }

            private void finish(PracticeResult completed) {
                DiscFlightManager.completeFlight(task, plugin, 0);
                if (camera != null) camera.close();
                result.accept(completed);
            }
        };
        flight.task = flight.runTaskTimer(plugin, 1, 1);
        DiscFlightManager.registerFlight(flight.task, player.getUniqueId(), null, display);
        if (camera != null) {
            try {
                camera.start(origin, player.getLocation().getDirection(), false);
                if (camera.attach(player))
                    player.sendMessage(ChatColor.GRAY + "Disc camera attached. Sneak or use /ndg skip to exit.");
            } catch (RuntimeException failure) {
                camera.close();
                plugin.getLogger().log(java.util.logging.Level.WARNING, "Could not attach the practice disc camera", failure);
            }
        }
    }

    public static double ratedLaunchSpeed(DiscImpl disc, double baseSpeed) {
        int baseline = DiscModel.starter(disc.getType()).speed();
        return baseSpeed * Math.max(.1, 1 + .06 * (disc.getSpeed() - baseline));
    }

    public static void start(DiscImpl disc, Player player, ItemDisplay display, Vector initial, int maxTicks, String technique, BlockFace facing) {
        RoundImpl round;
        try { round = activeShot(player); }
        catch (IllegalStateException exception) { display.remove(); throw exception; }
        var manager = NDGManager.getInstance();
        var physics = manager.getThrowTechniqueRegistry().get(technique);
        var skills = round.play().effectiveSkills(manager.getPlayerDataManager().getOrCreatePlayerData(player.getUniqueId()).getSkills());
        double drag = skills.flightDrag();
        double turn = skills.turnMultiplier(), fade = skills.fadeMultiplier(technique);
        var trajectory = new DiscTrajectory(display.getLocation(), initial, maxTicks, collision(round, false, null),
                (velocity, tick) -> physics.applyPhysics(disc, velocity, tick, maxTicks, facing, drag, turn, fade),
                new GroundPhysics(false, 0, 0));
        start(player, display, technique, round, trajectory, Stance.NORMAL, 0,
                DiscItems.findModel(disc.getType(), disc.getName()));
    }

    private static RoundImpl activeShot(Player player) {
        if (DiscFlightResolver.findActiveRound(player) instanceof RoundImpl round && round.play().shot() != null)
            return round;
        throw new IllegalStateException("No active shot");
    }

    private static void start(Player player, ItemDisplay display, String technique, RoundImpl round,
                              DiscTrajectory trajectory, Stance stance, int releaseBank, DiscModel model) {
        var plugin = NormalDiscGolfPlugin.getPlugin(NormalDiscGolfPlugin.class);
        boolean night = round.play().courseEvents().current() == CourseEvent.NIGHT_GOLF;
        var renderer = new DiscRenderer(display, model, night, plugin.getConfig());
        int spin = spinDirection(player, technique);
        renderer.begin(player.getEyeLocation().getYaw(), releaseBank, stance, spin);
        var shot = round.play().shot();
        Location start = trajectory.location();
        round.play().trackGate(player.getEyeLocation(), start);
        BukkitTask[] taskRef = new BukkitTask[1];
        BukkitRunnable flight = new BukkitRunnable() {
            private Location previous = start;

            public void run() {
                if (round.isOver() || round.play().shot() != shot) {
                    round.play().spectating().abortFlight();
                    finish();
                    return;
                }
                try {
                    Player current = Bukkit.getPlayer(shot.player());
                    Player thrower = current == null ? player : current;
                    DiscTrajectory.Step step = trajectory.advance();
                    Location next = step.location();
                    boolean missedGate = round.play().trackGate(previous, next);
                    var frame = renderer.advance(step, releaseBank, spin, stance);
                    round.play().spectating().flightFrame(frame);
                    ArcadeDisc ability = trajectory.arcadeEffect();
                    if (ability != null) playArcadeEffect(thrower, next, ability);
                    boolean legalLanding = step.finished() && !missedGate && !round.getCourse().tileAt(next).isHazard();
                    DiscImpactEffects.contact(thrower, previous, step, legalLanding);
                    previous = next;
                    if (step.finished() || missedGate) {
                        finish();
                        round.play().resolve(thrower, step, model.type(), technique, stance);
                    }
                } catch (RuntimeException exception) {
                    finish();
                    plugin.diagnosticReports().noteCourse(round, Phase.FLIGHT_FAILED);
                    plugin.getLogger().log(java.util.logging.Level.SEVERE, "Flight failed in " + round.getId(), exception);
                    NDGManager.getInstance().getRoundHandler().cancelRound(round);
                }
            }

            private void finish() { DiscFlightManager.completeFlight(taskRef[0], plugin, 0); }
        };
        BukkitTask task = flight.runTaskTimer(plugin, 1, 1);
        taskRef[0] = task;
        DiscFlightManager.registerFlight(task, player.getUniqueId(), round, display);
        round.play().spectating().beginFlight(player, display, renderer.frame(), model, night);
    }

    private static int spinDirection(Player player, String technique) {
        return technique.equals("forehand") == (player.getMainHand() == MainHand.RIGHT) ? -1 : 1;
    }

    private static void playArcadeEffect(Player player, Location at, ArcadeDisc disc) {
        World world = at.getWorld();
        switch (disc) {
            case PHANTOM -> {
                world.spawnParticle(Particle.PORTAL, at, 20, .28, .26, .28, .15);
                world.playSound(at, Sound.ENTITY_ENDERMAN_TELEPORT, SoundCategory.PLAYERS, .45f, 1.5f);
                player.sendMessage(ChatColor.LIGHT_PURPLE + "Phantom phased through an obstacle.");
            }
            case ROCKET -> {
                world.spawnParticle(Particle.FLAME, at, 16, .20, .20, .20, .075);
                world.playSound(at, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, SoundCategory.PLAYERS, .6f, 1.2f);
                player.sendMessage(ChatColor.GOLD + "Rocket boosted in flight.");
            }
            case STICKY -> {
                world.spawnParticle(BukkitCompatibility.HAPPY_VILLAGER, at, 12, .20, .10, .20, 0);
                world.playSound(at, Sound.BLOCK_SLIME_BLOCK_HIT, SoundCategory.PLAYERS, .7f, 1.2f);
                player.sendMessage(ChatColor.GREEN + "Sticky stopped on contact.");
            }
        }
    }

}
