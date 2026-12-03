package normalmanv2.normalDiscGolf.impl.round;

import normalmanv2.normalDiscGolf.common.round.DefaultRoundSettings;
import normalmanv2.normalDiscGolf.impl.course.library.ClubhouseTours;
import normalmanv2.normalDiscGolf.impl.course.library.CourseLibraryEntry;
import normalmanv2.normalDiscGolf.impl.course.library.FriendChallenges;

public final class ClubhouseRound extends CompetitionRound {
    public sealed interface Event permits Friend, Signature, TourLeg {
        CourseLibraryEntry entry();
        String title();
    }

    public record Friend(CourseLibraryEntry entry, FriendChallenges.Card target) implements Event {
        @Override public String title() { return target == null ? "Record Friend Challenge" : "Friend Challenge vs " + target.author(); }
    }

    public record Signature(CourseLibraryEntry entry, int hole) implements Event {
        public Signature {
            if (hole < 0 || hole >= entry.course().holes()) throw new IllegalArgumentException("Hole is outside the course.");
        }
        @Override public String title() { return "Signature Hole " + (hole + 1); }
    }

    public record TourLeg(ClubhouseTours.Tour tour, int leg) implements Event {
        @Override public CourseLibraryEntry entry() { return tour.courses().get(leg); }
        @Override public String title() { return "Clubhouse Tour • Leg " + (leg + 1); }
    }

    private final Event event;

    public ClubhouseRound(Event event, String id, DefaultRoundSettings settings) {
        super(event.entry().course().instantiate(settings.division(), id), id, settings);
        this.event = event;
    }

    public Event event() { return event; }
    @Override public boolean wind() { return false; }
    @Override public int strokeLimit() { return FriendChallenges.STROKE_LIMIT; }
}
