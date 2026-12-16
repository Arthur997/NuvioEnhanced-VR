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
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * The light the picture throws into the room. Each edge of the picture lights what is next to
 * it: the left edge the left wall and the strip of the screen wall beside it, the top edge the
 * ceiling and the strip above the screen, and so on.
 *
 * The scene has no local lights to do this with, so it is drawn: sheets laid over the surfaces,
 * blended additively, each showing a small texture repainted with the colour of its edge of the
 * picture. The texture is a pool of light and not a flat tint: it dies away along the room and
 * towards both of its sides, so a sheet has no edge to be seen and two sheets that meet in a
 * corner of the room are both dark there instead of adding up.
 */

private const val TAG = "Quest3dGlow"

/** How far along the room the light of the screen reaches before fading out. */
private const val GLOW_REACH_METERS = 9f

/** A real screen lights its room faintly: the sheets add only this share of the picture colour. */
private const val GLOW_STRENGTH = 0.27f

// The wall behind the screen is lit by what the room throws back, less than the room itself.
private const val SCREEN_WALL_SHARE = 0.75f
// The floor past the stage is further from the picture than the stage is.
private const val FLOOR_PAST_STAGE_SHARE = 0.5f

// The sheets float this far off their surface: the wall ones clear of the pilasters, the lamps
// showing through; the ceiling one clear of the beams.
private const val WALL_CLEARANCE_METERS = 0.18f
private const val CEILING_CLEARANCE_METERS = 0.34f
private const val FLOOR_CLEARANCE_METERS = 0.03f
// Between the wall and the frame of the picture, which hangs 0.05 m off it.
private const val SCREEN_WALL_CLEARANCE_METERS = 0.03f

// The low stage under the screen, as in GenerateCinemaRoom.java.
private const val STAGE_DEPTH_METERS = 1.4f
private const val STAGE_HEIGHT_METERS = 0.48f

private const val SCREEN_HALF_WIDTH_METERS = SCREEN_WIDTH_METERS / 2f
private const val SCREEN_BOTTOM_EDGE_METERS = 0.6f
private const val SCREEN_TOP_EDGE_METERS = SCREEN_BOTTOM_EDGE_METERS + SCREEN_HEIGHT_METERS
// The strips on the screen wall start past the frame around the picture.
private const val FRAME_ALLOWANCE_METERS = 0.07f

/** An edge of the picture, with the surfaces of the room it lights. */
internal enum class GlowRegion { Left, Right, Top, Bottom }

/** How the light of a sheet is spread over it. */
private enum class GlowShape {
    /** Along the room from the screen wall: a long fade, brightest down the middle of the surface. */
    AlongTheRoom,

    /** On the screen wall, outwards from an edge of the picture: a short fade, even along that edge. */
    BesideThePicture,
}

/**
 * Where a glow sheet lies. A sheet is a flat rectangle whose own x axis is [fadeAxis], the
 * direction its light dies away in, starting from its bright end.
 *
 * A quad is drawn on the side its z axis points away from, so [acrossAxis] is chosen to make
 * that axis point into the surface behind the sheet.
 */
private class GlowSheet(
    val brightEnd: Vector3,
    val fadeAxis: Vector3,
    val acrossAxis: Vector3,
    val length: Float,
    val width: Float,
    val shape: GlowShape,
    val share: Float = 1f,
    /** How far in from each of its two sides the light of the sheet takes to reach full strength. */
    val sideTaperMeters: Float = 0f,
) {
    val center: Vector3 get() = brightEnd.plus(fadeAxis.times(length / 2f))
}

private val INTO_THE_ROOM = Vector3(0f, 0f, -1f)
private val LEFTWARDS = Vector3(-1f, 0f, 0f)
private val RIGHTWARDS = Vector3(1f, 0f, 0f)
private val UPWARDS = Vector3(0f, 1f, 0f)
private val DOWNWARDS_AXIS = Vector3(0f, -1f, 0f)

private const val SIDE_STRIP_WIDTH_METERS = ROOM_HALF_WIDTH_METERS - SCREEN_HALF_WIDTH_METERS - FRAME_ALLOWANCE_METERS
private const val TOP_STRIP_HEIGHT_METERS = ROOM_HEIGHT_METERS - SCREEN_TOP_EDGE_METERS - FRAME_ALLOWANCE_METERS

// A strip runs a little past the two corners of the picture it starts from, and is dark by the
// time it gets there: past a corner the wall is beside no edge of the picture, and the strips of
// two edges would add up.
private const val STRIP_OVERRUN_METERS = SCREEN_BOTTOM_EDGE_METERS
private const val STRIP_TAPER_METERS = 1.1f
private const val SCREEN_MIDDLE_HEIGHT_METERS = SCREEN_BOTTOM_EDGE_METERS + SCREEN_HEIGHT_METERS / 2f
private const val SIDE_STRIP_SPAN_METERS = SCREEN_HEIGHT_METERS + 2 * STRIP_OVERRUN_METERS
private const val TOP_STRIP_SPAN_METERS = SCREEN_WIDTH_METERS + 2 * STRIP_OVERRUN_METERS

private val GLOW_SHEETS: Map<GlowRegion, List<GlowSheet>> = mapOf(
    GlowRegion.Left to listOf(
        GlowSheet(
            brightEnd = Vector3(-ROOM_HALF_WIDTH_METERS + WALL_CLEARANCE_METERS, ROOM_HEIGHT_METERS / 2f, 0f),
            fadeAxis = INTO_THE_ROOM,
            acrossAxis = DOWNWARDS_AXIS,
            length = GLOW_REACH_METERS,
            width = ROOM_HEIGHT_METERS,
            shape = GlowShape.AlongTheRoom,
        ),
        GlowSheet(
            brightEnd = Vector3(-SCREEN_HALF_WIDTH_METERS - FRAME_ALLOWANCE_METERS, SCREEN_MIDDLE_HEIGHT_METERS, -SCREEN_WALL_CLEARANCE_METERS),
            fadeAxis = LEFTWARDS,
            acrossAxis = DOWNWARDS_AXIS,
            length = SIDE_STRIP_WIDTH_METERS,
            width = SIDE_STRIP_SPAN_METERS,
            shape = GlowShape.BesideThePicture,
            share = SCREEN_WALL_SHARE,
            sideTaperMeters = STRIP_TAPER_METERS,
        ),
    ),
    GlowRegion.Right to listOf(
        GlowSheet(
            brightEnd = Vector3(ROOM_HALF_WIDTH_METERS - WALL_CLEARANCE_METERS, ROOM_HEIGHT_METERS / 2f, 0f),
            fadeAxis = INTO_THE_ROOM,
            acrossAxis = UPWARDS,
            length = GLOW_REACH_METERS,
            width = ROOM_HEIGHT_METERS,
            shape = GlowShape.AlongTheRoom,
        ),
        GlowSheet(
            brightEnd = Vector3(SCREEN_HALF_WIDTH_METERS + FRAME_ALLOWANCE_METERS, SCREEN_MIDDLE_HEIGHT_METERS, -SCREEN_WALL_CLEARANCE_METERS),
            fadeAxis = RIGHTWARDS,
            acrossAxis = UPWARDS,
            length = SIDE_STRIP_WIDTH_METERS,
            width = SIDE_STRIP_SPAN_METERS,
            shape = GlowShape.BesideThePicture,
            share = SCREEN_WALL_SHARE,
            sideTaperMeters = STRIP_TAPER_METERS,
        ),
    ),
    GlowRegion.Top to listOf(
        GlowSheet(
            brightEnd = Vector3(0f, ROOM_HEIGHT_METERS - CEILING_CLEARANCE_METERS, 0f),
            fadeAxis = INTO_THE_ROOM,
            acrossAxis = LEFTWARDS,
            length = GLOW_REACH_METERS,
            width = 2 * ROOM_HALF_WIDTH_METERS,
            shape = GlowShape.AlongTheRoom,
        ),
        GlowSheet(
            brightEnd = Vector3(0f, SCREEN_TOP_EDGE_METERS + FRAME_ALLOWANCE_METERS, -SCREEN_WALL_CLEARANCE_METERS),
            fadeAxis = UPWARDS,
            acrossAxis = LEFTWARDS,
            length = TOP_STRIP_HEIGHT_METERS,
            width = TOP_STRIP_SPAN_METERS,
            shape = GlowShape.BesideThePicture,
            share = SCREEN_WALL_SHARE,
            sideTaperMeters = STRIP_TAPER_METERS,
        ),
    ),
    // The bottom edge lights the stage under it, then the flat floor up to the seats: beyond
    // that the steps and seats are in the way.
    GlowRegion.Bottom to listOf(
        GlowSheet(
            brightEnd = Vector3(0f, STAGE_HEIGHT_METERS + FLOOR_CLEARANCE_METERS, 0f),
            fadeAxis = INTO_THE_ROOM,
            acrossAxis = RIGHTWARDS,
            length = STAGE_DEPTH_METERS,
            width = 2 * ROOM_HALF_WIDTH_METERS,
            shape = GlowShape.AlongTheRoom,
        ),
        GlowSheet(
            brightEnd = Vector3(0f, FLOOR_CLEARANCE_METERS, -STAGE_DEPTH_METERS),
            fadeAxis = INTO_THE_ROOM,
            acrossAxis = RIGHTWARDS,
            length = FRONT_FLOOR_LENGTH_METERS - STAGE_DEPTH_METERS,
            width = 2 * ROOM_HALF_WIDTH_METERS,
            shape = GlowShape.AlongTheRoom,
            share = FLOOR_PAST_STAGE_SHARE,
        ),
    ),
)

/** The sheets of coloured light over the walls, ceiling, stage and floor near the screen. */
internal class ScreenGlow(private val sceneObjectOf: (Entity) -> SceneObject?) {
    private val sheets: Map<GlowRegion, List<GlowSheetEntity>> =
        GLOW_SHEETS.mapValues { (_, regionSheets) -> regionSheets.map(::GlowSheetEntity) }

    /** A dark sheet adds no light, but still covers the passthrough picture: outside the room it must go. */
    fun setVisible(isVisible: Boolean) {
        sheets.values.flatten().forEach { it.entity.setComponent(Visible(isVisible)) }
    }

    /** Colours are linear, as read from the picture. False while a sheet is still being built. */
    fun setColor(region: GlowRegion, red: Float, green: Float, blue: Float): Boolean {
        val regionSheets = sheets.getValue(region)
        val materials = regionSheets.map { sceneObjectOf(it.entity)?.mesh?.materials?.firstOrNull() ?: return false }
        regionSheets.forEachIndexed { index, sheet ->
            sheet.showOn(materials[index])
            sheet.paint(red * GLOW_STRENGTH, green * GLOW_STRENGTH, blue * GLOW_STRENGTH)
        }
        return true
    }
}

private const val LIGHT_TEXTURE_WIDTH = 64
private const val LIGHT_TEXTURE_HEIGHT = 32
private const val BYTES_PER_PIXEL = 4
private const val SRGB_GAMMA = 2.2f

// The texture stores the light gamma-encoded, which flattens a fade; this steep, it still reads as
// light dying away along the wall.
private const val FADE_STEEPNESS_ALONG_THE_ROOM = 5f
private const val FADE_STEEPNESS_BESIDE_THE_PICTURE = 3.5f

// A surface that meets the screen wall is grazed by the picture there, and takes a little way
// to catch its light.
private const val RISE_SHARE_OF_LENGTH = 0.04f

private fun smoothStep(amount: Float): Float {
    val clamped = amount.coerceIn(0f, 1f)
    return clamped * clamped * (3f - 2f * clamped)
}

/** How much light is left at a spot of the sheet: [along] and [across] run from 0 to 1 over it. */
private fun GlowSheet.lightAt(along: Float, across: Float): Float = when (shape) {
    GlowShape.AlongTheRoom ->
        smoothStep(along / RISE_SHARE_OF_LENGTH) * (1f - along).pow(FADE_STEEPNESS_ALONG_THE_ROOM) *
            sin(PI.toFloat() * across)
    GlowShape.BesideThePicture ->
        (1f - along).pow(FADE_STEEPNESS_BESIDE_THE_PICTURE) *
            smoothStep(across * width / sideTaperMeters) * smoothStep((1f - across) * width / sideTaperMeters)
}

/** The first and last texels are dark, so a clamped sampler adds nothing past the rim of a sheet. */
private fun lightTextureOf(sheet: GlowSheet): FloatArray =
    FloatArray(LIGHT_TEXTURE_WIDTH * LIGHT_TEXTURE_HEIGHT) { texel ->
        val column = texel % LIGHT_TEXTURE_WIDTH
        val row = texel / LIGHT_TEXTURE_WIDTH
        val isOnTheRim = column == LIGHT_TEXTURE_WIDTH - 1 || row == 0 || row == LIGHT_TEXTURE_HEIGHT - 1
        if (isOnTheRim) return@FloatArray 0f
        val along = column / (LIGHT_TEXTURE_WIDTH - 1f)
        val across = row / (LIGHT_TEXTURE_HEIGHT - 1f)
        sheet.share * sheet.lightAt(along, across)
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
            Transform(Pose(sheet.center, rotationTaking(xTo = sheet.fadeAxis, yTo = sheet.acrossAxis))),
        ),
    )
    private val light = lightTextureOf(sheet)
    private val texture = SceneTexture(
        Bitmap.createBitmap(LIGHT_TEXTURE_WIDTH, LIGHT_TEXTURE_HEIGHT, Bitmap.Config.ARGB_8888),
        // Clamped: a repeating texture would bleed its bright end into its dark one.
        SamplerConfig(addressModeU = AddressMode.CLAMP_TO_EDGE, addressModeV = AddressMode.CLAMP_TO_EDGE),
    )
    private val pixels = ByteBuffer.allocateDirect(light.size * BYTES_PER_PIXEL)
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
        for (amount in light) {
            pixels.put(srgbByte(red * amount)).put(srgbByte(green * amount)).put(srgbByte(blue * amount)).put(OPAQUE)
        }
        pixels.flip()
        texture.update(pixels, LIGHT_TEXTURE_WIDTH, LIGHT_TEXTURE_HEIGHT, LIGHT_TEXTURE_WIDTH * BYTES_PER_PIXEL)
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

// A surface is lit by the whole picture, and most by the edge next to it: this share of its
// light is the colour of that edge, the rest the colour of the picture as a whole. Without the
// second part a bright scene with dark edges, a sunset say, would leave the room dark.
private const val EDGE_SHARE_OF_LIGHT = 0.55f

/** A spot of the picture, in the picture's own coordinates, and the edge it belongs to, if any. */
private class SamplePoint(val region: GlowRegion?, val u: Float, val v: Float) {
    val color = FloatArray(3)
}

// Two spots along each edge and two in the middle, read in turn. An edge shows the mean of its
// spots, so a still picture always gives the same colour.
private fun samplePoints(): List<SamplePoint> = listOf(0.3f, 0.7f).flatMap { along ->
    listOf(
        SamplePoint(GlowRegion.Left, 0.08f, along),
        SamplePoint(GlowRegion.Right, 0.92f, along),
        SamplePoint(GlowRegion.Top, along, 0.10f),
        SamplePoint(GlowRegion.Bottom, along, 0.90f),
        SamplePoint(region = null, along, 0.5f),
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
    private val pointsByRegion = points.filter { it.region != null }.groupBy { it.region }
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
            EDGE_SHARE_OF_LIGHT * regionPoints.meanOf(channel) + (1f - EDGE_SHARE_OF_LIGHT) * points.meanOf(channel)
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

private fun List<SamplePoint>.meanOf(channel: Int): Float = sumOf { it.color[channel].toDouble() }.toFloat() / size

/** Where a spot of the picture is in the video frame, which packs one picture per eye. */
private fun StereoLayout.textureCoordinatesOf(u: Float, v: Float): Pair<Float, Float> =
    when (this) {
        StereoLayout.Mono -> u to v
        StereoLayout.SideBySide, StereoLayout.SideBySideFlat -> u / 2f to v
        StereoLayout.OverUnder, StereoLayout.OverUnderFlat -> u to v / 2f
    }
