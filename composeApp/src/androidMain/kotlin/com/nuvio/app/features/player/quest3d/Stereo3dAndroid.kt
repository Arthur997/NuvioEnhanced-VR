package com.nuvio.app.features.player.quest3d

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.ColorDrawable
import android.net.Uri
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.nuvio.app.AppEnvironment
import com.nuvio.app.PlayerDestination
import com.nuvio.app.features.player.AndroidPlaybackEngine
import com.nuvio.app.features.player.LocalStereo3dBackDispatcher
import com.nuvio.app.features.player.LocalStereo3dImmersiveScreen
import com.nuvio.app.features.player.PlayerSettingsRepository
import com.nuvio.app.features.player.Stereo3d
import com.nuvio.app.features.player.Stereo3dImmersiveScreen
import com.nuvio.app.navigation.NuvioNavigator
import com.nuvio.app.navigation.PlayerRoute
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.external_player_failed
import nuvio.composeapp.generated.resources.external_player_not_configured
import org.jetbrains.compose.resources.stringResource

/*
 * Android side of the Quest 3D hook. The immersive Activity itself lives in the app module,
 * next to the Meta Spatial SDK; this file is everything it needs from the shared player.
 */

/** The immersive Activity, referenced by name because it is declared in the app module. */
private const val IMMERSIVE_ACTIVITY_CLASS = "com.nuvio.app.quest3d.Quest3dActivity"

// Horizon OS does not declare the generic android.hardware.vr.headtracking feature.
private const val HEADSET_FEATURE = "oculus.hardware.standalone_vr"

// The rounding of the larger cards of the app itself.
private const val APP_PANEL_CORNER_RADIUS_DP = 28f

/** The stereo panel surface the player must render video into. Null outside the immersive screen. */
internal val LocalStereoVideoSurface = staticCompositionLocalOf<Surface?> { null }

/** The pixel dimensions of [LocalStereoVideoSurface] (e.g. 1920x1080 Mono, 3840x1080 SBS). */
internal val LocalStereoVideoSurfaceSize = staticCompositionLocalOf<IntSize?> { null }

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
        immersiveIntent.setAction(Intent.ACTION_MAIN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // Forward any deep link or OAuth callback (from LinkActivity or a browser redirect) so it
        // is not dropped when MainActivity steps aside for the immersive screen.
        val incomingLink = activity.intent?.dataString
            ?: activity.intent?.getStringExtra(com.nuvio.app.LinkActivity.EXTRA_LINK)
        if (!incomingLink.isNullOrBlank()) {
            immersiveIntent.putExtra(com.nuvio.app.LinkActivity.EXTRA_LINK, incomingLink)
        }
        activity.startActivity(immersiveIntent)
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

/**
 * The regular player screen for [launchId], drawn over the stereo video panel. Shows nothing
 * until [videoSurface] exists, so the player never starts on its own in-window surface.
 */
@Composable
fun Quest3dPlayerHost(
    launchId: Long,
    videoSurface: Surface?,
    immersiveScreen: Stereo3dImmersiveScreen,
    videoSurfaceSize: IntSize? = null,
) {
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
    val dispatchBack = remember(backOwner) {
        {
            if (backOwner.onBackPressedDispatcher.hasEnabledCallbacks()) {
                backOwner.onBackPressedDispatcher.onBackPressed()
                true
            } else {
                false
            }
        }
    }
    val baseDensity = LocalDensity.current
    val uiScale = if (Stereo3d.cinema != null) Stereo3d.uiScaleFactor else 1f
    val effectiveDensity = remember(baseDensity, uiScale) {
        Density(baseDensity.density * uiScale, baseDensity.fontScale)
    }
    val playerSettings by PlayerSettingsRepository.uiState.collectAsStateWithLifecycle()
    val externalPlayerNotConfiguredText = stringResource(Res.string.external_player_not_configured)
    val externalPlayerFailedText = stringResource(Res.string.external_player_failed)
    CompositionLocalProvider(
        LocalDensity provides effectiveDensity,
        LocalStereoVideoSurface provides videoSurface,
        LocalStereoVideoSurfaceSize provides videoSurfaceSize,
        LocalStereo3dImmersiveScreen provides immersiveScreen,
        LocalStereo3dBackDispatcher provides dispatchBack,
        LocalOnBackPressedDispatcherOwner provides backOwner,
        LocalActivityResultRegistryOwner provides InertActivityResults,
    ) {
        AppEnvironment {
            PlayerDestination(
                route = route,
                navController = navigator,
                externalPlayerId = playerSettings.externalPlayerId,
                externalPlayerNotConfiguredText = externalPlayerNotConfiguredText,
                externalPlayerFailedText = externalPlayerFailedText,
                onExternalPlayerLaunch = { _, _ -> },
                launchExternalPlayer = { intentResult ->
                    val intent = intentResult.intent as? Intent ?: return@PlayerDestination false
                    val launched = Stereo3d.cinema?.launchExternalActivity(intent) == true
                    if (launched && !intent.isLocalLoopbackStream()) {
                        // Close our 3D cinema player so ExoPlayer releases audio/video cleanly;
                        // localhost P2P/Usenet streams keep their local server alive while paused.
                        immersiveScreen.exit()
                    }
                    launched
                },
                openExternalStreamUrl = { url ->
                    val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                        addCategory(Intent.CATEGORY_DEFAULT)
                    }
                    Stereo3d.cinema?.launchExternalActivity(viewIntent) == true
                },
                onOpenPartyMedia = {},
            )
        }
    }
}

private fun Intent.isLocalLoopbackStream(): Boolean {
    val host = data?.host?.lowercase() ?: return false
    return host == "127.0.0.1" || host == "localhost" || host == "::1"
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

/** Both ExoPlayer and Libmpv can render to the stereo panel surface on Quest. */
internal fun AndroidPlaybackEngine.forStereoOutput(stereoSurface: Surface?): AndroidPlaybackEngine = this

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
