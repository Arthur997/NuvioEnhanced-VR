package com.nuvio.app.quest3d

import android.net.Uri
import com.meta.spatial.core.Color4
import com.meta.spatial.core.Entity
import com.meta.spatial.core.Pose
import com.meta.spatial.core.Vector2
import com.meta.spatial.core.Vector3
import com.meta.spatial.core.Vector4
import com.meta.spatial.isdk.IsdkBoxCollider
import com.meta.spatial.isdk.IsdkGrabMovementType
import com.meta.spatial.isdk.IsdkGrabState
import com.meta.spatial.isdk.IsdkGrabbable
import com.meta.spatial.isdk.IsdkPanelGrabHandle
import com.meta.spatial.toolkit.Grabbable
import com.meta.spatial.toolkit.GrabbableType
import com.meta.spatial.toolkit.Material
import com.meta.spatial.toolkit.Mesh
import com.meta.spatial.toolkit.RoundedBox
import com.meta.spatial.toolkit.Scale
import com.meta.spatial.toolkit.Transform
import com.meta.spatial.toolkit.Visible

/*
 * Minimal Horizon OS style floating window chrome for Passthrough ("My room") mode:
 * - A centered white rounded pill bar beneath the floating window that can be grabbed directly
 *   with a controller ray or hand pinch to move the window smoothly while keeping it upright
 *   (yaw-only, zero pitch, zero roll).
 * - Scaled-up corner resize handles on the floating panel so the 4 white corner arcs are clearly
 *   visible and comfortable to grab at 2–3.5 m viewing distance.
 */

// Base dimensions at FLOATING_SCREEN_WIDTH_METERS (2.6 m); scaled proportionally with the window.
private const val PILL_WIDTH_METERS = 0.56f
private const val PILL_HEIGHT_METERS = 0.028f
private const val PILL_DEPTH_METERS = 0.014f
private const val PILL_CORNER_RADIUS_METERS = 0.013f

// Generous invisible collider around the pill so rays and hand pinches catch it effortlessly.
private val PILL_COLLIDER_SIZE_METERS = Vector3(0.64f, 0.12f, 0.06f)

private const val CHROME_VERTICAL_GAP_METERS = 0.095f

private const val MIN_CHROME_SCALE = 0.45f
private const val MAX_CHROME_SCALE = 1.60f

private val PILL_COLOR_IDLE = Color4(0.90f, 0.92f, 0.95f, 1f)
private val PILL_COLOR_GRABBED = Color4(1f, 1f, 1f, 1f)

private val CHROME_PARKED_POSITION = Vector3(0f, -100f, 0f)

/**
 * Corner and edge grab handle sizing calibrated for cinema-sized floating windows at 2–3.5 m,
 * making Horizon OS's curved white corner resize arcs clearly visible and easy to grab.
 */
internal fun floatingWindowGrabHandle(): IsdkPanelGrabHandle =
    IsdkPanelGrabHandle(
        grabHandleCollisionWidths = Vector4(0.14f, 0.14f, 0.14f, 0.14f),
        resizeCornerCollisionSizes = Vector4(0.26f, 0.26f, 0.26f, 0.26f),
        resizeCornerCollisionInset = 0.04f,
        outset = Vector4(0.03f, 0.03f, 0.03f, 0.03f),
        zOffset = -0.004f,
        color = Vector4(0.95f, 0.96f, 0.98f, 1.0f),
        scaleFactor = Vector2(3.0f, 3.0f),
    )

/**
 * Owns the centered 3D white grab pill shown beneath the floating window in Passthrough mode.
 */
internal class FloatingWindowChrome {
    private val grabBarEntity: Entity = Entity.create(
        listOf(
            Mesh(Uri.parse("mesh://roundedbox")),
            RoundedBox(
                min = Vector3(-PILL_WIDTH_METERS / 2f, -PILL_HEIGHT_METERS / 2f, -PILL_DEPTH_METERS / 2f),
                max = Vector3(PILL_WIDTH_METERS / 2f, PILL_HEIGHT_METERS / 2f, PILL_DEPTH_METERS / 2f),
                radius = Vector3(PILL_CORNER_RADIUS_METERS, PILL_CORNER_RADIUS_METERS, PILL_DEPTH_METERS / 2f),
            ),
            IsdkBoxCollider(size = PILL_COLLIDER_SIZE_METERS),
            pillMaterial(grabbed = false),
            Grabbable(enabled = false, type = GrabbableType.PIVOT_Y),
            IsdkGrabbable(enabled = false, movementType = IsdkGrabMovementType.AxialBillboard),
            Transform(Pose(CHROME_PARKED_POSITION)),
            Scale(Vector3(1f)),
            Visible(false),
        ),
    )

    private var shown = false
    private var lastGrabbedVisual = false
    private var settleFrames = 0

    /** Shows and positions the centered white grab bar below [screen]. */
    fun placeBelow(screen: ScreenPlacement, moveGrabBar: Boolean = true) {
        val scale = chromeScale(screen.widthMeters)
        val pillOffset = pillLocalOffset(screen, scale)
        if (!shown) {
            shown = true
            grabBarEntity.setComponents(
                Grabbable(enabled = true, type = GrabbableType.PIVOT_Y),
                IsdkGrabbable(enabled = true, movementType = IsdkGrabMovementType.AxialBillboard),
            )
        }
        if (moveGrabBar) {
            settleFrames = 2
            grabBarEntity.setComponents(
                Transform(screen.overlayPose.movedLocally(pillOffset)),
                Scale(Vector3(scale)),
                Visible(true),
            )
        }
    }

    /** Hides and parks the grab bar when the viewer is inside a 3D cinema room. */
    fun hide() {
        if (!shown) return
        shown = false
        lastGrabbedVisual = false
        settleFrames = 0
        grabBarEntity.setComponents(
            Grabbable(enabled = false, type = GrabbableType.PIVOT_Y),
            IsdkGrabbable(enabled = false, movementType = IsdkGrabMovementType.AxialBillboard),
            pillMaterial(grabbed = false),
            Transform(Pose(CHROME_PARKED_POSITION)),
            Visible(false),
        )
    }

    /**
     * Checks whether the viewer dragged the white grab pill this frame and returns the matching
     * new upright window anchor pose (yaw-only, zero pitch, zero roll), or null if it stayed put.
     */
    fun draggedAnchorFor(screen: ScreenPlacement): Pose? {
        if (!shown) return null
        updateGrabHighlight()
        if (settleFrames > 0) {
            settleFrames--
            return null
        }
        val scale = chromeScale(screen.widthMeters)
        val offset = pillLocalOffset(screen, scale)
        val expectedBarPose = screen.overlayPose.movedLocally(offset)
        val currentBarPose = grabBarEntity.getComponent<Transform>().transform
        if (currentBarPose.t.y < -20f || !currentBarPose.t.x.isFinite() || !currentBarPose.t.z.isFinite()) return null
        if (currentBarPose.isAt(expectedBarPose)) return null
        if (currentBarPose.t.minus(expectedBarPose.t).length() > 6f) return null
        val uprightBar = currentBarPose.upright()
        return uprightBar.movedLocally(Vector3(-offset.x, -offset.y, -offset.z))
    }

    private fun updateGrabHighlight() {
        val isGrabbed = grabBarEntity.tryGetComponent<IsdkGrabbable>()?.grabState == IsdkGrabState.Grabbed
        if (isGrabbed == lastGrabbedVisual) return
        lastGrabbedVisual = isGrabbed
        grabBarEntity.setComponent(pillMaterial(grabbed = isGrabbed))
    }

    private fun chromeScale(screenWidthMeters: Float): Float =
        (screenWidthMeters / FLOATING_SCREEN_WIDTH_METERS).coerceIn(MIN_CHROME_SCALE, MAX_CHROME_SCALE)

    private fun pillLocalOffset(screen: ScreenPlacement, scale: Float): Vector3 {
        val y = -(screen.heightMeters / 2f + CHROME_VERTICAL_GAP_METERS * scale)
        return Vector3(0f, y, 0f)
    }

    private fun pillMaterial(grabbed: Boolean): Material =
        Material().apply {
            baseColor = if (grabbed) PILL_COLOR_GRABBED else PILL_COLOR_IDLE
            unlit = true
        }
}
