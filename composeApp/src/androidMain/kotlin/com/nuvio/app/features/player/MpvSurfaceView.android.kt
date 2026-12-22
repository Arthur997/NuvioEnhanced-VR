package com.nuvio.app.features.player

import android.content.Context
import android.graphics.SurfaceTexture
import android.os.Build
import android.util.Log
import android.view.Surface
import android.view.SurfaceControl
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import android.widget.FrameLayout
import androidx.annotation.RequiresApi
import androidx.compose.ui.unit.IntSize
import `is`.xyz.mpv.MPV
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal abstract class MpvSurfaceView(
    context: Context,
    vo: String,
    externalSurface: Surface? = null,
    externalSurfaceSize: IntSize? = null,
) : FrameLayout(context) {
    private val useExternalSurface = externalSurface != null
    // External stereo panel surfaces require vo=gpu so EGL renders directly into the panel
    // texture (and feeds the mipmapped room screen-glow pass).
    private val vo: String = if (useExternalSurface) "gpu" else vo
    private var currentExternalSurface: Surface? = externalSurface
    private var currentExternalSurfaceSize: IntSize? = externalSurfaceSize
    private var initialized = false
    private val mpvInstance = lazy { MPV(context) }
    val mpv by mpvInstance
    protected val mpvDispatcher = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "NuvioLibmpv").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val mpvScope = CoroutineScope(SupervisorJob() + mpvDispatcher)
    protected val surfaceReady = CompletableDeferred<Unit>()
    protected val released = AtomicBoolean(false)
    private var destroyJob: Job? = null
    private var surfaceAttached = false

    protected abstract fun initOptions()
    protected abstract fun observeProperties()

    fun initialize(configDir: String, cacheDir: String) {
        mpv.setConfigDir(configDir)
        mpv.setCacheDir(cacheDir)
        mpv.setOptionString("vo", vo)
        initOptions()
        mpv.setOptionString("force-window", "no")
        // Keep libmpv alive after an end-file error so UA fallback and manual retries can loadfile.
        mpv.setOptionString("idle", "yes")
        observeProperties()
        initialized = true
        if (useExternalSurface) {
            val surface = currentExternalSurface
            val size = currentExternalSurfaceSize
            if (surface != null) {
                attach(surface, size)
            }
        } else {
            addView(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) createSurfaceView() else createTextureView())
        }
    }

    /**
     * Switches or resizes the externally owned stereo panel surface (e.g. when the viewer toggles
     * 2D/3D or Direct/ReadableLayer mid-film). Never releases the external [Surface].
     */
    fun updateExternalSurface(surface: Surface?, size: IntSize?) {
        if (!useExternalSurface || released.get()) return
        val surfaceChanged = surface !== currentExternalSurface
        val sizeChanged = size != currentExternalSurfaceSize
        currentExternalSurface = surface
        currentExternalSurfaceSize = size
        if (!initialized) return
        if (surfaceChanged) {
            executeMpv {
                detachSurface()
                if (surface != null) {
                    attachLocked(surface, size)
                }
            }
        } else if (surface != null && sizeChanged && size != null && size.width > 0 && size.height > 0) {
            resize(size.width, size.height)
        }
    }

    protected fun executeMpv(block: () -> Unit) {
        if (released.get()) return
        mpvScope.launch {
            if (!released.get()) runCatching(block).onFailure(::logFailure)
        }
    }

    private fun attach(surface: Surface, size: IntSize? = null) = executeMpv {
        attachLocked(surface, size)
    }

    private fun attachLocked(surface: Surface, size: IntSize? = null) {
        mpv.attachSurface(surface)
        surfaceAttached = true
        if (size != null && size.width > 0 && size.height > 0) {
            mpv.setPropertyString("android-surface-size", "${size.width}x${size.height}")
        }
        mpv.setOptionString("force-window", "yes")
        mpv.setPropertyString("vo", vo)
        surfaceReady.complete(Unit)
    }

    private fun resize(width: Int, height: Int) = executeMpv {
        mpv.setPropertyString("android-surface-size", "${width}x$height")
    }

    private fun detach(releaseSurface: () -> Unit) {
        val job = destroyJob ?: mpvScope.launch { detachSurface() }
        job.invokeOnCompletion { releaseSurface() }
    }

    private fun detachSurface() {
        if (!surfaceAttached) return
        surfaceAttached = false
        runCatching {
            try {
                mpv.setPropertyString("vo", "null")
                mpv.setPropertyString("force-window", "no")
            } finally {
                mpv.detachSurface()
            }
        }.onFailure(::logFailure)
    }

    fun releaseMpv() {
        if (!released.compareAndSet(false, true)) return
        surfaceReady.cancel()
        destroyJob = mpvScope.launch {
            try {
                detachSurface()
                if (mpvInstance.isInitialized()) runCatching { mpv.close() }.onFailure(::logFailure)
            } finally {
                mpvDispatcher.close()
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun createSurfaceView() = SurfaceView(context).apply {
        holder.addCallback(object : SurfaceHolder.Callback {
            private lateinit var layer: SurfaceControl
            private lateinit var output: Surface

            override fun surfaceCreated(holder: SurfaceHolder) {
                val frame = holder.surfaceFrame
                layer = SurfaceControl.Builder()
                    .setName("MPV video")
                    .setParent(surfaceControl)
                    .setBufferSize(frame.width(), frame.height())
                    .build()
                output = Surface(layer)
                SurfaceControl.Transaction().use {
                    it.setLayer(layer, 1).setVisibility(layer, true).apply()
                }
                attach(output)
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                SurfaceControl.Transaction().use { it.setBufferSize(layer, width, height).apply() }
                resize(width, height)
            }

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                val oldLayer = layer
                val oldOutput = output
                SurfaceControl.Transaction().use { it.reparent(oldLayer, null).apply() }
                detach {
                    oldOutput.release()
                    oldLayer.release()
                }
            }
        })
    }

    private fun createTextureView() = TextureView(context).apply {
        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            private lateinit var output: Surface

            override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                output = Surface(texture)
                attach(output)
                resize(width, height)
            }

            override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
                resize(width, height)
            }

            override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                val oldOutput = output
                detach {
                    oldOutput.release()
                    texture.release()
                }
                return false
            }

            override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
        }
    }

    private fun logFailure(error: Throwable) {
        Log.w("MpvSurfaceView", "libmpv operation failed", error)
    }
}
