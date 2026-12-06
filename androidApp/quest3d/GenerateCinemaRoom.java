import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.imageio.ImageIO;

/**
 * Generates the cinema room model used by the Quest immersive player.
 *
 * Run from the repository root with a JDK 17+:
 *   java -Djava.awt.headless=true androidApp/quest3d/GenerateCinemaRoom.java \
 *       androidApp/src/full/assets/quest3d/cinema_room.glb
 *
 * The code below places everything as (x, height, depth), depth being the distance from the
 * screen wall. In the file the wall is the plane z = 0 and depth runs towards -z: the scene
 * loader keeps z as it is, and in the scene the audience sits at negative z looking at +z. The
 * measurements are mirrored in CinemaRoom.kt; change both.
 *
 * The scene lights the room evenly, so the light of the room is painted in here: every vertex
 * carries the light that the wall lamps, the ceiling spots and the screen would throw on it.
 * The surfaces themselves come from small tiling textures generated below.
 */
public class GenerateCinemaRoom {
    static final float ROOM_HALF_WIDTH = 8f;
    static final float ROOM_LENGTH = 18f;
    static final float ROOM_HEIGHT = 9f;

    static final float SCREEN_WIDTH = 12f;
    static final float SCREEN_HEIGHT = 6.75f;
    static final float SCREEN_BOTTOM = 0.6f;

    static final int ROW_COUNT = 8;
    static final float FIRST_ROW_DEPTH = 4.5f;
    static final float ROW_PITCH = 1.5f;
    // A steep, stadium-style rake: each row sees well over the heads of the one in front, and the
    // rows from the middle back sit level with the centre of the screen.
    static final float ROW_RISE = 0.62f;
    static final float FIRST_ROW_FLOOR = 0.3f;

    static final int SEATS_PER_ROW = 13;
    static final float SEAT_PITCH = 0.8f;
    static final float SEAT_RECLINE_RADIANS = 0.21f;

    // Where the viewer can sit: the centre seat of these rows (CinemaSeat in CinemaRoom.kt). Only
    // the seats a viewer sees from close by are modelled with soft upholstery; the rest of the
    // house keeps the same shape with fewer facets, which reads the same from a distance.
    static final int[] VIEWER_ROWS = {3, 5, 7};
    static final int ROWS_SEEN_UP_CLOSE = 2;
    static final int SEATS_SEEN_UP_CLOSE = 3;

    /** Pilasters, ceiling beams and lamps repeat along the room at this spacing. */
    static final float BAY_LENGTH = 2.25f;

    /** Shell surfaces are cut into squares this size, so the painted light can vary across them. */
    static final float LIGHT_GRID = 0.5f;

    public static void main(String[] args) throws IOException {
        Path output = Path.of(args[0]);
        Model model = new Model(new Lighting());
        Materials materials = new Materials(model);
        addFloorAndSteps(model, materials);
        addWalls(model, materials);
        addCeiling(model, materials);
        addScreenSurround(model, materials);
        addSeats(model, materials);
        Files.createDirectories(output.getParent());
        Files.write(output, model.toGlb());
        System.out.println("Wrote " + output + " (" + model.triangleCount() + " triangles)");
    }

    // ---------------------------------------------------------------- the room

    static void addFloorAndSteps(Model model, Materials materials) {
        for (int level = FRONT_FLOOR; level < ROW_COUNT; level++) {
            float start = levelStartDepth(level);
            float height = levelFloorHeight(level);
            model.surface(materials.carpet, -ROOM_HALF_WIDTH, height, start, 1, 0, 0, 2 * ROOM_HALF_WIDTH, 0, 0, 1, levelEndDepth(level) - start, 0, 1, 0);
            if (level == FRONT_FLOOR) continue;
            float below = levelFloorHeight(level - 1);
            model.surface(materials.riser, -ROOM_HALF_WIDTH, below, start, 1, 0, 0, 2 * ROOM_HALF_WIDTH, 0, 1, 0, height - below, 0, 0, -1);
            for (float aisleCenter : new float[] {-6.4f, 6.4f}) {
                // On the tread, just above it: the audience looks down on the steps, not at the risers.
                model.surface(materials.aisleLight, aisleCenter - 0.45f, height + 0.004f, start + 0.02f, 1, 0, 0, 0.9f, 0, 0, 1, 0.045f, 0, 1, 0);
            }
        }
    }

    /** Fabric walls over a wood dado, divided into bays by pilasters that each carry a lamp. */
    static void addWalls(Model model, Materials materials) {
        for (float side : new float[] {-1f, 1f}) {
            float wall = side * ROOM_HALF_WIDTH;
            model.surface(materials.wallFabric, wall, 0, 0, 0, 0, 1, ROOM_LENGTH, 0, 1, 0, ROOM_HEIGHT, -side, 0, 0);
            for (float depth = BAY_LENGTH; depth < ROOM_LENGTH - 0.5f; depth += BAY_LENGTH) {
                float floor = floorHeightAt(depth);
                model.roundedBox(materials.wood, wall - side * 0.07f, ROOM_HEIGHT / 2f, depth, 0.09f, ROOM_HEIGHT / 2f, 0.20f, 0.05f, 0f, 0f, 0f);
                model.roundedBox(materials.lamp, wall - side * 0.22f, floor + 2.5f, depth, 0.08f, 0.26f, 0.12f, 0.07f, 0f, 0f, 0f);
            }
            for (int level = FRONT_FLOOR; level < ROW_COUNT; level++) {
                // The dado follows the steps, so it keeps the same height above every row.
                float start = levelStartDepth(level);
                float end = levelEndDepth(level);
                float floor = levelFloorHeight(level);
                model.surface(materials.wood, wall - side * 0.04f, floor, start, 0, 0, 1, end - start, 0, 1, 0, 1.0f, -side, 0, 0);
                model.surface(materials.wood, wall - side * 0.04f, floor + 1.0f, start, 0, 0, 1, end - start, side, 0, 0, 0.04f, 0, 1, 0);
            }
        }
        model.surface(materials.wallFabric, -ROOM_HALF_WIDTH, 0, ROOM_LENGTH, 1, 0, 0, 2 * ROOM_HALF_WIDTH, 0, 1, 0, ROOM_HEIGHT, 0, 0, -1);
        model.surface(materials.projectionWindow, -0.35f, 7.2f, ROOM_LENGTH - 0.01f, 1, 0, 0, 0.7f, 0, 1, 0, 0.3f, 0, 0, -1);
    }

    /** A dark ceiling crossed by beams, with a row of spots in every bay over the seats. */
    static void addCeiling(Model model, Materials materials) {
        model.surface(materials.ceiling, -ROOM_HALF_WIDTH, ROOM_HEIGHT, 0, 1, 0, 0, 2 * ROOM_HALF_WIDTH, 0, 0, 1, ROOM_LENGTH, 0, -1, 0);
        for (float depth = BAY_LENGTH; depth < ROOM_LENGTH - 0.5f; depth += BAY_LENGTH) {
            model.roundedBox(materials.wood, 0f, ROOM_HEIGHT - 0.14f, depth, ROOM_HALF_WIDTH, 0.16f, 0.16f, 0.05f, 0f, 0f, 0f);
        }
        for (float[] spot : Lighting.ceilingSpots()) {
            model.surface(materials.spot, spot[0] - 0.09f, ROOM_HEIGHT - 0.005f, spot[2] - 0.09f, 1, 0, 0, 0.18f, 0, 0, 1, 0.18f, 0, -1, 0);
        }
    }

    /** The wall behind the screen, matte black so the picture is framed in black, and a low stage. */
    static void addScreenSurround(Model model, Materials materials) {
        model.surface(materials.masking, -ROOM_HALF_WIDTH, 0, 0, 1, 0, 0, 2 * ROOM_HALF_WIDTH, 0, 1, 0, ROOM_HEIGHT, 0, 0, 1);
        model.roundedBox(materials.wood, 0f, 0.24f, 0.7f, ROOM_HALF_WIDTH, 0.24f, 0.7f, 0.10f, 0f, 0f, 0f);
    }

    /** Rows of leather armchairs: padded cushion, reclined back with a headrest, shared armrests. */
    static void addSeats(Model model, Materials materials) {
        // Faces that lie against the floor or another part of the seat are never seen.
        Set<Face> restsOnSomething = EnumSet.of(Face.Bottom);
        Set<Face> coveredAboveAndBelow = EnumSet.of(Face.Bottom, Face.Top);
        for (int row = 0; row < ROW_COUNT; row++) {
            float floor = rowFloorHeight(row);
            float depth = rowDepth(row);
            float firstSeatX = -(SEATS_PER_ROW - 1) / 2f * SEAT_PITCH;
            float hinge = floor + 0.44f;
            for (int seat = 0; seat < SEATS_PER_ROW; seat++) {
                float x = firstSeatX + seat * SEAT_PITCH;
                Detail upholstery = isSeenUpClose(row, seat) ? Detail.Padded : Detail.Rounded;
                // The base is hidden under the cushion but for its sides.
                model.box(materials.seatFrame, x, floor + 0.14f, depth + 0.04f, 0.28f, 0.14f, 0.26f, 0f, 0f, 0f, 0f, Detail.Plain, coveredAboveAndBelow);
                model.box(materials.leather, x, floor + 0.37f, depth - 0.06f, 0.275f, 0.10f, 0.28f, 0.09f, 0f, 0f, 0f, upholstery, restsOnSomething);
                model.box(materials.leather, x, floor + 0.80f, depth + 0.29f, 0.275f, 0.36f, 0.09f, 0.085f, SEAT_RECLINE_RADIANS, hinge, depth + 0.29f, upholstery, restsOnSomething);
                // Overlaps the top of the back, so no gap shows between the two cushions.
                model.box(materials.leather, x, floor + 1.19f, depth + 0.275f, 0.21f, 0.12f, 0.085f, 0.08f, SEAT_RECLINE_RADIANS, hinge, depth + 0.29f, upholstery, restsOnSomething);
            }
            for (int gap = 0; gap <= SEATS_PER_ROW; gap++) {
                float x = firstSeatX + (gap - 0.5f) * SEAT_PITCH;
                model.box(materials.leatherDark, x, floor + 0.31f, depth, 0.065f, 0.31f, 0.30f, 0.05f, 0f, 0f, 0f, Detail.Rounded, restsOnSomething);
            }
        }
    }

    /** Whether a viewer in one of the viewer seats has this seat beside them or just in front. */
    static boolean isSeenUpClose(int row, int seat) {
        boolean nearTheCentre = Math.abs(seat - SEATS_PER_ROW / 2) <= SEATS_SEEN_UP_CLOSE;
        if (!nearTheCentre) return false;
        for (int viewerRow : VIEWER_ROWS) {
            if (row <= viewerRow && row >= viewerRow - ROWS_SEEN_UP_CLOSE) return true;
        }
        return false;
    }

    /** How finely the edges of a box are rounded. */
    enum Detail {
        /** Sharp edges: two triangles a face. */
        Plain(2),
        /** One facet round each edge. */
        Rounded(4),
        /** Two facets round each edge, for soft upholstery seen up close. */
        Padded(6);

        final int pointsPerEdge;

        Detail(int pointsPerEdge) {
            this.pointsPerEdge = pointsPerEdge;
        }
    }

    /** The faces of a box, in the order its axes are walked: x, height, depth. */
    enum Face {
        Left, Right, Bottom, Top, Front, Back;

        static Face of(int axis, float sign) {
            return values()[axis * 2 + (sign > 0f ? 1 : 0)];
        }
    }

    static float rowDepth(int row) {
        return FIRST_ROW_DEPTH + row * ROW_PITCH;
    }

    static float rowFloorHeight(int row) {
        return FIRST_ROW_FLOOR + row * ROW_RISE;
    }

    /** Each step starts a little ahead of its seats, leaving leg room in front of them. */
    static float stepStartDepth(int row) {
        return rowDepth(row) - 0.8f;
    }

    /** The flat floor between the screen and the first step, counted as the level before row 0. */
    static final int FRONT_FLOOR = -1;

    static float levelFloorHeight(int level) {
        return level == FRONT_FLOOR ? 0f : rowFloorHeight(level);
    }

    static float levelStartDepth(int level) {
        return level == FRONT_FLOOR ? 0f : stepStartDepth(level);
    }

    static float levelEndDepth(int level) {
        return level == ROW_COUNT - 1 ? ROOM_LENGTH : stepStartDepth(level + 1);
    }

    static float floorHeightAt(float depth) {
        int level = FRONT_FLOOR;
        while (level < ROW_COUNT - 1 && depth >= levelEndDepth(level)) level++;
        return levelFloorHeight(level);
    }

    // ---------------------------------------------------------------- materials and textures

    static class Materials {
        final int carpet, riser, wallFabric, wood, ceiling, masking, leather, leatherDark, seatFrame;
        final int aisleLight, lamp, spot, projectionWindow;

        Materials(Model model) {
            carpet = model.texturedMaterial("carpet", Textures.carpet(), 1f, 1f, 1f);
            riser = model.texturedMaterial("riser", Textures.carpet(), 0.55f, 0.55f, 0.55f);
            wallFabric = model.texturedMaterial("wall-fabric", Textures.fabric(), 1f, 1f, 1f);
            wood = model.texturedMaterial("wood", Textures.wood(), 1f, 1f, 1f);
            ceiling = model.texturedMaterial("ceiling", Textures.ceilingTile(), 1f, 1f, 1f);
            masking = model.plainMaterial("masking", 0.012f, 0.012f, 0.014f);
            leather = model.texturedMaterial("leather", Textures.leather(), 1f, 1f, 1f);
            leatherDark = model.texturedMaterial("leather-dark", Textures.leather(), 0.55f, 0.55f, 0.55f);
            seatFrame = model.plainMaterial("seat-frame", 0.03f, 0.025f, 0.022f);
            aisleLight = model.emissiveMaterial("aisle-light", 0.95f, 0.55f, 0.18f);
            lamp = model.emissiveMaterial("lamp", 0.95f, 0.66f, 0.36f);
            spot = model.emissiveMaterial("spot", 0.75f, 0.58f, 0.36f);
            projectionWindow = model.emissiveMaterial("projection-window", 0.30f, 0.34f, 0.42f);
        }
    }

    /** Small images that repeat without a seam. One texture unit covers [TILE_METERS] of surface. */
    static class Textures {
        static final int SIZE = 256;
        static final float TILE_METERS = 1f;

        interface Pixel {
            float[] colorAt(float u, float v);
        }

        static byte[] render(Pixel pixel) {
            BufferedImage image = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < SIZE; y++) {
                for (int x = 0; x < SIZE; x++) {
                    float[] color = pixel.colorAt(x / (float) SIZE, y / (float) SIZE);
                    image.setRGB(x, y, channel(color[0]) << 16 | channel(color[1]) << 8 | channel(color[2]));
                }
            }
            try {
                ByteArrayOutputStream png = new ByteArrayOutputStream();
                ImageIO.write(image, "png", png);
                return png.toByteArray();
            } catch (IOException error) {
                throw new IllegalStateException(error);
            }
        }

        private static int channel(float value) {
            return Math.max(0, Math.min(255, Math.round(value * 255f)));
        }

        /**
         * Brown leather sewn in horizontal channels: each band swells between two stitched
         * seams, over a fine pebbled grain. Three bands to the tile.
         */
        static byte[] leather() {
            return render((u, v) -> {
                float band = fraction(v * 3f);
                float swell = (float) Math.sin(band * Math.PI);
                float seam = band < 0.035f || band > 0.965f ? 0.55f : 1f;
                float pebble = noise(u, v, 96, 13) * 0.6f + noise(u, v, 160, 14) * 0.4f;
                float wear = noise(u, v, 5, 11);
                float light = (0.72f + 0.26f * swell + 0.10f * (pebble - 0.5f) + 0.08f * (wear - 0.5f)) * seam;
                return new float[] {0.27f * light, 0.165f * light, 0.105f * light};
            });
        }

        /** Wall fabric: a woven look from two crossed fine stripes. */
        static byte[] fabric() {
            return render((u, v) -> {
                float weave = 0.5f + 0.5f * (float) (Math.sin(u * Math.PI * 2 * 64) * Math.sin(v * Math.PI * 2 * 64));
                float slub = noise(u, v, 6, 21) * 0.6f + noise(u * 1f, v * 8f % 1f, 16, 22) * 0.4f;
                float light = 0.78f + 0.12f * weave + 0.22f * slub;
                return new float[] {0.13f * light, 0.13f * light, 0.165f * light};
            });
        }

        /** Carpet: a dark pile with a trellis of muted gold and a dot in each diamond. */
        static byte[] carpet() {
            return render((u, v) -> {
                float pile = 0.72f + 0.5f * noise(u, v, 128, 31) + 0.2f * noise(u, v, 24, 32);
                float diagonalA = Math.abs(fraction((u + v) * 2f) - 0.5f);
                float diagonalB = Math.abs(fraction((u - v) * 2f + 8f) - 0.5f);
                boolean trellis = diagonalA < 0.03f || diagonalB < 0.03f;
                float centreU = fraction(u * 2f) - 0.5f, centreV = fraction(v * 2f) - 0.5f;
                boolean dot = centreU * centreU + centreV * centreV < 0.0035f;
                if (trellis || dot) return new float[] {0.21f * pile, 0.165f * pile, 0.10f * pile};
                return new float[] {0.072f * pile, 0.068f * pile, 0.10f * pile};
            });
        }

        /** Dark wood, grain running along v. */
        static byte[] wood() {
            return render((u, v) -> {
                float figure = noise(u, v * 0.25f % 1f, 10, 41);
                float rings = 0.5f + 0.5f * (float) Math.sin((u * 14f + figure * 5f) * Math.PI * 2);
                float pores = noise(u, v, 80, 42);
                float light = 0.74f + 0.22f * rings + 0.12f * (pores - 0.5f);
                return new float[] {0.25f * light, 0.145f * light, 0.085f * light};
            });
        }

        /** Acoustic ceiling tile: dark, speckled, with a fine joint around each half-metre tile. */
        static byte[] ceilingTile() {
            return render((u, v) -> {
                float speckle = 0.80f + 0.36f * noise(u, v, 96, 61);
                float jointU = Math.abs(fraction(u * 2f) - 0.5f), jointV = Math.abs(fraction(v * 2f) - 0.5f);
                float joint = jointU > 0.485f || jointV > 0.485f ? 0.45f : 1f;
                float light = speckle * joint;
                return new float[] {0.13f * light, 0.125f * light, 0.15f * light};
            });
        }

        private static float fraction(float value) {
            return value - (float) Math.floor(value);
        }

        /** Smooth noise in 0..1 that repeats every texture, with [cells] lattice cells across it. */
        static float noise(float u, float v, int cells, int seed) {
            float x = fraction(u) * cells, y = fraction(v) * cells;
            int x0 = (int) Math.floor(x), y0 = (int) Math.floor(y);
            float fx = smooth(x - x0), fy = smooth(y - y0);
            float top = lerp(lattice(x0, y0, cells, seed), lattice(x0 + 1, y0, cells, seed), fx);
            float bottom = lerp(lattice(x0, y0 + 1, cells, seed), lattice(x0 + 1, y0 + 1, cells, seed), fx);
            return lerp(top, bottom, fy);
        }

        private static float lattice(int x, int y, int cells, int seed) {
            int hash = Math.floorMod(x, cells) * 374761393 + Math.floorMod(y, cells) * 668265263 + seed * 144269504;
            hash = (hash ^ (hash >>> 13)) * 1274126177;
            return ((hash ^ (hash >>> 16)) & 0xFFFF) / 65535f;
        }

        private static float smooth(float t) {
            return t * t * (3f - 2f * t);
        }

        private static float lerp(float a, float b, float t) {
            return a + (b - a) * t;
        }
    }

    // ---------------------------------------------------------------- painted light

    /** The light every lamp of the room throws on a point of a surface, with no shadows. */
    static class Lighting {
        private static final float[] BASE = {0.040f, 0.038f, 0.045f};
        private static final float[] WARM = {1f, 0.82f, 0.64f};
        private static final float[] SCREEN = {0.55f, 0.62f, 0.80f};

        /** x, height, depth of each ceiling spot. */
        static List<float[]> ceilingSpots() {
            List<float[]> spots = new ArrayList<>();
            for (float depth = BAY_LENGTH * 1.5f; depth < ROOM_LENGTH - 0.5f; depth += BAY_LENGTH) {
                if (depth < FIRST_ROW_DEPTH - 1f) continue;
                for (float x = -6f; x <= 6f; x += 3f) spots.add(new float[] {x, ROOM_HEIGHT - 0.1f, depth});
            }
            return spots;
        }

        float[] at(float x, float y, float depth, float nx, float ny, float nDepth) {
            float[] light = BASE.clone();
            for (float side : new float[] {-1f, 1f}) {
                for (float lampDepth = BAY_LENGTH; lampDepth < ROOM_LENGTH - 0.5f; lampDepth += BAY_LENGTH) {
                    float lampX = side * (ROOM_HALF_WIDTH - 0.35f);
                    float lampY = floorHeightAt(lampDepth) + 2.5f;
                    add(light, WARM, 2.4f, 1.5f, lampX - x, lampY - y, lampDepth - depth, nx, ny, nDepth, 0f);
                }
            }
            for (float[] spot : ceilingSpots()) {
                add(light, WARM, 1.25f, 3.2f, spot[0] - x, spot[1] - y, spot[2] - depth, nx, ny, nDepth, 3f);
            }
            for (int row = 0; row < ROW_COUNT; row++) {
                for (float aisle : new float[] {-6.4f, 6.4f}) {
                    add(light, WARM, 0.5f, 0.45f, aisle - x, rowFloorHeight(row) + 0.12f - y, stepStartDepth(row) - depth, nx, ny, nDepth, 0f);
                }
            }
            add(light, SCREEN, 0.40f, 7f, -x, SCREEN_BOTTOM + SCREEN_HEIGHT / 2f - y, 0.6f - depth, nx, ny, nDepth, 0f);
            float occlusion = cornerShade(x, y, depth);
            for (int channel = 0; channel < 3; channel++) light[channel] = Math.min(1f, light[channel] * occlusion);
            return light;
        }

        /**
         * Adds one lamp. [towards] vectors point from the surface to the lamp. A positive
         * [downBeam] narrows the lamp into a beam pointing straight down.
         */
        private static void add(
            float[] light, float[] color, float strength, float reach,
            float towardsX, float towardsY, float towardsDepth, float nx, float ny, float nDepth, float downBeam
        ) {
            float distance = (float) Math.sqrt(towardsX * towardsX + towardsY * towardsY + towardsDepth * towardsDepth);
            if (distance < 0.0001f) return;
            float facing = (nx * towardsX + ny * towardsY + nDepth * towardsDepth) / distance;
            // Wrapped: surfaces turned a little away still catch some light, as with a soft lamp.
            float wrapped = Math.max(0f, (facing + 0.3f) / 1.3f);
            float falloff = 1f / (1f + (distance / reach) * (distance / reach));
            float beam = downBeam > 0f ? (float) Math.pow(Math.max(0f, towardsY / distance), downBeam) : 1f;
            float amount = strength * wrapped * falloff * beam;
            for (int channel = 0; channel < 3; channel++) light[channel] += color[channel] * amount;
        }

        /** Darkens surfaces where they meet another one: corners and edges of the room gather shade. */
        private static float cornerShade(float x, float y, float depth) {
            float nearest = Float.MAX_VALUE;
            float[] distances = {
                ROOM_HALF_WIDTH - Math.abs(x), y - floorHeightAt(depth), ROOM_HEIGHT - y, depth, ROOM_LENGTH - depth,
            };
            for (float distance : distances) {
                // The surface the point is on is at distance zero from itself.
                if (distance > 0.02f) nearest = Math.min(nearest, distance);
            }
            float open = Math.min(1f, nearest / 0.9f);
            return 0.5f + 0.5f * open * open * (3f - 2f * open);
        }
    }

    // ---------------------------------------------------------------- mesh and file

    /** Triangles grouped by material, written out as one glTF mesh with a primitive per material. */
    static class Model {
        private final Lighting lighting;
        private final Map<String, Integer> materialIndexByName = new LinkedHashMap<>();
        private final List<String> materialJson = new ArrayList<>();
        private final List<Boolean> materialIsLit = new ArrayList<>();
        private final List<byte[]> images = new ArrayList<>();
        private final List<List<Float>> positions = new ArrayList<>();
        private final List<List<Float>> normals = new ArrayList<>();
        private final List<List<Float>> uvs = new ArrayList<>();
        private final List<List<Float>> colors = new ArrayList<>();
        private final List<List<Integer>> indices = new ArrayList<>();

        Model(Lighting lighting) {
            this.lighting = lighting;
        }

        int texturedMaterial(String name, byte[] png, float red, float green, float blue) {
            images.add(png);
            return material(name, true, String.format(Locale.ROOT,
                "{\"pbrMetallicRoughness\":{\"baseColorFactor\":[%f,%f,%f,1.0],\"baseColorTexture\":{\"index\":%d},"
                    + "\"metallicFactor\":0.0,\"roughnessFactor\":1.0},\"doubleSided\":true}",
                red, green, blue, images.size() - 1));
        }

        int plainMaterial(String name, float red, float green, float blue) {
            return material(name, true, String.format(Locale.ROOT,
                "{\"pbrMetallicRoughness\":{\"baseColorFactor\":[%f,%f,%f,1.0],"
                    + "\"metallicFactor\":0.0,\"roughnessFactor\":1.0},\"doubleSided\":true}",
                red, green, blue));
        }

        /** Glows by itself, whatever the light of the room. */
        int emissiveMaterial(String name, float red, float green, float blue) {
            return material(name, false, String.format(Locale.ROOT,
                "{\"pbrMetallicRoughness\":{\"baseColorFactor\":[0.0,0.0,0.0,1.0],"
                    + "\"metallicFactor\":0.0,\"roughnessFactor\":1.0},\"emissiveFactor\":[%f,%f,%f],\"doubleSided\":true}",
                red, green, blue));
        }

        private int material(String name, boolean isLit, String json) {
            materialIndexByName.put(name, materialJson.size());
            materialJson.add(json);
            materialIsLit.add(isLit);
            positions.add(new ArrayList<>());
            normals.add(new ArrayList<>());
            uvs.add(new ArrayList<>());
            colors.add(new ArrayList<>());
            indices.add(new ArrayList<>());
            return materialJson.size() - 1;
        }

        /**
         * A flat rectangle: a corner, two edge directions with their lengths, and the direction it
         * faces. It is cut into a grid so the painted light can change across it.
         */
        void surface(
            int material, float x, float y, float depth,
            float ux, float uy, float uDepth, float uLength,
            float vx, float vy, float vDepth, float vLength,
            float nx, float ny, float nDepth
        ) {
            int uSteps = Math.max(1, (int) Math.ceil(uLength / LIGHT_GRID));
            int vSteps = Math.max(1, (int) Math.ceil(vLength / LIGHT_GRID));
            int first = vertexCount(material);
            for (int j = 0; j <= vSteps; j++) {
                for (int i = 0; i <= uSteps; i++) {
                    float s = uLength * i / uSteps, t = vLength * j / vSteps;
                    float px = x + ux * s + vx * t, py = y + uy * s + vy * t, pDepth = depth + uDepth * s + vDepth * t;
                    // Texture coordinates follow the room, so neighbouring surfaces line up.
                    float u = (px * ux + py * uy + pDepth * uDepth) / Textures.TILE_METERS;
                    float v = (px * vx + py * vy + pDepth * vDepth) / Textures.TILE_METERS;
                    vertex(material, px, py, pDepth, nx, ny, nDepth, u, v);
                }
            }
            grid(material, first, uSteps, vSteps);
        }

        /**
         * A box with rounded edges and corners, centred on (cx, cy, cDepth). A [pitch] tips it
         * back, away from the screen, around the horizontal line through (pivotY, pivotDepth).
         */
        void roundedBox(
            int material, float cx, float cy, float cDepth, float halfX, float halfY, float halfDepth, float radius,
            float pitch, float pivotY, float pivotDepth
        ) {
            box(material, cx, cy, cDepth, halfX, halfY, halfDepth, radius, pitch, pivotY, pivotDepth, Detail.Rounded, EnumSet.noneOf(Face.class));
        }

        /** A box as above, rounded as finely as [detail] says and without its [hidden] faces. */
        void box(
            int material, float cx, float cy, float cDepth, float halfX, float halfY, float halfDepth, float radius,
            float pitch, float pivotY, float pivotDepth, Detail detail, Set<Face> hidden
        ) {
            float[] half = {halfX, halfY, halfDepth};
            float cos = (float) Math.cos(pitch), sin = (float) Math.sin(pitch);
            int points = detail.pointsPerEdge;
            for (int axis = 0; axis < 3; axis++) {
                int uAxis = (axis + 1) % 3, vAxis = (axis + 2) % 3;
                for (float sign : new float[] {-1f, 1f}) {
                    if (hidden.contains(Face.of(axis, sign))) continue;
                    int first = vertexCount(material);
                    for (int j = 0; j < points; j++) {
                        for (int i = 0; i < points; i++) {
                            float[] local = new float[3];
                            local[axis] = sign * half[axis];
                            local[uAxis] = roundedCoordinates(half[uAxis], radius, detail)[i];
                            local[vAxis] = roundedCoordinates(half[vAxis], radius, detail)[j];
                            float[] normal = roundOff(local, half, radius, axis, sign);
                            float px = cx + local[0], py = cy + local[1], pDepth = cDepth + local[2];
                            float ny = normal[1], nDepth = normal[2];
                            if (pitch != 0f) {
                                float relativeY = py - pivotY, relativeDepth = pDepth - pivotDepth;
                                py = pivotY + relativeY * cos - relativeDepth * sin;
                                pDepth = pivotDepth + relativeDepth * cos + relativeY * sin;
                                float turnedY = ny * cos - nDepth * sin;
                                nDepth = nDepth * cos + ny * sin;
                                ny = turnedY;
                            }
                            vertex(material, px, py, pDepth, normal[0], ny, nDepth,
                                local[uAxis] / Textures.TILE_METERS * 2f, local[vAxis] / Textures.TILE_METERS * 2f);
                        }
                    }
                    grid(material, first, points - 1, points - 1);
                }
            }
        }

        /**
         * Positions along one edge of a box: the two ends, where the rounding starts and, for
         * padded boxes, a point part-way round each corner (at 22.5 degrees, tan = 0.414).
         */
        private static float[] roundedCoordinates(float half, float radius, Detail detail) {
            float flat = Math.max(0f, half - radius);
            float partWay = flat + (half - flat) * 0.414f;
            switch (detail) {
                case Plain: return new float[] {-half, half};
                case Rounded: return new float[] {-half, -flat, flat, half};
                default: return new float[] {-half, -partWay, -flat, flat, partWay, half};
            }
        }

        /** Pulls a point of the box onto its rounded outline and returns the direction it faces. */
        private static float[] roundOff(float[] local, float[] half, float radius, int axis, float sign) {
            float[] offset = new float[3];
            float length = 0f;
            for (int i = 0; i < 3; i++) {
                float flat = Math.max(0f, half[i] - radius);
                offset[i] = local[i] - Math.max(-flat, Math.min(flat, local[i]));
                length += offset[i] * offset[i];
            }
            length = (float) Math.sqrt(length);
            float[] normal = new float[3];
            if (length < 0.0001f) {
                normal[axis] = sign;
                return normal;
            }
            for (int i = 0; i < 3; i++) {
                normal[i] = offset[i] / length;
                local[i] = local[i] - offset[i] + normal[i] * radius;
            }
            return normal;
        }

        private int vertexCount(int material) {
            return positions.get(material).size() / 3;
        }

        private void vertex(int material, float x, float y, float depth, float nx, float ny, float nDepth, float u, float v) {
            float[] light = materialIsLit.get(material) ? lighting.at(x, y, depth, nx, ny, nDepth) : new float[] {1f, 1f, 1f};
            // Depth becomes -z: see the note on coordinates at the top of the file.
            addAll(positions.get(material), x, y, -depth);
            addAll(normals.get(material), nx, ny, -nDepth);
            addAll(uvs.get(material), u, v);
            addAll(colors.get(material), light[0], light[1], light[2]);
        }

        private static void addAll(List<Float> list, float... values) {
            for (float value : values) list.add(value);
        }

        /** Triangles for a block of (columns + 1) x (rows + 1) vertices added row by row. */
        private void grid(int material, int first, int columns, int rows) {
            List<Integer> materialIndices = indices.get(material);
            for (int j = 0; j < rows; j++) {
                for (int i = 0; i < columns; i++) {
                    int a = first + j * (columns + 1) + i, b = a + 1, c = a + columns + 1, d = c + 1;
                    for (int index : new int[] {a, b, d, a, d, c}) materialIndices.add(index);
                }
            }
        }

        int triangleCount() {
            return indices.stream().mapToInt(List::size).sum() / 3;
        }

        byte[] toGlb() throws IOException {
            ByteArrayOutputStream binary = new ByteArrayOutputStream();
            List<String> bufferViews = new ArrayList<>();
            List<String> accessors = new ArrayList<>();
            List<String> primitives = new ArrayList<>();

            for (int material = 0; material < materialJson.size(); material++) {
                int vertexCount = vertexCount(material);
                if (vertexCount == 0) continue;
                float[] bounds = boundsOf(positions.get(material));
                int position = accessors.size();
                accessors.add(String.format(Locale.ROOT,
                    "{\"bufferView\":%d,\"componentType\":5126,\"count\":%d,\"type\":\"VEC3\",\"min\":[%f,%f,%f],\"max\":[%f,%f,%f]}",
                    view(bufferViews, binary, floatBytes(positions.get(material)), 34962), vertexCount,
                    bounds[0], bounds[1], bounds[2], bounds[3], bounds[4], bounds[5]));
                accessors.add(floatAccessor(view(bufferViews, binary, floatBytes(normals.get(material)), 34962), vertexCount, "VEC3"));
                accessors.add(floatAccessor(view(bufferViews, binary, floatBytes(uvs.get(material)), 34962), vertexCount, "VEC2"));
                accessors.add(floatAccessor(view(bufferViews, binary, floatBytes(colors.get(material)), 34962), vertexCount, "VEC3"));
                accessors.add(String.format(Locale.ROOT,
                    "{\"bufferView\":%d,\"componentType\":5125,\"count\":%d,\"type\":\"SCALAR\"}",
                    view(bufferViews, binary, intBytes(indices.get(material)), 34963), indices.get(material).size()));
                primitives.add(String.format(Locale.ROOT,
                    "{\"attributes\":{\"POSITION\":%d,\"NORMAL\":%d,\"TEXCOORD_0\":%d,\"COLOR_0\":%d},\"indices\":%d,\"material\":%d,\"mode\":4}",
                    position, position + 1, position + 2, position + 3, position + 4, material));
            }

            List<String> imageJson = new ArrayList<>();
            List<String> textureJson = new ArrayList<>();
            for (byte[] png : images) {
                imageJson.add(String.format(Locale.ROOT,
                    "{\"bufferView\":%d,\"mimeType\":\"image/png\"}", view(bufferViews, binary, png, 0)));
                textureJson.add(String.format(Locale.ROOT, "{\"source\":%d,\"sampler\":0}", imageJson.size() - 1));
            }

            String json = "{\"asset\":{\"version\":\"2.0\",\"generator\":\"GenerateCinemaRoom\"},"
                + "\"scene\":0,\"scenes\":[{\"nodes\":[0]}],\"nodes\":[{\"mesh\":0,\"name\":\"CinemaRoom\"}],"
                + "\"meshes\":[{\"primitives\":[" + String.join(",", primitives) + "]}],"
                + "\"materials\":[" + String.join(",", materialJson) + "],"
                + "\"samplers\":[{\"magFilter\":9729,\"minFilter\":9987,\"wrapS\":10497,\"wrapT\":10497}],"
                + "\"images\":[" + String.join(",", imageJson) + "],"
                + "\"textures\":[" + String.join(",", textureJson) + "],"
                + "\"accessors\":[" + String.join(",", accessors) + "],"
                + "\"bufferViews\":[" + String.join(",", bufferViews) + "],"
                + "\"buffers\":[{\"byteLength\":" + binary.size() + "}]}";
            return glbContainer(json, binary.toByteArray());
        }

        /** Appends [data] to the binary chunk, padded to four bytes, and returns its buffer view index. */
        private static int view(List<String> bufferViews, ByteArrayOutputStream binary, byte[] data, int target) throws IOException {
            int offset = binary.size();
            binary.write(data);
            while (binary.size() % 4 != 0) binary.write(0);
            String targetJson = target == 0 ? "" : ",\"target\":" + target;
            bufferViews.add(String.format(Locale.ROOT,
                "{\"buffer\":0,\"byteOffset\":%d,\"byteLength\":%d%s}", offset, data.length, targetJson));
            return bufferViews.size() - 1;
        }

        private static String floatAccessor(int bufferView, int count, String type) {
            return String.format(Locale.ROOT,
                "{\"bufferView\":%d,\"componentType\":5126,\"count\":%d,\"type\":\"%s\"}", bufferView, count, type);
        }

        private static float[] boundsOf(List<Float> coordinates) {
            float[] bounds = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE,
                -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
            for (int index = 0; index < coordinates.size(); index++) {
                int axis = index % 3;
                bounds[axis] = Math.min(bounds[axis], coordinates.get(index));
                bounds[axis + 3] = Math.max(bounds[axis + 3], coordinates.get(index));
            }
            return bounds;
        }

        private static byte[] floatBytes(List<Float> values) {
            ByteBuffer buffer = ByteBuffer.allocate(values.size() * 4).order(ByteOrder.LITTLE_ENDIAN);
            for (float value : values) buffer.putFloat(value);
            return buffer.array();
        }

        private static byte[] intBytes(List<Integer> values) {
            ByteBuffer buffer = ByteBuffer.allocate(values.size() * 4).order(ByteOrder.LITTLE_ENDIAN);
            for (int value : values) buffer.putInt(value);
            return buffer.array();
        }

        /** A GLB file: 12-byte header, then a JSON chunk and a binary chunk, each padded to 4 bytes. */
        private static byte[] glbContainer(String json, byte[] binary) {
            byte[] jsonBytes = json.getBytes(StandardCharsets.UTF_8);
            int jsonLength = (jsonBytes.length + 3) / 4 * 4;
            int binaryLength = (binary.length + 3) / 4 * 4;
            ByteBuffer glb = ByteBuffer.allocate(12 + 8 + jsonLength + 8 + binaryLength).order(ByteOrder.LITTLE_ENDIAN);
            glb.putInt(0x46546C67).putInt(2).putInt(glb.capacity());
            glb.putInt(jsonLength).putInt(0x4E4F534A).put(jsonBytes);
            for (int pad = jsonBytes.length; pad < jsonLength; pad++) glb.put((byte) ' ');
            glb.putInt(binaryLength).putInt(0x004E4942).put(binary);
            return glb.array();
        }
    }
}
