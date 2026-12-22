@file:OptIn(UnstableApi::class)

package com.nuvio.app.features.player.quest3d

import android.media.MediaCodecList
import android.os.Build
import android.os.Handler
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import com.nuvio.app.features.player.Stereo3d
import java.util.WeakHashMap
import kotlin.math.abs

/*
 * What the cinema needs to hear from a film as it plays: how many frames per second it has, so
 * the display can show them evenly, and whether the chip is the one decoding it.
 */

// The first frames after a start or a seek come in a burst, or late; counting begins after them.
private const val SETTLING_MS = 2_000L
private const val COUNTING_MS = 2_000L

// A film still finding its feet gives counts that mean nothing. Two counts in a row that agree on
// a rate films are made at are a measurement; counting gives up after this many.
private const val MOST_COUNTS = 20
private val FILM_FRAME_RATES = listOf(24f, 25f, 30f, 50f, 60f)
private const val FRAME_RATE_TOLERANCE = 1f

private val watchedPlayers = WeakHashMap<ExoPlayer, Unit>()

/** Snaps a container or measured frame rate to a standard cinema rate, or null if unknown. */
internal fun matchFilmFrameRate(framesPerSecond: Float): Float? {
    if (!framesPerSecond.isFinite() || framesPerSecond <= 0f) return null
    return FILM_FRAME_RATES.firstOrNull { abs(it - framesPerSecond) <= FRAME_RATE_TOLERANCE }
}

/** Reports on [player] to the cinema from now on. Safe to call again for the same player. */
internal fun reportPlaybackToCinema(player: ExoPlayer) {
    if (watchedPlayers.put(player, Unit) != null) return
    val meter = FrameRateMeter(player)
    player.addListener(meter)
    player.addAnalyticsListener(CinemaAnalyticsWatch(meter))
}

/**
 * Prefers immediate frame rate detection from [Format.frameRate] (frame 0). Falls back to counting
 * decoded frames over a few seconds only for containers such as Matroska that omit frame rate.
 */
private class FrameRateMeter(private val player: ExoPlayer) : Player.Listener {
    private val handler = Handler(player.applicationLooper)
    private var measuredCounters: DecoderCounters? = null
    private var formatMeasured = false
    private var lastReportedRate: Float? = null

    fun onVideoFormatFrameRate(frameRate: Float) {
        val rate = matchFilmFrameRate(frameRate)
        if (rate != null) {
            formatMeasured = true
            handler.removeCallbacksAndMessages(null)
            measuredCounters = player.videoDecoderCounters
            if (lastReportedRate != rate) {
                lastReportedRate = rate
                Stereo3d.cinema?.onVideoFrameRateMeasured(rate)
            }
        } else {
            formatMeasured = false
        }
    }

    override fun onTracksChanged(tracks: Tracks) {
        val selectedVideoFormat = tracks.groups
            .firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }
            ?.let { group ->
                (0 until group.length).firstOrNull { group.isTrackSelected(it) }?.let(group::getTrackFormat)
            }
        if (selectedVideoFormat != null && selectedVideoFormat.frameRate > 0f) {
            onVideoFormatFrameRate(selectedVideoFormat.frameRate)
        } else {
            formatMeasured = false
        }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        handler.removeCallbacksAndMessages(null)
        if (isPlaying && !formatMeasured) {
            val currentFormatRate = player.videoFormat?.frameRate ?: Format.NO_VALUE.toFloat()
            if (currentFormatRate > 0f) {
                onVideoFormatFrameRate(currentFormatRate)
                if (formatMeasured) return
            }
            handler.postDelayed({ count(countsLeft = MOST_COUNTS, previousRate = null) }, SETTLING_MS)
        }
    }

    private fun count(countsLeft: Int, previousRate: Float?) {
        if (formatMeasured) return
        val counters = player.videoDecoderCounters ?: return
        if (counters === measuredCounters || countsLeft == 0) return
        val framesAtStart = counters.framesHandedOver()
        handler.postDelayed({
            if (formatMeasured) return@postDelayed
            // A change of decoder in between means another film: its own count is on its way.
            if (player.videoDecoderCounters === counters) {
                val framesPerSecond =
                    (counters.framesHandedOver() - framesAtStart) * 1_000f / COUNTING_MS / player.playbackParameters.speed
                val rate = matchFilmFrameRate(framesPerSecond)
                if (rate != null && rate == previousRate) {
                    measuredCounters = counters
                    if (lastReportedRate != rate) {
                        lastReportedRate = rate
                        Stereo3d.cinema?.onVideoFrameRateMeasured(rate)
                    }
                } else {
                    count(countsLeft - 1, rate)
                }
            }
        }, COUNTING_MS)
    }
}

private fun DecoderCounters.framesHandedOver(): Int {
    ensureUpdated()
    return renderedOutputBufferCount + droppedBufferCount + skippedOutputBufferCount
}

/** Watches instant video format frame rate and software decoder fallback. */
private class CinemaAnalyticsWatch(private val meter: FrameRateMeter) : AnalyticsListener {
    override fun onVideoInputFormatChanged(
        eventTime: AnalyticsListener.EventTime,
        format: Format,
        decoderReuseEvaluation: DecoderReuseEvaluation?,
    ) {
        meter.onVideoFormatFrameRate(format.frameRate)
    }

    override fun onVideoDecoderInitialized(
        eventTime: AnalyticsListener.EventTime,
        decoderName: String,
        initializedTimestampMs: Long,
        initializationDurationMs: Long,
    ) {
        if (!isDecodedByTheChip(decoderName)) Stereo3d.cinema?.onVideoDecodedBySoftware()
    }
}

/** False for the software decoders of the system and for the ones bundled with the player. */
private fun isDecodedByTheChip(decoderName: String): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return true
    val decoder = MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.firstOrNull { it.name == decoderName }
    return decoder?.isHardwareAccelerated ?: false
}
