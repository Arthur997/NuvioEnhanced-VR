package com.nuvio.app.quest3d

import androidx.annotation.StringRes
import com.meta.spatial.core.Vector3
import com.nuvio.android.R

/*
 * The cinema room the immersive player sits in. The model comes from
 * androidApp/quest3d/GenerateCinemaRoom.java, and the measurements here mirror that file: change both.
 *
 * Scene space: the screen wall is the plane z = 0 and the audience sits at negative z, facing +z.
 */

internal const val CINEMA_ROOM_MODEL_URI = "apk:///quest3d/cinema_room.glb"

internal const val ROOM_HALF_WIDTH_METERS = 8f
internal const val ROOM_HEIGHT_METERS = 9f

internal const val SCREEN_WIDTH_METERS = 12f
internal const val SCREEN_HEIGHT_METERS = 6.75f
private const val SCREEN_BOTTOM_METERS = 0.6f

// The video hangs just off the wall, and the player UI just off the video, so neither z-fights
// with what is behind it and subtitles never fall behind the picture.
private const val VIDEO_DISTANCE_FROM_WALL_METERS = 0.06f
private const val OVERLAY_DISTANCE_FROM_WALL_METERS = 0.16f

// A steep, stadium-style rake: each row sees well over the heads of the one in front.
private const val FIRST_ROW_DEPTH_METERS = 4.5f
private const val FIRST_ROW_FLOOR_METERS = 0.3f
private const val ROW_PITCH_METERS = 1.5f
private const val ROW_RISE_METERS = 0.62f

// The viewer's eyes are put here whatever their real height: someone lying on a sofa, or whose
// headset has the floor wrong, would otherwise watch from inside the seat.
private const val SEATED_EYE_HEIGHT_METERS = 1.15f

/** Each step starts this far ahead of its seats; before the first one the floor is flat. */
private const val LEG_ROOM_METERS = 0.8f
internal const val FRONT_FLOOR_LENGTH_METERS = FIRST_ROW_DEPTH_METERS - LEG_ROOM_METERS

private const val SCREEN_CENTER_HEIGHT_METERS = SCREEN_BOTTOM_METERS + SCREEN_HEIGHT_METERS / 2f

internal val VIDEO_PANEL_POSITION = Vector3(0f, SCREEN_CENTER_HEIGHT_METERS, -VIDEO_DISTANCE_FROM_WALL_METERS)
internal val OVERLAY_PANEL_POSITION = Vector3(0f, SCREEN_CENTER_HEIGHT_METERS, -OVERLAY_DISTANCE_FROM_WALL_METERS)

/**
 * Where the viewer sits. The screen never changes size; sitting closer makes it fill more of
 * the view, exactly as in a real room.
 *
 * The three rows are the ones whose eye level is close to the centre of the screen, so none of
 * them asks the viewer to look up: about 4 degrees up from the front one, 3 down from the
 * middle, 7 down from the back.
 */
internal enum class CinemaSeat(@StringRes val labelRes: Int, private val row: Int, val showsRoom: Boolean) {
    Front(R.string.quest3d_seat_front, row = 3, showsRoom = true),
    Middle(R.string.quest3d_seat_middle, row = 5, showsRoom = true),
    Back(R.string.quest3d_seat_back, row = 7, showsRoom = true),

    /** The middle seat with the room hidden: only the screen, in the dark. */
    ScreenOnly(R.string.quest3d_seat_screen_only, row = 5, showsRoom = false),
    ;

    /** Where the eyes of someone sitting in the seat are. */
    val eyePosition: Vector3
        get() = Vector3(floorPosition.x, floorPosition.y + SEATED_EYE_HEIGHT_METERS, floorPosition.z)

    /** Floor point under the viewer: the centre seat of the row, on that row's step. */
    val floorPosition: Vector3
        get() = Vector3(
            0f,
            FIRST_ROW_FLOOR_METERS + row * ROW_RISE_METERS,
            -(FIRST_ROW_DEPTH_METERS + row * ROW_PITCH_METERS),
        )
}
