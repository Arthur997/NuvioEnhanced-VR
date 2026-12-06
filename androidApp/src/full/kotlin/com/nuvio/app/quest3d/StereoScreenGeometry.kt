package com.nuvio.app.quest3d

import com.nuvio.app.features.player.StereoLayout

// "Full" releases store each eye at its real shape, doubling the frame along the packing axis;
// "half" releases squeeze both eyes into a normal frame. No film is wider than 3:1 or taller
// than 1.2:1 on its own, so a frame past these limits can only be a full one.
private const val WIDEST_HALF_SIDE_BY_SIDE_ASPECT = 3.0f
private const val TALLEST_HALF_OVER_UNDER_ASPECT = 1.2f

internal data class ScreenSizeMeters(val width: Float, val height: Float)

internal data class FrameSizePx(val width: Int, val height: Int)

/**
 * The frame the panel buffer holds. 1080p per eye: the headset cannot resolve more than that on a
 * screen of these sizes, and every extra pixel is copied and scaled down on each frame of video.
 */
internal fun StereoLayout.largestFrameSizePx(): FrameSizePx =
    when (this) {
        StereoLayout.Mono -> FrameSizePx(width = 1920, height = 1080)
        StereoLayout.SideBySide, StereoLayout.SideBySideFlat -> FrameSizePx(width = 3840, height = 1080)
        StereoLayout.OverUnder, StereoLayout.OverUnderFlat -> FrameSizePx(width = 1920, height = 2160)
    }

/** Shape of the picture one eye should see, from the size of the packed frame. */
internal fun eyeAspectRatio(frameWidthPx: Int, frameHeightPx: Int, layout: StereoLayout): Float {
    val frameAspect = frameWidthPx.toFloat() / frameHeightPx.toFloat()
    return when (layout) {
        StereoLayout.Mono -> frameAspect
        StereoLayout.SideBySide, StereoLayout.SideBySideFlat ->
            if (frameAspect > WIDEST_HALF_SIDE_BY_SIDE_ASPECT) frameAspect / 2f else frameAspect
        StereoLayout.OverUnder, StereoLayout.OverUnderFlat ->
            if (frameAspect < TALLEST_HALF_OVER_UNDER_ASPECT) frameAspect * 2f else frameAspect
    }
}

/** The biggest picture of [eyeAspectRatio] that fits on [screen]. */
internal fun pictureSizeFor(eyeAspectRatio: Float, screen: ScreenPlacement): ScreenSizeMeters {
    val screenAspect = screen.widthMeters / screen.heightMeters
    return if (eyeAspectRatio >= screenAspect) {
        ScreenSizeMeters(screen.widthMeters, screen.widthMeters / eyeAspectRatio)
    } else {
        ScreenSizeMeters(screen.heightMeters * eyeAspectRatio, screen.heightMeters)
    }
}
