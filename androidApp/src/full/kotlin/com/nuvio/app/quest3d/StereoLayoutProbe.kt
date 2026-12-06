package com.nuvio.app.quest3d

import com.nuvio.app.features.player.StereoLayout
import kotlin.math.abs

/*
 * A release that does not say how it is packed plays as a flat film. A 3D one then shows its two
 * pictures side by side, or one over the other. Those two pictures are nearly the same picture,
 * which a flat film's two halves are not: comparing spots of one half with the same spots of the
 * other tells the two apart without knowing anything about the film.
 */

// Spots inside one half, away from its edges and from where letterbox bars are: two rows of three.
private val PROBE_COLUMNS = listOf(0.2f, 0.5f, 0.8f)
private val PROBE_ROWS = listOf(0.35f, 0.65f)
private val PROBE_SPOTS = PROBE_ROWS.flatMap { v -> PROBE_COLUMNS.map { u -> u to v } }

// Two halves this alike are two eyes' views of one scene. They are never quite the same: each
// eye sees things from its own side.
private const val SAME_PICTURE_DIFFERENCE = 0.12f

// The other pairing must then be clearly less alike, or the picture is just uniform.
private const val CLEARLY_DIFFERENT_FACTOR = 3f
private const val CLEARLY_DIFFERENT_MARGIN = 0.05f

// A flat film has scenes whose two halves are alike on their own: a horizon has the same sky and
// the same ground on the left as on the right. So a half must itself change this much along the
// direction the halves are side by side in, for its twin to mean anything.
private const val LEAST_VARIED_PICTURE = 0.1f

// Scenes that say nothing are skipped, up to this many looks, and the answer must come three times.
private const val MOST_LOOKS = 24
private const val LOOKS_THAT_MUST_AGREE = 3

/** Where one spot is in each of the four half-frames a packed film could have. */
private class ProbeSpot(u: Float, v: Float) {
    val places = listOf(u / 2f to v, 0.5f + u / 2f to v, u to v / 2f, u to 0.5f + v / 2f)
    val colors = List(places.size) { FloatArray(3) }
}

private const val LEFT_HALF = 0
private const val RIGHT_HALF = 1
private const val TOP_HALF = 2
private const val BOTTOM_HALF = 3

/**
 * Looks at a film that plays as flat until it is sure the film is packed for two eyes, or has
 * looked enough. Fed one colour read at a time: [nextPlace] says where to read, [onColorRead]
 * takes the answer.
 */
internal class StereoLayoutProbe {
    private val spots = PROBE_SPOTS.map { (u, v) -> ProbeSpot(u, v) }
    private var spotIndex = 0
    private var placeIndex = 0
    private var looks = 0
    private var agreeingLooks = 0
    private var lastAnswer: StereoLayout? = null

    /** The packing found, once found. */
    var detected: StereoLayout? = null
        private set

    val isDone: Boolean get() = detected != null || looks >= MOST_LOOKS

    /** Where in the frame the next colour is wanted. */
    fun nextPlace(): Pair<Float, Float> = spots[spotIndex].places[placeIndex]

    fun onColorRead(red: Float, green: Float, blue: Float) {
        val color = spots[spotIndex].colors[placeIndex]
        color[0] = red
        color[1] = green
        color[2] = blue
        placeIndex++
        if (placeIndex < spots[spotIndex].places.size) return
        placeIndex = 0
        spotIndex++
        if (spotIndex < spots.size) return
        spotIndex = 0
        concludeLook()
    }

    private fun concludeLook() {
        looks++
        val answer = packingSeen() ?: return
        agreeingLooks = if (answer == lastAnswer) agreeingLooks + 1 else 1
        lastAnswer = answer
        if (agreeingLooks >= LOOKS_THAT_MUST_AGREE) detected = answer
    }

    /** The packing this look shows, or null for a look that does not tell. */
    private fun packingSeen(): StereoLayout? {
        val sideBySide = difference(LEFT_HALF, RIGHT_HALF)
        val overUnder = difference(TOP_HALF, BOTTOM_HALF)
        return when {
            sideBySide.isSamePictureUnlike(overUnder) && varietyAlongRows() >= LEAST_VARIED_PICTURE -> StereoLayout.SideBySide
            overUnder.isSamePictureUnlike(sideBySide) && varietyAlongColumns() >= LEAST_VARIED_PICTURE -> StereoLayout.OverUnder
            else -> null
        }
    }

    private fun Float.isSamePictureUnlike(other: Float): Boolean =
        this < SAME_PICTURE_DIFFERENCE && other > this * CLEARLY_DIFFERENT_FACTOR + CLEARLY_DIFFERENT_MARGIN

    /** How unlike two half-frames are, spot for spot. */
    private fun difference(half: Int, otherHalf: Int): Float =
        spots.map { spot -> colorDistance(spot.colors[half], spot.colors[otherHalf]) }.average().toFloat()

    /** How much the left half changes from left to right. Spots come row by row. */
    private fun varietyAlongRows(): Float =
        spots.chunked(PROBE_COLUMNS.size).maxOf { row -> spread(row.map { it.colors[LEFT_HALF] }) }

    /** How much the top half changes from top to bottom. */
    private fun varietyAlongColumns(): Float =
        PROBE_COLUMNS.indices.maxOf { column ->
            spread(spots.filterIndexed { index, _ -> index % PROBE_COLUMNS.size == column }.map { it.colors[TOP_HALF] })
        }

    private fun spread(colors: List<FloatArray>): Float =
        colors.drop(1).maxOfOrNull { colorDistance(it, colors.first()) } ?: 0f
}

private fun colorDistance(color: FloatArray, other: FloatArray): Float =
    (0..2).maxOf { abs(color[it] - other[it]) }
