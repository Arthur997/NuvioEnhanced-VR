package com.nuvio.app.features.player.quest3d

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.Surface
import android.view.View
import android.view.ViewOutlineProvider
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.nuvio.app.AppEnvironment
import com.nuvio.app.PlayerDestination
import com.nuvio.app.features.player.AndroidPlaybackEngine
import com.nuvio.app.features.player.CinemaOptionsButton
import com.nuvio.app.features.player.CinemaOptionsCard
import com.nuvio.app.features.player.ImmersiveOptionGroup
import com.nuvio.app.features.player.LocalStereo3dImmersiveScreen
import com.nuvio.app.features.player.Stereo3d
import com.nuvio.app.features.player.Stereo3dImmersiveScreen
import com.nuvio.app.navigation.NuvioNavigator
import com.nuvio.app.navigation.PlayerRoute

/*
 * Android side of the Quest 3D hook. The immersive Activity itself lives in the app module,
 * next to the Meta Spatial SDK; this file is everything it needs from the shared player.
 */

/** The immersive Activity, referenced by name because it is declared in the app module. */
private const val IMMERSIVE_ACTIVITY_CLASS = "com.nuvio.app.quest3d.Quest3dActivity"

// Horizon OS does not declare the generic android.hardware.vr.headtracking feature.
private const val HEADSET_FEATURE = "oculus.hardware.standalone_vr"

// The same rounding as the options card next to it.
private const val APP_PANEL_CORNER_RADIUS_DP = 28f

/** The stereo panel surface the player must render video into. Null outside the immersive screen. */
internal val LocalStereoVideoSurface = staticCompositionLocalOf<Surface?> { null }

object Stereo3dAndroid {
    /**
     * On a headset the app lives inside the immersive screen, which hosts this Activity on a
     * floating panel. Started any other way, the Activity opens that screen and steps aside.
     */
    fun openCinemaInstead(activity: Activity): Boolean {
        if (isHostedByCinema(activity)) return false
        val immersiveIntent = Intent().setClassName(activity, IMMERSIVE_ACTIVITY_CLASS)
        val packageManager = activity.packageManager
        val hasCinema = packageManager.hasSystemFeature(HEADSET_FEATURE) &&
            immersiveIntent.resolveActivity(packageManager) != null
        if (!hasCinema) return false
        activity.startActivity(immersiveIntent.setAction(Intent.ACTION_MAIN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        activity.finish()
        return true
    }

    /**
     * Whether this Activity is the one on the cinema's panel. The cinema being alive is not
     * enough: left in the background, it is still alive when the app is opened again from the
     * library, and that second Activity would otherwise stay as a flat window the size of a phone.
     * The cinema starts its panel without the launcher category; the library always sends it.
     */
    private fun isHostedByCinema(activity: Activity): Boolean {
        if (Stereo3d.cinema == null) return false
        return activity.intent?.hasCategory(Intent.CATEGORY_LAUNCHER) != true
    }

    /**
     * Lets the surroundings show through the app while the immersive screen hosts it. The app
     * draws a veil instead of its background there: see cinemaBackdrop().
     */
    fun showCinemaBehind(activity: Activity) {
        if (Stereo3d.cinema == null) return
        activity.window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) activity.setTranslucent(true)
        roundCorners(activity.findViewById(android.R.id.content))
    }

    /** A floating panel with square corners reads as a hole cut in the room. */
    private fun roundCorners(appContent: View) {
        val radiusPx = APP_PANEL_CORNER_RADIUS_DP * appContent.resources.displayMetrics.density
        appContent.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
            }
        }
        appContent.clipToOutline = true
    }
}

/** The cinema options, for the panel shown next to the app while browsing. */
@Composable
fun Quest3dOptionsHost(groups: List<ImmersiveOptionGroup>) {
    AppEnvironment(drawAppBackground = false) {
        CinemaOptionsCard(groups)
    }
}

/** The button that shows and hides the cinema options, on a small panel next to the app. */
@Composable
fun Quest3dOptionsButtonHost(isOpen: Boolean, onToggle: () -> Unit) {
    AppEnvironment(drawAppBackground = false) {
        CinemaOptionsButton(isOpen = isOpen, onClick = onToggle)
    }
}

/**
 * The regular player screen for [launchId], drawn over the stereo video panel. Shows nothing
 * until [videoSurface] exists, so the player never starts on its own in-window surface.
 */
@Composable
fun Quest3dPlayerHost(launchId: Long, videoSurface: Surface?, immersiveScreen: Stereo3dImmersiveScreen) {
    if (videoSurface == null) {
        Box(Modifier.fillMaxSize())
        return
    }
    val route = remember(launchId) { PlayerRoute(launchId = launchId) }
    // Leaving the player has nowhere to pop to here, so it ends the film.
    val navigator = remember(route, immersiveScreen) {
        NuvioNavigator(backStack = NavBackStack<NavKey>(route), onExternalBack = immersiveScreen::exit)
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val backOwner = remember(lifecycle) { DetachedBackOwner(lifecycle) }
    CompositionLocalProvider(
        LocalStereoVideoSurface provides videoSurface,
        LocalStereo3dImmersiveScreen provides immersiveScreen,
        LocalOnBackPressedDispatcherOwner provides backOwner,
        LocalActivityResultRegistryOwner provides InertActivityResults,
    ) {
        AppEnvironment {
            PlayerDestination(
                route = route,
                navController = navigator,
                externalPlayerId = null,
                externalPlayerNotConfiguredText = "",
                externalPlayerFailedText = "",
                onExternalPlayerLaunch = {},
                launchExternalPlayer = { false },
                openExternalStreamUrl = { false },
                onOpenPartyMedia = {},
            )
        }
    }
}

/*
 * The Spatial SDK Activity is a plain android.app.Activity, so it lacks the owners the player's
 * panels and pickers look up. Without them the first side panel would crash the composition.
 */

/** Lets back handlers register. Nothing dispatches to it: panels close by tapping outside. */
private class DetachedBackOwner(override val lifecycle: Lifecycle) : OnBackPressedDispatcherOwner {
    override val onBackPressedDispatcher = OnBackPressedDispatcher()
}

/** Lets pickers register. Launching one does nothing: there is no window to show it in. */
private object InertActivityResults : ActivityResultRegistryOwner {
    override val activityResultRegistry = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?,
        ) = Unit
    }
}

/** Only ExoPlayer can render to the stereo panel surface, so 3D overrides the engine choice. */
internal fun AndroidPlaybackEngine.forStereoOutput(stereoSurface: Surface?): AndroidPlaybackEngine =
    if (stereoSurface != null) AndroidPlaybackEngine.ExoPlayer else this

/**
 * Sends the video to the stereo panel instead of this view. The view stays for subtitles, but
 * its own surface and shutter are opaque and would cover the panel behind the window.
 */
internal fun PlayerView.bindStereoVideoOutput(player: ExoPlayer, stereoSurface: Surface?) {
    if (stereoSurface == null) return
    videoSurfaceView?.visibility = View.GONE
    setShutterBackgroundColor(Color.TRANSPARENT)
    player.setVideoSurface(stereoSurface)
    reportPlaybackToCinema(player)
}
