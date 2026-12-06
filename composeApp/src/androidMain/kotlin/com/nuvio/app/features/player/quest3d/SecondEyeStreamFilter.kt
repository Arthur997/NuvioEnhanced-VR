@file:OptIn(UnstableApi::class)

package com.nuvio.app.features.player.quest3d

import android.net.Uri
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SniffFailure
import androidx.media3.extractor.TrackOutput
import com.nuvio.app.features.player.RewrappableExtractor
import com.nuvio.app.features.player.Stereo3d
import java.io.EOFException

/*
 * A Blu-ray 3D stores the left eye as ordinary H.264 and the right eye as a second stream of
 * differences from it (MVC), with the two interleaved in one video track. The decoder of the
 * headset reads only ordinary H.264 and chokes on the rest: the film plays a few frames per
 * second. With the second stream taken out before the decoder, what is left is the left eye as an
 * ordinary film, which plays smoothly, in 2D.
 */

private const val TAG = "NuvioSecondEye"

// H.264 unit types that exist only to carry the second eye.
private const val PREFIX_UNIT = 14
private const val SECOND_EYE_PARAMETERS_UNIT = 15
private const val SECOND_EYE_PICTURE_UNIT = 20
private const val VIEW_DELIMITER_UNIT = 24
private val SECOND_EYE_UNIT_TYPES = setOf(PREFIX_UNIT, SECOND_EYE_PARAMETERS_UNIT, SECOND_EYE_PICTURE_UNIT, VIEW_DELIMITER_UNIT)
private const val UNIT_TYPE_MASK = 0x1F

// A film with a second eye shows it within its first second. One that has not by this many
// pictures is ordinary, and is then passed through untouched and unbuffered.
private const val PICTURES_TO_INSPECT = 120

/** [delegate] with the second-eye stream of a Blu-ray 3D taken out, in a headset; [delegate] itself elsewhere. */
internal fun withoutSecondEyeStream(delegate: ExtractorsFactory): ExtractorsFactory =
    if (Stereo3d.cinema == null) delegate else FirstEyeExtractorsFactory(delegate)

private class FirstEyeExtractorsFactory(private val delegate: ExtractorsFactory) : ExtractorsFactory {
    override fun createExtractors(): Array<Extractor> = wrap(delegate.createExtractors())

    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
        wrap(delegate.createExtractors(uri, responseHeaders))

    private fun wrap(extractors: Array<Extractor>): Array<Extractor> =
        Array(extractors.size) { index -> FirstEyeExtractor(extractors[index]) }
}

private class FirstEyeExtractor(private val delegate: Extractor) : RewrappableExtractor {
    override val wrappedExtractor: Extractor get() = delegate
    override fun rewrap(inner: Extractor): Extractor = FirstEyeExtractor(inner)
    override fun sniff(input: ExtractorInput) = delegate.sniff(input)
    override fun getSniffFailureDetails(): List<SniffFailure> = delegate.getSniffFailureDetails()
    override fun init(output: ExtractorOutput) = delegate.init(FirstEyeExtractorOutput(output))
    override fun read(input: ExtractorInput, seekPosition: PositionHolder) = delegate.read(input, seekPosition)
    override fun seek(position: Long, timeUs: Long) = delegate.seek(position, timeUs)
    override fun release() = delegate.release()
    override fun getUnderlyingImplementation(): Extractor = delegate.getUnderlyingImplementation()
}

private class FirstEyeExtractorOutput(private val delegate: ExtractorOutput) : ExtractorOutput {
    private val videoTracks = mutableMapOf<Int, TrackOutput>()

    override fun track(id: Int, type: Int): TrackOutput {
        val output = delegate.track(id, type)
        return if (type == C.TRACK_TYPE_VIDEO) videoTracks.getOrPut(id) { FirstEyeTrackOutput(output) } else output
    }

    override fun endTracks() = delegate.endTracks()
    override fun seekMap(seekMap: SeekMap) = delegate.seekMap(seekMap)
}

/** What a video track is known to be so far. */
private enum class Stream { Unknown, Ordinary, TwoEyes }

/**
 * Holds each picture of an H.264 track until it is whole, and hands it on without its second-eye
 * units. Any other track, and an H.264 one found to have no second eye, goes straight through.
 */
private class FirstEyeTrackOutput(private val delegate: TrackOutput) : TrackOutput {
    private var stream = Stream.Ordinary
    private var picturesInspected = 0
    private var held = ByteArray(0)
    private var heldBytes = 0

    override fun durationUs(durationUs: Long) = delegate.durationUs(durationUs)

    override fun format(format: Format) {
        val isH264 = format.sampleMimeType == MimeTypes.VIDEO_H264
        // A track already found ordinary stays so: its format is only being repeated.
        if (isH264 && picturesInspected == 0) stream = Stream.Unknown
        delegate.format(if (isH264) format.withoutSecondEyeParameters() else format)
    }

    override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
        if (!holds(sampleDataPart)) return delegate.sampleData(input, length, allowEndOfInput, sampleDataPart)
        makeRoomFor(length)
        val read = input.read(held, heldBytes, length)
        if (read == C.RESULT_END_OF_INPUT) {
            return if (allowEndOfInput) C.RESULT_END_OF_INPUT else throw EOFException()
        }
        heldBytes += read
        return read
    }

    override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
        if (!holds(sampleDataPart)) {
            delegate.sampleData(data, length, sampleDataPart)
            return
        }
        makeRoomFor(length)
        data.readBytes(held, heldBytes, length)
        heldBytes += length
    }

    override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
        if (stream == Stream.Ordinary) {
            delegate.sampleMetadata(timeUs, flags, size, offset, cryptoData)
            return
        }
        val start = heldBytes - offset - size
        if (start < 0) {
            // Not a picture this track is holding: nothing sensible to do but let it by.
            delegate.sampleMetadata(timeUs, flags, size, offset, cryptoData)
            return
        }
        val units = h264UnitsIn(held, start, start + size)
        if (stream == Stream.Unknown) inspect(units)
        val kept = if (stream == Stream.TwoEyes) units.filterNot { it.type in SECOND_EYE_UNIT_TYPES } else units
        val keptBytes = kept.sumOf { it.end - it.start }
        // A picture that was all second eye leaves nothing, and then there is no picture to hand on.
        if (keptBytes > 0) {
            val picture = ByteArray(keptBytes)
            var written = 0
            for (unit in kept) {
                System.arraycopy(held, unit.start, picture, written, unit.end - unit.start)
                written += unit.end - unit.start
            }
            delegate.sampleData(ParsableByteArray(picture), keptBytes)
            delegate.sampleMetadata(timeUs, flags, keptBytes, 0, cryptoData)
        }
        release(start, size)
    }

    private fun holds(sampleDataPart: Int): Boolean =
        stream != Stream.Ordinary && sampleDataPart == TrackOutput.SAMPLE_DATA_PART_MAIN

    private fun inspect(units: List<H264Unit>) {
        picturesInspected++
        if (units.any { it.type in SECOND_EYE_UNIT_TYPES }) {
            Log.i(TAG, "Film carries a second eye (Blu-ray 3D): playing its first eye only")
            stream = Stream.TwoEyes
        } else if (picturesInspected >= PICTURES_TO_INSPECT && heldBytes == units.sumOf { it.end - it.start }) {
            // Only with nothing else held: bytes already taken in must still go out through here.
            stream = Stream.Ordinary
        }
    }

    private fun makeRoomFor(length: Int) {
        if (heldBytes + length > held.size) held = held.copyOf(maxOf(held.size * 2, heldBytes + length))
    }

    /** Lets go of a picture that has been handed on, and of anything held before it. */
    private fun release(start: Int, size: Int) {
        val end = start + size
        System.arraycopy(held, end, held, 0, heldBytes - end)
        heldBytes -= end
    }
}

/** One H.264 unit in a byte array, start code included. */
private class H264Unit(val start: Int, val end: Int, val type: Int)

/**
 * The units between [from] and [until], which Media3 hands over divided by start codes: three
 * bytes 0, 0, 1, usually with a further 0 in front. Bytes before the first start code, which a
 * well-formed picture does not have, are kept as a unit of their own.
 */
private fun h264UnitsIn(bytes: ByteArray, from: Int, until: Int): List<H264Unit> {
    val starts = ArrayList<Int>()
    var index = from
    while (index + 3 <= until) {
        if (bytes[index].toInt() == 0 && bytes[index + 1].toInt() == 0 && bytes[index + 2].toInt() == 1) {
            val hasLeadingZero = index > from && bytes[index - 1].toInt() == 0 && (starts.isEmpty() || index - 1 >= starts.last() + 3)
            starts.add(if (hasLeadingZero) index - 1 else index)
            index += 3
        } else {
            index++
        }
    }
    if (starts.isEmpty()) return listOf(H264Unit(from, until, type = 0))
    val units = ArrayList<H264Unit>(starts.size + 1)
    if (starts.first() > from) units.add(H264Unit(from, starts.first(), type = 0))
    for (position in starts.indices) {
        val start = starts[position]
        val end = if (position + 1 < starts.size) starts[position + 1] else until
        val headerIndex = start + if (bytes[start + 2].toInt() == 1) 3 else 4
        val type = if (headerIndex < end) bytes[headerIndex].toInt() and UNIT_TYPE_MASK else 0
        units.add(H264Unit(start, end, type))
    }
    return units
}

/** The format without the parameters of the second eye, which the decoder would trip over. */
private fun Format.withoutSecondEyeParameters(): Format {
    val kept = initializationData.filter { unit -> h264UnitsIn(unit, 0, unit.size).none { it.type in SECOND_EYE_UNIT_TYPES } }
    return if (kept.size == initializationData.size) this else buildUpon().setInitializationData(kept).build()
}
