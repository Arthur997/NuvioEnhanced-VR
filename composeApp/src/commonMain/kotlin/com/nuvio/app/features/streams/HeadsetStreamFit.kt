package com.nuvio.app.features.streams

import com.nuvio.app.features.player.Stereo3d
import com.nuvio.app.features.player.StereoLayout
import com.nuvio.app.features.player.detectStereoLayout

/*
 * Quest 3D: what the stream ranking has to know about a headset. The ranking is written for
 * phones and televisions; a headset differs from both in a few ways that decide whether a film
 * plays at all, and upstream files only carry one-line calls in to here.
 */

// A Blu-ray 3D keeps its second eye in an MVC stream that no decoder here reads, and a disc image
// is not a film file. Both can be the largest and best-looking entry of a list; the first plays
// at a few frames per second and the second not at all.
private const val UNPLAYABLE_PENALTY = -80.0

// Dolby Vision streams now route to Libmpv with BT.2446a -> SDR tone-mapping on Quest instead of
// failing to open, though SDR/HDR10 remain lighter on the GPU.
private const val DOLBY_VISION_PENALTY = -35.0

// The lenses show standard range, so a high range film is at best shown dimmer than intended.
// SmartStreamDevice reports SDR on headsets (so HDR no longer receives an HDR display bonus);
// this penalty cleanly prefers SDR releases when both SDR and HDR10/HDR10+ are available.
private const val HIGH_RANGE_PENALTY = -15.0

// A cinema screen fills about half the view, which is close to 1080 lines of the headset's own
// pixels: beyond that a film costs bandwidth, heat and battery for detail the lenses cannot show.
private const val FULL_HD_BONUS = 10.0

// A flat 1080-line Blu-ray tops out near 40 GB. One well past that carries a second picture.
private const val LARGEST_FLAT_FULL_HD_BYTES = 45_000_000_000L

// The smallest a Blu-ray 3D gets. A 3D film below it was re-encoded, and those are packed
// side by side or over-under even when their name does not say so.
private const val SMALLEST_BLURAY_3D_BYTES = 25_000_000_000L

private const val TAG_START = "(^|[^a-z0-9])"
private const val TAG_END = "([^a-z0-9]|$)"
private val NAME_SEPARATORS = Regex("[._\\-\\[\\]()|/,:]+")
private val THREE_D_TAG = Regex("${TAG_START}3d$TAG_END")
private val SECOND_EYE_STREAM_TAG = Regex("$TAG_START(mvc|bd3d|bluray3d|blu ray 3d|frame packed)$TAG_END")
private val DISC_IMAGE_TAG = Regex("$TAG_START(iso|bdmv|bdiso|bd25|bd50|bd66|bd100)$TAG_END")
private val REMUX_TAG = Regex("${TAG_START}remux$TAG_END")
private val FULL_HD_TAG = Regex("$TAG_START(1080p|1080i|1080)$TAG_END")

/** What a headset adds to or takes from the score of [stream]. Zero everywhere else. */
internal fun headsetFit(stream: StreamItem, info: SmartStreamInfo): Double {
    if (Stereo3d.cinema == null) return 0.0
    val names = StreamBadgeMatcher.badgeMatchCandidates(stream)
    var fit = 0.0
    if (headsetCannotPlay(names, info.sizeBytes)) fit += UNPLAYABLE_PENALTY
    fit += when (info.hdr) {
        SmartHdr.DOLBY_VISION -> DOLBY_VISION_PENALTY
        SmartHdr.HDR10, SmartHdr.HDR10_PLUS -> HIGH_RANGE_PENALTY
        null -> 0.0
    }
    if (info.resolution == SmartResolution.FHD1080) fit += FULL_HD_BONUS
    return fit
}

/**
 * Whether a release known by these [names] is a disc image or a Blu-ray 3D, neither of which a
 * headset plays. Always false outside a headset.
 */
internal fun headsetCannotPlay(names: List<String>, sizeBytes: Long?): Boolean {
    if (Stereo3d.cinema == null) return false
    val text = names.asTagText()
    if (DISC_IMAGE_TAG.containsMatchIn(text) || SECOND_EYE_STREAM_TAG.containsMatchIn(text)) return true
    val size = sizeBytes ?: 0L
    if (FULL_HD_TAG.containsMatchIn(text) && size > LARGEST_FLAT_FULL_HD_BYTES) return true
    val isPackedForTwoEyes = detectStereoLayout(names) in setOf(StereoLayout.SideBySide, StereoLayout.OverUnder)
    val isStraightFromDisc = REMUX_TAG.containsMatchIn(text) || size >= SMALLEST_BLURAY_3D_BYTES
    return THREE_D_TAG.containsMatchIn(text) && isStraightFromDisc && !isPackedForTwoEyes
}

private fun List<String>.asTagText(): String = joinToString(" ").lowercase().replace(NAME_SEPARATORS, " ")

/**
 * Whether automatic selection picks by ranking. In a headset "first stream" means the first one
 * that suits it, not the first one an addon happens to list.
 */
internal fun SmartStreamSettings.picksByRanking(mode: StreamAutoPlayMode): Boolean =
    autoPlay || (Stereo3d.cinema != null && mode == StreamAutoPlayMode.FIRST_STREAM)
