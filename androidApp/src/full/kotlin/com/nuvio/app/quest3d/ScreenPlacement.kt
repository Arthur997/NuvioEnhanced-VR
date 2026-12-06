package com.nuvio.app.quest3d

import androidx.annotation.StringRes
import com.meta.spatial.core.Pose
import com.meta.spatial.core.Quaternion
import com.meta.spatial.core.Vector3
import com.nuvio.android.R
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** What surrounds the viewer. */
internal enum class Surroundings(@StringRes val labelRes: Int) {
    /** The cinema room, with the film on its screen wall. */
    Cinema(R.string.quest3d_surroundings_cinema),

    /** The viewer's real room, seen through the headset cameras, with the film on a floating screen. */
    Passthrough(R.string.quest3d_surroundings_passthrough),
}

/** Where a screen hangs, and the largest picture it can hold. */
internal class ScreenPlacement(
    val videoPose: Pose,
    /** The player UI hangs just in front of the video, so it never falls behind the picture. */
    val overlayPose: Pose,
    val widthMeters: Float,
    val heightMeters: Float,
)

internal val CINEMA_SCREEN = ScreenPlacement(
    videoPose = Pose(VIDEO_PANEL_POSITION),
    overlayPose = Pose(OVERLAY_PANEL_POSITION),
    widthMeters = SCREEN_WIDTH_METERS,
    heightMeters = SCREEN_HEIGHT_METERS,
)

/** How wide the floating screen is. */
internal enum class FloatingScreenSize(@StringRes val labelRes: Int, val widthMeters: Float) {
    Small(R.string.quest3d_floating_size_small, 1.4f),
    Medium(R.string.quest3d_floating_size_medium, 2f),
    Large(R.string.quest3d_floating_size_large, 2.6f),
    Huge(R.string.quest3d_floating_size_huge, 3.6f),
    ;

    val heightMeters: Float get() = widthMeters * 9f / 16f
}

/** How far the floating screen hangs from the viewer. */
internal enum class FloatingScreenDistance(@StringRes val labelRes: Int, val meters: Float) {
    Near(R.string.quest3d_floating_distance_near, 1.6f),
    Middle(R.string.quest3d_floating_distance_middle, 2.4f),
    Far(R.string.quest3d_floating_distance_far, 3.4f),
}

// The panels of the floating screen are registered at this size and resized from there.
internal val FLOATING_SCREEN_WIDTH_METERS = FloatingScreenSize.Large.widthMeters
internal val FLOATING_SCREEN_HEIGHT_METERS = FloatingScreenSize.Large.heightMeters
private const val FLOATING_SCREEN_CENTER_HEIGHT_METERS = 1.2f
private const val FLOATING_OVERLAY_GAP_METERS = 0.05f

// A screen at eye level asks for a raised chin; a little below it is where a monitor sits.
private const val FLOATING_SCREEN_DROP_BELOW_EYES_METERS = 0.1f

// Looking straight up or down gives no direction to hang the screen in.
private const val SMALLEST_HORIZONTAL_GAZE = 0.2f

private const val SAME_PLACE_METERS = 0.002f
private const val SAME_FACING_DOT = 0.99999f

// How far a corner can be dragged in or out.
internal const val SMALLEST_FLOATING_SCREEN_WIDTH_METERS = 0.6f
internal const val LARGEST_FLOATING_SCREEN_WIDTH_METERS = 8f

/** The 16:9 floating screen of this width hanging on [anchor], the pose of its front face. */
internal fun floatingScreen(anchor: Pose, widthMeters: Float): ScreenPlacement =
    ScreenPlacement(
        videoPose = anchor.movedLocally(Vector3(0f, 0f, FLOATING_OVERLAY_GAP_METERS)),
        overlayPose = anchor,
        widthMeters = widthMeters,
        heightMeters = widthMeters * 9f / 16f,
    )

/** Where the floating screen hangs for a viewer seated over [viewerFloor], facing +z. */
internal fun seatedScreenAnchor(viewerFloor: Vector3, distance: FloatingScreenDistance): Pose =
    Pose(
        Vector3(
            viewerFloor.x,
            viewerFloor.y + FLOATING_SCREEN_CENTER_HEIGHT_METERS,
            viewerFloor.z + distance.meters,
        ),
    )

/** Where the floating screen hangs to be straight ahead of a [head], upright and facing it. */
internal fun screenAnchorAheadOf(head: Pose, distance: FloatingScreenDistance): Pose {
    val gaze = head.forward()
    val horizontalLength = Vector3(gaze.x, 0f, gaze.z).length()
    val aheadX = if (horizontalLength < SMALLEST_HORIZONTAL_GAZE) 0f else gaze.x / horizontalLength
    val aheadZ = if (horizontalLength < SMALLEST_HORIZONTAL_GAZE) 1f else gaze.z / horizontalLength
    val halfYaw = atan2(aheadX, aheadZ) / 2f
    return Pose(
        Vector3(
            head.t.x + aheadX * distance.meters,
            head.t.y - FLOATING_SCREEN_DROP_BELOW_EYES_METERS,
            head.t.z + aheadZ * distance.meters,
        ),
        // A turn about the vertical axis that takes +z onto the direction ahead.
        Quaternion(cos(halfYaw), 0f, sin(halfYaw), 0f),
    )
}

/** This pose moved by [offset], measured along its own axes. */
internal fun Pose.movedLocally(offset: Vector3): Pose = Pose(t.plus(q.times(offset)), q)

internal fun Pose.isAt(other: Pose): Boolean =
    t.minus(other.t).length() < SAME_PLACE_METERS && abs(q.dot(other.q)) > SAME_FACING_DOT
