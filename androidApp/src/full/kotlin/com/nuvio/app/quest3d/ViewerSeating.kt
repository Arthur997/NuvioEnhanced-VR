package com.nuvio.app.quest3d

import com.meta.spatial.core.Pose
import com.meta.spatial.core.Vector3
import com.meta.spatial.runtime.Scene
import kotlin.math.abs
import kotlin.math.atan2

/*
 * The headset measures the head from wherever it was last recentred, which is seldom where the
 * viewer now sits: a viewer two steps from that spot would open the cinema two steps from the
 * seat, inside the row behind and below its floor. So the cinema does its own recentring. It
 * reads where the head is and moves the room until the head is at the eyes of the seat, looking
 * at the screen, however far the viewer is from where the headset thinks the middle is.
 */

// A change to where the room stands shows in the pose of the head a few frames later.
private const val FRAMES_BETWEEN_STEPS = 4

// Turning, checking the turn, undoing a turn made the wrong way, and placing: with room to spare.
private const val MOST_STEPS = 8

private const val FACING_TOLERANCE_DEGREES = 1.5f

// A head that is exactly where the room's origin was put, looking exactly ahead, is one the
// headset is not tracking yet.
private const val TRACKED_OFFSET_METERS = 0.02f
private const val UNTURNED_HEAD = 0.9999f

// Looking straight up or down gives no heading to turn the room to.
private const val SMALLEST_HORIZONTAL_GAZE = 0.2f

internal class ViewerSeating(private val scene: Scene) {
    private var origin = Vector3(0f)
    private var yawDegrees = 0f
    private var eyePoint = Vector3(0f)
    private var stepsLeft = 0
    private var framesToWait = 0
    private var hasSeated = false

    // Which way a positive turn of the room goes is learnt from the first turn made.
    private var turnDirection = 1f
    private var facingErrorBeforeLastTurn: Float? = null

    /** True until the viewer has been put in the seat asked for. */
    val isSettling: Boolean get() = stepsLeft > 0

    /**
     * Puts the viewer's eyes at [eyePoint]. When [realignYaw] is true (initial launch or explicit
     * recenter), also rotates the room so the screen sits straight ahead of the current gaze.
     * When [realignYaw] is false (switching rooms, seats, or seat height), keeps the current yaw
     * locked so turning the head toward the options menu never shifts the screen off-centre.
     */
    fun seatAt(eyePoint: Vector3, realignYaw: Boolean = true) {
        if (!realignYaw && hasSeated) {
            val delta = eyePoint.minus(this.eyePoint)
            this.eyePoint = eyePoint
            stepsLeft = 0
            framesToWait = 0
            facingErrorBeforeLastTurn = null
            moveRoom(origin.plus(delta), yawDegrees)
            return
        }
        this.eyePoint = eyePoint
        stepsLeft = MOST_STEPS
        framesToWait = 0
        facingErrorBeforeLastTurn = null
    }

    /** Runs every frame: one step towards the seat at a time, each checked before the next. */
    fun settle() {
        if (stepsLeft == 0) return
        if (framesToWait > 0) {
            framesToWait--
            return
        }
        val head = scene.getViewerPose()
        if (!isTracked(head)) {
            // The best guess until there is a head to measure: eyes at the origin of the headset.
            moveRoom(eyePoint, yawDegrees)
            return
        }
        stepsLeft--
        val facingError = degreesOffTheScreen(head)
        if (abs(facingError) > FACING_TOLERANCE_DEGREES && stepsLeft > 0) {
            val before = facingErrorBeforeLastTurn
            if (before != null && abs(facingError) > abs(before)) turnDirection = -turnDirection
            facingErrorBeforeLastTurn = facingError
            moveRoom(origin, yawDegrees - turnDirection * facingError)
            return
        }
        // Facing the screen: what is left is to slide the room until the head is over the seat.
        moveRoom(origin.plus(eyePoint.minus(head.t)), yawDegrees)
        hasSeated = true
        stepsLeft = 0
    }

    private fun moveRoom(origin: Vector3, yawDegrees: Float) {
        this.origin = origin
        this.yawDegrees = yawDegrees
        scene.setViewOrigin(origin.x, origin.y, origin.z, yawDegrees)
        framesToWait = FRAMES_BETWEEN_STEPS
    }

    private fun isTracked(head: Pose): Boolean =
        head.t.minus(origin).length() > TRACKED_OFFSET_METERS || abs(head.q.w) < UNTURNED_HEAD

    /** How far the gaze is turned from the screen wall, which is towards +z: positive towards +x. */
    private fun degreesOffTheScreen(head: Pose): Float {
        val gaze = head.forward()
        val horizontalLength = Vector3(gaze.x, 0f, gaze.z).length()
        if (horizontalLength < SMALLEST_HORIZONTAL_GAZE) return 0f
        return Math.toDegrees(atan2(gaze.x.toDouble(), gaze.z.toDouble())).toFloat()
    }
}
