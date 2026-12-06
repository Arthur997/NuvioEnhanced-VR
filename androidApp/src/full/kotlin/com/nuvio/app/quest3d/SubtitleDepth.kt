package com.nuvio.app.quest3d

import androidx.annotation.StringRes
import com.meta.spatial.core.Pose
import com.meta.spatial.core.Vector3
import com.nuvio.android.R

/**
 * How far in front of the screen the subtitles and the player controls hang, as a fraction of
 * the way from the screen to the viewer. Things that come out of a 3D film cross subtitles that
 * sit on the screen surface, which the eyes cannot make sense of.
 */
internal enum class SubtitleDepth(@StringRes val labelRes: Int, val towardsViewer: Float) {
    OnScreen(R.string.quest3d_subtitle_depth_on_screen, 0f),
    InFront(R.string.quest3d_subtitle_depth_in_front, 0.06f),
    WellInFront(R.string.quest3d_subtitle_depth_well_in_front, 0.15f),
}

/**
 * This pose moved towards [viewer] by a fraction of the way. Something moved so and shrunk by the
 * same fraction covers exactly what it covered before, as the viewer sees it.
 */
internal fun Pose.movedTowards(viewer: Vector3, fraction: Float): Pose =
    Pose(t.plus(viewer.minus(t).times(fraction)), q)
