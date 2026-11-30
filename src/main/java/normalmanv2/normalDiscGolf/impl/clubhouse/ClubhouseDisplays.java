package normalmanv2.normalDiscGolf.impl.clubhouse;

import normalmanv2.normalDiscGolf.impl.util.BukkitCompatibility;
import org.bukkit.ChatColor;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.TextDisplay;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Pack-independent station displays. The site's saved coordinates are their source of truth. */
final class ClubhouseDisplays {
    enum Station { SHOP, DAILY, PRACTICE, LIBRARY, QUEUE }

    record Style(Material trim, ChatColor heading) {
        static final Style GOLD = new Style(Material.YELLOW_TERRACOTTA, ChatColor.GOLD);
        static final Style AQUA = new Style(Material.CYAN_CONCRETE, ChatColor.AQUA);
        static final Style GREEN = new Style(Material.GREEN_TERRACOTTA, ChatColor.GREEN);
    }

    record Panel(Location base, float width, float height, float titleScale, float bodyScale, Style style,
                 String title, String body, Station station, PracticeTee tee) {}

    private record ChunkPosition(int x, int z) {
        static ChunkPosition at(Location base) { return new ChunkPosition(base.getBlockX() >> 4, base.getBlockZ() >> 4); }
    }

    private record Rendered(List<Entity> entities, TextDisplay body, Interaction target) {}

    private final World world;
    private final Map<ChunkPosition, List<Panel>> panelsByChunk = new HashMap<>();
    private final Map<Panel, Rendered> rendered = new HashMap<>();
    private final Map<UUID, Panel> targets = new HashMap<>();
    private TextDisplay dailyBody;

    ClubhouseDisplays(World world) { this.world = world; }

    void add(Panel panel) {
        panelsByChunk.computeIfAbsent(ChunkPosition.at(panel.base()), ignored -> new ArrayList<>()).add(panel);
    }

    void showLoaded() {
        for (var chunk : panelsByChunk.keySet()) show(chunk.x(), chunk.z());
    }

    boolean hasPanels(int x, int z) { return panelsByChunk.containsKey(new ChunkPosition(x, z)); }

    boolean show(int x, int z) {
        var panels = panelsByChunk.get(new ChunkPosition(x, z));
        if (panels == null || !world.isChunkLoaded(x, z)) return false;
        for (var panel : panels) rendered.computeIfAbsent(panel, this::spawn);
        return true;
    }

    void unload(int x, int z) {
        for (var panel : panelsByChunk.getOrDefault(new ChunkPosition(x, z), List.of())) remove(panel);
    }

    void clear() {
        for (var panel : List.copyOf(rendered.keySet())) remove(panel);
    }

    Panel target(Entity entity) { return targets.get(entity.getUniqueId()); }

    boolean hasDailyBoard() { return dailyBody != null && dailyBody.isValid(); }

    void dailyScores(String text) {
        if (hasDailyBoard() && !text.equals(dailyBody.getText())) dailyBody.setText(text);
    }

    private void remove(Panel panel) {
        var old = rendered.remove(panel);
        if (old == null) return;
        if (old.target() != null) targets.remove(old.target().getUniqueId());
        if (dailyBody == old.body()) dailyBody = null;
        old.entities().forEach(Entity::remove);
    }

    private Rendered spawn(Panel panel) {
        Location base = panel.base();
        float width = panel.width();
        float height = panel.height();
        var entities = new ArrayList<Entity>();
        entities.add(block(base, Material.DEEPSLATE_TILES, -width / 2, 0, width, height, .09f));
        entities.add(block(base, panel.style().trim(), -width / 2, height - .07f, width, .07f, .10f));
        float titleY = panel.body().isEmpty() ? .11f : height - .10f - .25f * panel.titleScale();
        entities.add(text(base.clone().add(0, titleY, -.025), panel.titleScale(),
                panel.style().heading().toString() + ChatColor.BOLD + panel.title()));

        TextDisplay body = null;
        if (!panel.body().isEmpty()) {
            body = text(base.clone().add(0, .095, -.025), panel.bodyScale(), panel.body());
            entities.add(body);
            if (panel.station() == Station.DAILY) dailyBody = body;
        }

        Interaction target = null;
        if (panel.station() != null) {
            // Interaction dimensions are square in X/Z. Put the hitbox behind the front face
            // so it does not intercept clicks in the walkway in front of the panel.
            double chunkEnd = (ChunkPosition.at(base).z() + 1) * 16.0;
            double depth = Math.min(width / 2 - .08, chunkEnd - .05 - base.getZ());
            target = BukkitCompatibility.spawn(base.clone().add(0, 0, depth), Interaction.class, hitbox -> {
                hitbox.setInteractionWidth(width);
                hitbox.setInteractionHeight(height);
                hitbox.setResponsive(true);
                hitbox.setPersistent(false);
            });
            targets.put(target.getUniqueId(), panel);
            entities.add(target);
        }
        return new Rendered(entities, body, target);
    }

    private static BlockDisplay block(Location base, Material material, float x, float y,
                                      float width, float height, float depth) {
        return BukkitCompatibility.spawn(base, BlockDisplay.class, display -> {
            display.setBlock(material.createBlockData());
            display.setTransformation(transform(new Vector3f(x, y, 0), new Vector3f(width, height, depth)));
            configure(display);
        });
    }

    private static TextDisplay text(Location base, float scale, String text) {
        // The entrance is on the north side, which is the front of each panel.
        base.setYaw(180);
        return BukkitCompatibility.spawn(base, TextDisplay.class, display -> {
            display.setText(text);
            display.setLineWidth(200);
            display.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            display.setDefaultBackground(false);
            display.setShadowed(true);
            display.setBrightness(new Display.Brightness(15, 15));
            display.setTransformation(transform(new Vector3f(), new Vector3f(scale)));
            configure(display);
        });
    }

    private static void configure(Display display) {
        display.setBillboard(Display.Billboard.FIXED);
        display.setDisplayWidth(6);
        display.setDisplayHeight(2);
        display.setPersistent(false);
    }

    private static Transformation transform(Vector3f offset, Vector3f scale) {
        return new Transformation(offset, new Quaternionf(), scale, new Quaternionf());
    }

    static void removeLegacySign(Block block, String title) {
        if (block.getType() == Material.SPRUCE_SIGN && block.getState() instanceof Sign sign
                && title.equals(ChatColor.stripColor(sign.getLine(0)))) block.setType(Material.AIR, false);
    }
}
