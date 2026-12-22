package com.nuvio.app.features.player

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

@Composable
actual fun rememberExternalPlayerLauncher(
    onResult: (ExternalPlaybackResult?) -> Unit,
): (ExternalPlayerIntentResult.Success) -> Boolean {
    val currentOnResult by rememberUpdatedState(onResult)
    val launcher = rememberLauncherForActivityResult(
        contract = ExternalPlayerActivityContract(),
    ) { playerResult ->
        val commonResult = playerResult?.let {
            ExternalPlaybackResult(
                positionMs = it.positionMs,
                durationMs = it.durationMs,
                endedByUser = it.endedByUser,
            )
        }
        currentOnResult(commonResult)
    }

    // On Meta Quest, MainActivity runs embedded inside Quest3dActivity's VirtualDisplay panel, so
    // external players are launched via Quest3dActivity on DEFAULT_DISPLAY with FLAG_ACTIVITY_NEW_TASK.
    // Wait until the app actually backgrounds and later resumes before firing onResult(null), so
    // local Usenet sessions stay alive while the external player streams from them.
    var pendingHeadsetExternalReturn by remember { mutableStateOf(false) }
    var headsetBackgroundedForExternal by remember { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (!pendingHeadsetExternalReturn) return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    headsetBackgroundedForExternal = true
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (headsetBackgroundedForExternal) {
                        pendingHeadsetExternalReturn = false
                        headsetBackgroundedForExternal = false
                        currentOnResult(null)
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    return remember(launcher) {
        { intentResult: ExternalPlayerIntentResult.Success ->
            val intent = intentResult.intent
            if (intent is Intent) {
                val cinema = Stereo3d.cinema
                if (cinema != null) {
                    val launched = cinema.launchExternalActivity(intent)
                    if (launched) {
                        pendingHeadsetExternalReturn = true
                        headsetBackgroundedForExternal = false
                    }
                    launched
                } else {
                    try {
                        launcher.launch(intent)
                        true
                    } catch (_: Throwable) {
                        false
                    }
                }
            } else {
                false
            }
        }
    }
}
