package com.nuvio.app.quest3d

import android.util.Log
import com.meta.spatial.core.Entity
import com.meta.spatial.core.SystemBase
import com.meta.spatial.core.Vector3
import com.meta.spatial.core.Vector4
import com.meta.spatial.runtime.PanelSceneObject
import com.meta.spatial.runtime.SceneMaterial
import com.meta.spatial.runtime.SceneMesh
import com.meta.spatial.runtime.SceneObject
import com.meta.spatial.runtime.SceneTexture
import com.nuvio.app.features.player.StereoLayout

/*
 * Real-time screen illumination for 3D rooms via the custom GPU shader `data/shaders/cinema_room`.
 *
 * Instead of sampling pixels back to the CPU or layering extra glow shells over the room, the
 * video panel's mipmapped GPU texture is bound directly to each room material's `emissive` slot
 * (set 3, binding 3). Every fragment samples a 3x2 grid of blurred screen patches for genuine
 * left/right/top/bottom colour spill plus a soft specular reflection that glides across leather
 * seats, wood slats and metallic accents as the viewer moves their head.
 */

private const val TAG = "Quest3dGlow"

/** Compiled asset path passed to `Mesh(defaultShaderOverride = ...)`. */
internal const val CINEMA_ROOM_SHADER = "data/shaders/cinema_room"

// Default screen light intensity multiplier (saved in CinemaPreferences, user-adjustable in 0.1..3.0).
internal const val DEFAULT_SCREEN_GLOW_INTENSITY = 1.50f
internal const val MIN_SCREEN_GLOW_INTENSITY = 0.10f
internal const val MAX_SCREEN_GLOW_INTENSITY = 3.00f
private const val GENERIC_ROOM_GLOW_SCALE = 0.85f

private const val ALBEDO_FACTOR = "albedoFactor"
private const val EMISSIVE_FACTOR = "emissiveFactor"
private const val EMISSIVE_UV_M00 = "emissiveUVTransformM00"
private const val EMISSIVE_UV_M10 = "emissiveUVTransformM10"
private const val VIDEO_TEXTURE_BINDING = "emissive"

// Lights in the procedural cinema that stay lit regardless of house light level.
private val ALWAYS_LIT_MATERIALS = setOf("exit-sign", "projection-window")

// Self-lit lamp meshes in the procedural cinema: dimmed with house lights, unaffected by screen glow.
private val HOUSE_LAMP_MATERIALS = setOf("step-light", "wall-light", "cove-light", "lamp", "spot")

/** Per-material shading parameters consumed by `cinema_room.frag`. */
private data class SurfaceLightProfile(
    val diffuseBoost: Float,
    val specularStrength: Float,
    val specularRoughness: Float,
    val isAlwaysLit: Boolean = false,
    val receivesScreenLight: Boolean = true,
)

private val GENERIC_SURFACE_PROFILE = SurfaceLightProfile(
    diffuseBoost = 0.95f,
    specularStrength = 0.22f,
    specularRoughness = 0.56f,
)

private val UNLIT_SCREEN_BODY_PROFILE = SurfaceLightProfile(
    diffuseBoost = 0f,
    specularStrength = 0f,
    specularRoughness = 1f,
    receivesScreenLight = false,
)

private fun surfaceProfileFor(materialName: String, usesBakedHouseLight: Boolean): SurfaceLightProfile {
    if (!usesBakedHouseLight) {
        val lower = materialName.lowercase()
        if (lower == "television" || lower == "screen") return UNLIT_SCREEN_BODY_PROFILE
        return GENERIC_SURFACE_PROFILE
    }
    if (materialName in ALWAYS_LIT_MATERIALS) {
        return SurfaceLightProfile(
            diffuseBoost = 0f,
            specularStrength = 0f,
            specularRoughness = 1f,
            isAlwaysLit = true,
            receivesScreenLight = false,
        )
    }
    if (materialName in HOUSE_LAMP_MATERIALS || materialName == "screen") {
        return UNLIT_SCREEN_BODY_PROFILE
    }
    return when (materialName) {
        "leather" -> SurfaceLightProfile(diffuseBoost = 0.54f, specularStrength = 0.10f, specularRoughness = 0.72f)
        "leather-dark" -> SurfaceLightProfile(diffuseBoost = 0.44f, specularStrength = 0.09f, specularRoughness = 0.76f)
        "cup-rim" -> SurfaceLightProfile(diffuseBoost = 0.30f, specularStrength = 0.45f, specularRoughness = 0.28f)
        "slats", "dado", "dado-cap" ->
            SurfaceLightProfile(diffuseBoost = 1.05f, specularStrength = 0.14f, specularRoughness = 0.62f)
        "panel", "panel-dark" ->
            SurfaceLightProfile(diffuseBoost = 1.25f, specularStrength = 0.03f, specularRoughness = 0.84f)
        "drape", "pelmet", "masking" ->
            SurfaceLightProfile(diffuseBoost = 1.15f, specularStrength = 0.02f, specularRoughness = 0.86f)
        "ceiling" ->
            SurfaceLightProfile(diffuseBoost = 1.20f, specularStrength = 0.02f, specularRoughness = 0.86f)
        "carpet", "riser", "stage" ->
            SurfaceLightProfile(diffuseBoost = 1.05f, specularStrength = 0.0f, specularRoughness = 0.94f)
        "door", "door-frame" ->
            SurfaceLightProfile(diffuseBoost = 0.30f, specularStrength = 0.12f, specularRoughness = 0.60f)
        // Plain dark structural trims (wall-shadow, soffit, speaker, cup-well, spot-trim).
        else -> SurfaceLightProfile(diffuseBoost = 0.16f, specularStrength = 0.05f, specularRoughness = 0.74f)
    }
}

/** Snapshot of lighting state used to skip redundant uniform/texture uploads while idle. */
private data class RoomLightingSnapshot(
    val mesh: SceneMesh,
    val usesBakedHouseLight: Boolean,
    val houseLightLevel: Float,
    val screenGlowEnabled: Boolean,
    val screenGlowIntensity: Float,
    val videoTextureHandle: Long,
    val screenCenterX: Float,
    val screenCenterY: Float,
    val screenCenterZ: Float,
    val screenHalfWidth: Float,
    val screenHalfHeight: Float,
    val stereoLayout: StereoLayout,
    val maxMipLevel: Int,
)

/**
 * Feeds house-light level, screen geometry and the live video panel texture into every material
 * of the active room mesh. Once synced, per-frame CPU overhead is zero.
 */
internal class RoomScreenLighting {
    private var boundMesh: SceneMesh? = null
    private var boundTextureHandle: Long = 0L
    private var lastSnapshot: RoomLightingSnapshot? = null
    private var materialEntries: List<Pair<SceneMaterial, SurfaceLightProfile>> = emptyList()
    private var textureBindFailureLogged = false

    fun reset() {
        boundMesh = null
        boundTextureHandle = 0L
        lastSnapshot = null
        materialEntries = emptyList()
    }

    fun sync(
        roomMesh: SceneMesh?,
        room: Room,
        houseLightLevel: Float,
        screenGlowEnabled: Boolean,
        screenGlowIntensity: Float,
        videoTexture: SceneTexture?,
        screenCenter: Vector3,
        pictureSize: ScreenSizeMeters,
        stereoLayout: StereoLayout,
        mipLevels: Int,
    ) {
        if (roomMesh == null) return
        val materials = roomMesh.materials ?: return
        if (boundMesh !== roomMesh) {
            boundMesh = roomMesh
            boundTextureHandle = 0L
            lastSnapshot = null
            materialEntries = materials.mapIndexed { index, material ->
                val name = roomMesh.getMaterialName(index)
                material to surfaceProfileFor(name, room.usesBakedHouseLight)
            }
        }

        val maxMipLevel = (mipLevels - 1).coerceAtLeast(0)
        val textureHandle = videoTexture?.handle ?: 0L
        val snapshot = RoomLightingSnapshot(
            mesh = roomMesh,
            usesBakedHouseLight = room.usesBakedHouseLight,
            houseLightLevel = houseLightLevel,
            screenGlowEnabled = screenGlowEnabled,
            screenGlowIntensity = screenGlowIntensity,
            videoTextureHandle = textureHandle,
            screenCenterX = screenCenter.x,
            screenCenterY = screenCenter.y,
            screenCenterZ = screenCenter.z,
            screenHalfWidth = pictureSize.width / 2f,
            screenHalfHeight = pictureSize.height / 2f,
            stereoLayout = stereoLayout,
            maxMipLevel = maxMipLevel,
        )
        if (snapshot == lastSnapshot) return

        var textureBoundOk = textureHandle != 0L
        if (videoTexture != null && textureHandle != boundTextureHandle) {
            textureBoundOk = bindVideoTexture(videoTexture)
            if (textureBoundOk) boundTextureHandle = textureHandle
        }

        val glowActive = screenGlowEnabled && textureBoundOk && textureHandle != 0L
        val clampedIntensity = screenGlowIntensity.coerceIn(0f, MAX_SCREEN_GLOW_INTENSITY)
        val roomGlowGain = if (room.usesBakedHouseLight) clampedIntensity else clampedIntensity * GENERIC_ROOM_GLOW_SCALE
        val (stereoScaleU, stereoScaleV) = stereoLayout.uvScale()
        val roomMode = if (room.usesBakedHouseLight) 0f else 1f

        val screenCenterAndHalfW = Vector4(
            screenCenter.x,
            screenCenter.y,
            screenCenter.z,
            pictureSize.width / 2f,
        )
        val screenSizeAndStereo = Vector4(
            pictureSize.height / 2f,
            stereoScaleU,
            stereoScaleV,
            maxMipLevel.toFloat(),
        )

        for ((material, profile) in materialEntries) {
            val houseLevel = if (profile.isAlwaysLit) 1f else houseLightLevel
            val glowGain = if (glowActive && profile.receivesScreenLight) roomGlowGain else 0f
            material.setAttribute(
                ALBEDO_FACTOR,
                Vector4(houseLevel, glowGain, profile.specularStrength, profile.specularRoughness),
            )
            material.setAttribute(EMISSIVE_FACTOR, screenCenterAndHalfW)
            material.setAttribute(EMISSIVE_UV_M00, screenSizeAndStereo)
            material.setAttribute(EMISSIVE_UV_M10, Vector4(0f, 0f, roomMode, profile.diffuseBoost))
        }
        lastSnapshot = snapshot
    }

    private fun bindVideoTexture(texture: SceneTexture): Boolean =
        try {
            for ((material, profile) in materialEntries) {
                if (profile.receivesScreenLight) {
                    material.setTexture(VIDEO_TEXTURE_BINDING, texture)
                }
            }
            true
        } catch (error: RuntimeException) {
            if (!textureBindFailureLogged) {
                Log.w(TAG, "Could not bind video texture to room shader", error)
                textureBindFailureLogged = true
            }
            false
        }
}

private fun StereoLayout.uvScale(): Pair<Float, Float> =
    when (this) {
        StereoLayout.Mono -> 1f to 1f
        StereoLayout.SideBySide, StereoLayout.SideBySideFlat -> 0.5f to 1f
        StereoLayout.OverUnder, StereoLayout.OverUnderFlat -> 1f to 0.5f
    }

/**
 * A colour read comes back 7 frames after it is first asked for, and only one can be on its way
 * at a time. Used exclusively by [StereoLayoutProbe] during the brief startup check that detects
 * whether a flat-named film is actually packed Side-by-Side or Over-Under.
 */
private const val FRAMES_PER_PROBE_READ = 8

internal class LayoutProbeSystem(
    private val videoPanel: () -> Entity?,
    private val isReadablePanel: () -> Boolean,
    private val sceneObjectOf: (Entity) -> SceneObject?,
    private val sampleMipLevel: () -> Int,
    private val layoutProbe: () -> StereoLayoutProbe?,
) : SystemBase() {
    private val sample = FloatArray(4)
    private var framesOnCurrentPoint = 0
    private var failureLogged = false

    override fun execute() {
        val probe = layoutProbe() ?: run {
            framesOnCurrentPoint = 0
            return
        }
        if (!isReadablePanel()) return
        val texture = videoTexture() ?: return
        val (u, v) = probe.nextPlace()
        val answered = texture.readAverageColor(sample, sampleMipLevel(), u, v)
        framesOnCurrentPoint++
        if (framesOnCurrentPoint < FRAMES_PER_PROBE_READ) return
        framesOnCurrentPoint = 0
        if (answered) probe.onColorRead(sample[0], sample[1], sample[2])
    }

    private fun videoTexture(): SceneTexture? =
        try {
            (videoPanel()?.let(sceneObjectOf) as? PanelSceneObject)?.texture
        } catch (error: RuntimeException) {
            if (!failureLogged) Log.w(TAG, "Video panel texture is not readable", error)
            failureLogged = true
            null
        }
}
