package com.nuvio.app.quest3d

import android.content.Context

private const val PREFERENCES_NAME = "quest3d"
private const val SEAT_KEY = "cinema_seat"
private const val HOUSE_LIGHT_KEY = "house_light"
private const val HOUSE_LIGHT_PERCENT_KEY = "house_light_percent"
private const val SCREEN_GLOW_KEY = "screen_glow"
private const val SCREEN_GLOW_INTENSITY_KEY = "screen_glow_intensity"
private const val SURROUNDINGS_KEY = "surroundings"
private const val SUBTITLE_DEPTH_KEY = "subtitle_depth"
private const val FLOATING_WIDTH_KEY = "floating_screen_width_meters"
private const val FLOATING_DISTANCE_KEY = "floating_screen_distance"
private const val SCREEN_CURVED_KEY = "screen_curved"
private const val PASSTHROUGH_DIM_KEY = "passthrough_dim_percent"
private const val AUTO_DIM_HOUSE_LIGHTS_KEY = "auto_dim_house_lights_on_play"
private const val UI_SCALE_LARGE_KEY = "ui_scale_large"
private const val DIALOGUE_BOOST_KEY = "dialogue_boost_enabled"
private const val SEAT_HEIGHT_OFFSET_KEY = "seat_height_offset_meters"

internal const val MIN_SEAT_HEIGHT_OFFSET_METERS = -0.30f
internal const val MAX_SEAT_HEIGHT_OFFSET_METERS = 0.30f
internal const val MAX_PASSTHROUGH_DIM_PERCENT = 0.90f
internal const val DEFAULT_HOUSE_LIGHT_PERCENT = 0.80f
internal const val UI_SCALE_DEFAULT = 1.0f
internal const val UI_SCALE_LARGE = 1.15f

/** The viewer's cinema choices, kept between films. */
internal class CinemaPreferences(context: Context) {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    var seat: CinemaSeat
        get() = savedEntry(SEAT_KEY, CinemaSeat.Middle)
        set(value) = preferences.edit().putString(SEAT_KEY, value.name).apply()

    /** Continuous room light slider in 0..1 (migrates once from legacy [HouseLight] enum). */
    var houseLightPercent: Float
        get() {
            if (preferences.contains(HOUSE_LIGHT_PERCENT_KEY)) {
                return preferences.getFloat(HOUSE_LIGHT_PERCENT_KEY, DEFAULT_HOUSE_LIGHT_PERCENT).coerceIn(0f, 1f)
            }
            if (preferences.contains(HOUSE_LIGHT_KEY)) {
                return savedEntry(HOUSE_LIGHT_KEY, HouseLight.Medium).sliderPercent
            }
            return DEFAULT_HOUSE_LIGHT_PERCENT
        }
        set(value) = preferences.edit().putFloat(HOUSE_LIGHT_PERCENT_KEY, value.coerceIn(0f, 1f)).apply()

    /** Continuous screen light intensity multiplier (default 1.5 = 150%, range 0.1..3.0). */
    var screenGlowIntensity: Float
        get() = preferences.getFloat(SCREEN_GLOW_INTENSITY_KEY, DEFAULT_SCREEN_GLOW_INTENSITY)
            .coerceIn(MIN_SCREEN_GLOW_INTENSITY, MAX_SCREEN_GLOW_INTENSITY)
        set(value) = preferences.edit()
            .putFloat(SCREEN_GLOW_INTENSITY_KEY, value.coerceIn(MIN_SCREEN_GLOW_INTENSITY, MAX_SCREEN_GLOW_INTENSITY))
            .apply()

    var surroundings: Surroundings
        get() = savedEntry(SURROUNDINGS_KEY, Surroundings.Cinema)
        set(value) = preferences.edit().putString(SURROUNDINGS_KEY, value.name).apply()

    var floatingScreenWidthMeters: Float
        get() {
            val raw = preferences.getFloat(FLOATING_WIDTH_KEY, FloatingScreenSize.Large.widthMeters)
            return if (raw.isFinite() && raw in SMALLEST_FLOATING_SCREEN_WIDTH_METERS..LARGEST_FLOATING_SCREEN_WIDTH_METERS) {
                raw
            } else {
                FloatingScreenSize.Large.widthMeters
            }
        }
        set(value) {
            val safe = if (value.isFinite()) {
                value.coerceIn(SMALLEST_FLOATING_SCREEN_WIDTH_METERS, LARGEST_FLOATING_SCREEN_WIDTH_METERS)
            } else {
                FloatingScreenSize.Large.widthMeters
            }
            preferences.edit().putFloat(FLOATING_WIDTH_KEY, safe).apply()
        }

    var floatingScreenDistance: FloatingScreenDistance
        get() = savedEntry(FLOATING_DISTANCE_KEY, FloatingScreenDistance.Middle)
        set(value) = preferences.edit().putString(FLOATING_DISTANCE_KEY, value.name).apply()

    /** True once the viewer has explicitly chosen a subtitle depth preference. */
    val hasCustomSubtitleDepth: Boolean
        get() = preferences.contains(SUBTITLE_DEPTH_KEY)

    var subtitleDepth: SubtitleDepth
        get() = savedEntry(SUBTITLE_DEPTH_KEY, SubtitleDepth.OnScreen)
        set(value) = preferences.edit().putString(SUBTITLE_DEPTH_KEY, value.name).apply()

    var screenGlowEnabled: Boolean
        get() = preferences.getBoolean(SCREEN_GLOW_KEY, true)
        set(value) = preferences.edit().putBoolean(SCREEN_GLOW_KEY, value).apply()

    var screenCurved: Boolean
        get() = preferences.getBoolean(SCREEN_CURVED_KEY, false)
        set(value) = preferences.edit().putBoolean(SCREEN_CURVED_KEY, value).apply()

    var passthroughDimPercent: Float
        get() = preferences.getFloat(PASSTHROUGH_DIM_KEY, 0f).coerceIn(0f, MAX_PASSTHROUGH_DIM_PERCENT)
        set(value) = preferences.edit()
            .putFloat(PASSTHROUGH_DIM_KEY, value.coerceIn(0f, MAX_PASSTHROUGH_DIM_PERCENT))
            .apply()

    var autoDimHouseLightsOnPlay: Boolean
        get() = preferences.getBoolean(AUTO_DIM_HOUSE_LIGHTS_KEY, true)
        set(value) = preferences.edit().putBoolean(AUTO_DIM_HOUSE_LIGHTS_KEY, value).apply()

    var uiScaleLarge: Boolean
        get() = preferences.getBoolean(UI_SCALE_LARGE_KEY, false)
        set(value) = preferences.edit().putBoolean(UI_SCALE_LARGE_KEY, value).apply()

    var dialogueBoostEnabled: Boolean
        get() = preferences.getBoolean(DIALOGUE_BOOST_KEY, false)
        set(value) = preferences.edit().putBoolean(DIALOGUE_BOOST_KEY, value).apply()

    var seatHeightOffsetMeters: Float
        get() = preferences.getFloat(SEAT_HEIGHT_OFFSET_KEY, 0f)
            .coerceIn(MIN_SEAT_HEIGHT_OFFSET_METERS, MAX_SEAT_HEIGHT_OFFSET_METERS)
        set(value) = preferences.edit()
            .putFloat(SEAT_HEIGHT_OFFSET_KEY, value.coerceIn(MIN_SEAT_HEIGHT_OFFSET_METERS, MAX_SEAT_HEIGHT_OFFSET_METERS))
            .apply()

    private inline fun <reified T : Enum<T>> savedEntry(key: String, default: T): T {
        val savedName = preferences.getString(key, null)
        return enumValues<T>().firstOrNull { it.name == savedName } ?: default
    }
}
