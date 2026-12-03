package normalmanv2.normalDiscGolf.impl.course.grid;

import normalmanv2.normalDiscGolf.impl.util.Bounds;
import normalmanv2.normalDiscGolf.common.division.Division;
import normalmanv2.normalDiscGolf.impl.course.obstacle.generator.ObstacleGenerator;
import normalmanv2.normalDiscGolf.impl.course.tile.Tile;
import normalmanv2.normalDiscGolf.impl.course.tile.TileTypes;
import normalmanv2.normalDiscGolf.impl.util.Constants;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;

import java.util.*;

public class CourseGrid {
    // Bump when the same recipe would produce different playable geometry.
    public static final int GENERATOR_VERSION = 1;

    private final Tile[][] grid;
    private final int width, depth;
    private final List<TileTypes> tileTypes;
    private final Random random;
    private final long seed;
    private final int numHoles;
    private final Layout courseLayout;
    private final CourseGenerationSettings terrainSettings;
    private final boolean generateMandatoryRoutes;
    private final Map<Integer, MandatoryGate> mandatoryGates = new HashMap<>();
    private ThemedCourse themed;
    private final Map<Integer, GridPoint> teeLocations;
    private final Map<Integer, GridPoint> holeLocations;
    private final Map<Integer, Integer> holePars;
    private final Map<Integer, List<GridPoint>> holeRoutePoints;
    private final List<ParklandHole> layouts = new ArrayList<>();
    private final Map<Integer, List<Tile>> plannedRoutes = new HashMap<>();
    private final Map<Tile, TileTypes> plannedHazards = new HashMap<>();
    private ObstacleGenerator obstacleGenerator;

    private boolean generated;

    public record GridPoint(int x, int y, int z) {}
    public record TerrainColumn(int height, TileTypes type, Material surface, int depth, int liquidDepth) {}
    public enum Layout {
        PARKLAND, SHORT, DAILY;

        boolean shortHoles() { return this != PARKLAND; }

        int par(int standardPar) {
            return switch (this) {
                case PARKLAND -> standardPar;
                case SHORT -> 1;
                case DAILY -> 3;
            };
        }
    }
    public static final int SKY_RECOVERY_HEIGHT = 90;

    private static final int TILE_SIZE = Constants.DEFAULT_TILE_SIZE;

    public CourseGrid(int width, int depth, List<TileTypes> tileTypes, int numHoles) {
        this(width, depth, tileTypes, numHoles, new Random().nextLong());
    }

    public CourseGrid(int width, int depth, List<TileTypes> tileTypes, int numHoles, long seed) {
        this(width, depth, tileTypes, numHoles, seed, Layout.PARKLAND);
    }

    public CourseGrid(int width, int depth, List<TileTypes> tileTypes, int numHoles, long seed, Layout layout) {
        this(width, depth, tileTypes, numHoles, seed, layout, CourseGenerationSettings.defaults(CourseTerrain.PARKLAND));
    }

    public CourseGrid(int width, int depth, List<TileTypes> tileTypes, int numHoles, long seed,
                      Layout layout, CourseGenerationSettings terrainSettings) {
        this(width, depth, tileTypes, numHoles, seed, layout, terrainSettings, false);
    }

    public CourseGrid(int width, int depth, List<TileTypes> tileTypes, int numHoles, long seed,
                      Layout layout, CourseGenerationSettings terrainSettings, boolean mandatoryRoutes) {
        if (width <= 0) throw new IllegalArgumentException("Course grid width must be greater than zero");
        if (depth <= 0) throw new IllegalArgumentException("Course grid depth must be greater than zero");
        if (numHoles <= 0) throw new IllegalArgumentException("Course hole count must be greater than zero");
        if (tileTypes == null || tileTypes.isEmpty()) throw new IllegalArgumentException("Tile types must not be empty");

        this.width = width;
        this.depth = depth;
        this.tileTypes = List.copyOf(tileTypes);
        this.grid = new Tile[width][depth];
        this.random = new Random(seed);
        this.seed = seed;
        this.numHoles = numHoles;
        this.courseLayout = Objects.requireNonNull(layout);
        this.terrainSettings = Objects.requireNonNull(terrainSettings);
        this.generateMandatoryRoutes = mandatoryRoutes;
        this.teeLocations = new HashMap<>();
        this.holeLocations = new HashMap<>();
        this.holePars = new HashMap<>();
        this.holeRoutePoints = new HashMap<>();
    }

    public Location toLocation(World world, GridPoint point) {
        return new Location(world, point.x, point.y, point.z);
    }

    private void initializeSuperposition() {
        int y = 64;
        for (int x = 0; x < width; x++) {
            for (int z = 0; z < depth; z++) {
                GridPoint tileLocation = new GridPoint(x * TILE_SIZE, y, z * TILE_SIZE);
                grid[x][z] = new Tile(tileTypes, tileLocation);
            }
        }
    }

    public void generate(Division division) {
        if (this.generated) return;

        initializeSuperposition();
        if (terrain() != CourseTerrain.PARKLAND) {
            generateThemed();
            this.generated = true;
            return;
        }

        placeTeesAndPins();

        for (int holeId = 0; holeId < numHoles; holeId++) {
            GridPoint teeLoc = teeLocations.get(holeId);
            GridPoint pinLoc = holeLocations.get(holeId);
            Tile teeTile = tileAtPoint(teeLoc);
            Tile pinTile = tileAtPoint(pinLoc);
            List<Tile> path = plannedRoutes.get(holeId);
            if (path == null) path = route(teeTile, pinTile);
            if (path == null || path.isEmpty()) {
                path = straightLine(teeTile, pinTile);
            }

            storeRoute(holeId, path);
            carveCorridor(path);
            if (layouts.isEmpty()) assignPar(holeId, path);
        }

        reinforceFairwayRoutes();
        plannedHazards.forEach(Tile::collapseTo);
        plannedRoutes.clear();
        plannedHazards.clear();
        finalizeUnresolvedTiles();

        this.generated = true;
        // Obstacle generation is initialized lazily, keeping layout generation deterministic and testable.
    }

    public void generateObstacles(World world) {
        if (!this.generated) throw new IllegalStateException("Call generate() first");
        if (this.obstacleGenerator == null) this.obstacleGenerator = new ObstacleGenerator(this, Division.JUNIOR);
        this.obstacleGenerator.generateObstacles(world);
    }

    private void generateThemed() {
        if (width < 23 || depth < ((numHoles + 2) / 3) * 7 + 2)
            throw new IllegalStateException("Grid is too small for themed courses");
        themed = new ThemedCourse(terrainSettings, seed, numHoles, courseLayout);
        for (int i = 0; i < numHoles; i++) {
            var hole = themed.hole(i);
            if (generateMandatoryRoutes) {
                var gate = themed.mandatoryGate(i);
                if (gate != null) mandatoryGates.put(i, gate);
            }
            var tee = new GridPoint(hole.tee().x(), hole.teeY() + 1, hole.tee().z());
            var basket = new GridPoint(hole.basket().x(), hole.basketY() + 1, hole.basket().z());
            teeLocations.put(i, tee);
            holeLocations.put(i, basket);
            holeRoutePoints.put(i, hole.route());
            holePars.put(i, courseLayout.par(hole.par()));
        }
        for (int tx = 0; tx < width; tx++) for (int tz = 0; tz < depth; tz++)
            grid[tx][tz].collapseTo(surfaceType(tx * TILE_SIZE + 8, tz * TILE_SIZE + 8));
        teeLocations.values().forEach(tee -> tileAtPoint(tee).collapseTo(TileTypes.TEE));
        holeLocations.values().forEach(pin -> tileAtPoint(pin).collapseTo(TileTypes.PIN));
    }

    private void placeTeesAndPins() {
        if (width >= 23 && depth >= ((numHoles + 2) / 3) * 7 + 2) {
            boolean shortLayout = courseLayout.shortHoles();
            List<ParklandHole> rotation = new ArrayList<>(shortLayout ? ParklandHole.SHORT_ROTATION : List.of(ParklandHole.values()));
            if (shortLayout) Collections.shuffle(rotation, random);
            else {
                // Every three-hole row contains a short, a medium and a longer look.
                Collections.shuffle(rotation.subList(0, 3), random);
                Collections.shuffle(rotation.subList(3, 6), random);
            }
            for (int i = 0; i < numHoles; i++) {
                int cellX = 1 + (i % 3) * 7, cellZ = 1 + (i / 3) * 7;
                ParklandHole layout = rotation.get(i % rotation.size());
                layouts.add(layout);
                int orientation = random.nextInt(8);
                List<Tile> path = new ArrayList<>();
                int[] last = null;
                int[][] positions = layout.positions(shortLayout, terrainSettings.distanceScale());
                for (int waypointIndex = 0; waypointIndex < positions.length - 1; waypointIndex++) {
                    int[] waypoint = positions[waypointIndex];
                    int[] next = ParklandHole.transform(waypoint[0], waypoint[1], orientation);
                    if (last != null) {
                        int steps = Math.max(Math.abs(next[0] - last[0]), Math.abs(next[1] - last[1]));
                        for (int step = 0; step < steps; step++) {
                            double progress = step / (double) steps;
                            int x = (int) Math.round(lerp(last[0], next[0], progress));
                            int z = (int) Math.round(lerp(last[1], next[1], progress));
                            path.add(grid[cellX + x][cellZ + z]);
                        }
                    }
                    last = next;
                }
                path.add(grid[cellX + last[0]][cellZ + last[1]]);
                plannedRoutes.put(i, path);
                Tile first = path.get(0), end = path.get(path.size() - 1);
                GridPoint tee = centerPoint(first.getGridPoint().x / TILE_SIZE, first.getGridPoint().z / TILE_SIZE);
                GridPoint pin = centerPoint(end.getGridPoint().x / TILE_SIZE, end.getGridPoint().z / TILE_SIZE);
                teeLocations.put(i, tee); holeLocations.put(i, pin);
                tileAtPoint(tee).collapseTo(TileTypes.TEE); tileAtPoint(pin).collapseTo(TileTypes.PIN);
                holePars.put(i, courseLayout.par(layout.par));
                int[] hazardPosition = positions[positions.length - 1];
                int[] hazard = ParklandHole.transform(hazardPosition[0], hazardPosition[1], orientation);
                Tile hazardTile = grid[cellX + hazard[0]][cellZ + hazard[1]];
                if (!path.contains(hazardTile)) plannedHazards.put(hazardTile, layout.hazard);
            }
            return;
        }
        if (courseLayout.shortHoles()) throw new IllegalStateException("Grid is too small for the short layouts");
        int availablePlacementTiles = countPlacementTiles();
        if (numHoles * 2 > availablePlacementTiles) {
            throw new IllegalStateException("Grid is too small for " + numHoles + " unique tee/pin pairs");
        }

        Set<Long> reservedTiles = new HashSet<>();
        int minDistance = Math.max(6, Math.min(width, depth) / 4);
        int maxDistance = Math.max(minDistance + 8, (int) Math.round(Math.hypot(width, depth) * 0.65));
        minDistance = (int)Math.round(minDistance * terrainSettings.distanceScale());
        maxDistance = (int)Math.round(maxDistance * terrainSettings.distanceScale());

        for (int holeId = 0; holeId < numHoles; holeId++) {
            int[] tee = findTeeTile(holeId, reservedTiles);
            if (tee == null) {
                throw new IllegalStateException("Could not place tee for hole " + (holeId + 1));
            }
            reservedTiles.add(tileKey(tee[0], tee[1]));

            int[] pin = findPinForTee(tee, reservedTiles, minDistance, maxDistance);
            if (pin == null) {
                throw new IllegalStateException("Could not place pin for hole " + (holeId + 1));
            }
            reservedTiles.add(tileKey(pin[0], pin[1]));

            GridPoint teeLoc = centerPoint(tee[0], tee[1]);
            GridPoint pinLoc = centerPoint(pin[0], pin[1]);

            this.teeLocations.put(holeId, teeLoc);
            this.holeLocations.put(holeId, pinLoc);

            tileAtPoint(teeLoc).collapseTo(TileTypes.TEE);
            tileAtPoint(pinLoc).collapseTo(TileTypes.PIN);
        }
    }

    private int[] findTeeTile(int holeId, Set<Long> reservedTiles) {
        List<int[]> candidates = collectOpenPlacementTiles(reservedTiles);
        if (candidates.isEmpty()) return null;

        double lane = (holeId + 0.5) / numHoles;
        double targetZ = (depth - 1) * lane;
        double targetX = holeId % 2 == 0 ? (width - 1) * 0.18 : (width - 1) * 0.82;

        int[] best = null;
        double bestScore = Double.MAX_VALUE;
        for (int[] candidate : candidates) {
            double score = distance(candidate[0], candidate[1], targetX, targetZ);
            score += edgePenalty(candidate[0], candidate[1]) * 0.35;
            score += random.nextDouble() * 0.5;

            if (score < bestScore) {
                bestScore = score;
                best = candidate;
            }
        }

        return best;
    }

    private int[] findPinForTee(int[] tee, Set<Long> reservedTiles, int minDistance, int maxDistance) {
        List<int[]> candidates = collectOpenPlacementTiles(reservedTiles);
        if (candidates.isEmpty()) return null;

        boolean teeOnLeft = tee[0] < width / 2.0;
        double targetX = teeOnLeft ? (width - 1) * 0.82 : (width - 1) * 0.18;
        double targetZ = (depth - 1) - tee[1];
        double idealDistance = (minDistance + maxDistance) / 2.0;

        int[] best = null;
        double bestScore = Double.MAX_VALUE;
        for (int[] candidate : candidates) {
            double holeDistance = distance(tee[0], tee[1], candidate[0], candidate[1]);
            double distancePenalty;
            if (holeDistance < minDistance) {
                distancePenalty = Math.pow(minDistance - holeDistance, 2) * 4.0;
            } else if (holeDistance > maxDistance) {
                distancePenalty = Math.pow(holeDistance - maxDistance, 2) * 2.0;
            } else {
                distancePenalty = Math.abs(holeDistance - idealDistance) * 0.18;
            }

            double sideScore = distance(candidate[0], candidate[1], targetX, targetZ) * 0.45;
            double diagonalBonus = Math.min(Math.abs(candidate[0] - tee[0]), Math.abs(candidate[1] - tee[1])) * 0.2;
            double score = distancePenalty + sideScore + edgePenalty(candidate[0], candidate[1]) * 0.2 - diagonalBonus;
            score += random.nextDouble() * 0.75;

            if (score < bestScore) {
                bestScore = score;
                best = candidate;
            }
        }

        return best;
    }

    private List<int[]> collectOpenPlacementTiles(Set<Long> reservedTiles) {
        List<int[]> candidates = new ArrayList<>();
        for (int x = placementMinX(); x <= placementMaxX(); x++) {
            for (int z = placementMinZ(); z <= placementMaxZ(); z++) {
                if (!reservedTiles.contains(tileKey(x, z))) {
                    candidates.add(new int[]{x, z});
                }
            }
        }
        return candidates;
    }

    private int countPlacementTiles() {
        int count = 0;
        for (int x = placementMinX(); x <= placementMaxX(); x++) {
            for (int z = placementMinZ(); z <= placementMaxZ(); z++) {
                count++;
            }
        }
        return count;
    }

    private int placementMinX() {
        return width > 2 ? 1 : 0;
    }

    private int placementMaxX() {
        return width > 2 ? width - 2 : width - 1;
    }

    private int placementMinZ() {
        return depth > 2 ? 1 : 0;
    }

    private int placementMaxZ() {
        return depth > 2 ? depth - 2 : depth - 1;
    }

    private GridPoint centerPoint(int tileX, int tileZ) {
        return new GridPoint(tileX * TILE_SIZE + TILE_SIZE / 2, 64, tileZ * TILE_SIZE + TILE_SIZE / 2);
    }

    private long tileKey(int x, int z) {
        return (((long) x) << 32) ^ (z & 0xffffffffL);
    }

    private double edgePenalty(int x, int z) {
        int nearestEdge = Math.min(Math.min(x, width - 1 - x), Math.min(z, depth - 1 - z));
        return Math.max(0, 3 - nearestEdge);
    }

    private double distance(double ax, double az, double bx, double bz) {
        return Math.hypot(ax - bx, az - bz);
    }

    /* ------------------------
       Routing (A* with turn cost)
       ------------------------ */

    private static final int[][] DIRS = {{1, 0}, {0, 1}, {-1, 0}, {0, -1}};

    private List<Tile> route(Tile start, Tile goal) {
        int sx = (start.getGridPoint().x / TILE_SIZE);
        int sz = (start.getGridPoint().z / TILE_SIZE);
        int gx = (goal.getGridPoint().x / TILE_SIZE);
        int gz = (goal.getGridPoint().z / TILE_SIZE);

        record Node(int x, int z, int dir, double g, double f, Node parent) {
        }

        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(node -> node.f));
        boolean[][][] closed = new boolean[width][depth][4];

        for (int d = 0; d < 4; d++) {
            double h = Math.abs(sx - gx) + Math.abs(sz - gz);
            open.add(new Node(sx, sz, d, 0, h, null));
        }

        while (!open.isEmpty()) {
            Node cur = open.poll();
            if (closed[cur.x][cur.z][cur.dir]) continue;
            closed[cur.x][cur.z][cur.dir] = true;

            if (cur.x == gx && cur.z == gz) {
                List<Tile> path = new ArrayList<>();
                Node node = cur;
                while (node != null) {
                    path.add(grid[node.x][node.z]);
                    node = node.parent;
                }

                Collections.reverse(path);
                return path;
            }

            for (int nd = 0; nd < 4; nd++) {
                int nx = cur.x + DIRS[nd][0];
                int nz = cur.z + DIRS[nd][1];
                if (!isInBounds(nx, nz)) continue;

                double turnCost = (nd == cur.dir) ? 0.0 : 0.8;
                double hazardCost = tileHazardCost(nx, nz);
                double g = cur.g + 1.0 + turnCost + hazardCost;
                double h = Math.abs(nx - gx) + Math.abs(nz - gz);
                double f = g + h;
                if (!closed[nx][nz][nd]) open.add(new Node(nx, nz, nd, g, f, cur));
            }
        }
        return null;
    }

    private double tileHazardCost(int x, int z) {
        TileTypes type = grid[x][z].getCollapsedState();
        if (type == TileTypes.WATER) return 6.0;
        if (type == TileTypes.OUT_OF_BOUNDS) return 10.0;
        if (type == TileTypes.PIN || type == TileTypes.TEE) return 8.0;
        return 0.0;
    }

    private List<Tile> straightLine(Tile a, Tile b) {
        int ax = (a.getGridPoint().x / TILE_SIZE);
        int az = (a.getGridPoint().z / TILE_SIZE);
        int bx = (b.getGridPoint().x / TILE_SIZE);
        int bz = (b.getGridPoint().z / TILE_SIZE);
        List<Tile> path = new ArrayList<>();
        int x = ax, z = az;

        path.add(grid[x][z]);
        while (x != bx || z != bz) {
            if (Math.abs(bx - x) >= Math.abs(bz - z) && x != bx) {
                x += Integer.signum(bx - x);
            } else if (z != bz) {
                z += Integer.signum(bz - z);
            }
            path.add(grid[x][z]);
        }
        return path;
    }

    private void storeRoute(int holeId, List<Tile> path) {
        List<GridPoint> route = new ArrayList<>();
        for (Tile tile : path) {
            route.add(tile.getGridPoint());
        }
        this.holeRoutePoints.put(holeId, List.copyOf(route));
    }

    /* ------------------------
       Carving corridor (variable width)
       ------------------------ */

    private void carveCorridor(List<Tile> path) {
        if (path == null || path.isEmpty()) return;
        int n = path.size();
        for (int i = 0; i < n; i++) {
            Tile center = path.get(i);
            int cx = (center.getGridPoint().x / TILE_SIZE);
            int cz = (center.getGridPoint().z / TILE_SIZE);

            double t = (n == 1) ? 0.0 : (i / (double) (n - 1));
            double widen = landingZoneWeight(t);
            int fairwayR = 1;
            int lightR = fairwayR + 1;
            int heavyR = fairwayR + 2;

            paintDisk(cx, cz, heavyR, TileTypes.HEAVY_ROUGH);
            paintDisk(cx, cz, lightR, TileTypes.LIGHT_ROUGH);
            paintDisk(cx, cz, fairwayR, TileTypes.FAIRWAY);
        }

        paintPathCenterline(path);
    }

    private double landingZoneWeight(double t) {
        double primaryLanding = Math.exp(-Math.pow((t - 0.45) / 0.18, 2));
        double approachLanding = Math.exp(-Math.pow((t - 0.78) / 0.16, 2));
        return Bounds.clamp(primaryLanding, approachLanding, 1.0);
    }

    private void paintDisk(int cx, int cz, int r, TileTypes setTo) {
        int r2 = r * r;
        for (int x = cx - r; x <= cx + r; x++) {
            for (int z = cz - r; z <= cz + r; z++) {
                if (!isInBounds(x, z) || isEdgeTile(x, z)) continue;
                int dx = x - cx, dz = z - cz;
                if (dx * dx + dz * dz <= r2) {
                    Tile tile = grid[x][z];
                    TileTypes current = tile.getCollapsedState();
                    if (current == TileTypes.TEE || current == TileTypes.PIN) {
                        continue;
                    }
                    if (setTo == TileTypes.HEAVY_ROUGH && (current == TileTypes.FAIRWAY || current == TileTypes.LIGHT_ROUGH)) {
                        continue;
                    }
                    if (setTo == TileTypes.LIGHT_ROUGH && current == TileTypes.FAIRWAY) {
                        continue;
                    }
                    tile.collapseTo(setTo);
                }
            }
        }
    }

    private void paintPathCenterline(List<Tile> path) {
        for (Tile tile : path) {
            TileTypes current = tile.getCollapsedState();
            if (current == TileTypes.TEE || current == TileTypes.PIN) {
                continue;
            }
            tile.collapseTo(TileTypes.FAIRWAY);
        }
    }

    private void reinforceFairwayRoutes() {
        for (List<GridPoint> route : holeRoutePoints.values()) {
            for (GridPoint point : route) {
                Tile tile = tileAtPoint(point);
                TileTypes current = tile.getCollapsedState();
                if (current == TileTypes.TEE || current == TileTypes.PIN) {
                    continue;
                }
                tile.collapseTo(TileTypes.FAIRWAY);
            }
        }
    }

    private double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    /* ------------------------
       Pars & finalization
       ------------------------ */

    private void assignPar(int holeId, List<Tile> path) {
        if (path == null) {
            holePars.put(holeId, 3);
            return;
        }
        double meters = path.size() * (TILE_SIZE * 0.25);
        int par;
        if (meters < 95) par = 3;
        else if (meters < 160) par = 4;
        else par = 5;

        int bigTurns = countBigTurns(path);
        if (bigTurns >= 3) par++;
        holePars.put(holeId, Math.min(par, 6));
    }

    private int countBigTurns(List<Tile> path) {
        if (path.size() < 3) return 0;
        int count = 0;
        for (int i = 2; i < path.size(); i++) {
            int ax = (path.get(i - 2).getGridPoint().x / TILE_SIZE);
            int az = (path.get(i - 2).getGridPoint().z / TILE_SIZE);
            int bx = (path.get(i - 1).getGridPoint().x / TILE_SIZE);
            int bz = (path.get(i - 1).getGridPoint().z / TILE_SIZE);
            int cx = (path.get(i).getGridPoint().x / TILE_SIZE);
            int cz = (path.get(i).getGridPoint().z / TILE_SIZE);
            int dx1 = bx - ax, dz1 = bz - az;
            int dx2 = cx - bx, dz2 = cz - bz;
            if (dx1 * dz2 != dz1 * dx2) {
                count++;
            }
        }
        return count;
    }

    private void finalizeUnresolvedTiles() {
        for (int x = 0; x < width; x++) {
            for (int z = 0; z < depth; z++) {
                Tile tile = grid[x][z];
                if (tile.isCollapsed()) continue;

                if (isEdgeTile(x, z)) {
                    tile.collapseTo(TileTypes.OUT_OF_BOUNDS);
                    continue;
                }

                double r = random.nextDouble();
                if (r < 0.02) tile.collapseTo(TileTypes.WATER);
                else if (r < 0.06) tile.collapseTo(TileTypes.SAND);
                else if (r < 0.68) tile.collapseTo(TileTypes.LIGHT_ROUGH);
                else if (r < 0.86) tile.collapseTo(TileTypes.HEAVY_ROUGH);
                else tile.collapseTo(TileTypes.OBSTACLE);
            }
        }
    }

    private boolean isEdgeTile(int x, int z) {
        return x == 0 || z == 0 || x == width - 1 || z == depth - 1;
    }

    /* ------------------------
       Utilities
       ------------------------ */

    private Tile tileAtPoint(GridPoint point) {
        int x = (point.x / TILE_SIZE);
        int z = (point.z / TILE_SIZE);
        x = Bounds.clamp(x, 0, width - 1);
        z = Bounds.clamp(z, 0, depth - 1);
        return grid[x][z];
    }

    private boolean isInBounds(int x, int z) {
        return x >= 0 && x < width && z >= 0 && z < depth;
    }

    /* ------------------------
       Getters
       ------------------------ */

    public Map<Integer, GridPoint> getTeePoints() {
        return Collections.unmodifiableMap(this.teeLocations);
    }

    public Map<Integer, GridPoint> getHolePoints() {
        return Collections.unmodifiableMap(this.holeLocations);
    }

    public Map<Integer, Integer> getHolePars() {
        return Collections.unmodifiableMap(this.holePars);
    }

    public Map<Integer, List<GridPoint>> getHoleRoutePoints() {
        Map<Integer, List<GridPoint>> copy = new HashMap<>();
        for (Map.Entry<Integer, List<GridPoint>> entry : this.holeRoutePoints.entrySet()) {
            copy.put(entry.getKey(), List.copyOf(entry.getValue()));
        }
        return Collections.unmodifiableMap(copy);
    }

    public int getWidth() {
        return this.width;
    }

    public int getDepth() {
        return this.depth;
    }

    public int getNumHoles() {
        return this.numHoles;
    }

    public Tile getTile(int x, int z) {
        if (!isInBounds(x, z)) return null;
        return this.grid[x][z];
    }

    public Tile getTileAtLocation(Location location) {
        int tileX = Math.floorDiv(location.getBlockX(), TILE_SIZE);
        int tileZ = Math.floorDiv(location.getBlockZ(), TILE_SIZE);
        return this.getTile(tileX, tileZ);
    }

    public TileTypes getTileTypeAtLocation(Location location) {
        if (terrain() == CourseTerrain.SKY && location.getY() < SKY_RECOVERY_HEIGHT) return TileTypes.OUT_OF_BOUNDS;
        return surfaceType(location.getBlockX(), location.getBlockZ());
    }

    public TileTypes surfaceType(int x, int z) {
        if (themed != null) return terrainColumn(x, z).type();
        Tile tile = getTile(Math.floorDiv(x, TILE_SIZE), Math.floorDiv(z, TILE_SIZE));
        if (tile == null) return TileTypes.OUT_OF_BOUNDS;
        TileTypes type = tile.getCollapsedState();
        if (type == TileTypes.WATER || type == TileTypes.SAND) {
            double dx = Math.floorMod(x, TILE_SIZE) - 7.5;
            double dz = Math.floorMod(z, TILE_SIZE) - 7.5;
            double radius = Math.hypot(dx, dz);
            if (radius > 7.3 || protectedLane(x, z)) return TileTypes.LIGHT_ROUGH;
            if (type == TileTypes.WATER && radius > 5.5) return TileTypes.SAND;
        }
        return type;
    }

    public long seed() { return seed; }
    public CourseTerrain terrain() { return terrainSettings.terrain(); }
    public CourseGenerationSettings terrainSettings() { return terrainSettings; }
    public Layout layout() { return courseLayout; }
    public List<TileTypes> tileTypes() { return tileTypes; }
    public boolean isThemed() { return themed != null; }
    public boolean hasMandatoryRoutes() { return !mandatoryGates.isEmpty(); }
    public boolean mandatoryRoutesEnabled() { return generateMandatoryRoutes; }
    public MandatoryGate mandatoryGate(int hole) { return mandatoryGates.get(hole); }
    public int difficultyRating() { return themed == null ? 0 : themed.difficulty(); }

    public TerrainColumn terrainColumn(int x, int z) {
        return themed.sample(x, z, x >= 16 && z >= 16 && x < (width - 1) * 16 && z < (depth - 1) * 16);
    }

    public String holeName(int hole) {
        WoodlandHole featured = woodlandHole(hole);
        if (featured != null) return featured.label();
        if (themed != null) {
            var plan = themed.hole(hole);
            return plan.showcase() != null ? plan.showcase().title() : plan.archetype().label();
        }
        return layouts.isEmpty() ? "Parkland" : layouts.get(hole).title;
    }

    public String holeHint(int hole) { return themed == null ? null : themed.showcaseHint(hole); }

    public GridPoint showcaseFocus(int hole) { return themed == null ? null : themed.showcaseFocus(hole); }

    TerrainLandmark terrainLandmarkAt(int x, int z) {
        return themed.terrainLandmarkAt(x, z, 0);
    }

    ThemedCourse.ArchColumn archColumn(int x, int z, int ground) {
        return themed.archColumn(x, z, ground);
    }

    public WoodlandHole woodlandHole(int hole) { return themed == null ? null : themed.hole(hole).woodlandHole(); }

    public List<WoodlandHole.Landmark> woodlandLandmarks(int hole) {
        return themed == null ? List.of() : themed.hole(hole).landmarks();
    }

    public boolean nearLandmark(int x, int z, int clearance) {
        return themed != null && themed.nearLandmark(x, z, clearance);
    }

    public GridPoint openingTarget(int hole) {
        if (themed != null) return themed.hole(hole).route().get(1);
        List<GridPoint> route = holeRoutePoints.get(hole);
        GridPoint target = route.get(Math.min(2, route.size() - 1));
        return new GridPoint(target.x() + TILE_SIZE / 2, target.y(), target.z() + TILE_SIZE / 2);
    }

    public List<GridPoint> centerline(int hole) {
        var points = holeRoutePoints.get(hole);
        return themed != null ? points : points.stream()
                .map(point -> new GridPoint(point.x() + 8, point.y(), point.z() + 8)).toList();
    }

    public boolean inHoleCell(int hole, int x, int z) {
        if (themed == null && layouts.isEmpty()) return x >= 0 && z >= 0 && x < width * TILE_SIZE && z < depth * TILE_SIZE;
        int cellSize = 7 * TILE_SIZE;
        return Math.floorDiv(x - TILE_SIZE, cellSize) == hole % 3 && Math.floorDiv(z - TILE_SIZE, cellSize) == hole / 3;
    }

    public List<GridPoint> alternateLane(int hole) { return themed == null ? List.of() : themed.hole(hole).alternative(); }
    public List<GridPoint> guards(int hole) { return themed == null ? List.of() : themed.hole(hole).guards(); }

    public ParklandHole landscapeAt(int tileX, int tileZ) {
        if (layouts.isEmpty() || tileX < 1 || tileZ < 1 || tileX > 21) return ParklandHole.MEADOW;
        int index = ((tileZ - 1) / 7) * 3 + (tileX - 1) / 7;
        return index < layouts.size() ? layouts.get(index) : ParklandHole.MEADOW;
    }

    public int surfaceHeight(int x, int z) {
        if (themed != null) return terrainColumn(x, z).height();
        double elevation = Math.sin(x / 38.0) * 2.0 + Math.cos(z / 45.0) * 1.6;
        for (GridPoint point : teeLocations.values())
            elevation *= Bounds.clamp((Math.hypot(x - point.x(), z - point.z()) - 7) / 10, 0, 1);
        for (GridPoint point : holeLocations.values())
            elevation *= Bounds.clamp((Math.hypot(x - point.x(), z - point.z()) - 7) / 10, 0, 1);
        return Constants.DEFAULT_TILE_Y + 1 + (int)Math.round(elevation);
    }

    public double routeDistance(double x, double z) {
        if (themed != null) return themed.routeDistance(x, z);
        double best = Double.MAX_VALUE;
        for (List<GridPoint> points : holeRoutePoints.values()) {
            for (int i = 1; i < points.size(); i++) {
                GridPoint a = points.get(i - 1), b = points.get(i);
                best = Math.min(best, segmentDistance(x, z, a.x() + 8, a.z() + 8, b.x() + 8, b.z() + 8));
            }
        }
        return best;
    }
    public static double segmentDistance(double x, double z, double ax, double az, double bx, double bz) {
        double dx = bx - ax, dz = bz - az;
        double length = dx * dx + dz * dz;
        double t = length == 0 ? 0 : Bounds.clamp(((x - ax) * dx + (z - az) * dz) / length, 0, 1);
        return Math.hypot(x - ax - t * dx, z - az - t * dz);
    }
    public boolean protectedLane(double x, double z) {
        if (themed != null) {
            int px = (int)Math.floor(x), pz = (int)Math.floor(z);
            if (themed.protectedLane(px, pz)) return true;
            for (var gate : mandatoryGates.values()) {
                if (Math.abs(px - gate.dropZone().x()) <= 2 && Math.abs(pz - gate.dropZone().z()) <= 2) return true;
                double across = -(px - gate.center().x()) * gate.forwardZ() + (pz - gate.center().z()) * gate.forwardX();
                if (Math.abs(gate.side(px + .5, pz + .5)) <= 3 && Math.abs(across) <= gate.postOffset() + 1) return true;
            }
            return false;
        }
        if (routeDistance(x, z) < 7) return true;
        return java.util.stream.Stream.concat(teeLocations.values().stream(), holeLocations.values().stream())
                .anyMatch(p -> Math.hypot(x - p.x(), z - p.z()) < 8);
    }

    public Tile[][] getGrid() {
        return this.grid;
    }
}
