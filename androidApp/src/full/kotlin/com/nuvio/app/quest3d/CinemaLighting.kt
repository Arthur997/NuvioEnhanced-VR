package com.nuvio.app.quest3d

import androidx.annotation.StringRes
import com.meta.spatial.core.Vector3
import com.meta.spatial.runtime.Scene
import com.nuvio.android.R

// The light of the room is painted into the model, so the scene only needs ambient light, which
// scales that painting up and down. A directional light would wash it out; but with exactly none
// the renderer leaves black specks where highlights would be, so the faintest one is kept.
private val FAINTEST_DIRECTIONAL_LIGHT = Vector3(0.001f)
private val DOWNWARDS = Vector3(0f, -1f, 0f)

/** The dimmer for the room lights. [level] multiplies the painted light of the room. */
internal enum class HouseLight(@StringRes val labelRes: Int, val level: Float) {
    Off(R.string.quest3d_house_light_off, 0f),
    Low(R.string.quest3d_house_light_low, 0.5f),
    Medium(R.string.quest3d_house_light_medium, 1f),
    High(R.string.quest3d_house_light_high, 2f),
    Full(R.string.quest3d_house_light_full, 4f),
}

/** The house lights of the room. The light of the screen is separate: see [ScreenGlow]. */
internal class CinemaLighting(private val scene: Scene) {
    var houseLight = HouseLight.Medium
        set(value) {
            field = value
            apply()
        }

    fun apply() {
        scene.setLightingEnvironment(
            ambientColor = Vector3(houseLight.level),
            sunColor = FAINTEST_DIRECTIONAL_LIGHT,
            sunDirection = DOWNWARDS,
            environmentIntensity = 0f,
        )
    }
}
