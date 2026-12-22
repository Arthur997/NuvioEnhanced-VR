package com.nuvio.app.quest3d

import android.net.Uri
import com.meta.spatial.core.Color4
import com.meta.spatial.core.Entity
import com.meta.spatial.core.Pose
import com.meta.spatial.core.Vector3
import com.meta.spatial.runtime.AlphaMode
import com.meta.spatial.runtime.MaterialSidedness
import com.meta.spatial.runtime.SceneObject
import com.meta.spatial.toolkit.Material
import com.meta.spatial.toolkit.Mesh
import com.meta.spatial.toolkit.MeshCollision
import com.meta.spatial.toolkit.Sphere
import com.meta.spatial.toolkit.Transform
import com.meta.spatial.toolkit.Visible
import kotlin.math.abs

private const val DIMMER_SPHERE_RADIUS_METERS = 18f
private const val MIN_VISIBLE_DIM_ALPHA = 0.01f

/**
 * Large translucent black sphere rendered behind the floating panels in Passthrough mode,
 * letting the viewer darken their real room continuously from 0% to 90%.
 */
internal class PassthroughDimmer(
    private val sceneObjectOf: (Entity) -> SceneObject?,
) {
    private val entity: Entity = Entity.create(
        listOf(
            Mesh(Uri.parse("mesh://sphere"), hittable = MeshCollision.NoCollision),
            Sphere(radius = DIMMER_SPHERE_RADIUS_METERS),
            dimmerMaterial(alpha = 0f),
            Transform(Pose(Vector3(0f))),
            Visible(false),
        ),
    )

    private var appliedVisible = false
    private var appliedAlpha = -1f
    private var sidednessApplied = false

    fun update(dimPercent: Float, isInRealRoom: Boolean, viewerPosition: Vector3? = null) {
        val alpha = dimPercent.coerceIn(0f, MAX_PASSTHROUGH_DIM_PERCENT)
        val shouldShow = isInRealRoom && alpha > MIN_VISIBLE_DIM_ALPHA
        if (!shouldShow) {
            if (appliedVisible) {
                appliedVisible = false
                entity.setComponent(Visible(false))
            }
            return
        }

        if (abs(alpha - appliedAlpha) > 0.002f) {
            appliedAlpha = alpha
            entity.setComponent(dimmerMaterial(alpha))
            sidednessApplied = false
        }
        if (viewerPosition != null) {
            entity.setComponent(Transform(Pose(viewerPosition)))
        }
        if (!appliedVisible) {
            appliedVisible = true
            entity.setComponent(Visible(true))
        }
        ensureDoubleSided()
    }

    fun syncSidednessAndPosition(isInRealRoom: Boolean, dimPercent: Float, viewerPosition: Vector3) {
        if (!isInRealRoom || dimPercent <= MIN_VISIBLE_DIM_ALPHA) return
        entity.setComponent(Transform(Pose(viewerPosition)))
        ensureDoubleSided()
    }

    private fun ensureDoubleSided() {
        if (sidednessApplied) return
        val mesh = sceneObjectOf(entity)?.mesh ?: return
        val materials = mesh.materials ?: return
        for (material in materials) {
            material.setSidedness(MaterialSidedness.DOUBLE_SIDED)
        }
        sidednessApplied = true
    }

    private fun dimmerMaterial(alpha: Float): Material =
        Material().apply {
            baseColor = Color4(0f, 0f, 0f, alpha)
            unlit = true
            alphaMode = AlphaMode.TRANSLUCENT.mode
        }
}
