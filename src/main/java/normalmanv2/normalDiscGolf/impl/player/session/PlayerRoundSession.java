package normalmanv2.normalDiscGolf.impl.player.session;

import org.bukkit.entity.Player;
import org.bukkit.configuration.file.YamlConfiguration;

import java.util.UUID;

public final class PlayerRoundSession {

    private final UUID playerId;
    private final String roundId;
    private final PlayerStateSnapshot stateSnapshot;
    private final String recoveryId;

    private PlayerRoundSession(UUID playerId, String roundId, PlayerStateSnapshot stateSnapshot, String recoveryId) {
        this.playerId = playerId;
        this.roundId = roundId;
        this.stateSnapshot = stateSnapshot;
        this.recoveryId = recoveryId;
    }

    public static PlayerRoundSession capture(Player player, String roundId) {
        return new PlayerRoundSession(
                player.getUniqueId(),
                roundId,
                PlayerStateSnapshot.capture(player), UUID.randomUUID().toString());
    }

    static PlayerRoundSession read(UUID playerId, YamlConfiguration data) {
        if (data.getInt("version") != 1 || !playerId.toString().equals(data.getString("player"))
                || data.getString("round") == null || data.getConfigurationSection("state") == null) {
            throw new IllegalArgumentException("Invalid player recovery file");
        }
        String recoveryId = UUID.fromString(data.getString("recovery")).toString();
        return new PlayerRoundSession(playerId, data.getString("round"),
                new PlayerStateSnapshot(data.getConfigurationSection("state")), recoveryId);
    }

    YamlConfiguration write() {
        var data = new YamlConfiguration();
        data.set("version", 1);
        data.set("player", playerId.toString());
        data.set("round", roundId);
        data.set("recovery", recoveryId);
        stateSnapshot.write(data.createSection("state"));
        return data;
    }

    public UUID getPlayerId() {
        return this.playerId;
    }

    public String getRoundId() {
        return this.roundId;
    }

    String recoveryId() { return recoveryId; }

    void restore(Player player) { stateSnapshot.restore(player); }
}
