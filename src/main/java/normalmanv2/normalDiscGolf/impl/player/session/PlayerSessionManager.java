package normalmanv2.normalDiscGolf.impl.player.session;

import normalmanv2.normalDiscGolf.api.round.GameRound;
import normalmanv2.normalDiscGolf.api.team.Team;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

public class PlayerSessionManager {

    private final Map<UUID, PlayerRoundSession> roundSessions;
    private final Plugin plugin;
    private final Path directory;
    private final NamespacedKey restoredSession;

    public PlayerSessionManager(Plugin plugin) {
        this.plugin = plugin;
        this.directory = plugin.getDataFolder().toPath().resolve("round-recovery");
        this.restoredSession = new NamespacedKey(plugin, "restored-round-session");
        this.roundSessions = new HashMap<>();
    }

    public void beginRound(GameRound round) {
        for (UUID playerId : this.getRoundPlayers(round)) {
            Player player = Bukkit.getPlayer(playerId);
            if (player == null) {
                continue;
            }

            beginPlayer(round, player);
        }
    }

    public void beginPlayer(GameRound round, Player player) {
        UUID id = player.getUniqueId();
        PlayerRoundSession active = this.roundSessions.get(id);
        if (active != null) {
            if (round.getId().equals(active.getRoundId())) return;
            throw new IllegalStateException("Unresolved round recovery for " + id);
        }
        Path target = recoveryFile(id);
        if (!Files.notExists(target, LinkOption.NOFOLLOW_LINKS))
            throw new IllegalStateException("Unresolved round recovery for " + id);
        // Closing the inventory returns any cursor stack before the snapshot is taken.
        player.closeInventory();
        var session = PlayerRoundSession.capture(player, round.getId());
        try {
            Files.createDirectories(directory);
            Path temp = Files.createTempFile(directory, id.toString(), ".tmp");
            try {
                ByteBuffer bytes = StandardCharsets.UTF_8.encode(session.write().saveToString());
                try (FileChannel channel = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                    while (bytes.hasRemaining()) channel.write(bytes);
                    channel.force(true);
                }
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (IOException failure) {
            throw new IllegalStateException("Could not protect the inventory of " + id, failure);
        }
        this.roundSessions.put(id, session);
    }

    public boolean restorePlayer(Player player) {
        UUID id = player.getUniqueId();
        Path file = recoveryFile(id);
        PlayerRoundSession session = this.roundSessions.get(id);
        try {
            if (session == null) {
                if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return false;
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
                    throw new IOException("Player recovery file must be a regular file");
                var data = new YamlConfiguration();
                try (var reader = Files.newBufferedReader(file)) {
                    data.load(reader);
                }
                session = PlayerRoundSession.read(id, data);
            }
            var persistent = player.getPersistentDataContainer();
            if (!session.recoveryId().equals(persistent.get(restoredSession, PersistentDataType.STRING))) {
                session.restore(player);
                persistent.set(restoredSession, PersistentDataType.STRING, session.recoveryId());
            }
            // Save the restored inventory and receipt together before retiring the journal.
            player.saveData();
            Files.deleteIfExists(file);
            this.roundSessions.remove(id);
            return true;
        } catch (IOException | InvalidConfigurationException | RuntimeException failure) {
            plugin.getLogger().log(Level.SEVERE, "Could not recover round player " + id + ". Recovery data was retained.", failure);
            return false;
        }
    }

    public boolean recoverOnJoin(Player player) {
        UUID id = player.getUniqueId();
        if (!this.roundSessions.containsKey(id) && Files.notExists(recoveryFile(id), LinkOption.NOFOLLOW_LINKS)) return true;
        if (restorePlayer(player)) return true;
        player.kickPlayer("NormalDiscGolf could not restore your inventory. Ask an administrator to check the server log.");
        return false;
    }

    private Path recoveryFile(UUID id) { return directory.resolve(id + ".yml"); }

    public int restoreRoundSessions(GameRound round) {
        int restoredPlayers = 0;
        for (PlayerRoundSession session : new ArrayList<>(this.roundSessions.values())) {
            if (!session.getRoundId().equals(round.getId())) {
                continue;
            }

            Player player = Bukkit.getPlayer(session.getPlayerId());
            if (player == null) {
                continue;
            }

            if (restorePlayer(player)) {
                restoredPlayers++;
            }
        }
        return restoredPlayers;
    }

    public int restoreAllOnlinePlayers() {
        int restoredPlayers = 0;
        for (PlayerRoundSession session : new ArrayList<>(this.roundSessions.values())) {
            Player player = Bukkit.getPlayer(session.getPlayerId());
            if (player == null) {
                continue;
            }

            if (restorePlayer(player)) {
                restoredPlayers++;
            }
        }
        return restoredPlayers;
    }

    public boolean hasActiveSession(UUID playerId) {
        return this.roundSessions.containsKey(playerId);
    }

    public Optional<String> getRoundId(UUID playerId) {
        PlayerRoundSession session = this.roundSessions.get(playerId);
        return session == null ? Optional.empty() : Optional.of(session.getRoundId());
    }

    public void clear() {
        this.roundSessions.clear();
    }

    private Set<UUID> getRoundPlayers(GameRound round) {
        Set<UUID> playerIds = new HashSet<>();
        for (Team team : round.getTeams()) {
            playerIds.addAll(team.getTeamMembers());
        }
        return playerIds;
    }
}
