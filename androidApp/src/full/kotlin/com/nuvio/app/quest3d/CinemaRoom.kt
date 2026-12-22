package com.nuvio.app.quest3d

import androidx.annotation.StringRes
import com.meta.spatial.core.Pose
import com.meta.spatial.core.Vector3
import com.nuvio.android.R

/*
 * The rooms the immersive player can sit the viewer in.
 *
 * Scene space, the same for every room: the screen hangs on the plane z = 0, centred on x = 0,
 * and the audience sits at negative z, facing +z, over a floor that starts at y = 0.
 *
 * The cinema comes from androidApp/quest3d/GenerateCinemaRoom.java and the measurements here
 * mirror that file: change both. The loft is a model by someone else, fitted to the scene by
 * androidApp/quest3d/adapt_loft.py, which says where its numbers come from.
 */

internal const val ROOM_HALF_WIDTH_METERS = 8f
internal const val ROOM_HEIGHT_METERS = 10f

// The screen of the cinema. Every film panel is registered at this size and stretched from it.
internal const val SCREEN_WIDTH_METERS = 14f
internal const val SCREEN_HEIGHT_METERS = 7.875f
internal const val SCREEN_BOTTOM_METERS = 0.9f

// A soffit runs under the ceiling along each side wall.
internal const val SOFFIT_WIDTH_METERS = 0.7f
internal const val SOFFIT_DROP_METERS = 0.4f

/** The drapes and the pelmet round the screen stand this far off the screen wall. */
internal const val SCREEN_SURROUND_DEPTH_METERS = 0.34f

// The video hangs just off the wall, and the player UI just off the video, so neither z-fights
// with what is behind it and subtitles never fall behind the picture. Both as shares of the width
// of the screen: what goes unnoticed on a cinema screen leaves a television floating off its wall.
private const val VIDEO_OFF_THE_WALL_PER_WIDTH = 0.004f
private const val OVERLAY_OFF_THE_WALL_PER_WIDTH = 0.0115f

// The television of the loft, as androidApp/quest3d/adapt_loft.py hangs it.
internal const val LOFT_SCREEN_WIDTH_METERS = 4f
internal const val LOFT_SCREEN_CENTER_METERS = 1.5f

// A steep, stadium-style rake: each row sees well over the heads of the one in front.
private const val FIRST_ROW_DEPTH_METERS = 4.5f
private const val FIRST_ROW_FLOOR_METERS = 0.3f
private const val ROW_PITCH_METERS = 1.5f
private const val ROW_RISE_METERS = 0.75f

// The viewer's eyes are put here whatever their real height: someone lying on a sofa, or whose
// headset has the floor wrong, would otherwise watch from inside the seat.
private const val SEATED_EYE_HEIGHT_METERS = 1.15f

/** Each step starts this far ahead of its seats; before the first one the floor is flat. */
private const val LEG_ROOM_METERS = 0.8f
internal const val FRONT_FLOOR_LENGTH_METERS = FIRST_ROW_DEPTH_METERS - LEG_ROOM_METERS

/**
 * How far from the screen the viewer sits. The screen never changes size; sitting closer makes
 * it fill more of the view, exactly as in a real room. Each [Room] says which of them it has, and where.
 */
internal enum class CinemaSeat(@StringRes val labelRes: Int) {
    Front(R.string.quest3d_seat_front),
    Middle(R.string.quest3d_seat_middle),
    Back(R.string.quest3d_seat_back),
}

/**
 * A room with a screen on its wall. [seatFloors] are the floor points under the viewer, for the
 * seats the room has: a room with one sofa facing its screen has one seat.
 */
internal class Room(
    /** Null for a room with nothing in it but its screen. */
    val modelUri: String?,
    val screen: ScreenPlacement,
    private val seatFloors: Map<CinemaSeat, Vector3>,
    /**
     * True for the procedural cinema whose vertex colours carry baked house lights rather than
     * raw material albedo; false for generic/third-party glTF rooms such as the loft.
     */
    val usesBakedHouseLight: Boolean = false,
) {
    val hasLightFromItsScreen: Boolean get() = modelUri != null

    fun has(seat: CinemaSeat): Boolean = seat in seatFloors

    /** The seat asked for, or where the room does not have it, the one it has. */
    fun seatNearest(seat: CinemaSeat): CinemaSeat = if (has(seat)) seat else seatFloors.keys.first()

    fun floorUnder(seat: CinemaSeat): Vector3 = seatFloors.getValue(seatNearest(seat))

    /** Where the eyes of someone sitting in the seat are. */
    fun eyesIn(seat: CinemaSeat): Vector3 = floorUnder(seat).let { Vector3(it.x, it.y + SEATED_EYE_HEIGHT_METERS, it.z) }
}

/** A 16:9 screen of this width on the screen wall, its centre this high above the floor. */
private fun screenOnTheWall(widthMeters: Float, centerHeightMeters: Float): ScreenPlacement =
    ScreenPlacement(
        videoPose = Pose(Vector3(0f, centerHeightMeters, -widthMeters * VIDEO_OFF_THE_WALL_PER_WIDTH)),
        overlayPose = Pose(Vector3(0f, centerHeightMeters, -widthMeters * OVERLAY_OFF_THE_WALL_PER_WIDTH)),
        widthMeters = widthMeters,
        heightMeters = widthMeters * 9f / 16f,
    )

/** The centre seats of the three rows of the cinema a viewer can sit in, each on its row's step. */
private val CINEMA_SEAT_FLOORS = mapOf(
    CinemaSeat.Front to cinemaRowFloor(3),
    CinemaSeat.Middle to cinemaRowFloor(5),
    CinemaSeat.Back to cinemaRowFloor(7),
)

/** The centre seat of a row of the cinema, on that row's step. */
private fun cinemaRowFloor(row: Int): Vector3 =
    Vector3(0f, FIRST_ROW_FLOOR_METERS + row * ROW_RISE_METERS, -(FIRST_ROW_DEPTH_METERS + row * ROW_PITCH_METERS))

/**
 * The large-format cinema. Its seats are the rows whose eye level is close to the centre of the
 * screen: about 7 degrees up from the front one, 2 down from the middle, 7 down from the back.
 */
internal val CINEMA_ROOM = Room(
    modelUri = "apk:///quest3d/cinema_room.glb",
    screen = screenOnTheWall(SCREEN_WIDTH_METERS, SCREEN_BOTTOM_METERS + SCREEN_HEIGHT_METERS / 2f),
    seatFloors = CINEMA_SEAT_FLOORS,
    usesBakedHouseLight = true,
)

/** Nothing but the screen of the cinema, in the dark, seen from the same three rows. */
internal val VOID = Room(
    modelUri = null,
    screen = CINEMA_ROOM.screen,
    seatFloors = CINEMA_SEAT_FLOORS,
)

/**
 * A loft with paper screens down one side. Its television hangs on the wall facing the sofa,
 * which is its one seat: there is nowhere else in the room to sit facing the screen. The sofa
 * is a low one, so the floor under it is counted a little lower.
 */
internal val LOFT = Room(
    modelUri = "apk:///quest3d/loft.glb",
    screen = screenOnTheWall(LOFT_SCREEN_WIDTH_METERS, LOFT_SCREEN_CENTER_METERS),
    seatFloors = mapOf(
        CinemaSeat.Front to Vector3(0f, -0.05f, -3.6f),
        CinemaSeat.Back to Vector3(0f, -0.05f, -5.0f),
    ),
)
