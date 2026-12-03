package normalmanv2.normalDiscGolf.impl.course.grid;

import normalmanv2.normalDiscGolf.impl.util.Bounds;
import org.bukkit.configuration.ConfigurationSection;

import java.util.List;
import java.util.Objects;

public record CourseGenerationSettings(CourseTerrain terrain, int elevation, int fairwayWidth,
                                       double obstacleDensity, double hazardDensity, List<HoleArchetype> archetypes,
                                       double distanceScale) {
    public static final double DEFAULT_DISTANCE_SCALE = 1.0;
    public static final double MIN_DISTANCE_SCALE = 0.65;
    public static final double MAX_DISTANCE_SCALE = 1.35;

    public CourseGenerationSettings {
        Objects.requireNonNull(terrain);
        elevation = Bounds.clamp(elevation, 0, 32);
        fairwayWidth = Bounds.clamp(fairwayWidth, 8, 28);
        obstacleDensity = density(obstacleDensity, terrain.obstacles);
        hazardDensity = density(hazardDensity, terrain.hazards);
        archetypes = archetypes.isEmpty() ? List.of(HoleArchetype.values()) : List.copyOf(archetypes);
        distanceScale = Double.isFinite(distanceScale)
                ? Bounds.clamp(distanceScale, MIN_DISTANCE_SCALE, MAX_DISTANCE_SCALE) : DEFAULT_DISTANCE_SCALE;
    }

    public CourseGenerationSettings(CourseTerrain terrain, int elevation, int fairwayWidth,
                                    double obstacleDensity, double hazardDensity, List<HoleArchetype> archetypes) {
        this(terrain, elevation, fairwayWidth, obstacleDensity, hazardDensity, archetypes, DEFAULT_DISTANCE_SCALE);
    }

    private static double density(double value, double fallback) {
        return Double.isFinite(value) ? Bounds.clamp(value, 0, 1) : fallback;
    }

    public static CourseGenerationSettings defaults(CourseTerrain terrain) {
        return new CourseGenerationSettings(terrain, terrain.elevation, terrain.fairwayWidth,
                terrain.obstacles, terrain.hazards, List.of());
    }

    public static long seed(ConfigurationSection config) {
        return CourseGenerationProfile.serverDefault(config).nextSeed();
    }

    public static int holes(ConfigurationSection config) {
        return CourseGenerationProfile.serverDefault(config).holes();
    }

    public static ConfigurationSection activeProfile(ConfigurationSection config) {
        return CourseGenerationProfile.activeSection(config);
    }

    public static CourseGenerationSettings read(ConfigurationSection config, long seed) {
        return CourseGenerationProfile.serverDefault(config).settings(seed);
    }

    public static List<CourseTerrain> availableTerrains(ConfigurationSection config) {
        return CourseGenerationProfile.serverDefault(config).terrains();
    }

    public static CourseGenerationSettings read(ConfigurationSection config, CourseTerrain terrain) {
        return CourseGenerationProfile.serverDefault(config).settings(terrain);
    }
}
