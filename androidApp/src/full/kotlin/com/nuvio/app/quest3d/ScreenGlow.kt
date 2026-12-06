package com.nuvio.app.quest3d

import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import com.meta.spatial.core.Entity
import com.meta.spatial.core.Pose
import com.meta.spatial.core.Quaternion
import com.meta.spatial.core.SystemBase
import com.meta.spatial.core.Vector2
import com.meta.spatial.core.Vector3
import com.meta.spatial.runtime.AddressMode
import com.meta.spatial.runtime.BlendMode
import com.meta.spatial.runtime.DepthWrite
import com.meta.spatial.runtime.PanelSceneObject
import com.meta.spatial.runtime.SamplerConfig
import com.meta.spatial.runtime.SceneMaterial
import com.meta.spatial.runtime.SceneObject
import com.meta.spatial.runtime.SceneTexture
import com.meta.spatial.runtime.SortOrder
import com.meta.spatial.toolkit.Material
import com.meta.spatial.toolkit.Mesh
import com.meta.spatial.toolkit.MeshCollision
import com.meta.spatial.toolkit.Quad
import com.meta.spatial.toolkit.Transform
import com.meta.spatial.toolkit.Visible
import com.nuvio.android.R
import com.nuvio.app.features.player.StereoLayout
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/*
 * The light the picture throws into the room. Each edge of the picture lights the surface next
 * to it: the left edge the left wall, the top edge the ceiling, and so on. The light is strongest
 * where the surface meets the screen wall and fades out towards the back.
 *
 * The scene has no local lights to do this with, so it is drawn: one sheet laid over each
 * surface, blended additively, showing a small texture that is repainted with the colour of its
 * edge of the picture, already faded along its length.
 */

private const val TAG = "Quest3dGlow"

/** How far along the room the light of the screen reaches before fading out. */
private const val GLOW_REACH_METERS = 9f

/** A real screen lights its room faintly: the sheets add only this share of the picture colour. */
private const val GLOW_STRENGTH = 0.20f

// The sheets float this far off their surface, clear of pilasters, lamps and ceiling beams.
private const val WALL_CLEARANCE_METERS = 0.36f
private const val CEILING_CLEARANCE_METERS = 0.34f
private const val FLOOR_CLEARANCE_METERS = 0.03f

/** An edge of the picture, with the surface of the room it lights. */
internal enum class GlowRegion { Left, Right, Top, Bottom }

/**
 * Where a glow sheet lies. A sheet is a flat rectangle whose own x axis runs from the screen
 * wall into the room, which is the direction its texture fades in.
 *
 * A quad is drawn on the side its z axis points away from, so [acrossAxis] is chosen to make
 * that axis point into the surface behind the sheet.
 */
private class GlowSheet(val center: Vector3, val length: Float, val width: Float, val acrossAxis: Vector3)

private val INTO_THE_ROOM = Vector3(0f, 0f, -1f)

private val GLOW_SHEETS: Map<GlowRegion, GlowSheet> = mapOf(
    GlowRegion.Left to GlowSheet(
        center = Vector3(-ROOM_HALF_WIDTH_METERS + WALL_CLEARANCE_METERS, ROOM_HEIGHT_METERS / 2f, -GLOW_REACH_METERS / 2f),
        length = GLOW_REACH_METERS,
        width = ROOM_HEIGHT_METERS,
        acrossAxis = Vector3(0f, -1f, 0f),
    ),
    GlowRegion.Right to GlowSheet(
        center = Vector3(ROOM_HALF_WIDTH_METERS - WALL_CLEARANCE_METERS, ROOM_HEIGHT_METERS / 2f, -GLOW_REACH_METERS / 2f),
        length = GLOW_REACH_METERS,
        width = ROOM_HEIGHT_METERS,
        acrossAxis = Vector3(0f, 1f, 0f),
    ),
    GlowRegion.Top to GlowSheet(
        center = Vector3(0f, ROOM_HEIGHT_METERS - CEILING_CLEARANCE_METERS, -GLOW_REACH_METERS / 2f),
        length = GLOW_REACH_METERS,
        width = 2 * ROOM_HALF_WIDTH_METERS,
        acrossAxis = Vector3(-1f, 0f, 0f),
    ),
    // Only the flat floor in front of the seats: beyond it the steps and seats are in the way.
    GlowRegion.Bottom to GlowSheet(
        center = Vector3(0f, FLOOR_CLEARANCE_METERS, -FRONT_FLOOR_LENGTH_METERS / 2f),
        length = FRONT_FLOOR_LENGTH_METERS,
        width = 2 * ROOM_HALF_WIDTH_METERS,
        acrossAxis = Vector3(1f, 0f, 0f),
    ),
)

/** The sheets of coloured light over the walls, ceiling and floor near the screen. */
internal class ScreenGlow(private val sceneObjectOf: (Entity) -> SceneObject?) {
    private val sheets: Map<GlowRegion, GlowSheetEntity> = GLOW_SHEETS.mapValues { (_, sheet) -> GlowSheetEntity(sheet) }

    /** A dark sheet adds no light, but still covers the passthrough picture: outside the room it must go. */
    fun setVisible(isVisible: Boolean) {
        sheets.values.forEach { it.entity.setComponent(Visible(isVisible)) }
    }

    /** Colours are linear, as read from the picture. False while the sheet is still being built. */
    fun setColor(region: GlowRegion, red: Float, green: Float, blue: Float): Boolean {
        val sheet = sheets.getValue(region)
        val material = sceneObjectOf(sheet.entity)?.mesh?.materials?.firstOrNull() ?: return false
        sheet.showOn(material)
        sheet.paint(red * GLOW_STRENGTH, green * GLOW_STRENGTH, blue * GLOW_STRENGTH)
        return true
    }
}

private const val FADE_TEXTURE_WIDTH = 64
private const val FADE_TEXTURE_HEIGHT = 2
private const val BYTES_PER_PIXEL = 4
private const val SRGB_GAMMA = 2.2f

// The texture stores the light gamma-encoded, which flattens a fade; this steep, it still reads as
// light dying away along the wall.
private const val FADE_STEEPNESS = 5f

/** How much of the light is left at each step from the screen wall: quick at first, long at the end. */
private val FADE_ALONG_SHEET = FloatArray(FADE_TEXTURE_WIDTH) { column ->
    val remaining = 1f - column / (FADE_TEXTURE_WIDTH - 1f)
    remaining.pow(FADE_STEEPNESS)
}

/**
 * One sheet with the texture it shows. The textured unlit shader ignores the material colour,
 * so the colour goes into the texture itself.
 */
private class GlowSheetEntity(sheet: GlowSheet) {
    val entity: Entity = Entity.create(
        listOf(
            Mesh(Uri.parse("mesh://quad"), hittable = MeshCollision.NoCollision),
            Quad(Vector2(-sheet.length / 2f, -sheet.width / 2f), Vector2(sheet.length / 2f, sheet.width / 2f)),
            // The resource only makes the scene pick the textured shader; showOn() replaces it.
            Material().apply {
                baseTextureAndroidResourceId = R.drawable.quest3d_glow_falloff
                unlit = true
            },
            Transform(Pose(sheet.center, rotationTaking(xTo = INTO_THE_ROOM, yTo = sheet.acrossAxis))),
        ),
    )
    private val texture = SceneTexture(
        Bitmap.createBitmap(FADE_TEXTURE_WIDTH, FADE_TEXTURE_HEIGHT, Bitmap.Config.ARGB_8888),
        // Clamped: a repeating texture would bleed its bright end into its dark one.
        SamplerConfig(addressModeU = AddressMode.CLAMP_TO_EDGE, addressModeV = AddressMode.CLAMP_TO_EDGE),
    )
    private val pixels = ByteBuffer.allocateDirect(FADE_TEXTURE_WIDTH * FADE_TEXTURE_HEIGHT * BYTES_PER_PIXEL)
    private var shownOn: SceneMaterial? = null

    /** Light adds to what it falls on, and must not hide what is behind it. */
    fun showOn(material: SceneMaterial) {
        if (shownOn === material) return
        material.setAlbedoTexture(texture)
        material.setBlendMode(BlendMode.ADDITIVE)
        material.setSortOrder(SortOrder.TRANSLUCENT)
        material.setDepthWrite(DepthWrite.DISABLE)
        shownOn = material
    }

    fun paint(red: Float, green: Float, blue: Float) {
        pixels.clear()
        repeat(FADE_TEXTURE_HEIGHT) {
            for (fade in FADE_ALONG_SHEET) {
                pixels.put(srgbByte(red * fade)).put(srgbByte(green * fade)).put(srgbByte(blue * fade)).put(OPAQUE)
            }
        }
        pixels.flip()
        texture.update(pixels, FADE_TEXTURE_WIDTH, FADE_TEXTURE_HEIGHT, FADE_TEXTURE_WIDTH * BYTES_PER_PIXEL)
    }
}

private const val OPAQUE: Byte = -1

private fun srgbByte(linear: Float): Byte =
    (linear.coerceIn(0f, 1f).pow(1f / SRGB_GAMMA) * 255f).roundToInt().toByte()

/** The rotation that turns the x and y axes onto two perpendicular unit vectors. */
private fun rotationTaking(xTo: Vector3, yTo: Vector3): Quaternion {
    val zTo = Vector3(
        xTo.y * yTo.z - xTo.z * yTo.y,
        xTo.z * yTo.x - xTo.x * yTo.z,
        xTo.x * yTo.y - xTo.y * yTo.x,
    )
    // Rotation matrix with the three vectors as columns, to a quaternion; the branch on the
    // largest diagonal term keeps the square root away from zero.
    val trace = xTo.x + yTo.y + zTo.z
    return when {
        trace > 0f -> {
            val s = sqrt(trace + 1f) * 2f
            Quaternion(s / 4f, (yTo.z - zTo.y) / s, (zTo.x - xTo.z) / s, (xTo.y - yTo.x) / s)
        }
        xTo.x > yTo.y && xTo.x > zTo.z -> {
            val s = sqrt(1f + xTo.x - yTo.y - zTo.z) * 2f
            Quaternion((yTo.z - zTo.y) / s, s / 4f, (yTo.x + xTo.y) / s, (zTo.x + xTo.z) / s)
        }
        yTo.y > zTo.z -> {
            val s = sqrt(1f + yTo.y - xTo.x - zTo.z) * 2f
            Quaternion((zTo.x - xTo.z) / s, (yTo.x + xTo.y) / s, s / 4f, (zTo.y + yTo.z) / s)
        }
        else -> {
            val s = sqrt(1f + zTo.z - xTo.x - yTo.y) * 2f
            Quaternion((xTo.y - yTo.x) / s, (zTo.x + xTo.z) / s, (zTo.y + yTo.z) / s, s / 4f)
        }
    }
}


/**
 * A colour read comes back 7 frames after it is first asked for, and only one can be on its way
 * at a time. Each spot is therefore asked for this many frames in a row, and only the last
 * answer is kept; anything sooner is still the colour of the previous spot.
 */
private const val FRAMES_PER_READ = 8

// How much of the way to the colour of the picture the light moves each frame: slowly while the
// picture drifts, so it does not flicker, and fast across a cut, so it does not trail behind.
private const val SMOOTHING_PER_FRAME = 0.07f
private const val SMOOTHING_PER_FRAME_ON_A_CUT = 0.4f

// A change this large in any channel is a cut and not a drift.
private const val CUT_COLOR_DISTANCE = 0.25f
private const val SMALLEST_VISIBLE_CHANGE = 0.004f
private const val NEVER_REPORTED = -1f

/** A spot of the picture, in the picture's own coordinates, and the edge it belongs to. */
private class SamplePoint(val region: GlowRegion, val u: Float, val v: Float) {
    val color = FloatArray(3)
}

// Two spots along each edge, read in turn so every edge is refreshed twice per round. An edge
// shows the mean of its spots, so a still picture always gives the same colour.
private fun samplePoints(): List<SamplePoint> = listOf(0.3f, 0.7f).flatMap { along ->
    listOf(
        SamplePoint(GlowRegion.Left, 0.08f, along),
        SamplePoint(GlowRegion.Right, 0.92f, along),
        SamplePoint(GlowRegion.Top, along, 0.10f),
        SamplePoint(GlowRegion.Bottom, along, 0.90f),
    )
}

/**
 * Follows the colour of each edge of the picture and reports it whenever it changes visibly,
 * until the report is accepted.
 * Needs a video panel with a readable texture; with any other panel it never reports.
 */
internal class ScreenGlowSystem(
    private val videoPanel: () -> Entity?,
    private val sceneObjectOf: (Entity) -> SceneObject?,
    private val stereoLayout: () -> StereoLayout,
    private val isEnabled: () -> Boolean,
    /** The mip level read: a small one makes each read cover a patch of the picture, not a pixel. */
    private val sampleMipLevel: Int,
    /** A film being checked for 3D packing, which takes the colour reads while it lasts. */
    private val layoutProbe: () -> StereoLayoutProbe?,
    private val onColorChanged: (region: GlowRegion, red: Float, green: Float, blue: Float) -> Boolean,
) : SystemBase() {
    private val sample = FloatArray(4)
    private val points = samplePoints()
    private val pointsByRegion = points.groupBy { it.region }
    private val glows = GlowRegion.entries.associateWith { FloatArray(3) }
    // Starts off any real colour, so every sheet is painted once even while the screen is dark:
    // until then it shows the placeholder texture it was built with.
    private val reported = GlowRegion.entries.associateWith { FloatArray(3) { NEVER_REPORTED } }
    private var currentPoint = 0
    private var framesOnCurrentPoint = 0
    private var failureLogged = false

    override fun execute() {
        val probe = layoutProbe()
        when {
            probe != null -> readForProbe(probe)
            isEnabled() -> readCurrentPoint()
            else -> points.forEach { it.color.fill(0f) }
        }
        GlowRegion.entries.forEach(::fadeTowardsPictureColor)
    }

    // Only one read can be on its way, so the room light holds its colour while the probe reads.
    private fun readForProbe(probe: StereoLayoutProbe) {
        val texture = videoTexture() ?: return
        val (u, v) = probe.nextPlace()
        val answered = texture.readAverageColor(sample, sampleMipLevel, u, v)
        framesOnCurrentPoint++
        if (framesOnCurrentPoint < FRAMES_PER_READ) return
        framesOnCurrentPoint = 0
        if (answered) probe.onColorRead(sample[0], sample[1], sample[2])
    }

    private fun readCurrentPoint() {
        val texture = videoTexture() ?: return
        val point = points[currentPoint]
        val (u, v) = stereoLayout().textureCoordinatesOf(point.u, point.v)
        val answered = texture.readAverageColor(sample, sampleMipLevel, u, v)
        framesOnCurrentPoint++
        if (framesOnCurrentPoint < FRAMES_PER_READ) return
        if (answered) sample.copyInto(point.color, endIndex = 3)
        framesOnCurrentPoint = 0
        currentPoint = (currentPoint + 1) % points.size
    }

    private fun fadeTowardsPictureColor(region: GlowRegion) {
        val glow = glows.getValue(region)
        val regionPoints = pointsByRegion.getValue(region)
        val lastReported = reported.getValue(region)
        val target = FloatArray(3) { channel ->
            regionPoints.sumOf { it.color[channel].toDouble() }.toFloat() / regionPoints.size
        }
        val distance = (0..2).maxOf { abs(target[it] - glow[it]) }
        val suddenness = (distance / CUT_COLOR_DISTANCE).coerceAtMost(1f)
        val smoothing = SMOOTHING_PER_FRAME + (SMOOTHING_PER_FRAME_ON_A_CUT - SMOOTHING_PER_FRAME) * suddenness
        for (channel in 0..2) glow[channel] += (target[channel] - glow[channel]) * smoothing
        val changed = (0..2).any { abs(glow[it] - lastReported[it]) > SMALLEST_VISIBLE_CHANGE }
        if (!changed) return
        // A sheet that is still being built takes no colour yet: report again next frame.
        if (onColorChanged(region, glow[0], glow[1], glow[2])) glow.copyInto(lastReported)
    }

    private fun videoTexture(): SceneTexture? =
        try {
            (videoPanel()?.let(sceneObjectOf) as? PanelSceneObject)?.texture
        } catch (error: RuntimeException) {
            // A panel without a readable texture: the room simply stays on the house lights.
            if (!failureLogged) Log.w(TAG, "Video panel texture is not readable", error)
            failureLogged = true
            null
        }
}

/** Where a spot of the picture is in the video frame, which packs one picture per eye. */
private fun StereoLayout.textureCoordinatesOf(u: Float, v: Float): Pair<Float, Float> =
    when (this) {
        StereoLayout.Mono -> u to v
        StereoLayout.SideBySide, StereoLayout.SideBySideFlat -> u / 2f to v
        StereoLayout.OverUnder, StereoLayout.OverUnderFlat -> u to v / 2f
    }
