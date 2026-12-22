package com.nuvio.app.quest3d

import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaPlayer
import android.util.Log
import android.view.Surface
import com.nuvio.app.features.player.StereoLayout

private const val SEAT_EXTRA = "seat"
private const val HOUSE_LIGHT_EXTRA = "light"
private const val PREVIEW_EXTRA = "preview"
private const val SURROUNDINGS_EXTRA = "surroundings"
private const val FLOATING_SIZE_EXTRA = "size"
private const val FLOATING_DISTANCE_EXTRA = "distance"
private const val VIDEO_EXTRA = "video"
private const val PICTURE_EXTRA = "picture"
private const val SCREEN_EXTRA = "screen"
private const val FRAME_RATE_EXTRA = "fps"
private const val LAYOUT_EXTRA = "layout"
private const val SWAPPED_EYES_EXTRA = "swapEyes"
private const val SUBTITLE_DEPTH_EXTRA = "subtitles"
private const val MODEL_EXTRA = "model"
private const val GLOW_MODEL_EXTRA = "glowModel"

/**
 * The empty room, for checking the model without the app or a film. The view can be set from
 * the command line:
 *
 *   adb shell am start -n <package>/com.nuvio.app.quest3d.Quest3dActivity --ez preview true \
 *       --es seat Front --es light High --es surroundings Passthrough \
 *       --es size Small --es distance Far --es video /sdcard/Android/data/<package>/files/film.mp4 \
 *       --es screen Direct --ef fps 30 --es model /sdcard/Android/data/<package>/files/room.glb
 *
 * [modelPath] shows a model file in place of the one the app ships for the room, and
 * [glowModelsPath] (--es glowModel) others in place of its shell of light: the start of their
 * path, to which left.glb, right.glb, top.glb and bottom.glb are added. So a room can be
 * reworked without building the app again.
 * [videoPath] plays a file on the screen instead of the test card and [picturePath] shows a still
 * (--es picture, a frame packed the way --es layout says), [videoScreen] builds the screen
 * another way and [framesPerSecond] stands in for a film of that rate: together they show what
 * each way of showing a film costs, read from the frame statistics the headset logs.

 */
internal class RoomPreview(
    val seat: CinemaSeat?,
    val houseLight: HouseLight?,
    val surroundings: Surroundings?,
    val floatingScreenSize: FloatingScreenSize?,
    val floatingScreenDistance: FloatingScreenDistance?,
    val videoPath: String?,
    val picturePath: String?,
    val videoScreen: VideoScreen?,
    val framesPerSecond: Float?,
    /** How the screen takes the test card: the card itself is always packed side by side. */
    val layout: StereoLayout,
    val areEyesSwapped: Boolean,
    val subtitleDepth: SubtitleDepth?,
    val modelPath: String?,
    val glowModelsPath: String?,
)

/** Null for an ordinary start of the screen. */
internal fun Intent.roomPreview(): RoomPreview? =
    if (!getBooleanExtra(PREVIEW_EXTRA, false)) null else RoomPreview(
        seat = CinemaSeat.entries.firstOrNull { it.name == getStringExtra(SEAT_EXTRA) },
        houseLight = HouseLight.entries.firstOrNull { it.name == getStringExtra(HOUSE_LIGHT_EXTRA) },
        surroundings = Surroundings.entries.firstOrNull { it.name == getStringExtra(SURROUNDINGS_EXTRA) },
        floatingScreenSize = FloatingScreenSize.entries.firstOrNull { it.name == getStringExtra(FLOATING_SIZE_EXTRA) },
        floatingScreenDistance =
            FloatingScreenDistance.entries.firstOrNull { it.name == getStringExtra(FLOATING_DISTANCE_EXTRA) },
        videoPath = getStringExtra(VIDEO_EXTRA),
        picturePath = getStringExtra(PICTURE_EXTRA),
        videoScreen = VideoScreen.entries.firstOrNull { it.name == getStringExtra(SCREEN_EXTRA) },
        framesPerSecond = getFloatExtra(FRAME_RATE_EXTRA, 0f).takeIf { it > 0f },
        layout = StereoLayout.entries.firstOrNull { it.name == getStringExtra(LAYOUT_EXTRA) } ?: StereoLayout.SideBySide,
        areEyesSwapped = getBooleanExtra(SWAPPED_EYES_EXTRA, false),
        subtitleDepth = SubtitleDepth.entries.firstOrNull { it.name == getStringExtra(SUBTITLE_DEPTH_EXTRA) },
        modelPath = getStringExtra(MODEL_EXTRA),
        glowModelsPath = getStringExtra(GLOW_MODEL_EXTRA),
    )

private const val TEST_CARD_TAG = "Quest3dPreview"

/** Plays the file at [path] on [surface], over and over. Null when it cannot be played. */
internal fun playTestVideo(surface: Surface, path: String): MediaPlayer? =
    try {
        MediaPlayer().apply {
            setDataSource(path)
            setSurface(surface)
            isLooping = true
            setOnPreparedListener { it.start() }
            prepareAsync()
        }
    } catch (error: Exception) {
        Log.w(TEST_CARD_TAG, "Could not play the test video at $path", error)
        null
    }

/** Shows the picture file at [path] over the whole frame. False when it cannot be read or drawn. */
internal fun drawPicture(surface: Surface, frameSize: FrameSizePx, path: String): Boolean =
    try {
        val picture = BitmapFactory.decodeFile(path) ?: error("Not a picture")
        val canvas = surface.lockCanvas(null)
        canvas.drawBitmap(picture, null, Rect(0, 0, frameSize.width, frameSize.height), Paint(Paint.FILTER_BITMAP_FLAG))
        surface.unlockCanvasAndPost(canvas)
        picture.recycle()
        true
    } catch (error: RuntimeException) {
        Log.w(TEST_CARD_TAG, "Could not show the picture at $path", error)
        false
    }

/**
 * Paints a still picture with a different colour on each edge: red left, blue right, green top,
 * white bottom. Each surface of the room should then glow in the colour of its own edge, which
 * shows at a glance whether the glow reads the right part of the picture and the right colours.
 *
 * The card is packed side by side, and each eye's copy carries a mark of its own in its centre:
 * yellow for the left eye, cyan for the right. A white line down the middle of each copy shows
 * where the eyes meet.
 */
internal fun drawGlowTestCard(surface: Surface, frameSize: FrameSizePx) {
    try {
        val canvas = surface.lockCanvas(null)
        // Laid out for a side-by-side frame, the layout the preview opens in: the red and blue
        // bars are drawn once in each half, so each eye gets a whole card.
        val width = frameSize.width.toFloat()
        val height = frameSize.height.toFloat()
        val paint = Paint()
        canvas.drawColor(Color.rgb(24, 24, 24))
        paint.color = Color.GREEN
        canvas.drawRect(0f, 0f, width, height * 0.25f, paint)
        paint.color = Color.WHITE
        canvas.drawRect(0f, height * 0.75f, width, height, paint)
        paint.color = Color.RED
        canvas.drawRect(0f, height * 0.25f, width * 0.125f, height * 0.75f, paint)
        canvas.drawRect(width * 0.5f, height * 0.25f, width * 0.625f, height * 0.75f, paint)
        paint.color = Color.BLUE
        canvas.drawRect(width * 0.375f, height * 0.25f, width * 0.5f, height * 0.75f, paint)
        canvas.drawRect(width * 0.875f, height * 0.25f, width, height * 0.75f, paint)
        paint.color = Color.WHITE
        canvas.drawRect(width * 0.248f, height * 0.25f, width * 0.252f, height * 0.75f, paint)
        canvas.drawRect(width * 0.748f, height * 0.25f, width * 0.752f, height * 0.75f, paint)
        paint.color = Color.YELLOW
        canvas.drawRect(width * 0.20f, height * 0.40f, width * 0.24f, height * 0.60f, paint)
        paint.color = Color.CYAN
        canvas.drawRect(width * 0.76f, height * 0.40f, width * 0.80f, height * 0.60f, paint)
        surface.unlockCanvasAndPost(canvas)
    } catch (error: RuntimeException) {
        Log.w(TEST_CARD_TAG, "Could not draw the test card on the video surface", error)
    }
}
