package com.nuvio.app.quest3d

import kotlin.math.abs

/*
 * A film looks even only when every one of its frames stays on the display for the same number
 * of refreshes. The rates below are the ones the headset offers; it refuses any other, and it
 * offers none at all above 72 Hz to an app whose manifest does not list the headsets it supports.
 */

/** Smooth for pointing at things, and what the headset itself picks for an app that is not playing. */
internal const val BROWSING_DISPLAY_RATE_HZ = 90f

// How far a frame rate may be from a round one and still count as it: 23.976 is 24.
private const val FRAME_RATE_TOLERANCE = 0.5f

/** The display rates that show a film of [framesPerSecond] evenly, best first. */
internal fun displayRatesFor(framesPerSecond: Float): List<Float> =
    when {
        // Three refreshes per frame. 96 Hz would be four, at a third more work for the same picture.
        framesPerSecond.isAbout(24f) -> listOf(72f)
        framesPerSecond.isAbout(25f) || framesPerSecond.isAbout(50f) -> listOf(100f)
        framesPerSecond.isAbout(30f) -> listOf(90f)
        // The headset has no 60 Hz for an app, so each frame is shown twice.
        framesPerSecond.isAbout(60f) -> listOf(120f)
        else -> emptyList()
    } + FALLBACK_DISPLAY_RATE_HZ

// What every film played at before, and still even for the most common rate.
private const val FALLBACK_DISPLAY_RATE_HZ = 72f

private fun Float.isAbout(rate: Float): Boolean = abs(this - rate) < FRAME_RATE_TOLERANCE
