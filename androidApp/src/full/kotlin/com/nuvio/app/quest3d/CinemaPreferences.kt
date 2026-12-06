package com.nuvio.app.quest3d

import android.content.Context

private const val PREFERENCES_NAME = "quest3d"
private const val SEAT_KEY = "cinema_seat"
private const val HOUSE_LIGHT_KEY = "house_light"
private const val SCREEN_GLOW_KEY = "screen_glow"
private const val SURROUNDINGS_KEY = "surroundings"
private const val SUBTITLE_DEPTH_KEY = "subtitle_depth"
private const val FLOATING_WIDTH_KEY = "floating_screen_width_meters"
private const val FLOATING_DISTANCE_KEY = "floating_screen_distance"

/** The viewer's cinema choices, kept between films. */
internal class CinemaPreferences(context: Context) {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    var seat: CinemaSeat
        get() = savedEntry(SEAT_KEY, CinemaSeat.Middle)
        set(value) = preferences.edit().putString(SEAT_KEY, value.name).apply()

    var houseLight: HouseLight
        get() = savedEntry(HOUSE_LIGHT_KEY, HouseLight.Medium)
        set(value) = preferences.edit().putString(HOUSE_LIGHT_KEY, value.name).apply()

    var surroundings: Surroundings
        get() = savedEntry(SURROUNDINGS_KEY, Surroundings.Cinema)
        set(value) = preferences.edit().putString(SURROUNDINGS_KEY, value.name).apply()

    var floatingScreenWidthMeters: Float
        get() = preferences.getFloat(FLOATING_WIDTH_KEY, FloatingScreenSize.Medium.widthMeters)
        set(value) = preferences.edit().putFloat(FLOATING_WIDTH_KEY, value).apply()

    var floatingScreenDistance: FloatingScreenDistance
        get() = savedEntry(FLOATING_DISTANCE_KEY, FloatingScreenDistance.Far)
        set(value) = preferences.edit().putString(FLOATING_DISTANCE_KEY, value.name).apply()

    var subtitleDepth: SubtitleDepth
        get() = savedEntry(SUBTITLE_DEPTH_KEY, SubtitleDepth.OnScreen)
        set(value) = preferences.edit().putString(SUBTITLE_DEPTH_KEY, value.name).apply()

    var screenGlowEnabled: Boolean
        get() = preferences.getBoolean(SCREEN_GLOW_KEY, true)
        set(value) = preferences.edit().putBoolean(SCREEN_GLOW_KEY, value).apply()

    private inline fun <reified T : Enum<T>> savedEntry(key: String, default: T): T {
        val savedName = preferences.getString(key, null)
        return enumValues<T>().firstOrNull { it.name == savedName } ?: default
    }
}
