package com.nuvio.app.quest3d

import androidx.annotation.StringRes
import com.meta.spatial.core.Pose
import com.meta.spatial.core.Quaternion
import com.meta.spatial.core.Vector3
import com.nuvio.android.R
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** What surrounds the viewer: one of the modelled rooms, with the film on its screen wall, or the real one. */
internal enum class Surroundings(@StringRes val labelRes: Int, val room: Room, val isRealRoom: Boolean = false) {
    Cinema(R.string.quest3d_surroundings_cinema, CINEMA_ROOM),
    Loft(R.string.quest3d_surroundings_loft, LOFT),
    Void(R.string.quest3d_surroundings_void, VOID),

    /**
     * The viewer's real room, seen through the headset cameras, with the film on a floating
     * screen. The viewer keeps a seat of the cinema, which is not shown.
     */
    Passthrough(R.string.quest3d_surroundings_passthrough, CINEMA_ROOM, isRealRoom = true),
}

/** Where a screen hangs, and the largest picture it can hold. */
internal class ScreenPlacement(
    val videoPose: Pose,
    /** The player UI hangs just in front of the video, so it never falls behind the picture. */
    val overlayPose: Pose,
    val widthMeters: Float,
    val heightMeters: Float,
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

// Beyond 18 degrees of gaze elevation, enter Bed Mode: place the screen along the true 3D gaze
// vector tilted toward the viewer with zero roll (always horizontally level, even on the ceiling).
private val BED_MODE_PITCH_THRESHOLD_RAD = Math.toRadians(18.0).toFloat()
private const val POLE_HORIZONTAL_THRESHOLD = 0.08f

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

/**
 * Where the floating screen hangs to be straight ahead of [head].
 * When the viewer looks horizontally (within 18 degrees), the screen stays upright.
 * Above 18 degrees (e.g. lying down looking toward the ceiling), it follows the true 3D gaze
 * vector with yaw + pitch and zero roll so it stays comfortably level overhead.
 */
internal fun screenAnchorAheadOf(head: Pose, distance: FloatingScreenDistance): Pose {
    val gaze = head.forward()
    val gazeLength = gaze.length()
    val normGaze = if (gazeLength > 1e-4f) Vector3(gaze.x / gazeLength, gaze.y / gazeLength, gaze.z / gazeLength) else Vector3(0f, 0f, 1f)
    val elevationRad = asin(normGaze.y.coerceIn(-1f, 1f))
    if (abs(elevationRad) > BED_MODE_PITCH_THRESHOLD_RAD) {
        val horizontalLength = Vector3(normGaze.x, 0f, normGaze.z).length()
        val yaw = if (horizontalLength >= POLE_HORIZONTAL_THRESHOLD) {
            atan2(normGaze.x, normGaze.z)
        } else {
            // Near the vertical pole (looking straight at the ceiling), keep the screen upright
            // relative to the viewer's head right-axis so it never spins unpredictably.
            val right = head.right()
            val rightHoriz = Vector3(right.x, 0f, right.z).length()
            if (rightHoriz > 1e-3f) atan2(-right.z, right.x) else 0f
        }
        val position = Vector3(
            head.t.x + normGaze.x * distance.meters,
            head.t.y + normGaze.y * distance.meters,
            head.t.z + normGaze.z * distance.meters,
        )
        return Pose(position, yawPitchZeroRollQuaternion(yaw, -elevationRad))
    }

    val horizontalLength = Vector3(normGaze.x, 0f, normGaze.z).length()
    val aheadX = if (horizontalLength < SMALLEST_HORIZONTAL_GAZE) 0f else normGaze.x / horizontalLength
    val aheadZ = if (horizontalLength < SMALLEST_HORIZONTAL_GAZE) 1f else normGaze.z / horizontalLength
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

/** Keeps only horizontal yaw (zero pitch, zero roll) so a grabbed floating window always stays upright. */
internal fun Pose.upright(): Pose {
    val fwd = forward()
    val horizontalLength = Vector3(fwd.x, 0f, fwd.z).length()
    if (horizontalLength < 1e-3f) return Pose(t, Quaternion())
    val halfYaw = atan2(fwd.x / horizontalLength, fwd.z / horizontalLength) / 2f
    return Pose(t, Quaternion(cos(halfYaw), 0f, sin(halfYaw), 0f))
}

/** Rebuilds this pose's orientation with the same forward direction (yaw + pitch) and zero roll. */
internal fun Pose.withoutRoll(): Pose {
    val fwd = forward()
    val fwdLen = fwd.length()
    if (fwdLen <= 1e-4f) return this
    val nx = fwd.x / fwdLen
    val ny = fwd.y / fwdLen
    val nz = fwd.z / fwdLen
    val elevationRad = asin(ny.coerceIn(-1f, 1f))
    val horizontalLength = Vector3(nx, 0f, nz).length()
    val yaw = if (horizontalLength >= POLE_HORIZONTAL_THRESHOLD) {
        atan2(nx, nz)
    } else {
        val right = right()
        val rightHoriz = Vector3(right.x, 0f, right.z).length()
        if (rightHoriz > 1e-3f) atan2(-right.z, right.x) else 0f
    }
    return Pose(t, yawPitchZeroRollQuaternion(yaw, -elevationRad))
}

/** Combines world-up yaw followed by local-X pitch so the panel's right axis stays horizontal (roll = 0). */
private fun yawPitchZeroRollQuaternion(yawRad: Float, pitchRad: Float): Quaternion {
    val halfYaw = yawRad / 2f
    val halfPitch = pitchRad / 2f
    val qYaw = Quaternion(cos(halfYaw), 0f, sin(halfYaw), 0f)
    val qPitch = Quaternion(cos(halfPitch), sin(halfPitch), 0f, 0f)
    return qYaw.times(qPitch)
}

/** This pose moved by [offset], measured along its own axes. */
internal fun Pose.movedLocally(offset: Vector3): Pose = Pose(t.plus(q.times(offset)), q)

internal fun Pose.isAt(other: Pose): Boolean =
    t.minus(other.t).length() < SAME_PLACE_METERS && abs(q.dot(other.q)) > SAME_FACING_DOT
