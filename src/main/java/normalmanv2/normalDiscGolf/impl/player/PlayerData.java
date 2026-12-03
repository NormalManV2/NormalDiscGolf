package normalmanv2.normalDiscGolf.impl.player;

import normalmanv2.normalDiscGolf.impl.player.score.PDGARating;
import normalmanv2.normalDiscGolf.impl.player.score.RoundSummary;
import normalmanv2.normalDiscGolf.impl.player.clubhouse.ClubhouseProgress;
import normalmanv2.normalDiscGolf.impl.skill.Skill;

import java.util.Set;

public class PlayerData {

    private final PlayerSkills skills;
    private final PDGARating rating;
    private DiscBag discBag = new DiscBag();
    private DecalLocker decalLocker = new DecalLocker();
    private Set<String> unavailableDiscIds = Set.of();
    private ClubhouseProgress clubhouse = new ClubhouseProgress();
    private boolean puttingLessonDismissed;
    private Integer puttingLadderBest;
    private Integer rangeTargetBest;
    private RoundSummary latestRoundSummary;
    private Set<String> competitionRewards = Set.of();
    private boolean dirty = true;

    public PlayerData() {
        this.skills = new PlayerSkills(1, 5);
        this.rating = new PDGARating();
    }

    public PlayerSkills getSkills() {
        return this.skills;
    }

    public PDGARating getRating() {
        return this.rating;
    }

    public DiscBag getDiscBag() { return discBag; }
    public void setDiscBag(DiscBag discBag) { this.discBag = discBag; dirty = true; }
    public DecalLocker getDecalLocker() { return decalLocker; }
    public void setDecalLocker(DecalLocker decalLocker) { this.decalLocker = decalLocker; dirty = true; }
    public Set<String> getUnavailableDiscIds() { return unavailableDiscIds; }
    public void setUnavailableDiscIds(Set<String> ids) { unavailableDiscIds = Set.copyOf(ids); dirty = true; }
    public ClubhouseProgress getClubhouse() { return clubhouse; }
    public void setClubhouse(ClubhouseProgress clubhouse) { this.clubhouse = clubhouse; dirty = true; }
    public boolean isPuttingLessonDismissed() { return puttingLessonDismissed; }
    public void setPuttingLessonDismissed(boolean dismissed) { puttingLessonDismissed = dismissed; dirty = true; }
    public Integer getPuttingLadderBest() { return puttingLadderBest; }
    public void setPuttingLadderBest(Integer baskets) { puttingLadderBest = baskets; dirty = true; }
    public Integer getRangeTargetBest() { return rangeTargetBest; }
    public void setRangeTargetBest(Integer points) { rangeTargetBest = points; dirty = true; }

    public RoundSummary getLatestRoundSummary() { return latestRoundSummary; }
    public void setLatestRoundSummary(RoundSummary summary) { this.latestRoundSummary = summary; }
    public Set<String> getCompetitionRewards() { return competitionRewards; }
    public void setCompetitionRewards(Set<String> receipts) { competitionRewards = Set.copyOf(receipts); dirty = true; }

    public boolean isDirty() {
        return dirty || rating.isDirty() || skills.asMap().values().stream().anyMatch(Skill::isDirty);
    }

    public void markSaved() {
        dirty = false;
        rating.markSaved();
        skills.asMap().values().forEach(Skill::markSaved);
    }
}
