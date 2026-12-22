import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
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
 * It reads the leather of the seats from androidApp/quest3d/leather, so the root is where it must run.
 *
 * The code below places everything as (x, height, depth), depth being the distance from the
 * screen wall. In the file the wall is the plane z = 0 and depth runs towards -z: the scene
 * loader keeps z as it is, and in the scene the audience sits at negative z looking at +z. The
 * measurements are mirrored in CinemaRoom.kt; change them together.
 *
 * The player draws the room with the custom `data/shaders/cinema_room` shader:
 *   - RGB of COLOR_0 carries the material colour multiplied by the baked house lights (wall lamps,
 *     ceiling spots, step strips) so house lights dim smoothly via houseLightLevel.
 *   - Alpha of COLOR_0 carries baked screen-light occlusion (corner shade and front-row seat
 *     shadowing) used by the real-time GPU screen lighting in `cinema_room.frag`.
 * The surfaces themselves come from small tiling textures generated below.
 */
public class GenerateCinemaRoom {
    static final float ROOM_HALF_WIDTH = 8f;
    static final float ROOM_LENGTH = 18f;
    static final float ROOM_HEIGHT = 10f;

    // A large-format house: the screen takes nearly the whole wall, floor to ceiling.
    static final float SCREEN_WIDTH = 14f;
    static final float SCREEN_HEIGHT = 7.875f;
    static final float SCREEN_BOTTOM = 0.9f;

    /**
     * Zero for a flat screen. Otherwise the screen is part of a circle of this radius, its
     * sides coming towards the audience, and the video panel must be bent to the same circle.
     */
    static final float SCREEN_CURVE_RADIUS = 0f;

    static final float STAGE_DEPTH = 1.4f;
    static final float STAGE_HEIGHT = 0.48f;

    static final int ROW_COUNT = 8;
    static final float FIRST_ROW_DEPTH = 4.5f;
    static final float ROW_PITCH = 1.5f;
    // A steep, stadium-style rake: each row sees well over the heads of the one in front, and the
    // middle rows sit level with the centre of the screen.
    static final float ROW_RISE = 0.75f;
    static final float FIRST_ROW_FLOOR = 0.3f;

    static final int SEATS_PER_ROW = 17;
    static final float SEAT_PITCH = 0.8f;
    static final float SEAT_RECLINE_RADIANS = 0.21f;

    // Where the viewer can sit: the centre seat of these rows (CinemaSeat in CinemaRoom.kt). Only
    // the seats a viewer sees from close by are modelled with soft upholstery; the rest of the
    // house keeps the same shape with fewer facets, which reads the same from a distance.
    static final int[] VIEWER_ROWS = {3, 5, 7};
    static final int ROWS_SEEN_UP_CLOSE = 2;
    static final int SEATS_SEEN_UP_CLOSE = 3;

    /** The acoustic panels, the lamps between them and the ceiling spots repeat along the room at this spacing. */
    static final float BAY_LENGTH = 2.25f;
    static final int BAY_COUNT = Math.round(ROOM_LENGTH / BAY_LENGTH);

    /** Shell surfaces are cut into squares this size, so the painted light can vary across them. */
    static final float LIGHT_GRID = 0.5f;

    // The side walls: a dado that follows the steps, then tiers of fabric panels up to the ceiling.
    static final float DADO_HEIGHT = 1.1f;
    static final float PANEL_THICKNESS = 0.07f;
    static final float PANEL_GAP = 0.06f;
    static final int PANEL_TIERS = 3;
    /** Where two bays meet stands a pilaster of wooden slats, carrying a strip of light or a lamp. */
    static final float PILASTER_WIDTH = 0.42f;
    static final float PILASTER_THICKNESS = 0.14f;
    static final float BAY_JOINT = PILASTER_WIDTH + 2 * PANEL_GAP;

    /** A soffit runs under the ceiling along each side wall, a line of light along its lip. */
    static final float SOFFIT_WIDTH = 0.7f;
    static final float SOFFIT_DROP = 0.4f;
    static final float PANELS_END_BELOW_CEILING = SOFFIT_DROP + PANEL_GAP;

    /** The drapes either side of the screen hang in folds between these distances from the screen wall. */
    static final float DRAPE_NEAR_WALL = 0.10f;
    static final float DRAPE_FAR_FROM_WALL = 0.26f;

    static final float SCONCE_HEIGHT = 2.3f;
    static final float SPEAKER_HEIGHT = 5.2f;

    /** The way out, on the right wall just past the stage. */
    static final float EXIT_DEPTH = 3.05f;
    static final float EXIT_WIDTH = 1.1f;
    static final float EXIT_HEIGHT = 2.2f;

    public static void main(String[] args) throws IOException {
        Path output = Path.of(args[0]);
        Files.createDirectories(output.getParent());
        Model room = build(new Lighting(), 0f);
        Files.write(output, room.toGlb());
        System.out.println("Wrote " + output + " (" + room.triangleCount() + " triangles)");
    }

    /** The lights the player leaves on whatever the house lights are at: ALWAYS_LIT_MATERIALS in Quest3dActivity.kt. */
    static final Set<String> ALWAYS_LIT = Set.of("exit-sign", "projection-window");

    /** The whole room, every vertex carrying what [light] throws on it. */
    static Model build(Light light, float offTheSurface) {
        Model model = new Model(light, offTheSurface);
        Materials materials = new Materials(model);
        addFloorAndSteps(model, materials);
        addSideWalls(model, materials);
        addBackWall(model, materials);
        addCeiling(model, materials);
        addScreenSurround(model, materials);
        addSeats(model, materials);
        return model;
    }

    // ---------------------------------------------------------------- the room

    /** Carpeted steps, each with a strip of amber light along its edge. */
    static void addFloorAndSteps(Model model, Materials materials) {
        for (int level = FRONT_FLOOR; level < ROW_COUNT; level++) {
            float start = levelStartDepth(level);
            float height = levelFloorHeight(level);
            model.surface(materials.carpet, -ROOM_HALF_WIDTH, height, start, 1, 0, 0, 2 * ROOM_HALF_WIDTH, 0, 0, 1, levelEndDepth(level) - start, 0, 1, 0);
            if (level == FRONT_FLOOR) continue;
            float below = levelFloorHeight(level - 1);
            model.surface(materials.riser, -ROOM_HALF_WIDTH, below, start, 1, 0, 0, 2 * ROOM_HALF_WIDTH, 0, 1, 0, height - below, 0, 0, -1);
            // On the tread, just above it: the audience looks down on the steps, not at the risers.
            model.surface(materials.stepLight, -ROOM_HALF_WIDTH + 0.25f, height + 0.004f, start + 0.015f, 1, 0, 0, 2 * ROOM_HALF_WIDTH - 0.5f, 0, 0, 1, 0.035f, 0, 1, 0);
        }
    }

    /**
     * Dark acoustic panels over a slatted dado, in bays divided by pilasters of the same slats.
     * The pilasters hold in turn a strip of light from dado to soffit, or a lamp with a
     * loudspeaker above it.
     */
    static void addSideWalls(Model model, Materials materials) {
        for (float side : new float[] {-1f, 1f}) {
            float wall = side * ROOM_HALF_WIDTH;
            model.surface(materials.wallShadow, wall, 0, 0, 0, 0, 1, ROOM_LENGTH, 0, 1, 0, ROOM_HEIGHT, -side, 0, 0);
            for (int level = FRONT_FLOOR; level < ROW_COUNT; level++) {
                // The dado follows the steps, so it keeps the same height above every row.
                float start = levelStartDepth(level);
                float end = levelEndDepth(level);
                float floor = levelFloorHeight(level);
                model.surface(materials.dado, wall - side * 0.1f, floor, start, 0, 0, 1, end - start, 0, 1, 0, DADO_HEIGHT, -side, 0, 0);
                model.surface(materials.dadoCap, wall - side * 0.12f, floor + DADO_HEIGHT, start, 0, 0, 1, end - start, side, 0, 0, 0.12f, 0, 1, 0);
            }
            for (int bay = 0; bay < BAY_COUNT; bay++) {
                float start = bay * BAY_LENGTH + BAY_JOINT / 2f;
                float end = (bay + 1) * BAY_LENGTH - BAY_JOINT / 2f;
                // Over the highest floor the bay stands on, so no panel dips behind the dado.
                float bottom = floorHeightAt(end) + DADO_HEIGHT + PANEL_GAP;
                if (side > 0f && holdsTheExit(bay)) bottom = Math.max(bottom, EXIT_HEIGHT + 0.5f);
                float top = ROOM_HEIGHT - PANELS_END_BELOW_CEILING;
                float tierHeight = (top - bottom) / PANEL_TIERS;
                for (int tier = 0; tier < PANEL_TIERS; tier++) {
                    int fabric = (bay + tier) % 2 == 0 ? materials.panel : materials.panelDark;
                    sideWallPanel(model, fabric, side, start, end, bottom + tier * tierHeight, bottom + (tier + 1) * tierHeight - PANEL_GAP);
                }
            }
            for (int joint = 1; joint < BAY_COUNT; joint++) addPilaster(model, materials, side, joint);
        }
        addExit(model, materials);
    }

    static void addPilaster(Model model, Materials materials, float side, int joint) {
        float wall = side * ROOM_HALF_WIDTH;
        float depth = joint * BAY_LENGTH;
        float start = depth - PILASTER_WIDTH / 2f;
        // Over the highest floor it stands on, as the panels are.
        float floor = floorHeightAt(depth + PILASTER_WIDTH / 2f);
        float bottom = floor + DADO_HEIGHT;
        float height = ROOM_HEIGHT - SOFFIT_DROP - bottom;
        float face = wall - side * PILASTER_THICKNESS;
        model.surface(materials.slats, face, bottom, start, 0, 0, 1, PILASTER_WIDTH, 0, 1, 0, height, -side, 0, 0);
        model.surface(materials.slats, face, bottom, start, side, 0, 0, PILASTER_THICKNESS, 0, 1, 0, height, 0, 0, -1);
        model.surface(materials.slats, face, bottom, start + PILASTER_WIDTH, side, 0, 0, PILASTER_THICKNESS, 0, 1, 0, height, 0, 0, 1);
        if (Lighting.hasLightStrip(joint)) {
            float stripBottom = bottom + 0.3f;
            model.surface(materials.wallLight, face - side * 0.004f, stripBottom, depth - 0.025f, 0, 0, 1, 0.05f, 0, 1, 0, Lighting.LIGHT_STRIP_TOP - stripBottom, -side, 0, 0);
            return;
        }
        // The lamp on a dark plate, and the loudspeaker on its bracket above it.
        model.surface(materials.speaker, face - side * 0.004f, floor + SCONCE_HEIGHT - 0.32f, depth - 0.09f, 0, 0, 1, 0.18f, 0, 1, 0, 0.64f, -side, 0, 0);
        model.roundedBox(materials.lamp, face - side * 0.06f, floor + SCONCE_HEIGHT, depth, 0.05f, 0.22f, 0.06f, 0.04f, 0f, 0f, 0f);
        float speakerFace = face - side * 0.42f;
        model.roundedBox(materials.speaker, face - side * 0.05f, floor + SPEAKER_HEIGHT, depth, 0.05f, 0.10f, 0.08f, 0.02f, 0f, 0f, 0f);
        model.roundedBox(materials.speaker, face - side * 0.26f, floor + SPEAKER_HEIGHT, depth, 0.16f, 0.36f, 0.24f, 0.03f, 0f, 0f, 0f);
        model.surface(materials.speakerGrille, speakerFace - side * 0.004f, floor + SPEAKER_HEIGHT - 0.31f, depth - 0.19f, 0, 0, 1, 0.38f, 0, 1, 0, 0.62f, -side, 0, 0);
    }

    /** The way out: a door in its frame with a push bar, under a green sign. */
    static void addExit(Model model, Materials materials) {
        float wall = ROOM_HALF_WIDTH - 0.11f;
        float start = EXIT_DEPTH - EXIT_WIDTH / 2f;
        model.surface(materials.doorFrame, wall, 0, start - 0.08f, 0, 0, 1, EXIT_WIDTH + 0.16f, 0, 1, 0, EXIT_HEIGHT + 0.08f, -1, 0, 0);
        model.surface(materials.door, wall - 0.006f, 0, start, 0, 0, 1, EXIT_WIDTH, 0, 1, 0, EXIT_HEIGHT, -1, 0, 0);
        model.surface(materials.doorFrame, wall - 0.012f, 1.0f, start + 0.1f, 0, 0, 1, EXIT_WIDTH - 0.2f, 0, 1, 0, 0.05f, -1, 0, 0);
        model.roundedBox(materials.speaker, wall - 0.03f, EXIT_HEIGHT + 0.26f, EXIT_DEPTH, 0.03f, 0.11f, 0.26f, 0.01f, 0f, 0f, 0f);
        model.surface(materials.exitSign, wall - 0.065f, EXIT_HEIGHT + 0.19f, EXIT_DEPTH - 0.2f, 0, 0, 1, 0.4f, 0, 1, 0, 0.14f, -1, 0, 0);
    }

    static boolean holdsTheExit(int bay) {
        return bay * BAY_LENGTH < EXIT_DEPTH + EXIT_WIDTH / 2f && (bay + 1) * BAY_LENGTH > EXIT_DEPTH - EXIT_WIDTH / 2f;
    }

    /** A fabric panel standing off a side wall: its face and the four edges that give it thickness. */
    static void sideWallPanel(Model model, int material, float side, float start, float end, float bottom, float top) {
        float wall = side * ROOM_HALF_WIDTH;
        float face = wall - side * PANEL_THICKNESS;
        model.surface(material, face, bottom, start, 0, 0, 1, end - start, 0, 1, 0, top - bottom, -side, 0, 0);
        model.surface(material, face, top, start, 0, 0, 1, end - start, side, 0, 0, PANEL_THICKNESS, 0, 1, 0);
        model.surface(material, face, bottom, start, 0, 0, 1, end - start, side, 0, 0, PANEL_THICKNESS, 0, -1, 0);
        model.surface(material, face, bottom, start, side, 0, 0, PANEL_THICKNESS, 0, 1, 0, top - bottom, 0, 0, -1);
        model.surface(material, face, bottom, end, side, 0, 0, PANEL_THICKNESS, 0, 1, 0, top - bottom, 0, 0, 1);
    }

    /** Behind the audience: the same fabric in wide panels, loudspeakers, and the window of the projection booth. */
    static void addBackWall(Model model, Materials materials) {
        model.surface(materials.wallShadow, -ROOM_HALF_WIDTH, 0, ROOM_LENGTH, 1, 0, 0, 2 * ROOM_HALF_WIDTH, 0, 1, 0, ROOM_HEIGHT, 0, 0, -1);
        float lastFloor = levelFloorHeight(ROW_COUNT - 1);
        float face = ROOM_LENGTH - PANEL_THICKNESS;
        model.surface(materials.dado, -ROOM_HALF_WIDTH, lastFloor, ROOM_LENGTH - 0.1f, 1, 0, 0, 2 * ROOM_HALF_WIDTH, 0, 1, 0, DADO_HEIGHT, 0, 0, -1);
        float bottom = lastFloor + DADO_HEIGHT + PANEL_GAP;
        float panelWidth = 2 * ROOM_HALF_WIDTH / 4f;
        for (int panel = 0; panel < 4; panel++) {
            float left = -ROOM_HALF_WIDTH + panel * panelWidth + PANEL_GAP;
            int fabric = panel % 2 == 0 ? materials.panel : materials.panelDark;
            model.surface(fabric, left, bottom, face, 1, 0, 0, panelWidth - 2 * PANEL_GAP, 0, 1, 0, ROOM_HEIGHT - PANELS_END_BELOW_CEILING - bottom, 0, 0, -1);
        }
        for (float x : new float[] {-4f, 4f}) {
            float height = lastFloor + 2.9f;
            model.roundedBox(materials.speaker, x, height, face - 0.16f, 0.24f, 0.36f, 0.16f, 0.03f, 0f, 0f, 0f);
            model.surface(materials.speakerGrille, x - 0.19f, height - 0.31f, face - 0.325f, 1, 0, 0, 0.38f, 0, 1, 0, 0.62f, 0, 0, -1);
        }
        model.surface(materials.doorFrame, -0.5f, 8.3f, face - 0.005f, 1, 0, 0, 1.0f, 0, 1, 0, 0.5f, 0, 0, -1);
        model.surface(materials.projectionWindow, -0.38f, 8.4f, face - 0.012f, 1, 0, 0, 0.76f, 0, 1, 0, 0.3f, 0, 0, -1);
    }

    /**
     * A dark tiled ceiling with a row of spots in every bay over the seats, each in a black
     * trim, and a soffit along each side wall with a line of light along its lip.
     */
    static void addCeiling(Model model, Materials materials) {
        model.surface(materials.ceiling, -ROOM_HALF_WIDTH, ROOM_HEIGHT, 0, 1, 0, 0, 2 * ROOM_HALF_WIDTH, 0, 0, 1, ROOM_LENGTH, 0, -1, 0);
        for (float[] spot : Lighting.ceilingSpots()) {
            model.surface(materials.spotTrim, spot[0] - 0.16f, ROOM_HEIGHT - 0.004f, spot[2] - 0.16f, 1, 0, 0, 0.32f, 0, 0, 1, 0.32f, 0, -1, 0);
            model.surface(materials.spot, spot[0] - 0.08f, ROOM_HEIGHT - 0.008f, spot[2] - 0.08f, 1, 0, 0, 0.16f, 0, 0, 1, 0.16f, 0, -1, 0);
        }
        float underside = ROOM_HEIGHT - SOFFIT_DROP;
        for (float side : new float[] {-1f, 1f}) {
            float lip = side * (ROOM_HALF_WIDTH - SOFFIT_WIDTH);
            model.surface(materials.soffit, Math.min(lip, side * ROOM_HALF_WIDTH), underside, 0, 1, 0, 0, SOFFIT_WIDTH, 0, 0, 1, ROOM_LENGTH, 0, -1, 0);
            model.surface(materials.soffit, lip, underside, 0, 0, 0, 1, ROOM_LENGTH, 0, 1, 0, SOFFIT_DROP, -side, 0, 0);
            model.surface(materials.coveLight, lip - side * 0.004f, underside + 0.05f, 0.4f, 0, 0, 1, ROOM_LENGTH - 0.8f, 0, 1, 0, 0.025f, -side, 0, 0);
        }
    }

    /**
     * The wall behind the screen, lined in dark ribbed carpet so the picture is framed in black;
     * the screen itself, dark until a film lights it; drapes at its sides and a carpeted pelmet
     * over it; a low stage in the carpet of the floor.
     */
    static void addScreenSurround(Model model, Materials materials) {
        model.surface(materials.masking, -ROOM_HALF_WIDTH, 0, 0, 1, 0, 0, 2 * ROOM_HALF_WIDTH, 0, 1, 0, ROOM_HEIGHT, 0, 0, 1);
        // A flat screen is one sheet; a curved one is cut into upright strips along its circle.
        int strips = SCREEN_CURVE_RADIUS > 0f ? 28 : 1;
        for (int strip = 0; strip < strips; strip++) {
            float left = -SCREEN_WIDTH / 2f + SCREEN_WIDTH * strip / strips;
            float right = -SCREEN_WIDTH / 2f + SCREEN_WIDTH * (strip + 1) / strips;
            float leftDepth = screenDepthAt(left), rightDepth = screenDepthAt(right);
            float length = (float) Math.hypot(right - left, rightDepth - leftDepth);
            float alongX = (right - left) / length, alongDepth = (rightDepth - leftDepth) / length;
            model.surface(materials.screen, left, SCREEN_BOTTOM, leftDepth, alongX, 0, alongDepth, length, 0, 1, 0, SCREEN_HEIGHT, -alongDepth, 0, alongX);
        }
        float screenEdge = SCREEN_WIDTH / 2f + 0.1f;
        addDrape(model, materials.drape, -ROOM_HALF_WIDTH + 0.02f, -screenEdge);
        addDrape(model, materials.drape, screenEdge, ROOM_HALF_WIDTH - 0.02f);
        float pelmetBottom = SCREEN_BOTTOM + SCREEN_HEIGHT + 0.15f;
        model.roundedBox(materials.pelmet, 0f, (pelmetBottom + ROOM_HEIGHT) / 2f, 0.20f, ROOM_HALF_WIDTH, (ROOM_HEIGHT - pelmetBottom) / 2f, 0.12f, 0.05f, 0f, 0f, 0f);
        model.roundedBox(materials.stage, 0f, STAGE_HEIGHT / 2f, STAGE_DEPTH / 2f, ROOM_HALF_WIDTH, STAGE_HEIGHT / 2f, STAGE_DEPTH / 2f, 0.06f, 0f, 0f, 0f);
        model.surface(materials.stepLight, -ROOM_HALF_WIDTH + 0.3f, STAGE_HEIGHT + 0.004f, STAGE_DEPTH - 0.1f, 1, 0, 0, 2 * ROOM_HALF_WIDTH - 0.6f, 0, 0, 1, 0.025f, 0, 1, 0);
    }

    /** A drape from the stage to the ceiling, hanging in folds that the painted light picks out. */
    static void addDrape(Model model, int material, float fromX, float toX) {
        int folds = 8;
        for (int fold = 0; fold < folds; fold++) {
            float left = fromX + (toX - fromX) * fold / folds;
            float right = fromX + (toX - fromX) * (fold + 1) / folds;
            float leftDepth = fold % 2 == 0 ? DRAPE_NEAR_WALL : DRAPE_FAR_FROM_WALL;
            float rightDepth = fold % 2 == 0 ? DRAPE_FAR_FROM_WALL : DRAPE_NEAR_WALL;
            float length = (float) Math.hypot(right - left, rightDepth - leftDepth);
            float alongX = (right - left) / length, alongDepth = (rightDepth - leftDepth) / length;
            model.surface(material, left, STAGE_HEIGHT, leftDepth, alongX, 0, alongDepth, length, 0, 1, 0, ROOM_HEIGHT - STAGE_HEIGHT, -alongDepth, 0, alongX);
        }
    }

    /** How far in front of the screen wall the screen is at [x]: its sides come forward when it is curved. */
    static float screenDepthAt(float x) {
        float clearOfTheWall = 0.02f;
        if (SCREEN_CURVE_RADIUS <= 0f) return clearOfTheWall;
        float middle = (float) Math.sqrt(SCREEN_CURVE_RADIUS * SCREEN_CURVE_RADIUS - x * x);
        return clearOfTheWall + SCREEN_CURVE_RADIUS - middle;
    }

    /**
     * Rows of dark leather armchairs: a deep cushion and a tall reclined back with a headrest,
     * hung between wide shared armrests with a cup holder at the front of each. Dark on purpose:
     * the rows in front sit under the picture for the whole film.
     */
    static void addSeats(Model model, Materials materials) {
        // The face of an armrest that lies on the floor is never seen. The cushions hang in the
        // open and keep every face: one left off shows the hollow inside from some angle.
        Set<Face> restsOnSomething = EnumSet.of(Face.Bottom);
        Set<Face> everyFace = EnumSet.noneOf(Face.class);
        for (int row = 0; row < ROW_COUNT; row++) {
            float floor = rowFloorHeight(row);
            float depth = rowDepth(row);
            float firstSeatX = -(SEATS_PER_ROW - 1) / 2f * SEAT_PITCH;
            float hinge = floor + 0.46f;
            for (int seat = 0; seat < SEATS_PER_ROW; seat++) {
                float x = firstSeatX + seat * SEAT_PITCH;
                Detail upholstery = isSeenUpClose(row, seat) ? Detail.Padded : Detail.Rounded;
                // The cushions reach a little into the armrests and into each other: a gap of a
                // finger between two of them shows the dark behind as a slit that moves with the head.
                model.box(materials.leather, x, floor + 0.40f, depth - 0.05f, 0.305f, 0.11f, 0.31f, 0.10f, 0f, 0f, 0f, upholstery, everyFace);
                // The back runs down behind the seat cushion, closing the groove where the two meet.
                model.box(materials.leather, x, floor + 0.74f, depth + 0.30f, 0.305f, 0.50f, 0.10f, 0.095f, SEAT_RECLINE_RADIANS, hinge, depth + 0.30f, upholstery, everyFace);
                // Overlaps the top of the back, so no gap shows between the two cushions.
                model.box(materials.leather, x, floor + 1.22f, depth + 0.28f, 0.23f, 0.13f, 0.095f, 0.09f, SEAT_RECLINE_RADIANS, hinge, depth + 0.30f, upholstery, everyFace);
            }
            for (int gap = 0; gap <= SEATS_PER_ROW; gap++) {
                float x = firstSeatX + (gap - 0.5f) * SEAT_PITCH;
                float armTop = floor + 0.66f;
                model.box(materials.leatherDark, x, armTop - 0.33f, depth - 0.02f, 0.10f, 0.33f, 0.34f, 0.06f, 0f, 0f, 0f, Detail.Rounded, restsOnSomething);
                // A cup holder: a metal rim round a dark well, both lying on the armrest.
                model.disc(materials.cupRim, x, armTop + 0.002f, depth - 0.24f, 0.058f);
                model.disc(materials.cupWell, x, armTop + 0.004f, depth - 0.24f, 0.044f);
                boolean endsTheRow = gap == 0 || gap == SEATS_PER_ROW;
                if (!endsTheRow) continue;
                // A small light low on the end of each row, facing the aisle.
                float outwards = gap == 0 ? -1f : 1f;
                model.surface(materials.stepLight, x + outwards * 0.102f, floor + 0.16f, depth - 0.12f, 0, 0, 1, 0.10f, 0, 1, 0, 0.04f, outwards, 0, 0);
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

    static final float LEATHER_TILES_PER_METER = 6f;

    static class Materials {
        final int carpet, riser, wallShadow, dado, dadoCap, slats, panel, panelDark, ceiling, soffit, masking, pelmet, screen, stage, drape;
        final int leather, leatherDark, cupRim, cupWell, speaker, speakerGrille, door, doorFrame, spotTrim;
        final int stepLight, wallLight, coveLight, lamp, spot, projectionWindow, exitSign;

        Materials(Model model) {
            carpet = model.texturedMaterial("carpet", Textures.carpet(), 1f, 1f, 1f);
            riser = model.texturedMaterial("riser", Textures.carpet(), 0.5f, 0.5f, 0.5f);
            wallShadow = model.plainMaterial("wall-shadow", 0.02f, 0.02f, 0.024f);
            dado = model.texturedMaterial("dado", Textures.slats(), 0.7f, 0.7f, 0.7f);
            dadoCap = model.plainMaterial("dado-cap", 0.045f, 0.03f, 0.02f);
            slats = model.texturedMaterial("slats", Textures.slats(), 1f, 1f, 1f);
            panel = model.texturedMaterial("panel", Textures.fabric(), 1f, 1f, 1f);
            panelDark = model.texturedMaterial("panel-dark", Textures.fabric(), 0.72f, 0.72f, 0.72f);
            ceiling = model.texturedMaterial("ceiling", Textures.ceilingTile(), 1f, 1f, 1f);
            soffit = model.plainMaterial("soffit", 0.04f, 0.04f, 0.045f);
            masking = model.texturedMaterial("masking", Textures.wallCarpet(), 0.4f, 0.4f, 0.4f);
            pelmet = model.texturedMaterial("pelmet", Textures.wallCarpet(), 1f, 1f, 1f);
            screen = model.plainMaterial("screen", 0.03f, 0.03f, 0.033f);
            stage = model.texturedMaterial("stage", Textures.carpet(), 1f, 1f, 1f);
            drape = model.texturedMaterial("drape", Textures.drape(), 1f, 1f, 1f);
            // The hide as scanned is a mid brown; darkened, so the rows in front stay out of the film.
            leather = model.texturedMaterial("leather", Textures.leather(), 0.32f, 0.32f, 0.32f);
            leatherDark = model.texturedMaterial("leather-dark", Textures.leather(), 0.23f, 0.23f, 0.23f);
            // The scan covers a palm of hide: repeated every half metre its grain is that of an elephant.
            model.tileBoxes(leather, LEATHER_TILES_PER_METER);
            model.tileBoxes(leatherDark, LEATHER_TILES_PER_METER);
            cupRim = model.plainMaterial("cup-rim", 0.14f, 0.14f, 0.15f);
            cupWell = model.plainMaterial("cup-well", 0.01f, 0.01f, 0.01f);
            speaker = model.plainMaterial("speaker", 0.02f, 0.02f, 0.022f);
            speakerGrille = model.texturedMaterial("speaker-grille", Textures.grille(), 1f, 1f, 1f);
            door = model.plainMaterial("door", 0.045f, 0.045f, 0.05f);
            doorFrame = model.plainMaterial("door-frame", 0.10f, 0.10f, 0.105f);
            spotTrim = model.plainMaterial("spot-trim", 0.012f, 0.012f, 0.012f);
            stepLight = model.lampMaterial("step-light", 1.0f, 0.62f, 0.20f);
            wallLight = model.lampMaterial("wall-light", 1.0f, 0.70f, 0.38f);
            coveLight = model.lampMaterial("cove-light", 0.60f, 0.40f, 0.20f);
            lamp = model.lampMaterial("lamp", 0.95f, 0.66f, 0.36f);
            spot = model.lampMaterial("spot", 0.75f, 0.58f, 0.36f);
            projectionWindow = model.emissiveMaterial("projection-window", 0.30f, 0.34f, 0.42f);
            exitSign = model.emissiveMaterial("exit-sign", 0.10f, 0.80f, 0.28f);
        }
    }

    /** Small images that repeat without a seam. One texture unit covers [TILE_METERS] of surface. */
    static class Textures {
        static final int SIZE = 512;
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

        /** Beside this file: the Leather037 scan of ambientCG (public domain), at half its size. */
        static final String LEATHER_FOLDER = "androidApp/quest3d/leather/";

        // How strongly the grain of the hide is shaded. The scene has no light to rake across it.
        static final float GRAIN_DEPTH = 5f;

        /**
         * Brown leather, from a scan. Its colour map is nearly flat: what makes it leather is its
         * height map, turned here into the shading a light from the upper left would draw on it.
         */
        static byte[] leather() {
            BufferedImage color = read(LEATHER_FOLDER + "color.png");
            BufferedImage height = read(LEATHER_FOLDER + "height.png");
            return render((u, v) -> {
                int x = Math.floorMod(Math.round(u * SIZE), SIZE), y = Math.floorMod(Math.round(v * SIZE), SIZE);
                float slope = heightAt(height, x + 1, y) - heightAt(height, x - 1, y)
                    + heightAt(height, x, y + 1) - heightAt(height, x, y - 1);
                float light = Math.max(0.5f, Math.min(1.4f, 1f - GRAIN_DEPTH * slope));
                int rgb = color.getRGB(x, y);
                return new float[] {
                    ((rgb >> 16) & 0xFF) / 255f * light, ((rgb >> 8) & 0xFF) / 255f * light, (rgb & 0xFF) / 255f * light,
                };
            });
        }

        private static float heightAt(BufferedImage height, int x, int y) {
            return (height.getRGB(Math.floorMod(x, SIZE), Math.floorMod(y, SIZE)) & 0xFF) / 255f;
        }

        private static BufferedImage read(String path) {
            try {
                BufferedImage image = ImageIO.read(new File(path));
                if (image == null || image.getWidth() != SIZE || image.getHeight() != SIZE) {
                    throw new IllegalStateException(path + " must be a " + SIZE + " pixel square image");
                }
                return image;
            } catch (IOException error) {
                throw new IllegalStateException("Run from the repository root: " + path + " was not found", error);
            }
        }

        /** The ribbed carpet that lines the wall round the screen: graphite, in fine level cords. */
        static byte[] wallCarpet() {
            return render((u, v) -> {
                float cord = 0.5f + 0.5f * (float) Math.sin(v * Math.PI * 2 * 48);
                float tuft = noise(u, v, 256, 81) * 0.6f + noise(u, v, 128, 82) * 0.4f;
                float wear = noise(u, v, 9, 83);
                float light = 0.58f + 0.36f * cord + 0.34f * (tuft - 0.5f) + 0.22f * (wear - 0.5f);
                return new float[] {0.105f * light, 0.102f * light, 0.112f * light};
            });
        }

        /**
         * Acoustic wall fabric: a heathered charcoal weave with the odd lighter thread, wrapped
         * over half-metre modules whose joints show as fine dark lines.
         */
        static byte[] fabric() {
            return render((u, v) -> {
                float warp = 0.5f + 0.5f * (float) Math.sin(u * Math.PI * 2 * 96);
                float weft = 0.5f + 0.5f * (float) Math.sin(v * Math.PI * 2 * 96);
                float weave = warp * weft;
                float heather = noise(u, v, 180, 21) * 0.6f + noise(u, v, 40, 22) * 0.4f;
                float thread = noise(u * 1f, v, 200, 23) > 0.9f ? 1.35f : 1f;
                float jointU = Math.abs(fraction(u * 2f) - 0.5f), jointV = Math.abs(fraction(v * 2f) - 0.5f);
                float joint = jointU > 0.492f || jointV > 0.492f ? 0.45f : 1f;
                float light = (0.74f + 0.16f * weave + 0.30f * (heather - 0.5f)) * thread * joint;
                return new float[] {0.150f * light, 0.148f * light, 0.162f * light};
            });
        }

        /**
         * Acoustic slats: twelve upright strips of walnut to the metre, black felt between
         * them. The strips run along v; each is a little rounder at its edges and has its own tone.
         */
        static byte[] slats() {
            return render((u, v) -> {
                float across = fraction(u * 12f);
                if (across < 0.24f) return new float[] {0.012f, 0.011f, 0.010f};
                float onTheStrip = (across - 0.24f) / 0.76f;
                float rounding = (float) Math.pow(Math.sin(onTheStrip * Math.PI), 0.35);
                float tone = 0.82f + 0.36f * lattice((int) Math.floor(u * 12f), 0, 12, 41);
                float grain = noise(u * 6f % 1f, v * 0.5f % 1f, 64, 42) * 0.6f + noise(u, v, 200, 43) * 0.4f;
                float light = rounding * tone * (0.80f + 0.40f * (grain - 0.5f));
                return new float[] {0.215f * light, 0.118f * light, 0.066f * light};
            });
        }

        /** Carpet: a charcoal pile flecked with lighter yarn, under a trellis of small diamonds. */
        static byte[] carpet() {
            return render((u, v) -> {
                float pile = 0.74f + 0.44f * noise(u, v, 256, 31) + 0.18f * noise(u, v, 24, 32);
                float diamond = Math.abs(fraction(u * 4f) - 0.5f) + Math.abs(fraction(v * 4f) - 0.5f);
                boolean trellis = diamond > 0.30f && diamond < 0.345f;
                boolean knot = diamond < 0.05f;
                boolean fleck = noise(u, v, 160, 33) > 0.88f;
                float light = pile * (trellis ? 1.9f : knot ? 2.3f : 1f) * (fleck ? 1.5f : 1f);
                return new float[] {0.070f * light, 0.066f * light, 0.074f * light};
            });
        }

        /** Acoustic ceiling tile: dark and pin-holed, in a grid of half-metre tiles on black rails. */
        static byte[] ceilingTile() {
            return render((u, v) -> {
                float speckle = 0.82f + 0.30f * noise(u, v, 128, 61);
                float pinhole = noise(u, v, 256, 62) > 0.83f ? 0.55f : 1f;
                float jointU = Math.abs(fraction(u * 2f) - 0.5f), jointV = Math.abs(fraction(v * 2f) - 0.5f);
                float rail = jointU > 0.48f || jointV > 0.48f ? 0.30f : 1f;
                // A tile sags a hair towards its middle, which catches a little less light at its rim.
                float bevel = Math.max(jointU, jointV) > 0.455f ? 0.80f : 1f;
                float light = speckle * pinhole * rail * bevel;
                return new float[] {0.11f * light, 0.11f * light, 0.13f * light};
            });
        }

        /** The perforated steel front of a loudspeaker. */
        static byte[] grille() {
            return render((u, v) -> {
                float holeU = fraction(u * 48f) - 0.5f, holeV = fraction(v * 48f + (Math.floor(u * 48f) % 2 == 0 ? 0f : 0.5f)) - 0.5f;
                boolean hole = holeU * holeU + holeV * holeV < 0.09f;
                float light = hole ? 0.15f : 1f;
                return new float[] {0.055f * light, 0.055f * light, 0.06f * light};
            });
        }

        /** The heavy cloth of the drapes: almost black, its pile streaked along the fall of the folds. */
        static byte[] drape() {
            return render((u, v) -> {
                float streak = noise(u, v * 0.05f % 1f, 96, 71) * 0.6f + noise(u, v * 0.2f % 1f, 32, 72) * 0.4f;
                float nap = noise(u, v, 256, 73);
                float light = 0.70f + 0.50f * (streak - 0.5f) + 0.16f * (nap - 0.5f);
                return new float[] {0.105f * light, 0.024f * light, 0.032f * light};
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

        static float lattice(int x, int y, int cells, int seed) {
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

    /** What falls on a point of a surface that faces a given way, as red, green and blue from 0 to 1. */
    interface Light {
        float[] at(float x, float y, float depth, float nx, float ny, float nDepth);
    }

    /** The edge of the picture a part of the room takes its colour from: GlowRegion in ScreenGlow.kt. */
    enum Region {
        Left, Right, Top, Bottom;

        /**
         * Walls and drapes take the side they are on, the ceiling and the pelmet the top, all
         * else the bottom. The scene shows the model mirrored, its +x on the viewer's left.
         */
        static Region of(float x, float y, float depth) {
            boolean isOverTheScreen = depth < 0.5f && y > SCREEN_BOTTOM + SCREEN_HEIGHT;
            if (isOverTheScreen || y > ROOM_HEIGHT - SOFFIT_DROP - 0.05f) return Top;
            if (x > SCREEN_WIDTH / 2f) return Left;
            if (x < -SCREEN_WIDTH / 2f) return Right;
            return Bottom;
        }
    }

    /**
     * The light of the screen itself, when it shows white from edge to edge: how much of what
     * leaves the screen arrives at a point of a surface, by where the point is and how it faces
     * the screen. The player draws the room a second time with this painted in place of the
     * house lights, added over the first and tinted with the colours of the film: so the film
     * lights the seats, the steps and the folds of the drapes as it would in a real house.
     */
    static class ScreenLight implements Light {
        // The screen is cut into this many patches, each standing in for the light of its share.
        private static final int PATCHES_ACROSS = 7, PATCHES_UP = 4;

        // What the room throws back on itself: no surface in sight of the screen stays quite black.
        private static final float BOUNCE = 0.08f;

        @Override
        public float[] at(float x, float y, float depth, float nx, float ny, float nDepth) {
            float patchArea = SCREEN_WIDTH * SCREEN_HEIGHT / (PATCHES_ACROSS * PATCHES_UP);
            float arriving = 0f;
            for (int across = 0; across < PATCHES_ACROSS; across++) {
                for (int up = 0; up < PATCHES_UP; up++) {
                    float patchX = -SCREEN_WIDTH / 2f + SCREEN_WIDTH * (across + 0.5f) / PATCHES_ACROSS;
                    float patchY = SCREEN_BOTTOM + SCREEN_HEIGHT * (up + 0.5f) / PATCHES_UP;
                    float towardsX = patchX - x, towardsY = patchY - y, towardsDepth = screenDepthAt(patchX) - depth;
                    float distance = (float) Math.sqrt(towardsX * towardsX + towardsY * towardsY + towardsDepth * towardsDepth);
                    if (distance < 0.3f) continue;
                    float facing = (nx * towardsX + ny * towardsY + nDepth * towardsDepth) / distance;
                    // Wrapped a little, as a screen that large is a soft light.
                    float catching = Math.max(0f, (facing + 0.15f) / 1.15f);
                    // A screen sends most of its light straight ahead, little along its own wall.
                    float leaving = Math.max(0f, -towardsDepth / distance);
                    arriving += catching * leaving * patchArea / ((float) Math.PI * distance * distance);
                }
            }
            // The square root of what arrives: a real screen lights its house so faintly that,
            // drawn true, the far rows stay black. This keeps the shape of the light, which
            // surface it reaches and which it does not, and lifts its weakest parts into sight.
            float light = Math.min(1f, (float) Math.sqrt(arriving) + BOUNCE);
            return new float[] {light, light, light};
        }
    }

    /** The light every lamp of the room throws on a point of a surface, with no shadows. */
    static class Lighting implements Light {
        private static final float[] BASE = {0.040f, 0.038f, 0.045f};
        private static final float[] WARM = {1f, 0.82f, 0.64f};
        private static final float[] AMBER = {1f, 0.62f, 0.24f};
        private static final float[] SCREEN = {0.55f, 0.62f, 0.80f};

        static final float LIGHT_STRIP_TOP = ROOM_HEIGHT - SOFFIT_DROP - 0.35f;

        /** One lamp: where it is, its colour and strength, how far it reaches, how narrow a beam it throws down. */
        private record Lamp(float x, float y, float depth, float[] color, float strength, float reach, float downBeam) {}

        private final List<Lamp> lamps = new ArrayList<>();

        /** The joints between bays hold a strip of light and a lamp in turn. */
        static boolean hasLightStrip(int joint) {
            return joint % 2 == 1;
        }

        /** x, height, depth of each ceiling spot. */
        static List<float[]> ceilingSpots() {
            List<float[]> spots = new ArrayList<>();
            for (float depth = BAY_LENGTH * 1.5f; depth < ROOM_LENGTH - 0.5f; depth += BAY_LENGTH) {
                if (depth < FIRST_ROW_DEPTH - 1f) continue;
                for (float x = -6f; x <= 6f; x += 3f) spots.add(new float[] {x, ROOM_HEIGHT - 0.1f, depth});
            }
            return spots;
        }

        Lighting() {
            for (float side : new float[] {-1f, 1f}) {
                float x = side * (ROOM_HALF_WIDTH - PILASTER_THICKNESS - 0.3f);
                for (int joint = 1; joint < BAY_COUNT; joint++) {
                    float depth = joint * BAY_LENGTH;
                    float floor = floorHeightAt(depth + PILASTER_WIDTH / 2f);
                    if (!hasLightStrip(joint)) {
                        lamps.add(new Lamp(x, floor + SCONCE_HEIGHT, depth, WARM, 3.0f, 1.8f, 0f));
                        continue;
                    }
                    // A strip is a line of light: a lamp every metre of it stands in for the line.
                    for (float y = floor + DADO_HEIGHT + 0.6f; y < LIGHT_STRIP_TOP; y += 1f) {
                        lamps.add(new Lamp(x, y, depth, WARM, 1.0f, 1.3f, 0f));
                    }
                }
                // The line of light along the lip of the soffit, washing the top of the wall under it.
                float cove = side * (ROOM_HALF_WIDTH - SOFFIT_WIDTH - 0.2f);
                for (float depth = 1f; depth < ROOM_LENGTH; depth += 1.5f) {
                    lamps.add(new Lamp(cove, ROOM_HEIGHT - SOFFIT_DROP - 0.1f, depth, WARM, 0.5f, 1.5f, 0f));
                }
            }
            for (float[] spot : ceilingSpots()) lamps.add(new Lamp(spot[0], spot[1], spot[2], WARM, 1.25f, 3.4f, 3f));
            for (int row = 0; row < ROW_COUNT; row++) {
                // Just ahead of the edge of the step and above it, so both the tread and the riser catch it.
                for (float x = -ROOM_HALF_WIDTH + 0.8f; x < ROOM_HALF_WIDTH; x += 1.6f) {
                    lamps.add(new Lamp(x, rowFloorHeight(row) + 0.10f, stepStartDepth(row) - 0.06f, AMBER, 0.42f, 0.5f, 0f));
                }
            }
            for (float x = -ROOM_HALF_WIDTH + 0.8f; x < ROOM_HALF_WIDTH; x += 1.6f) {
                lamps.add(new Lamp(x, STAGE_HEIGHT + 0.10f, STAGE_DEPTH, AMBER, 0.35f, 0.5f, 0f));
            }
            lamps.add(new Lamp(ROOM_HALF_WIDTH - 0.4f, EXIT_HEIGHT + 0.2f, EXIT_DEPTH, new float[] {0.2f, 1f, 0.4f}, 0.5f, 0.9f, 0f));
            lamps.add(new Lamp(0f, SCREEN_BOTTOM + SCREEN_HEIGHT / 2f, 0.6f, SCREEN, 0.40f, 8f, 0f));
        }

        @Override
        public float[] at(float x, float y, float depth, float nx, float ny, float nDepth) {
            float[] light = BASE.clone();
            for (Lamp lamp : lamps) add(light, lamp, lamp.x - x, lamp.y - y, lamp.depth - depth, nx, ny, nDepth);
            float occlusion = cornerShade(x, y, depth);
            for (int channel = 0; channel < 3; channel++) light[channel] = Math.min(1f, light[channel] * occlusion);
            return light;
        }

        /** Adds one lamp. [towards] vectors point from the surface to the lamp. */
        private static void add(
            float[] light, Lamp lamp, float towardsX, float towardsY, float towardsDepth, float nx, float ny, float nDepth
        ) {
            float distance = (float) Math.sqrt(towardsX * towardsX + towardsY * towardsY + towardsDepth * towardsDepth);
            if (distance < 0.0001f) return;
            float facing = (nx * towardsX + ny * towardsY + nDepth * towardsDepth) / distance;
            // Wrapped: surfaces turned a little away still catch some light, as with a soft lamp.
            float wrapped = Math.max(0f, (facing + 0.3f) / 1.3f);
            float falloff = 1f / (1f + (distance / lamp.reach) * (distance / lamp.reach));
            // A positive down beam narrows the lamp into a beam pointing straight down.
            float beam = lamp.downBeam > 0f ? (float) Math.pow(Math.max(0f, towardsY / distance), lamp.downBeam) : 1f;
            float amount = lamp.strength * wrapped * falloff * beam;
            for (int channel = 0; channel < 3; channel++) light[channel] += lamp.color[channel] * amount;
        }

        /** Darkens surfaces where they meet another one: corners and edges of the room gather shade. */
        static float cornerShade(float x, float y, float depth) {
            float nearest = Float.MAX_VALUE;
            float[] distances = {
                ROOM_HALF_WIDTH - Math.abs(x), y - floorHeightAt(depth), ROOM_HEIGHT - y, depth, ROOM_LENGTH - depth,
            };
            for (float distance : distances) {
                // The surface the point is on, or a panel or pilaster just off it, is at no distance worth shading.
                if (distance > 0.2f) nearest = Math.min(nearest, distance);
            }
            float open = Math.min(1f, nearest / 0.9f);
            return 0.5f + 0.5f * open * open * (3f - 2f * open);
        }

        /**
         * Baked visibility/occlusion for real-time GPU screen light (stored in COLOR_0.a):
         * keeps room corners grounded and softly shadows lower seat cushions tucked behind the row ahead.
         */
        static float screenOcclusion(float x, float y, float depth) {
            float corner = 0.35f + 0.65f * cornerShade(x, y, depth);
            float seatShade = 1f;
            if (depth >= FIRST_ROW_DEPTH - 0.6f && Math.abs(x) < ROOM_HALF_WIDTH - 0.6f) {
                float heightAboveStep = y - floorHeightAt(depth);
                if (heightAboveStep < 0.85f) {
                    float t = Math.max(0f, Math.min(1f, heightAboveStep / 0.85f));
                    seatShade = 0.42f + 0.58f * t * t * (3f - 2f * t);
                }
            }
            return corner * seatShade;
        }
    }

    // ---------------------------------------------------------------- mesh and file

    /** Triangles grouped by material, written out as one glTF mesh with a primitive per material. */
    static class Model {
        private final Light lighting;
        private final float offTheSurface;
        private final Map<String, Integer> materialIndexByName = new LinkedHashMap<>();
        private final List<String> materialJson = new ArrayList<>();
        private final List<Boolean> materialIsLit = new ArrayList<>();
        private final List<float[]> materialColors = new ArrayList<>();
        private final List<Float> boxTilesPerMeter = new ArrayList<>();
        private final List<byte[]> images = new ArrayList<>();
        private final List<List<Float>> positions = new ArrayList<>();
        private final List<List<Float>> normals = new ArrayList<>();
        private final List<List<Float>> uvs = new ArrayList<>();
        private final List<List<Float>> colors = new ArrayList<>();
        private final List<List<Integer>> indices = new ArrayList<>();

        /** Every vertex is lit by [lighting] and pushed [offTheSurface] along the way its surface faces. */
        Model(Light lighting, float offTheSurface) {
            this.lighting = lighting;
            this.offTheSurface = offTheSurface;
        }

        int texturedMaterial(String name, byte[] png, float red, float green, float blue) {
            images.add(png);
            String texture = String.format(Locale.ROOT, "\"baseColorTexture\":{\"index\":%d},", images.size() - 1);
            return material(name, true, new float[] {red, green, blue}, texture);
        }

        int plainMaterial(String name, float red, float green, float blue) {
            return material(name, true, new float[] {red, green, blue}, "");
        }

        /**
         * A lamp of the room: its own colour, untouched by the painted light, but dimmed with
         * the house lights like everything they light.
         */
        int lampMaterial(String name, float red, float green, float blue) {
            return material(name, false, new float[] {red, green, blue}, "");
        }

        /** As a lamp, for one of those the player never dims: its name must be in ALWAYS_LIT. */
        int emissiveMaterial(String name, float red, float green, float blue) {
            if (!ALWAYS_LIT.contains(name)) throw new IllegalArgumentException(name + " is not in ALWAYS_LIT");
            return material(name, false, new float[] {red, green, blue}, "");
        }

        /** How many times the texture of a material repeats along a metre of a box. */
        void tileBoxes(int material, float tilesPerMeter) {
            boxTilesPerMeter.set(material, tilesPerMeter);
        }

        /** The colour of a material goes into its vertices, so the file holds only its name and its texture. */
        private int material(String name, boolean isLit, float[] color, String textureJson) {
            materialIndexByName.put(name, materialJson.size());
            materialJson.add("{\"name\":\"" + name + "\",\"pbrMetallicRoughness\":{" + textureJson
                + "\"metallicFactor\":0.0,\"roughnessFactor\":1.0},\"doubleSided\":true}");
            materialIsLit.add(isLit);
            materialColors.add(color);
            boxTilesPerMeter.add(2f);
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

        /** A flat round patch lying face up, centred on (cx, cy, cDepth). */
        void disc(int material, float cx, float cy, float cDepth, float radius) {
            int sides = 16;
            int first = vertexCount(material);
            vertex(material, cx, cy, cDepth, 0f, 1f, 0f, 0.5f, 0.5f);
            for (int side = 0; side < sides; side++) {
                double angle = 2 * Math.PI * side / sides;
                vertex(material, cx + radius * (float) Math.cos(angle), cy, cDepth + radius * (float) Math.sin(angle), 0f, 1f, 0f, 0.5f, 0.5f);
            }
            List<Integer> materialIndices = indices.get(material);
            for (int side = 0; side < sides; side++) {
                materialIndices.add(first);
                materialIndices.add(first + 1 + side);
                materialIndices.add(first + 1 + (side + 1) % sides);
            }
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
                                local[uAxis] * boxTilesPerMeter.get(material), local[vAxis] * boxTilesPerMeter.get(material));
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
            boolean isLit = materialIsLit.get(material);
            float[] light = isLit ? lighting.at(x, y, depth, nx, ny, nDepth) : new float[] {1f, 1f, 1f};
            float occlusion = isLit ? Lighting.screenOcclusion(x, y, depth) : 0f;
            // Depth becomes -z: see the note on coordinates at the top of the file.
            addAll(positions.get(material), x + nx * offTheSurface, y + ny * offTheSurface, -(depth + nDepth * offTheSurface));
            addAll(normals.get(material), nx, ny, -nDepth);
            addAll(uvs.get(material), u, v);
            float[] color = materialColors.get(material);
            addAll(colors.get(material), light[0] * color[0], light[1] * color[1], light[2] * color[2], occlusion);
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
            GlbWriter writer = new GlbWriter();
            for (int material = 0; material < materialJson.size(); material++) {
                if (vertexCount(material) == 0) continue;
                writer.primitive(positions.get(material), normals.get(material), uvs.get(material), colors.get(material), indices.get(material), material);
            }
            return writer.finish(materialJson, images);
        }

        // A triangle that catches less of the screen's light than this is left out of the shell.
        private static final float DARKEST_WORTH_DRAWING = 0.004f;

        /**
         * The part of the model that takes its colour from one edge of the picture, as the shell
         * of light of [ScreenLight]. A file to each edge: the player tints a whole file at a time.
         * Lamps light themselves and take no part.
         */
        byte[] toShellGlb(Region region) throws IOException {
            GlbWriter writer = new GlbWriter();
            List<String> shellMaterials = new ArrayList<>();
            List<byte[]> shellImages = new ArrayList<>();
            for (int material = 0; material < materialJson.size(); material++) {
                if (!materialIsLit.get(material)) continue;
                Part part = partOf(material, region);
                if (part.indices.isEmpty()) continue;
                writer.primitive(part.positions, part.normals, part.uvs, part.colors, part.indices, shellMaterials.size());
                shellMaterials.add(withItsImageIn(materialJson.get(material), shellImages));
            }
            return writer.finish(shellMaterials, shellImages);
        }

        private static final java.util.regex.Pattern TEXTURE_INDEX = java.util.regex.Pattern.compile("\\{\"index\":(\\d+)\\}");

        /** The material pointing at its image in [kept], to which the image is added: a file carries only those it uses. */
        private String withItsImageIn(String material, List<byte[]> kept) {
            java.util.regex.Matcher texture = TEXTURE_INDEX.matcher(material);
            if (!texture.find()) return material;
            kept.add(images.get(Integer.parseInt(texture.group(1))));
            return texture.replaceFirst("{\"index\":" + (kept.size() - 1) + "}");
        }

        /** The triangles of a material that belong to an edge of the picture and are worth drawing. */
        private Part partOf(int material, Region region) {
            Part part = new Part();
            Map<Integer, Integer> moved = new HashMap<>();
            List<Integer> all = indices.get(material);
            List<Float> position = positions.get(material), color = colors.get(material);
            for (int triangle = 0; triangle < all.size(); triangle += 3) {
                int[] corners = {all.get(triangle), all.get(triangle + 1), all.get(triangle + 2)};
                float light = 0f, x = 0f, y = 0f, z = 0f;
                for (int corner : corners) {
                    light = Math.max(light, color.get(corner * 3));
                    x += position.get(corner * 3) / 3f;
                    y += position.get(corner * 3 + 1) / 3f;
                    z += position.get(corner * 3 + 2) / 3f;
                }
                // Depth was written as -z: see the note on coordinates at the top of the file.
                if (light < DARKEST_WORTH_DRAWING || Region.of(x, y, -z) != region) continue;
                for (int corner : corners) {
                    part.indices.add(moved.computeIfAbsent(corner, old -> part.take(material, old)));
                }
            }
            return part;
        }

        /** Some of the triangles of a material, with the vertices they use and no others. */
        private class Part {
            final List<Float> positions = new ArrayList<>(), normals = new ArrayList<>(), uvs = new ArrayList<>(), colors = new ArrayList<>();
            final List<Integer> indices = new ArrayList<>();

            int take(int material, int vertex) {
                positions.addAll(Model.this.positions.get(material).subList(vertex * 3, vertex * 3 + 3));
                normals.addAll(Model.this.normals.get(material).subList(vertex * 3, vertex * 3 + 3));
                uvs.addAll(Model.this.uvs.get(material).subList(vertex * 2, vertex * 2 + 2));
                colors.addAll(Model.this.colors.get(material).subList(vertex * 3, vertex * 3 + 3));
                return positions.size() / 3 - 1;
            }
        }

        /** Gathers primitives into the binary chunk and the JSON of a .glb with one mesh. */
        private static class GlbWriter {
            private final ByteArrayOutputStream binary = new ByteArrayOutputStream();
            private final List<String> bufferViews = new ArrayList<>();
            private final List<String> accessors = new ArrayList<>();
            private final List<String> primitives = new ArrayList<>();
            private int triangles = 0;

            void primitive(
                List<Float> positions, List<Float> normals, List<Float> uvs, List<Float> colors, List<Integer> indices, int material
            ) throws IOException {
                int vertexCount = positions.size() / 3;
                float[] bounds = boundsOf(positions);
                int position = accessors.size();
                accessors.add(String.format(Locale.ROOT,
                    "{\"bufferView\":%d,\"componentType\":5126,\"count\":%d,\"type\":\"VEC3\",\"min\":[%f,%f,%f],\"max\":[%f,%f,%f]}",
                    view(bufferViews, binary, floatBytes(positions), 34962), vertexCount,
                    bounds[0], bounds[1], bounds[2], bounds[3], bounds[4], bounds[5]));
                accessors.add(floatAccessor(view(bufferViews, binary, floatBytes(normals), 34962), vertexCount, "VEC3"));
                accessors.add(floatAccessor(view(bufferViews, binary, floatBytes(uvs), 34962), vertexCount, "VEC2"));
                accessors.add(floatAccessor(view(bufferViews, binary, floatBytes(colors), 34962), vertexCount, "VEC4"));
                accessors.add(String.format(Locale.ROOT,
                    "{\"bufferView\":%d,\"componentType\":5125,\"count\":%d,\"type\":\"SCALAR\"}",
                    view(bufferViews, binary, intBytes(indices), 34963), indices.size()));
                primitives.add(String.format(Locale.ROOT,
                    "{\"attributes\":{\"POSITION\":%d,\"NORMAL\":%d,\"TEXCOORD_0\":%d,\"COLOR_0\":%d},\"indices\":%d,\"material\":%d,\"mode\":4}",
                    position, position + 1, position + 2, position + 3, position + 4, material));
                triangles += indices.size() / 3;
            }

            byte[] finish(List<String> materials, List<byte[]> images) throws IOException {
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
                    + "\"materials\":[" + String.join(",", materials) + "],"
                    + "\"samplers\":[{\"magFilter\":9729,\"minFilter\":9987,\"wrapS\":10497,\"wrapT\":10497}],"
                    + "\"images\":[" + String.join(",", imageJson) + "],"
                    + "\"textures\":[" + String.join(",", textureJson) + "],"
                    + "\"accessors\":[" + String.join(",", accessors) + "],"
                    + "\"bufferViews\":[" + String.join(",", bufferViews) + "],"
                    + "\"buffers\":[{\"byteLength\":" + binary.size() + "}]}";
                System.out.println("  " + primitives.size() + " primitives, " + triangles + " triangles");
                return glbContainer(json, binary.toByteArray());
            }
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
