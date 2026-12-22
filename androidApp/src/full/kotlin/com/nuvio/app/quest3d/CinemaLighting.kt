package com.nuvio.app.quest3d

import androidx.annotation.StringRes
import com.meta.spatial.core.Vector3
import com.meta.spatial.runtime.Scene
import com.nuvio.android.R
import kotlin.math.pow

// The light of the room is painted into the model, so the scene only needs ambient light for any
// non-room meshes. Pointing the faint directional light upwards avoids V + L = 0 (NaN) on floors.
private val FAINTEST_DIRECTIONAL_LIGHT = Vector3(0.001f)
private val UPWARDS = Vector3(0f, 1f, 0f)

/**
 * The dimmer for the room lights. [level] multiplies the painted light of the room: at 1 the room
 * is as bright as it was painted, which next to a film is a room with the lights left on.
 */
internal enum class HouseLight(@StringRes val labelRes: Int, val level: Float, val sliderPercent: Float) {
    Off(R.string.quest3d_house_light_off, 0f, 0f),
    Low(R.string.quest3d_house_light_low, 0.12f, 0.25f),
    Medium(R.string.quest3d_house_light_medium, 0.3f, 0.50f),
    High(R.string.quest3d_house_light_high, 0.6f, 0.75f),
    Full(R.string.quest3d_house_light_full, 1f, 1f),
}

/** Perceptual curve from slider 0..1 to linear room light level 0..1 (fine control in dark scenes). */
internal fun houseLightLinearLevel(sliderPercent: Float): Float {
    val clamped = sliderPercent.coerceIn(0f, 1f)
    return if (clamped <= 0.005f) 0f else clamped.pow(1.6f)
}

/** The house lights of the room. The light of the screen is handled by [RoomScreenLighting]. */
internal class CinemaLighting(private val scene: Scene) {
    var houseLightPercent = HouseLight.Medium.sliderPercent
        set(value) {
            field = value.coerceIn(0f, 1f)
            apply()
        }

    fun apply() {
        val level = houseLightLinearLevel(houseLightPercent)
        scene.setLightingEnvironment(
            ambientColor = Vector3(level),
            sunColor = FAINTEST_DIRECTIONAL_LIGHT,
            sunDirection = UPWARDS,
            environmentIntensity = 0f,
        )
    }
}
