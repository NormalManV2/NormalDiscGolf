package normalmanv2.normalDiscGolf.impl.round;

import normalmanv2.normalDiscGolf.common.round.DefaultRoundSettings;
import normalmanv2.normalDiscGolf.impl.course.library.FeaturedChallenge;

public final class FeaturedChallengeRound extends CompetitionRound {
    private final FeaturedChallenge.Definition definition;

    public FeaturedChallengeRound(FeaturedChallenge.Definition definition, String id, DefaultRoundSettings settings) {
        super(definition.course().instantiate(settings.division(), id), id, settings);
        this.definition = definition;
    }

    public FeaturedChallenge.Definition definition() { return definition; }
    @Override public boolean wind() { return false; }
    @Override public int strokeLimit() { return 12; }
}
