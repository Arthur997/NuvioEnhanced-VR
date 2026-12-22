package com.nuvio.app.quest3d

import android.net.Uri
import com.meta.spatial.core.Color4
import com.meta.spatial.core.Entity
import com.meta.spatial.core.Pose
import com.meta.spatial.core.Vector2
import com.meta.spatial.core.Vector3
import com.meta.spatial.toolkit.Material
import com.meta.spatial.toolkit.Mesh
import com.meta.spatial.toolkit.MeshCollision
import com.meta.spatial.toolkit.Quad
import com.meta.spatial.toolkit.Scale
import com.meta.spatial.toolkit.Transform
import com.meta.spatial.toolkit.Visible

private const val FRAME_THICKNESS_METERS = 0.06f

// Between the wall and the picture, so it hides behind neither: this share of the way to the picture.
private const val FRAME_SHARE_OF_THE_WAY_TO_THE_PICTURE = 0.8f

// Black to the eye, yet a shade above the black of a dark scene and of the wall, or it would not show.
private const val FRAME_SHADE = 0.03f

/**
 * A thin dark frame around the picture on the screen wall of a room. In a dark scene the picture has no
 * visible edge of its own; the frame says where the screen begins and ends.
 */
internal class ScreenFrame {
    private val top = frameBar()
    private val bottom = frameBar()
    private val left = frameBar()
    private val right = frameBar()

    /** Puts the frame around a picture of this size, centred on [screen]. */
    fun surround(picture: ScreenSizeMeters, screen: ScreenPlacement) {
        val center = screen.videoPose.t
        val halfWidth = picture.width / 2f + FRAME_THICKNESS_METERS / 2f
        val halfHeight = picture.height / 2f + FRAME_THICKNESS_METERS / 2f
        // The horizontal bars run over the corners; the vertical ones fit between them.
        val across = Vector3(picture.width + 2 * FRAME_THICKNESS_METERS, FRAME_THICKNESS_METERS, 1f)
        val upright = Vector3(FRAME_THICKNESS_METERS, picture.height, 1f)
        top.showAt(center, Vector3(0f, halfHeight, 0f), across)
        bottom.showAt(center, Vector3(0f, -halfHeight, 0f), across)
        left.showAt(center, Vector3(-halfWidth, 0f, 0f), upright)
        right.showAt(center, Vector3(halfWidth, 0f, 0f), upright)
    }

    fun hide() {
        listOf(top, bottom, left, right).forEach { it.setComponent(Visible(false)) }
    }
}

/** A square of one metre, stretched into a bar when it is shown. */
private fun frameBar(): Entity =
    Entity.create(
        listOf(
            Mesh(Uri.parse("mesh://quad"), hittable = MeshCollision.NoCollision),
            Quad(Vector2(-0.5f, -0.5f), Vector2(0.5f, 0.5f)),
            Material().apply {
                baseColor = Color4(FRAME_SHADE, FRAME_SHADE, FRAME_SHADE, 1f)
                unlit = true
            },
            Transform(Pose(Vector3(0f))),
            Visible(false),
        ),
    )

private fun Entity.showAt(screenCenter: Vector3, offsetFromScreenCenter: Vector3, size: Vector3) {
    val center = Vector3(
        screenCenter.x + offsetFromScreenCenter.x,
        screenCenter.y + offsetFromScreenCenter.y,
        screenCenter.z * FRAME_SHARE_OF_THE_WAY_TO_THE_PICTURE,
    )
    setComponents(Transform(Pose(center)), Scale(size), Visible(true))
}
