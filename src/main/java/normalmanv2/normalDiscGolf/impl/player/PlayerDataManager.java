package normalmanv2.normalDiscGolf.impl.player;

import normalmanv2.normalDiscGolf.impl.player.profile.PlayerProfileStore;
import normalmanv2.normalDiscGolf.impl.player.score.RoundSummary;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.InvalidConfigurationException;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class PlayerDataManager {
    public enum PrizeResult { PAID, ALREADY_PAID, SAVE_FAILED }

    private static final int RECENT_SUMMARIES = 32;
    private final Map<UUID, PlayerData> playerData;
    private final PlayerProfileStore profileStore;
    private final Map<UUID, RoundSummary> recentOfflineSummaries = new LinkedHashMap<>();

    public PlayerDataManager(PlayerProfileStore profileStore) {
        this.playerData = new HashMap<>();
        this.profileStore = profileStore;
    }

    public void registerPlayerData(UUID uuid, PlayerData playerData) {
        this.playerData.put(uuid, playerData);
    }

    public void unregisterPlayerData(UUID uuid) {
        this.playerData.remove(uuid);
    }

    public PlayerData getOrCreatePlayerData(UUID uuid) {
        return this.getOrLoadPlayerData(uuid);
    }

    public PlayerData getOrLoadPlayerData(UUID uuid) {
        return this.playerData.computeIfAbsent(uuid, id -> {
            PlayerData data = this.profileStore.load(id);
            data.setLatestRoundSummary(recentOfflineSummaries.remove(id));
            return data;
        });
    }

    public boolean hasPlayerData(UUID uuid) {
        return this.playerData.containsKey(uuid);
    }

    public boolean isProfileReadOnly(UUID playerId) { return profileStore.isReadOnly(playerId); }

    public PlayerData getDataByPlayer(UUID playerId) {
        return this.playerData.get(playerId);
    }

    public boolean savePlayerData(UUID playerId) {
        PlayerData data = this.playerData.get(playerId);
        if (data == null) {
            return false;
        }

        boolean saved = this.profileStore.save(playerId, this.getPlayerName(playerId), data);
        if (saved && Bukkit.getPlayer(playerId) == null) evict(playerId);
        return saved;
    }

    public void releasePlayerData(UUID playerId) {
        if (flushPlayerData(playerId)) evict(playerId);
    }

    private boolean flushPlayerData(UUID playerId) {
        PlayerData data = this.playerData.get(playerId);
        // A corrupt profile is protected on disk. Do not replace it with temporary defaults.
        return data == null || isProfileReadOnly(playerId) || !data.isDirty() || savePlayerData(playerId);
    }

    private void evict(UUID playerId) {
        PlayerData data = this.playerData.remove(playerId);
        if (data == null || data.getLatestRoundSummary() == null) return;
        recentOfflineSummaries.put(playerId, data.getLatestRoundSummary());
        if (recentOfflineSummaries.size() > RECENT_SUMMARIES)
            recentOfflineSummaries.remove(recentOfflineSummaries.keySet().iterator().next());
    }

    public PrizeResult creditCompetitionPrize(UUID id, String competitionId, int credits) {
        if (isProfileReadOnly(id)) return PrizeResult.SAVE_FAILED;
        PlayerData data = getDataByPlayer(id);
        if (data == null) {
            try {
                data = profileStore.loadOrNew(id);
            } catch (IOException | InvalidConfigurationException failure) {
                return PrizeResult.SAVE_FAILED;
            }
        }
        var receipts = data.getCompetitionRewards();
        if (receipts.contains(competitionId)) return PrizeResult.ALREADY_PAID;
        var bag = data.getDiscBag();
        var updated = new HashSet<>(receipts);
        updated.add(competitionId);
        data.setDiscBag(bag.earn(credits));
        data.setCompetitionRewards(updated);
        boolean saved = false;
        try {
            saved = profileStore.save(id, this.getPlayerName(id), data);
            return saved ? PrizeResult.PAID : PrizeResult.SAVE_FAILED;
        } finally {
            if (!saved) {
                data.setDiscBag(bag);
                data.setCompetitionRewards(receipts);
            }
        }
    }

    public void reloadPlayerData(UUID playerId) throws java.io.IOException, org.bukkit.configuration.InvalidConfigurationException {
        PlayerData loaded = this.profileStore.reload(playerId);
        PlayerData current = this.playerData.get(playerId);
        if (current == null) {
            this.playerData.put(playerId, loaded);
            return;
        }
        var rating = loaded.getRating();
        current.getRating().restore(rating.getTotalRounds(), rating.getTotalScore(),
                rating.getAverageScore(), rating.getRating(), rating.getDivision(), rating.getPeakRating(), rating.getLastRoundRating());
        loaded.getSkills().asMap().forEach((name, skill) ->
                current.getSkills().asMap().get(name).restoreProgress(skill.getLevel(), skill.getXp()));
        current.setDiscBag(loaded.getDiscBag());
        current.setUnavailableDiscIds(loaded.getUnavailableDiscIds());
        current.setClubhouse(loaded.getClubhouse());
        current.setPuttingLessonDismissed(loaded.isPuttingLessonDismissed());
        current.setPuttingLadderBest(loaded.getPuttingLadderBest());
        current.setRangeTargetBest(loaded.getRangeTargetBest());
        current.setDecalLocker(loaded.getDecalLocker());
        current.setCompetitionRewards(loaded.getCompetitionRewards());
        if (!loaded.isDirty()) current.markSaved();
    }

    public boolean saveAll() {
        boolean saved = true;
        for (UUID playerId : List.copyOf(this.playerData.keySet())) {
            boolean flushed = flushPlayerData(playerId);
            if (flushed && Bukkit.getPlayer(playerId) == null) evict(playerId);
            saved &= flushed;
        }
        return saved;
    }

    public void clear() {
        this.playerData.clear();
        this.recentOfflineSummaries.clear();
    }

    private String getPlayerName(UUID playerId) {
        OfflinePlayer player = Bukkit.getOfflinePlayer(playerId);
        String playerName = player.getName();
        return playerName != null ? playerName : playerId.toString();
    }
}
